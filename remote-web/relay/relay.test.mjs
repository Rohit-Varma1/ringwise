// node --test remote-web/relay/relay.test.mjs
import { beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { browserProof, handleAlert, handleCard, handleWake, resetRelayCachesForTests } from "./relay.js";

const PROJECT = "example-firebase-project";
const UID = "owner-uid";
const NOW = Date.parse("2026-10-27T10:00:00Z");
const enc = new TextEncoder();
const b64u = (bytes) => Buffer.from(bytes).toString("base64url");

const googleKeys = await crypto.subtle.generateKey(
  { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" },
  true, ["sign", "verify"]);
const strangerKeys = await crypto.subtle.generateKey(
  { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" },
  true, ["sign", "verify"]);
const serviceKeys = await crypto.subtle.generateKey(
  { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" },
  true, ["sign", "verify"]);
const googleJwk = { ...(await crypto.subtle.exportKey("jwk", googleKeys.publicKey)), kid: "k1", alg: "RS256", use: "sig" };
const pkcs8 = Buffer.from(await crypto.subtle.exportKey("pkcs8", serviceKeys.privateKey)).toString("base64");
const serviceAccount = {
  client_email: "relay@example-firebase-project.iam.gserviceaccount.com",
  private_key: `-----BEGIN PRIVATE KEY-----\n${pkcs8.match(/.{1,64}/g).join("\n")}\n-----END PRIVATE KEY-----\n`,
  token_uri: "https://oauth2.googleapis.com/token",
};
const env = { ALLOWED_UID: UID, FCM_SERVICE_ACCOUNT: JSON.stringify(serviceAccount), FIREBASE_PROJECT_ID: PROJECT };

async function idToken(overrides = {}, { kid = "k1", key = googleKeys.privateKey } = {}) {
  const now = Math.floor(NOW / 1000);
  const header = b64u(enc.encode(JSON.stringify({ alg: "RS256", kid, typ: "JWT" })));
  const claims = b64u(enc.encode(JSON.stringify({
    iss: `https://securetoken.google.com/${PROJECT}`, aud: PROJECT, sub: UID,
    iat: now - 60, exp: now + 3000, auth_time: now - 600, ...overrides,
  })));
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, enc.encode(`${header}.${claims}`));
  return `${header}.${claims}.${b64u(sig)}`;
}

let calls;
let pushStatus;
let fcmResponse;
let browsers;
// In-memory Firestore for users/{uid}/remoteCards/{browserId}, with updateMask and preconditions.
let cardDocs, cardWrites, cardFail, beforeCardPatch;
function cardFetch(u, init) {
  if (cardFail) return new Response("{}", { status: 500 });
  if (u.endsWith(":commit")) {
    const write = JSON.parse(init.body).writes[0];
    const cid = decodeURIComponent(write.update.name.split("/remoteCards/")[1]);
    if (beforeCardPatch && beforeCardPatch(cid)) beforeCardPatch = null;
    const cur = cardDocs.get(cid);
    if (write.currentDocument.exists === false && cur) return new Response(JSON.stringify({ error: { status: "ALREADY_EXISTS" } }), { status: 409 });
    if (write.currentDocument.updateTime && cur?.updateTime !== write.currentDocument.updateTime) {
      return new Response(JSON.stringify({ error: { status: "FAILED_PRECONDITION" } }), { status: 400 });
    }
    const fields = structuredClone(cur?.fields || {});
    for (const path of write.updateMask.fieldPaths) {
      const [top, sub] = path.split(".");
      if (sub) {
        fields.cards ??= { mapValue: { fields: {} } };
        const value = write.update.fields.cards?.mapValue?.fields?.[sub];
        if (value) fields.cards.mapValue.fields[sub] = value; else delete fields.cards.mapValue.fields[sub];
      } else if (write.update.fields[top]) fields[top] = write.update.fields[top]; else delete fields[top];
    }
    cardDocs.set(cid, { fields, updateTime: `2026-11-24T00:00:00.${String(++cardWrites).padStart(6, "0")}Z` });
    return new Response("{}");
  }
  const url = new URL(u);
  const id = decodeURIComponent(url.pathname.split("/remoteCards/")[1]);
  const doc = cardDocs.get(id);
  if (!init.method || init.method === "GET") {
    return doc ? new Response(JSON.stringify({ fields: doc.fields, updateTime: doc.updateTime }))
      : new Response(JSON.stringify({ error: { status: "NOT_FOUND" } }), { status: 404 });
  }
  if (beforeCardPatch && beforeCardPatch(id)) beforeCardPatch = null;
  const now = cardDocs.get(id);
  const exists = url.searchParams.get("currentDocument.exists");
  const updateTime = url.searchParams.get("currentDocument.updateTime");
  if (exists === "false" && now) return new Response(JSON.stringify({ error: { status: "ALREADY_EXISTS" } }), { status: 409 });
  if (updateTime && (!now || now.updateTime !== updateTime)) {
    return new Response(JSON.stringify({ error: { status: "FAILED_PRECONDITION" } }), { status: 400 });
  }
  const fields = structuredClone(now?.fields || {});
  const body = JSON.parse(init.body).fields;
  for (const path of url.searchParams.getAll("updateMask.fieldPaths")) {
    const [top, sub] = path.split(".");
    if (sub) {
      fields.cards ??= { mapValue: { fields: {} } };
      const value = body.cards?.mapValue?.fields?.[sub];
      if (value) fields.cards.mapValue.fields[sub] = value; else delete fields.cards.mapValue.fields[sub];
    } else if (body[top]) fields[top] = body[top]; else delete fields[top];
  }
  cardDocs.set(id, { fields, updateTime: `2026-11-24T00:00:00.${String(++cardWrites).padStart(6, "0")}Z` });
  return new Response("{}");
}
function fakeFetch(url, init = {}) {
  calls.push({ url: String(url), init });
  const u = String(url);
  if (u.includes("/remoteCards/") || u.endsWith(":commit")) return Promise.resolve(cardFetch(u, init));
  const single = /\/remoteBrowsers\/([^/?]+)$/.exec(u);
  if (single && init.method !== "DELETE") {
    return Promise.resolve(browsers.some(([id]) => id === decodeURIComponent(single[1]))
      ? new Response(JSON.stringify({ fields: {} })) : new Response("{}", { status: 404 }));
  }
  if (u.includes("/remoteBrowsers")) {
    if (init.method === "DELETE") return Promise.resolve(new Response("{}"));
    return Promise.resolve(new Response(JSON.stringify({
      documents: browsers.map(([id, token]) => ({
        name: `projects/${PROJECT}/databases/(default)/documents/users/${UID}/remoteBrowsers/${id}`,
        fields: { token: { stringValue: token }, label: { stringValue: "Chrome on Mac" } },
      })),
    })));
  }
  if (u.includes("securetoken@system")) {
    return Promise.resolve(new Response(JSON.stringify({ keys: [googleJwk] }),
      { headers: { "cache-control": "public, max-age=20000" } }));
  }
  if (u.startsWith("https://firestore.googleapis.com/")) {
    if (pushStatus !== 200) return Promise.resolve(new Response("{}", { status: pushStatus }));
    return Promise.resolve(new Response(JSON.stringify({ fields: { token: { stringValue: "phone-fcm-token" } } })));
  }
  if (u === "https://oauth2.googleapis.com/token") {
    return Promise.resolve(new Response(JSON.stringify({ access_token: "ya29.fake", expires_in: 3599 })));
  }
  if (u.startsWith("https://fcm.googleapis.com/")) return Promise.resolve(fcmResponse());
  return Promise.resolve(new Response("not found", { status: 404 }));
}

const post = (token, method = "POST") => new Request("https://ringwise-remote.pages.dev/api/wake", {
  method, headers: token ? { authorization: `Bearer ${token}` } : {},
});
const wake = (req, e = env) => handleWake(req, e, { fetch: fakeFetch, now: () => NOW });

beforeEach(() => {
  resetRelayCachesForTests();
  calls = [];
  pushStatus = 200;
  fcmResponse = () => new Response(JSON.stringify({ name: "projects/x/messages/1" }));
  browsers = [["browserMac01", "mac-token"], ["browserFold01", "fold-token"]];
  cardDocs = new Map(); cardWrites = 0; cardFail = false; beforeCardPatch = null;
});

test("the owner's valid token sends one empty high-priority wake push", async () => {
  const token = await idToken();
  const response = await wake(post(token));
  assert.equal(response.status, 200);
  assert.equal((await response.json()).ok, true);
  const push = calls.find((c) => c.url.startsWith("https://firestore.googleapis.com/"));
  assert.match(push.url, /users\/owner-uid\/remote\/push$/);
  assert.equal(push.init.headers.authorization, `Bearer ${token}`, "reads the address as the user");
  const send = calls.find((c) => c.url.startsWith("https://fcm.googleapis.com/"));
  assert.equal(send.url, `https://fcm.googleapis.com/v1/projects/${PROJECT}/messages:send`);
  assert.equal(send.init.headers.authorization, "Bearer ya29.fake");
  const message = JSON.parse(send.init.body).message;
  assert.equal(message.token, "phone-fcm-token");
  assert.deepEqual(Object.keys(message.data).sort(), ["at", "type"]);
  assert.equal(message.data.type, "wake");
  assert.equal(message.android.priority, "HIGH");
  // The service-account assertion is a real RS256 JWT signed by the service key.
  const tokenCall = calls.find((c) => c.url === "https://oauth2.googleapis.com/token");
  const assertion = new URLSearchParams(tokenCall.init.body).get("assertion").split(".");
  const ok = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", serviceKeys.publicKey,
    Buffer.from(assertion[2], "base64url"), enc.encode(`${assertion[0]}.${assertion[1]}`));
  assert.equal(ok, true);
  const claims = JSON.parse(Buffer.from(assertion[1], "base64url"));
  assert.equal(claims.scope, "https://www.googleapis.com/auth/firebase.messaging");
});

test("a second wake reuses the cached keys and access token", async () => {
  const token = await idToken();
  await wake(post(token));
  await wake(post(token));
  assert.equal(calls.filter((c) => c.url.includes("securetoken@system")).length, 1);
  assert.equal(calls.filter((c) => c.url === "https://oauth2.googleapis.com/token").length, 1);
  assert.equal(calls.filter((c) => c.url.startsWith("https://fcm.googleapis.com/")).length, 2);
});

test("anyone else, and any bad token, is refused before anything is sent", async () => {
  const cases = [
    [post(null), 401, "no-token"],
    [post("not.a.jwt"), 401, "bad-token"],
    [post(await idToken({ sub: "someone-else" })), 403, "not-allowed"],
    [post(await idToken({ aud: "other-project" })), 401, "wrong-project"],
    [post(await idToken({ iss: "https://securetoken.google.com/other" })), 401, "wrong-issuer"],
    [post(await idToken({ exp: Math.floor(NOW / 1000) - 1 })), 401, "expired"],
    [post(await idToken({ iat: Math.floor(NOW / 1000) + 3600 })), 401, "issued-in-future"],
    [post(await idToken({}, { key: strangerKeys.privateKey })), 401, "bad-signature"],
    [post(await idToken({}, { kid: "unknown" })), 401, "unknown-key"],
    [post(await idToken(), "GET"), 405, "post-only"],
  ];
  for (const [request, status, code] of cases) {
    const response = await wake(request);
    assert.equal(response.status, status, code);
    assert.equal((await response.json()).error, code);
  }
  assert.equal(calls.filter((c) => c.url.startsWith("https://fcm.googleapis.com/")).length, 0);
  assert.equal(calls.filter((c) => c.url.startsWith("https://firestore.googleapis.com/")).length, 0);
});

test("unknown key ids re-download Google's keys at most once a minute", async () => {
  await wake(post(await idToken({}, { kid: "nope1" })));
  await wake(post(await idToken({}, { kid: "nope2" })));
  await wake(post(await idToken({}, { kid: "nope3" })));
  assert.equal(calls.filter((c) => c.url.includes("securetoken@system")).length, 1);
});

test("a tampered token (claims changed after signing) is refused", async () => {
  const [h, , s] = (await idToken()).split(".");
  const forged = b64u(enc.encode(JSON.stringify({
    iss: `https://securetoken.google.com/${PROJECT}`, aud: PROJECT, sub: UID,
    iat: Math.floor(NOW / 1000), exp: Math.floor(NOW / 1000) + 3000,
  })));
  const response = await wake(post(`${h}.${forged}.${s}`));
  assert.equal(response.status, 401);
});

test("an unregistered phone, a stale push address and a missing setup are reported", async () => {
  pushStatus = 404;
  let response = await wake(post(await idToken()));
  assert.equal(response.status, 409);
  assert.equal((await response.json()).error, "phone-not-registered");

  pushStatus = 200;
  fcmResponse = () => new Response(JSON.stringify({ error: { status: "NOT_FOUND", details: [{ "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", errorCode: "UNREGISTERED" }] } }), { status: 404 });
  response = await wake(post(await idToken()));
  assert.equal(response.status, 410);
  assert.equal((await response.json()).error, "phone-push-address-stale");

  response = await wake(post(await idToken()), { ...env, FCM_SERVICE_ACCOUNT: "" });
  assert.equal(response.status, 503);
});

test("more than 30 wakes a minute are refused", async () => {
  const token = await idToken();
  for (let i = 0; i < 30; i += 1) assert.equal((await wake(post(token))).status, 200);
  const response = await wake(post(token));
  assert.equal(response.status, 429);
});

// ---------- browser alerts ----------
const alertPost = (token, body) => new Request("https://ringwise-remote.pages.dev/api/alert", {
  method: "POST",
  headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
  body: typeof body === "string" ? body : JSON.stringify(body),
});
const alert = (req, e = env) => handleAlert(req, e, { fetch: fakeFetch, now: () => NOW });
const RING = {
  kind: "ringing", occurrenceId: "0b6f3c2e-1d0a-3c55-9a51-7c1e2b8f9d10", title: "Book car service",
  at: NOW - 30_000, ringingSince: NOW - 20_000, snooze: 5, device: "Pixel 11 Pro", zoneId: "Asia/Kolkata",
};
const sends = () => calls.filter((c) => c.url.startsWith("https://fcm.googleapis.com/"))
  .map((c) => JSON.parse(c.init.body).message);

test("a ringing alert goes to every registered browser as a high-urgency web push", async () => {
  const token = await idToken();
  const response = await alert(alertPost(token, RING));
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { ok: true, sent: 2, removed: 0, refused: 0, skipped: 0 });
  const list = calls.find((c) => c.url.includes("/remoteBrowsers"));
  assert.match(list.url, /users\/owner-uid\/remoteBrowsers\?pageSize=20$/);
  assert.equal(list.init.headers.authorization, `Bearer ${token}`, "reads browsers as the user");
  const messages = sends();
  assert.deepEqual(messages.map((m) => m.token).sort(), ["fold-token", "mac-token"]);
  for (const m of messages) {
    assert.equal(m.data.type, "alert");
    assert.equal(m.data.kind, "ringing");
    assert.equal(m.data.title, "Book car service");
    assert.equal(m.data.snooze, "5");
    assert.equal(m.data.at, String(NOW - 30_000));
    assert.ok(Object.values(m.data).every((v) => typeof v === "string"), "FCM data values are strings");
    assert.equal(m.webpush.headers.Urgency, "high");
    assert.equal(m.webpush.headers.TTL, "75");
    assert.match(m.webpush.headers.Topic, /^[A-Za-z0-9_-]{32}$/);
    assert.equal(m.android, undefined);
  }
});

test("missed and clear alerts are kept for hours; the same alarm shares one topic", async () => {
  const token = await idToken();
  await alert(alertPost(token, RING));
  await alert(alertPost(token, { ...RING, kind: "missed" }));
  await alert(alertPost(token, { ...RING, kind: "clear", note: "Snoozed 5 min" }));
  const messages = sends();
  assert.deepEqual(messages.map((m) => m.webpush.headers.TTL), ["75", "75", "21600", "21600", "21600", "21600"]);
  assert.equal(new Set(messages.map((m) => m.webpush.headers.Topic)).size, 1);
  assert.equal(messages.at(-1).data.note, "Snoozed 5 min");
});

test("a check alert carries when it asks again and is kept for hours", async () => {
  const token = await idToken();
  const response = await alert(alertPost(token, { ...RING, kind: "check", dueAt: NOW + 600_000 }));
  assert.equal(response.status, 200);
  const messages = sends();
  assert.ok(messages.length > 0);
  for (const m of messages) {
    assert.equal(m.data.kind, "check");
    assert.equal(m.data.dueAt, String(NOW + 600_000));
    assert.equal(m.webpush.headers.TTL, "21600");
  }
});

test("a check refused by one browser is reported, so the phone sends it again", async () => {
  const token = await idToken();
  let n = 0;
  fcmResponse = () => (n++ === 0 ? new Response(JSON.stringify({ name: "ok" }))
    : new Response(JSON.stringify({ error: { status: "UNAVAILABLE" } }), { status: 503 }));
  const response = await alert(alertPost(token, { ...RING, kind: "check", dueAt: NOW + 600_000 }));
  assert.equal(response.status, 502);
  const body = await response.json();
  assert.equal(body.sent, 1);
  assert.equal(body.refused, 1);
});

test("a test alert goes only to the browser that asked", async () => {
  const token = await idToken();
  const response = await alert(alertPost(token, { kind: "test", browserId: "browserFold01" }));
  assert.equal(response.status, 200);
  assert.deepEqual(sends().map((m) => m.token), ["fold-token"]);
  assert.equal((await alert(alertPost(token, { kind: "test" }))).status, 400);
});

test("a browser whose push address is gone is forgotten; the others still get the alert", async () => {
  fcmResponse = () => new Response(JSON.stringify({ name: "ok" }));
  const realFcm = fcmResponse;
  let n = 0;
  fcmResponse = () => (n++ === 0
    ? new Response(JSON.stringify({ error: { details: [{ errorCode: "UNREGISTERED" }] } }), { status: 404 })
    : realFcm());
  const response = await alert(alertPost(await idToken(), RING));
  assert.deepEqual(await response.json(), { ok: true, sent: 1, removed: 1, refused: 0, skipped: 0 });
  const deletes = calls.filter((c) => c.init.method === "DELETE");
  assert.equal(deletes.length, 1);
  assert.match(deletes[0].url, /remoteBrowsers\/browser(Mac|Fold)01$/);
});

test("bad alerts and other accounts are refused before anything is sent", async () => {
  const token = await idToken();
  const cases = [
    [alertPost(token, "not json"), 400],
    [alertPost(token, { ...RING, kind: "shout" }), 400],
    [alertPost(token, { ...RING, occurrenceId: "../../remote/push" }), 400],
    [alertPost(token, { ...RING, occurrenceId: "" }), 400],
    [alertPost(await idToken({ sub: "someone-else" }), RING), 403],
    [alertPost("not.a.jwt", RING), 401],
  ];
  for (const [request, status] of cases) assert.equal((await alert(request)).status, status);
  assert.equal(sends().length, 0);
  assert.equal(calls.filter((c) => c.url.includes("/remoteBrowsers")).length, 0);
});

test("titles are trimmed and control characters removed; no browsers means nothing sent", async () => {
  const token = await idToken();
  await alert(alertPost(token, { ...RING, title: `a\u0007b${"x".repeat(300)}` }));
  const title = sends()[0].data.title;
  assert.equal(title.length, 120);
  assert.ok(title.startsWith("a b"));
  browsers = [];
  calls = [];
  assert.deepEqual(await (await alert(alertPost(token, RING))).json(), { ok: true, sent: 0, removed: 0 });
  assert.equal(sends().length, 0);
});

test("a clear that one browser refused is reported, so the phone tries it again", async () => {
  const token = await idToken();
  let n = 0;
  fcmResponse = () => (n++ % 2 === 0
    ? new Response(JSON.stringify({ error: { status: "UNAVAILABLE" } }), { status: 503 })
    : new Response(JSON.stringify({ name: "ok" })));
  const clear = await alert(alertPost(token, { ...RING, kind: "clear" }));
  assert.equal(clear.status, 502);
  assert.deepEqual(await clear.json(), { error: "push-refused", sent: 1, removed: 0, refused: 1 });
  // A ringing ping that reached one browser counts as sent (the next ping follows anyway).
  const ring = await alert(alertPost(token, RING));
  assert.equal(ring.status, 200);
});

test("only FCM's UNREGISTERED forgets a browser, not any 404", async () => {
  fcmResponse = () => new Response(JSON.stringify({ error: { status: "NOT_FOUND", message: "Requested entity was not found." } }), { status: 404 });
  const response = await alert(alertPost(await idToken(), RING));
  assert.equal(response.status, 502);
  assert.equal(calls.filter((c) => c.init.method === "DELETE").length, 0);
});


// ---------- "alarm stopped" only where the card shows (2026-11-24) ----------
// Browsers are notified only while an alarm rings. A clear sent to a browser with nothing to
// remove has to show something there (Chrome otherwise posts "updated in the background").
const cardPost = (body) => new Request("https://ringwise-remote.pages.dev/api/card", {
  method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body),
});
const card = (body, at = NOW) => handleCard(cardPost(body), env, { fetch: fakeFetch, now: () => at });
const report = async (browserId, state, extra = {}) => (await card({
  browserId, proof: await browserProof(env, UID, browserId), occurrenceId: RING.occurrenceId, state, ...extra,
})).json();
// Full clears (6 h: a card shows there) and short ones (they only replace a push that may still be
// waiting for a sleeping browser, and expire with it).
const FULL = new Set(["21600", "2419200"]); // 6 h (worker not reporting), 4 weeks (a card may show)
const sentTo = () => sends().filter((m) => m.data.kind === "clear" && FULL.has(m.webpush.headers.TTL)).map((m) => m.token).sort();
const shortTo = () => sends().filter((m) => m.data.kind === "clear" && !FULL.has(m.webpush.headers.TTL)).map((m) => `${m.token}:${m.webpush.headers.TTL}`).sort();

