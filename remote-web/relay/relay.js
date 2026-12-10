// Ringwise remote control relay (Cloudflare Pages Function, phone 0.2.75).
//
// POST /api/wake with "Authorization: Bearer <Firebase ID token>". The relay checks the token is
// Google's, for this project and for the one allowed account, reads that account's phone push
// address from Firestore *with the caller's own token* (so Firestore's owner-only rules apply),
// and sends the phone an empty high-priority "wake" push. The push carries no command: the phone
// reads its pending commands from Firestore itself. The relay holds only one credential, a
// service account allowed to send FCM messages.
//
// Since 2026-11-24 it also keeps, per browser, which alarm cards that browser shows
// (users/{uid}/remoteCards/{browserId}, written with the service account), so an "alarm stopped"
// push goes only to browsers still showing that alarm (browsers are notified only while an alarm
// rings); every push a browser gets must show something, so a clear sent to a browser with
// nothing to remove made Chrome post "This site has been updated in the background".

const JWKS_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const TOKEN_URL = "https://oauth2.googleapis.com/token";
const FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
const DATASTORE_SCOPE = "https://www.googleapis.com/auth/datastore";
// Per Cloudflare isolate (not global); a guard against a runaway page, not a hard limit.
const RATE_LIMIT_PER_MINUTE = 30;

const encoder = new TextEncoder();
const KEY_REFETCH_MIN_MS = 60_000;
let jwksCache = { keys: null, until: 0, fetchedAt: 0 };
let accessCache = {}; // scope -> { token, until }
let recentCalls = [];

export function resetRelayCachesForTests() {
  jwksCache = { keys: null, until: 0, fetchedAt: 0 };
  accessCache = {};
  recentCalls = [];
  recentCardReports = [];
  recentAlerts = [];
}

const json = (status, body) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });

function base64UrlToBytes(value) {
  const base64 = value.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(value.length / 4) * 4, "=");
  const binary = atob(base64);
  return Uint8Array.from(binary, (c) => c.charCodeAt(0));
}

function bytesToBase64Url(bytes) {
  let binary = "";
  for (const b of new Uint8Array(bytes)) binary += String.fromCharCode(b);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

const jsonPart = (part) => JSON.parse(new TextDecoder().decode(base64UrlToBytes(part)));

async function googleKeys(fetchImpl, nowMs) {
  if (jwksCache.keys && nowMs < jwksCache.until) return jwksCache.keys;
  const response = await fetchImpl(JWKS_URL);
  if (!response.ok) throw new RelayError(502, "google-keys-unavailable");
  const body = await response.json();
  const maxAge = Number(/max-age=(\d+)/.exec(response.headers.get("cache-control") || "")?.[1] || 3600);
  jwksCache = { keys: body.keys || [], until: nowMs + Math.min(maxAge, 6 * 3600) * 1000, fetchedAt: nowMs };
  return jwksCache.keys;
}

class RelayError extends Error {
  constructor(status, code) {
    super(code);
    this.status = status;
    this.code = code;
  }
}

/** Verifies a Firebase ID token the way the Admin SDK does; returns its claims. */
export async function verifyIdToken(token, projectId, fetchImpl, nowMs) {
  const parts = token.split(".");
  if (parts.length !== 3) throw new RelayError(401, "bad-token");
  let header, claims;
  try {
    header = jsonPart(parts[0]);
    claims = jsonPart(parts[1]);
  } catch {
    throw new RelayError(401, "bad-token");
  }
  if (header.alg !== "RS256" || !header.kid) throw new RelayError(401, "bad-token");
  let keys = await googleKeys(fetchImpl, nowMs);
  let jwk = keys.find((k) => k.kid === header.kid);
  if (!jwk && nowMs - jwksCache.fetchedAt > KEY_REFETCH_MIN_MS) {
    // Google rotates keys; look once more before refusing, but at most once a minute, so
    // made-up key ids cannot make the relay download Google's keys on every request.
    jwksCache.until = 0;
    keys = await googleKeys(fetchImpl, nowMs);
    jwk = keys.find((k) => k.kid === header.kid);
  }
  if (!jwk) throw new RelayError(401, "unknown-key");
  const key = await crypto.subtle.importKey(
    "jwk", { kty: jwk.kty, n: jwk.n, e: jwk.e, alg: "RS256", ext: true },
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"],
  );
  const valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5", key, base64UrlToBytes(parts[2]), encoder.encode(`${parts[0]}.${parts[1]}`),
  );
  if (!valid) throw new RelayError(401, "bad-signature");
  const now = Math.floor(nowMs / 1000);
  if (claims.aud !== projectId) throw new RelayError(401, "wrong-project");
  if (claims.iss !== `https://securetoken.google.com/${projectId}`) throw new RelayError(401, "wrong-issuer");
  if (typeof claims.sub !== "string" || !claims.sub) throw new RelayError(401, "no-subject");
  if (!(claims.exp > now)) throw new RelayError(401, "expired");
  if (!(claims.iat <= now + 300)) throw new RelayError(401, "issued-in-future");
  if (claims.auth_time && claims.auth_time > now + 300) throw new RelayError(401, "issued-in-future");
  return claims;
}

function pemToPkcs8(pem) {
  const body = pem.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  return Uint8Array.from(atob(body), (c) => c.charCodeAt(0));
}

/** An OAuth access token from the service account for one scope (cached for most of its hour). */
async function fcmAccessToken(serviceAccount, fetchImpl, nowMs, scope = FCM_SCOPE) {
  const cached = accessCache[scope];
  if (cached?.token && nowMs < cached.until) return cached.token;
  const now = Math.floor(nowMs / 1000);
  const header = bytesToBase64Url(encoder.encode(JSON.stringify({ alg: "RS256", typ: "JWT" })));
  const claims = bytesToBase64Url(encoder.encode(JSON.stringify({
    iss: serviceAccount.client_email,
    scope,
    aud: serviceAccount.token_uri || TOKEN_URL,
    iat: now,
    exp: now + 3600,
  })));
  const key = await crypto.subtle.importKey(
    "pkcs8", pemToPkcs8(serviceAccount.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"],
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, encoder.encode(`${header}.${claims}`));
  const response = await fetchImpl(serviceAccount.token_uri || TOKEN_URL, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: `${header}.${claims}.${bytesToBase64Url(signature)}`,
    }),
  });
  if (!response.ok) throw new RelayError(502, "push-credentials-refused");
  const body = await response.json();
  accessCache[scope] = { token: body.access_token, until: nowMs + (Number(body.expires_in || 3600) - 120) * 1000 };
  return body.access_token;
}

const serviceAccountOf = (env) => (typeof env.FCM_SERVICE_ACCOUNT === "string"
  ? JSON.parse(env.FCM_SERVICE_ACCOUNT) : env.FCM_SERVICE_ACCOUNT);

const firestoreDocs = (env, projectId, uid) =>
  `${env.FIRESTORE_BASE || "https://firestore.googleapis.com/v1"}/projects/${projectId}/databases/(default)/documents/users/${encodeURIComponent(uid)}`;

/** Checks the method, the ID token and the allowed account; returns what the handlers need. */
async function authenticate(request, env, fetchImpl, nowMs) {
  if (request.method !== "POST") throw new RelayError(405, "post-only");
  const projectId = env.FIREBASE_PROJECT_ID || "example-firebase-project";
  if (!env.ALLOWED_UID || !env.FCM_SERVICE_ACCOUNT) throw new RelayError(503, "relay-not-configured");
  const match = /^Bearer\s+(.+)$/i.exec(request.headers.get("authorization") || "");
  if (!match) throw new RelayError(401, "no-token");
  const idToken = match[1].trim();
  const claims = await verifyIdToken(idToken, projectId, fetchImpl, nowMs);
  if (claims.sub !== env.ALLOWED_UID) throw new RelayError(403, "not-allowed");
  return { idToken, claims, projectId };
}

function rateLimit(bucket, limit, nowMs) {
  const kept = bucket.filter((t) => nowMs - t < 60_000);
  bucket.length = 0;
  bucket.push(...kept);
  if (bucket.length >= limit) throw new RelayError(429, "too-many");
  bucket.push(nowMs);
}