test("every alert carries the browser's id and a proof the card endpoint accepts; others are refused", async () => {
  const token = await idToken();
  await alert(alertPost(token, RING));
  const mac = sends().find((m) => m.token === "mac-token");
  assert.equal(mac.data.browserId, "browserMac01");
  assert.equal((await card({ browserId: "browserMac01", proof: mac.data.proof, state: "hello" })).status, 200);
  assert.equal((await card({ browserId: "browserFold01", proof: mac.data.proof, state: "hello" })).status, 403, "Mac's proof is not Fold's");
  assert.equal((await card({ browserId: "browserMac01", proof: "AAAA", state: "hello" })).status, 403);
  assert.equal((await card({ browserId: "browserMac01", proof: mac.data.proof, state: "shown", occurrenceId: "bad id!" })).status, 400);
  const tokenCalls = calls.filter((c) => c.url === "https://oauth2.googleapis.com/token")
    .map((c) => JSON.parse(Buffer.from(new URLSearchParams(c.init.body).get("assertion").split(".")[1], "base64url")).scope);
  assert.ok(tokenCalls.includes("https://www.googleapis.com/auth/datastore"), "card store uses its own scope");
});

test("a clear goes only to browsers whose card for that alarm still shows", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  await report("browserMac01", "shown", { sentAt: NOW - 5000 });
  const response = await alert(alertPost(token, { ...RING, kind: "clear", note: "Dismissed" }));
  assert.deepEqual(await response.json(), { ok: true, sent: 2, removed: 0, refused: 0, skipped: 0 });
  assert.deepEqual(sentTo(), ["mac-token"]);
  assert.deepEqual(shortTo(), ["fold-token:75"], "Fold has no record: a ring may be waiting, so a 75 s clear");
});

test("a card closed by hand gets no clear; a browser whose worker does not report yet still does", async () => {
  const token = await idToken();
  await report("browserMac01", "shown", { sentAt: NOW - 5000 });
  await report("browserMac01", "closed", { sentAt: NOW - 5000 });
  // browserFold01 never reported: an older worker, so it may still show a card.
  await alert(alertPost(token, { ...RING, kind: "clear" }));
  assert.deepEqual(sentTo(), ["fold-token"]);
});

test("if the card store cannot be read, every browser gets the clear, as before", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  cardFail = true;
  const response = await alert(alertPost(token, { ...RING, kind: "clear" }));
  assert.equal(response.status, 200);
  assert.deepEqual(sentTo(), ["fold-token", "mac-token"]);
});

test("a card shown from an alert older than the clear is told to close; a newer ring is not", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await alert(alertPost(token, { ...RING, kind: "clear" }));
  assert.deepEqual(sentTo(), ["fold-token"], "nothing shows on Mac, so no clear there (Fold's worker never reported)");
  // The Mac wakes and shows a ring queued before the clear.
  assert.deepEqual(await report("browserMac01", "shown", { sentAt: NOW - 30_000 }), { ok: true, close: true });
  // Closing it keeps the alarm marked ended.
  await report("browserMac01", "closed", { sentAt: NOW - 30_000 });
  assert.deepEqual(await report("browserMac01", "shown", { sentAt: NOW - 20_000 }), { ok: true, close: true });
  // The same alarm rings again later: its card stays, and the next clear reaches it.
  assert.deepEqual(await report("browserMac01", "shown", { sentAt: NOW + 60_000 }), { ok: true, close: false });
  calls = [];
  await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 120_000 });
  assert.ok(sentTo().includes("mac-token"));
});