async function sendFcm(env, projectId, fetchImpl, nowMs, message) {
  const accessToken = await fcmAccessToken(serviceAccountOf(env), fetchImpl, nowMs);
  const fcmBase = env.FCM_BASE || "https://fcm.googleapis.com/v1";
  const send = await fetchImpl(`${fcmBase}/projects/${projectId}/messages:send`, {
    method: "POST",
    headers: { authorization: `Bearer ${accessToken}`, "content-type": "application/json" },
    body: JSON.stringify({ message }),
  });
  if (send.ok) return "sent";
  const text = await send.text();
  // Only FCM's own "this address is gone" counts; any other 404 (a setup mistake, a routing
  // problem) must not make the relay forget every browser.
  if (/"UNREGISTERED"/.test(text)) return "stale";
  if (send.status === 401 || send.status === 403) delete accessCache[FCM_SCOPE];
  return "refused";
}

const fail = (error) => (error instanceof RelayError
  ? json(error.status, { error: error.code })
  : json(500, { error: "relay-error" }));

/** Handles POST /api/wake. `deps` lets tests replace fetch and the clock. */
export async function handleWake(request, env, deps = {}) {
  const fetchImpl = deps.fetch || fetch;
  const nowMs = (deps.now || Date.now)();
  try {
    const { idToken, claims, projectId } = await authenticate(request, env, fetchImpl, nowMs);
    rateLimit(recentCalls, RATE_LIMIT_PER_MINUTE, nowMs);

    // Read the phone's push address as the signed-in user, under Firestore's rules.
    const pushResponse = await fetchImpl(`${firestoreDocs(env, projectId, claims.sub)}/remote/push`,
      { headers: { authorization: `Bearer ${idToken}` } });
    if (pushResponse.status === 404) throw new RelayError(409, "phone-not-registered");
    if (!pushResponse.ok) throw new RelayError(502, "push-address-unreadable");
    const pushDoc = await pushResponse.json();
    const phoneToken = pushDoc?.fields?.token?.stringValue;
    if (!phoneToken) throw new RelayError(409, "phone-not-registered");

    const result = await sendFcm(env, projectId, fetchImpl, nowMs, {
      token: phoneToken,
      data: { type: "wake", at: String(nowMs) },
      android: { priority: "HIGH", ttl: "180s" },
    });
    if (result === "stale") throw new RelayError(410, "phone-push-address-stale");
    if (result !== "sent") throw new RelayError(502, "push-refused");
    return json(200, { ok: true, sentAt: nowMs });
  } catch (error) {
    return fail(error);
  }
}

// ---------- browser alerts (phone 0.2.76) ----------
//
// POST /api/alert, called by the ringing phone (or by the page, for a test), with the same
// Firebase ID token check. The relay reads the account's registered browsers from Firestore as
// the caller and sends each one a Web Push through FCM: "ringing" (10 s into a ring, then every
// minute), "missed", "check" (dismissed, the alarm asks "Have you done it?" until answered), "clear"
// (the ring, missed alarm or check was handled; the browser removes its notification) or "test"
// (one browser only).

const ALERT_KINDS = new Set(["ringing", "missed", "check", "clear", "test"]);
const ALERT_RATE_LIMIT_PER_MINUTE = 40;
const MAX_BROWSERS = 20;
let recentAlerts = [];

const cleanText = (value, limit) => String(value ?? "").replace(/[\u0000-\u001f\u007f]/g, " ").slice(0, limit);

/** Validates the alert body; returns the data every browser receives. */
export function alertData(body, nowMs) {
  if (!body || typeof body !== "object") throw new RelayError(400, "bad-alert");
  const kind = String(body.kind || "");
  if (!ALERT_KINDS.has(kind)) throw new RelayError(400, "bad-alert");
  const occurrenceId = cleanText(body.occurrenceId, 200);
  if (kind !== "test" && !/^[A-Za-z0-9:_.-]{1,200}$/.test(occurrenceId)) throw new RelayError(400, "bad-alert");
  const number = (value) => (Number.isFinite(Number(value)) ? String(Math.trunc(Number(value))) : "0");
  return {
    type: "alert",
    kind,
    occurrenceId,
    title: cleanText(body.title, 120),
    at: number(body.at),
    ringingSince: number(body.ringingSince),
    dueAt: number(body.dueAt),
    snooze: number(Math.min(720, Math.max(0, Number(body.snooze) || 0))),
    note: cleanText(body.note, 80),
    device: cleanText(body.device, 80),
    zoneId: cleanText(body.zoneId, 64),
    sentAt: String(nowMs),
  };
}

/** A Web Push "Topic" (max 32 URL-safe characters): a newer ping for the same alarm replaces an undelivered one. */
async function pushTopic(occurrenceId) {
  const digest = await crypto.subtle.digest("SHA-256", encoder.encode(occurrenceId || "test"));
  return bytesToBase64Url(digest).slice(0, 32);
}

export async function handleAlert(request, env, deps = {}) {
  const fetchImpl = deps.fetch || fetch;
  const nowMs = (deps.now || Date.now)();
  try {
    const { idToken, claims, projectId } = await authenticate(request, env, fetchImpl, nowMs);
    rateLimit(recentAlerts, ALERT_RATE_LIMIT_PER_MINUTE, nowMs);
    let body;
    try {
      body = await request.json();
    } catch {
      throw new RelayError(400, "bad-alert");
    }
    const data = alertData(body, nowMs);
    const browserId = cleanText(body.browserId, 128);
    if (data.kind === "test" && !/^[A-Za-z0-9_-]{8,128}$/.test(browserId)) throw new RelayError(400, "bad-alert");

    const base = firestoreDocs(env, projectId, claims.sub);
    const list = await fetchImpl(`${base}/remoteBrowsers?pageSize=${MAX_BROWSERS}`,
      { headers: { authorization: `Bearer ${idToken}` } });
    if (!list.ok) throw new RelayError(502, "browsers-unreadable");
    const documents = (await list.json())?.documents || [];
    const browsers = documents
      .map((d) => ({ name: d.name, id: String(d.name || "").split("/").pop(), token: d.fields?.token?.stringValue }))
      .filter((b) => b.token && (data.kind !== "test" || b.id === browserId));
    if (!browsers.length) return json(200, { ok: true, sent: 0, removed: 0 });

    // "clear" and "missed" should still land after a while offline; a ringing ping is only
    // worth a minute (the next one replaces it).
    const ttl = data.kind === "ringing" ? 75 : data.kind === "test" ? 300 : 6 * 3600;
    const topic = await pushTopic(data.occurrenceId);
    const results = await Promise.all(browsers.map(async (browser) => {
      // A clear goes only where that alarm's card still shows (or where the browser's worker does
      // not report its cards yet); elsewhere it would have nothing to remove.
      // A clear also gets its own expiry: a short one when it only replaces a push that may still be
      // waiting for a sleeping browser, so that browser never wakes hours later to a stale note.
      const clearTtl = data.kind === "clear" ? await clearNeeded(env, projectId, claims.sub, browser.id, data, fetchImpl, nowMs) : 0;
      if (data.kind === "clear" && !clearTtl) return "skipped";
      const result = await sendFcm(env, projectId, fetchImpl, nowMs, {
        token: browser.token,
        // Lets this browser's worker report which cards it shows (POST /api/card).
        data: { ...data, browserId: browser.id, proof: await browserProof(env, claims.sub, browser.id) },
        webpush: { headers: { TTL: String(clearTtl || ttl), Urgency: "high", Topic: topic } },
      }).catch(() => "refused");
      // Only once the clear was accepted is the alarm marked ended there: a refused clear stays owed,
      // so the phone's retry still reaches this browser (review 2026-11-24).
      if (data.kind === "clear" && result === "sent") await markEnded(env, projectId, claims.sub, browser.id, data, fetchImpl, nowMs);
      // An alarm card on its way: until this browser reports it (or its push expires), a clear must
      // still go there, so it replaces a push waiting for a sleeping browser instead of that browser
      // waking up to a stale "Ringing" (review 2026-11-24).
      if (CARD_KINDS.has(data.kind) && result === "sent") await markSent(env, projectId, claims.sub, browser.id, data, ttl, fetchImpl, nowMs);
      if (result === "stale") {
        // The browser unsubscribed or was reset: forget it (as the owner, under the rules).
        await fetchImpl(`${base}/remoteBrowsers/${encodeURIComponent(browser.id)}`,
          { method: "DELETE", headers: { authorization: `Bearer ${idToken}` } }).catch(() => {});
      }
      return result;
    }));
    const sent = results.filter((r) => r === "sent").length;
    const removed = results.filter((r) => r === "stale").length;
    const refused = results.filter((r) => r === "refused").length;
    const skipped = results.filter((r) => r === "skipped").length;
    // A clear that missed a browser leaves "Ringing" showing there, and a missed check leaves that
    // browser without "Have you done it?": report it, so the phone tries again (browsers that
    // already show the same check update it quietly). Other kinds count as sent if any arrived.
    if (refused && (data.kind === "clear" || data.kind === "check" || !sent)) {
      return json(502, { error: "push-refused", sent, removed, refused });
    }
    return json(200, { ok: true, sent, removed, refused, skipped });
  } catch (error) {
    return fail(error);
  }
}