test("a shown report landing between the clear's read and write is not lost", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  // Mac closed an earlier card of this alarm: a clear would skip it ...
  await report("browserMac01", "shown", { sentAt: NOW - 9000 });
  await report("browserMac01", "closed", { sentAt: NOW - 9000 });
  const before = structuredClone(cardDocs.get("browserMac01"));
  await report("browserMac01", "shown", { sentAt: NOW - 5000 }); // ... but the alarm rang again
  const withCard = structuredClone(cardDocs.get("browserMac01"));
  cardDocs.set("browserMac01", before);
  // The clear has read Mac's document (closed); before its write lands, the new card's report does.
  let raced = false;
  beforeCardPatch = (id) => {
    if (id !== "browserMac01") return false;
    raced = true;
    cardDocs.set(id, { ...withCard, updateTime: "changed-meanwhile" });
    return true;
  };
  calls = []; // count only what the clear does
  const response = await alert(alertPost(token, { ...RING, kind: "clear" }));
  assert.equal(raced, true);
  assert.equal(response.status, 200);
  assert.deepEqual(sentTo(), ["mac-token"], "the clear re-read Mac after its write was refused and saw the card");
  const firstMacSend = calls.findIndex((c) => c.url.startsWith("https://fcm.googleapis.com/") && JSON.parse(c.init.body).message.token === "mac-token");
  const macReads = calls.slice(0, firstMacSend).filter((c) => c.url.endsWith("/remoteCards/browserMac01") && !c.init.method).length;
  assert.ok(macReads >= 2, `read Mac's record again after the conflict (${macReads} reads), not just the fallback`);
});