// ---------- which cards each browser shows (2026-11-24) ----------
//
// users/{uid}/remoteCards/{browserId}: { reports: true once that browser's worker reports,
// cards: { o<hash of occurrenceId>: entry } }. An entry keeps separate facts about one alarm on
// that browser, each as the relay send time (sentAt) of the alert it is about:
//   shownAt   newest alert the worker reported showing
//   closedAt  newest alert whose card Rohit closed or tapped
//   sentAt    newest alert push the relay sent there (sentT when, ttl its expiry in seconds)
//   endedAt   the clear that ended the alarm there
//   t         when the entry was last written (for clean-up)
// A card may still show while shownAt is newer than closedAt: only the browser says it is gone (it
// reports "closed" when Rohit closes or taps it and when it removes it itself). A clear the relay
// sent does not count: it can be replaced in the push service by a later ring, or expire while the
// browser sleeps (review 2026-11-24). Kept apart, a repeat ring sent after a card showed can never
// hide that the card is still up.

const CARD_KEEP_MS = 3 * 24 * 3600 * 1000;          // finished entries
const OPEN_CARD_KEEP_MS = 365 * 24 * 3600 * 1000;   // a card still up: as long as he leaves it
const CARD_REPORTS_PER_MINUTE = 120;
const CARD_KINDS = new Set(["ringing", "missed", "check"]);
const CLEAR_TTL_S = 6 * 3600;           // browsers whose worker does not report (as before), and on any failure
const CARD_CLEAR_TTL_S = 28 * 24 * 3600; // a card that may still show: Web Push's longest (4 weeks), so a
                                         // laptop asleep overnight or for a weekend still gets it
// A clear that only replaces an alert that may be waiting for a sleeping browser: Web Push drops
// the waiting alert (same Topic) when this one reaches the push service, then this one expires,
// so a browser opened later shows nothing at all. Long enough for an awake browser to get it.
const REPLACE_TTL_S = 75;
const ENTRY_FIELDS = ["shownAt", "closedAt", "sentAt", "sentT", "ttl", "endedAt", "t"];
let recentCardReports = [];

const cardShows = (e) => e.shownAt > e.closedAt;
const pushPending = (e, nowMs) => e.sentAt > Math.max(e.shownAt, e.closedAt, e.endedAt) && nowMs < e.sentT + e.ttl * 1000 + 15_000;
const newest = (e) => Math.max(e.shownAt, e.closedAt, e.sentAt, e.endedAt);
const emptyEntry = () => Object.fromEntries(ENTRY_FIELDS.map((f) => [f, 0]));

function staleEntry(e, nowMs) {
  if (cardShows(e)) return nowMs - e.t > OPEN_CARD_KEEP_MS;
  if (e.sentAt > Math.max(e.shownAt, e.closedAt, e.endedAt)) return nowMs - e.sentT > e.ttl * 1000 + CARD_KEEP_MS;
  return nowMs - e.t > CARD_KEEP_MS;
}

async function proofKey(env, usage) {
  // CARD_PROOF_SECRET, when set, can be changed to revoke every proof; otherwise derived from the key.
  const secret = env.CARD_PROOF_SECRET || serviceAccountOf(env).private_key;
  const raw = await crypto.subtle.digest("SHA-256", encoder.encode(`ringwise-card-proof|${secret}`));
  return crypto.subtle.importKey("raw", raw, { name: "HMAC", hash: "SHA-256" }, false, [usage]);
}

/** What a browser's worker sends back to prove a card report comes from that browser. */
export async function browserProof(env, uid, browserId) {
  return bytesToBase64Url(await crypto.subtle.sign("HMAC", await proofKey(env, "sign"), encoder.encode(`${uid}|${browserId}`)));
}

async function proofValid(env, uid, browserId, proof) {
  try {
    return await crypto.subtle.verify("HMAC", await proofKey(env, "verify"), base64UrlToBytes(proof), encoder.encode(`${uid}|${browserId}`));
  } catch {
    return false;
  }
}

/** A Firestore field name for an alarm occurrence (ids hold ':' and '.', which field paths reject). */
async function cardKey(occurrenceId) {
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(occurrenceId)));
  return `o${[...digest.slice(0, 12)].map((b) => b.toString(16).padStart(2, "0")).join("")}`;
}

const cardDocUrl = (env, projectId, uid, browserId) =>
  `${firestoreDocs(env, projectId, uid)}/remoteCards/${encodeURIComponent(browserId)}`;

async function readCards(env, projectId, uid, browserId, fetchImpl, nowMs) {
  const token = await fcmAccessToken(serviceAccountOf(env), fetchImpl, nowMs, DATASTORE_SCOPE);
  const response = await fetchImpl(cardDocUrl(env, projectId, uid, browserId), { headers: { authorization: `Bearer ${token}` } });
  if (response.status === 404) return { exists: false, reports: false, cards: {} };
  if (!response.ok) throw new RelayError(502, "cards-unreadable");
  const doc = await response.json();
  const cards = {};
  for (const [key, value] of Object.entries(doc.fields?.cards?.mapValue?.fields || {})) {
    const f = value.mapValue?.fields || {};
    const entry = Object.fromEntries(ENTRY_FIELDS.map((name) => [name, Number(f[name]?.integerValue || 0)]));
    // Entries written by the first version (one state per alarm), read into the separate facts.
    const s = f.s?.stringValue;
    const at = Number(f.at?.integerValue || 0);
    if (s === "shown") entry.shownAt ||= at;
    if (s === "closed") entry.closedAt ||= at;
    if (s === "ended") entry.endedAt ||= at;
    // A first-version "sent" may have replaced a "shown" for a card still up: treat it as showing.
    if (s === "sent") { entry.sentAt ||= at; entry.sentT ||= entry.t; entry.shownAt ||= at; }
    cards[key] = entry;
  }
  return { exists: true, updateTime: doc.updateTime, reports: doc.fields?.reports?.booleanValue === true, cards };
}

/**
 * Writes one entry (key null: none) and `reports` when asked, deleting finished old entries, only
 * if the document is unchanged since `doc` was read. Returns false when it changed meanwhile.
 */
async function writeCard(env, projectId, uid, browserId, doc, key, entry, nowMs, fetchImpl, { reports } = {}) {
  const token = await fcmAccessToken(serviceAccountOf(env), fetchImpl, nowMs, DATASTORE_SCOPE);
  const stale = Object.entries(doc.cards).filter(([k, v]) => k !== key && staleEntry(v, nowMs)).map(([k]) => k);
  const fieldPaths = [...(key ? [key] : []), ...stale].map((k) => `cards.${k}`);
  if (reports) fieldPaths.push("reports");
  const fields = {};
  if (key) {
    const values = { ...entry, t: nowMs };
    fields.cards = { mapValue: { fields: { [key]: { mapValue: { fields: Object.fromEntries(
      ENTRY_FIELDS.map((name) => [name, { integerValue: String(Math.trunc(values[name] || 0)) }])) } } } } };
  }
  if (reports) fields.reports = { booleanValue: true };
  if (!fieldPaths.length) return true;
  // A commit, with the precondition in the body: the Firestore emulator ignores
  // currentDocument.updateTime as a PATCH query parameter (checked 2026-11-24), the body form works.
  const base = env.FIRESTORE_BASE || "https://firestore.googleapis.com/v1";
  const response = await fetchImpl(`${base}/projects/${projectId}/databases/(default)/documents:commit`, {
    method: "POST",
    headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
    body: JSON.stringify({ writes: [{
      update: { name: `projects/${projectId}/databases/(default)/documents/users/${uid}/remoteCards/${browserId}`, fields },
      updateMask: { fieldPaths },
      currentDocument: doc.exists ? { updateTime: doc.updateTime } : { exists: false },
    }] }),
  });
  if (response.ok) return true;
  const text = await response.text().catch(() => "");
  if (/FAILED_PRECONDITION|ALREADY_EXISTS|ABORTED|NOT_FOUND/.test(text) || response.status === 409 || response.status === 412) return false;
  throw new RelayError(502, "cards-unwritable");
}