test("old entries are pruned when a card is written, but an open card is kept for a month", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  await report("browserMac01", "shown", { sentAt: NOW - 5000 });            // still open
  await card({ browserId: "browserMac01", proof: await browserProof(env, UID, "browserMac01"), occurrenceId: "old-alarm:1", state: "closed", sentAt: NOW - 4000 });
  const later = NOW + 4 * 86400_000;
  await card({ browserId: "browserMac01", proof: await browserProof(env, UID, "browserMac01"), occurrenceId: "another-alarm:1", state: "shown", sentAt: later }, later);
  const entries = Object.values(cardDocs.get("browserMac01").fields.cards.mapValue.fields).map((v) => v.mapValue.fields);
  assert.equal(entries.length, 2, "the closed entry went");
  assert.ok(entries.every((f) => Number(f.shownAt.integerValue) > 0 && Number(f.closedAt.integerValue) === 0), "both open cards stay");
  // Marking the 4-day-old card done still reaches the Mac.
  calls = [];
  const t = Math.floor(later / 1000);
  const laterToken = await idToken({ iat: t - 60, exp: t + 3000, auth_time: t - 600 });
  const response = await handleAlert(alertPost(laterToken, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => later + 1000 });
  assert.equal(response.status, 200);
  assert.ok(sentTo().includes("mac-token"));
});