/** Reads, changes and writes one entry; retried on a conflict or a failed call. False if it never landed. */
async function updateEntry(env, projectId, uid, browserId, occurrenceId, change, fetchImpl, nowMs) {
  const key = await cardKey(occurrenceId);
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      const doc = await readCards(env, projectId, uid, browserId, fetchImpl, nowMs);
      const entry = { ...(doc.cards[key] || emptyEntry()) };
      if (change(entry, doc) === false) return true; // nothing to change
      if (await writeCard(env, projectId, uid, browserId, doc, key, entry, nowMs, fetchImpl)) return true;
    } catch {
      // a failed call: read and try again (review 2026-11-24: one failed write lost a note)
    }
  }
  return false;
}

/**
 * The expiry (seconds) of the clear this browser needs, or 0 for none:
 * - its card may still show (the browser has not said it is gone): 4 weeks.
 * - its worker does not report cards (an older worker, or one that has had no push since this
 *   change): 6 h, as before; any failure here says the same.
 * - nothing known about this ring (asleep through it, or a note that failed to save; facts from an
 *   earlier ring of the same alarm count as nothing), or an alert that may still be waiting: a
 *   short-lived clear that only replaces it.
 * - Rohit closed the card of the newest alert sent, the alarm already ended here, or the newest
 *   alert sent expired unseen: none.
 * When none, the alarm is marked ended in the same write that read its state, so a "shown" report
 * racing this clear is answered "close it".
 */
async function clearNeeded(env, projectId, uid, browserId, data, fetchImpl, nowMs) {
  const ringStart = Number(data.ringingSince) || 0;
  try {
    const key = await cardKey(data.occurrenceId);
    for (let attempt = 0; attempt < 3; attempt++) {
      const doc = await readCards(env, projectId, uid, browserId, fetchImpl, nowMs);
      const entry = doc.cards[key];
      if (!doc.reports) return CLEAR_TTL_S;
      if (entry && cardShows(entry)) return CARD_CLEAR_TTL_S;
      // Rings of one alarm are minutes apart (a snooze); 30 s allows for the phone's clock.
      if (!entry || newest(entry) < ringStart - 30_000 || pushPending(entry, nowMs)) return REPLACE_TTL_S;
      const ended = { ...entry, endedAt: Math.max(entry.endedAt, Number(data.sentAt) || nowMs) };
      if (await writeCard(env, projectId, uid, browserId, doc, key, ended, nowMs, fetchImpl)) return 0;
    }
  } catch {
    // fall through
  }
  return CLEAR_TTL_S;
}

/** After an alarm card's push was accepted for a reporting browser: note it is on its way. */
async function markSent(env, projectId, uid, browserId, data, ttl, fetchImpl, nowMs) {
  const at = Number(data.sentAt) || nowMs;
  await updateEntry(env, projectId, uid, browserId, data.occurrenceId, (e, doc) => {
    if (!doc.reports || e.endedAt >= at || e.sentAt >= at) return false;
    Object.assign(e, { sentAt: at, sentT: nowMs, ttl });
    return true;
  }, fetchImpl, nowMs);
}

/** After a clear was accepted for this browser: the alarm ended there (best effort). */
async function markEnded(env, projectId, uid, browserId, data, fetchImpl, nowMs) {
  const at = Number(data.sentAt) || nowMs;
  await updateEntry(env, projectId, uid, browserId, data.occurrenceId, (e) => {
    if (e.endedAt >= at) return false;
    e.endedAt = at;
    return true;
  }, fetchImpl, nowMs);
}

/**
 * POST /api/card from a browser's worker: { browserId, proof, occurrenceId, state, sentAt }, state
 * "hello" (this worker reports from now on), "shown" or "closed". Answers { ok, close }: close is
 * true when the alarm already ended, so the worker removes the card it just showed.
 */
export async function handleCard(request, env, deps = {}) {
  const fetchImpl = deps.fetch || fetch;
  const nowMs = (deps.now || Date.now)();
  try {
    if (request.method !== "POST") throw new RelayError(405, "post-only");
    if (!env.ALLOWED_UID || !env.FCM_SERVICE_ACCOUNT) throw new RelayError(503, "relay-not-configured");
    const projectId = env.FIREBASE_PROJECT_ID || "example-firebase-project";
    let body;
    try {
      body = await request.json();
    } catch {
      throw new RelayError(400, "bad-card");
    }
    const browserId = String(body?.browserId || "");
    const state = String(body?.state || "");
    const occurrenceId = String(body?.occurrenceId || "");
    const sentAt = Number(body?.sentAt) || 0;
    if (!/^[A-Za-z0-9_-]{8,128}$/.test(browserId) || !["hello", "shown", "closed"].includes(state)) throw new RelayError(400, "bad-card");
    if (state !== "hello" && !/^[A-Za-z0-9:_.-]{1,200}$/.test(occurrenceId)) throw new RelayError(400, "bad-card");
    const uid = env.ALLOWED_UID;
    if (!(await proofValid(env, uid, browserId, String(body?.proof || "")))) throw new RelayError(403, "bad-proof");
    rateLimit(recentCardReports, CARD_REPORTS_PER_MINUTE, nowMs);
    // Only a browser still registered for alerts may report (a removed one's proof stops working).
    const registered = await fetchImpl(`${firestoreDocs(env, projectId, uid)}/remoteBrowsers/${encodeURIComponent(browserId)}`,
      { headers: { authorization: `Bearer ${await fcmAccessToken(serviceAccountOf(env), fetchImpl, nowMs, DATASTORE_SCOPE)}` } });
    if (registered.status === 404) throw new RelayError(403, "not-registered");
    if (!registered.ok) throw new RelayError(502, "browsers-unreadable");
    const key = state === "hello" ? null : await cardKey(occurrenceId);
    for (let attempt = 0; attempt < 3; attempt++) {
      let doc;
      try {
        doc = await readCards(env, projectId, uid, browserId, fetchImpl, nowMs);
      } catch {
        continue; // a failed call: try again (review 2026-11-24: one failed write lost a swipe)
      }
      if (state === "hello") {
        try {
          if (doc.reports || await writeCard(env, projectId, uid, browserId, doc, null, null, nowMs, fetchImpl, { reports: true })) {
            return json(200, { ok: true, close: false });
          }
        } catch {
          // a failed call: try again
        }
        continue;
      }
      const entry = { ...(doc.cards[key] || emptyEntry()) };
      let close = false;
      if (state === "shown") {
        if (entry.endedAt && sentAt <= entry.endedAt) close = true;           // from before the alarm ended: it must go
        else if (entry.closedAt >= sentAt) return json(200, { ok: true, close: false }); // Rohit closed it: a retry changes nothing
        else if (entry.shownAt >= sentAt) return json(200, { ok: true, close: false });  // already known
        else entry.shownAt = sentAt;
      } else if (entry.closedAt >= sentAt) {
        return json(200, { ok: true, close: false });
      } else {
        entry.closedAt = sentAt;
      }
      if (close && doc.reports) return json(200, { ok: true, close: true });
      try {
        if (await writeCard(env, projectId, uid, browserId, doc, close ? null : key, entry, nowMs, fetchImpl, { reports: true })) {
          return json(200, { ok: true, close });
        }
      } catch {
        // a failed call: read and try again
      }
    }
    throw new RelayError(503, "busy");
  } catch (error) {
    return fail(error);
  }
}