test("review: a clear refused for a browser stays owed, so the phone's retry reaches it", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  await report("browserMac01", "shown", { sentAt: NOW - 5000 });
  fcmResponse = () => new Response("unavailable", { status: 503 });
  assert.equal((await alert(alertPost(token, { ...RING, kind: "clear" }))).status, 502, "the phone is told to retry");
  fcmResponse = () => new Response(JSON.stringify({ name: "m" }));
  calls = [];
  const retry = await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 30_000 });
  assert.equal(retry.status, 200);
  assert.deepEqual(sentTo(), ["mac-token"], "the retry still goes to the Mac");
  calls = [];
  await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 60_000 });
  assert.deepEqual(sentTo(), ["mac-token"], "accepted is not delivered: until the Mac says the card is gone, it still gets clears");
  await report("browserMac01", "closed", { sentAt: NOW - 5000 }); // the Mac removed it after the clear
  calls = [];
  await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 90_000 });
  assert.deepEqual(sentTo().concat(shortTo()), [], "once the Mac says it is gone, no more");
});

test("review: a late 'closed' for an older card does not undo a newer 'shown'", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  await report("browserMac01", "shown", { sentAt: NOW - 1000 });
  await report("browserMac01", "closed", { sentAt: NOW - 60_000 }); // from an earlier ring, arriving late
  await alert(alertPost(token, { ...RING, kind: "clear" }));
  assert.deepEqual(sentTo(), ["mac-token"]);
});

test("review: a browser no longer registered cannot report, even with its old proof", async () => {
  const proof = await browserProof(env, UID, "browserGone01");
  const response = await card({ browserId: "browserGone01", proof, state: "hello" });
  assert.equal(response.status, 403);
  assert.equal(cardDocs.has("browserGone01"), false);
});

test("review: a retried 'shown' cannot undo Rohit's 'closed' for the same card; a newer ring can", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  await report("browserMac01", "shown", { sentAt: NOW - 5000 });
  await report("browserMac01", "closed", { sentAt: NOW - 5000 });
  await report("browserMac01", "shown", { sentAt: NOW - 5000 }); // the retry arrives late
  await alert(alertPost(token, { ...RING, kind: "clear" }));
  assert.deepEqual(sentTo(), [], "closed stays closed");
  await report("browserMac01", "shown", { sentAt: NOW + 60_000 }); // rings again later
  calls = [];
  await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 120_000 });
  assert.deepEqual(sentTo(), ["mac-token"]);
});

test("review: a ring still on its way to a browser keeps the clear going there until it expires", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  await alert(alertPost(token, RING)); // sent at NOW; neither browser reports (asleep)
  calls = [];
  await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 30_000 });
  assert.deepEqual(sentTo(), []);
  assert.deepEqual(shortTo(), ["fold-token:75", "mac-token:75"], "it replaces the waiting ring, then expires");
  // Another alarm whose ring expired unseen before it was stopped: nothing can be waiting.
  const other = { ...RING, occurrenceId: "alarm-9:2026-10-27T10:00" };
  await alert(alertPost(token, other));
  calls = [];
  await handleAlert(alertPost(token, { ...other, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 200_000 });
  assert.deepEqual(sentTo().concat(shortTo()), []);
});

test("review: with no record at all (a note that failed to save), the clear still goes, short-lived", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  cardFail = true; await alert(alertPost(token, RING)); cardFail = false; // the "sent" notes failed
  calls = [];
  await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 30_000 });
  assert.deepEqual(shortTo(), ["fold-token:75", "mac-token:75"]);
});

test("review: a first-version 'sent' record (which may have hidden a card still up) gets the long clear", async () => {
  const token = await idToken();
  await report("browserMac01", "hello");
  await report("browserFold01", "hello");
  await report("browserMac01", "shown", { sentAt: NOW - 5000 });
  const doc = cardDocs.get("browserMac01");
  const key = Object.keys(doc.fields.cards.mapValue.fields)[0];
  doc.fields.cards.mapValue.fields[key] = { mapValue: { fields: {
    s: { stringValue: "sent" }, t: { integerValue: String(NOW - 4000) }, at: { integerValue: String(NOW - 4000) }, ttl: { integerValue: "75" } } } };
  calls = [];
  const response = await handleAlert(alertPost(token, { ...RING, kind: "clear" }), env, { fetch: fakeFetch, now: () => NOW + 600_000 });
  assert.equal(response.status, 200);
  assert.ok(sentTo().includes("mac-token"), "treated as possibly showing");
});
