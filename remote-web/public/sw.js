// Ringwise Remote alerts (phone 0.2.76). Shows the phone's ringing and missed alerts as
// notifications on this device, and removes them once the alarm is handled.
//
// Every push arrives as FCM data: { type: "alert", kind, occurrenceId, title, at, ringingSince,
// dueAt, snooze, note, device, zoneId, sentAt, browserId, proof }. Kinds: ringing, missed, check ("Have you done
// it?" after a dismiss, with Yes, done), clear and test. One notification per alarm (tag), so a newer ping
// replaces the older one instead of piling up.

const ICON = "/icon-192.png";
const BADGE = "/badge-72.png";

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));

const tagFor = (data) => `ringwise-${data.kind === "test" ? "test" : data.occurrenceId}`;

// Chrome puts up its own "This site has been updated in the background" whenever a push handler
// finishes with no notification of this site on screen (seen on Rohit's Mac, 2026-11-24, after
// clears). So a clear leaves the Ringing card up until its handler has finished and closes it a
// moment later; Chrome counts it when the handler ends (checked in real Chrome, where even a close
// in the very next task was too late to trigger its message; these leave a margin).
const CLOSE_CARD_AFTER_PUSH_MS = 1500;
const CLOSE_NOTE_AFTER_PUSH_MS = 400;
const shows = new Map(); // tag -> how many times it was shown while this worker runs

function show(title, options) {
  shows.set(options.tag, (shows.get(options.tag) || 0) + 1);
  return self.registration.showNotification(title, options);
}

// Push events still being handled (shown and reported). Chrome checks each one when it ends, so
// nothing may be closed while any is open: a close waits until none is, then its delay again
// (review 2026-11-24: a slow report kept a clear's event open past its 1.5 s, and the card went
// before Chrome looked).
let openPushes = 0;
let whenNoPushOpen = [];
function pushOpened() { openPushes++; }
function pushClosed() {
  openPushes--;
  if (!openPushes) whenNoPushOpen.splice(0).forEach((resolve) => resolve());
}
const noPushOpen = () => (openPushes ? new Promise((resolve) => whenNoPushOpen.push(resolve)) : null);

// upTo: an alarm card is closed only if it came from an alert sent at or before then, checked right
// before closing, so an old clear never removes a newer ring of the same alarm (review 2026-11-24).
function closeAfterPush(tag, delayMs, upTo = Infinity) {
  const seen = shows.get(tag) || 0;
  const arm = () => setTimeout(async () => {
    const waiting = noPushOpen();
    if (waiting) { await waiting; arm(); return; }
    // In the push queue, so it never runs half-way through another alert for the same alarm.
    pushQueue = pushQueue.then(async () => {
      if ((shows.get(tag) || 0) !== seen) return; // a newer alert took this slot: keep it
      if (openPushes) { arm(); return; }
      for (const n of await self.registration.getNotifications({ tag })) {
        if (ALARM_CARDS.has(n.data?.kind) && Number(n.data?.sentAt || 0) > upTo) continue;
        n.close();
        // The relay counts an alarm card as possibly showing until this browser says it is gone.
        if (ALARM_CARDS.has(n.data?.kind)) queueReport(() => reportClosed(n));
      }
    }).catch(() => {});
  }, delayMs);
  arm();
}

// A push with nothing to show (a clear for an alarm this browser no longer shows, or a late ping).
// Any notification of this site still on screen satisfies Chrome, and so does the page itself in
// front (Chrome exempts a visible tab). With neither, Chrome would put up its own message and leave
// it there, so show a quiet note instead and take it away a split second later, once Chrome has
// counted it.
// Strict push services (Firefox, Safari) count only a notification shown for this push, so for
// them it is always shown (`always`), and still taken away a split second later.
async function brieflyNote(heading, body, { always = false } = {}) {
  if (!always) {
    if ((await self.registration.getNotifications()).length) return undefined;
    const pages = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    if (pages.some((page) => page.visibilityState === "visible")) return undefined;
  }
  await show(heading, { body, tag: "ringwise-handled", silent: true, icon: ICON, data: { url: "/" } });
  closeAfterPush("ringwise-handled", CLOSE_NOTE_AFTER_PUSH_MS);
  return undefined;
}

function timeText(ms, zoneId) {
  if (!ms) return "";
  try {
    return new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit", timeZone: zoneId || undefined }).format(new Date(ms));
  } catch {
    return new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit" }).format(new Date(ms));
  }
}

function minutesSince(ms, now) {
  const m = Math.max(0, Math.round((now - ms) / 60000));
  return m < 1 ? "under a minute" : m === 1 ? "1 min" : `${m} min`;
}

// Apple's push service (Safari, and every browser's home-screen app on iPhone) drops a site's
// push permission after a few pushes that show nothing, and Firefox's has a small quota for them.
// Chrome-family push services allow the occasional silent "clear". Decided by the push service
// this browser actually uses, not by its name.
async function strictAboutSilentPush() {
  try {
    const subscription = await self.registration.pushManager.getSubscription();
    const host = subscription ? new URL(subscription.endpoint).hostname : "";
    return !/(^|\.)(fcm\.googleapis\.com|googleapis\.com|notify\.windows\.com)$/.test(host);
  } catch {
    return true;
  }
}

// Alarms whose alert was cleared (or turned Missed), with the ring each belonged to, so a ping
// from that same ring arriving late (pushes are not always in order) is not shown again.
const STATE_CACHE = "ringwise-alert-state";
const CLEARED_KEY = "/__ringwise-cleared";
async function loadCleared() {
  try {
    const response = await (await caches.open(STATE_CACHE)).match(CLEARED_KEY);
    return response ? await response.json() : {};
  } catch {
    return {};
  }
}
async function noteCleared(occurrenceId, ringingSince) {
  if (!occurrenceId) return;
  try {
    const cleared = await loadCleared();
    delete cleared[occurrenceId];
    cleared[occurrenceId] = Number(ringingSince) || Date.now();
    const kept = Object.fromEntries(Object.entries(cleared).slice(-50));
    await (await caches.open(STATE_CACHE)).put(CLEARED_KEY, new Response(JSON.stringify(kept)));
  } catch {
    // Best effort; the phone sends clears in order anyway.
  }
}

// The relay's send time of the newest alert applied per alarm. The phone sends each alarm's
// alerts one at a time, so a push older than the one shown is outdated (pushes can arrive out of
// order) and must not replace it: a late "Have you done it?" after the clear, or after the alarm
// began ringing again.
const LATEST_KEY = "/__ringwise-latest";
async function isOutdated(occurrenceId, sentAt) {
  if (!occurrenceId || !sentAt) return false;
  try {
    const store = await caches.open(STATE_CACHE);
    const response = await store.match(LATEST_KEY);
    const latest = response ? await response.json() : {};
    if ((latest[occurrenceId] || 0) > sentAt) return true;
    delete latest[occurrenceId];
    latest[occurrenceId] = sentAt;
    await store.put(LATEST_KEY, new Response(JSON.stringify(Object.fromEntries(Object.entries(latest).slice(-50)))));
    return false;
  } catch {
    return false;
  }
}

// A push that must not change what is shown: a quiet note in its own slot (a waiting "Have you
// done it?" or a newer ring keeps its buttons), gone a split second later. A late ping never says
// "Handled": the alarm may be ringing again by now (a newer ring whose card was closed by hand),
// so it only says that nothing changed.
async function quietLateNote(data) {
  const heading = `Ringwise: ${data.title || "Alarm"}`;
  const body = "A delayed update arrived; nothing changed.";
  return brieflyNote(heading, body, { always: await strictAboutSilentPush() });
}

// ---------- telling the relay which alarm cards show (2026-11-24) ----------
// The relay sends an "alarm stopped" push only to browsers still showing that alarm's card, so
// a browser that slept through the ring, or whose card Rohit already closed, gets nothing to
// remove and shows nothing. This worker reports each card it shows and each one Rohit closes or
// taps. A report that does not get through is kept and sent with the next event; if the alarm
// ended meanwhile, the relay answers "close" and the card goes.
const IDENTITY_KEY = "/__ringwise-identity"; // { browserId, proof, hello }
const PENDING_KEY = "/__ringwise-card-reports";
const ALARM_CARDS = new Set(["ringing", "missed", "check"]);
const REPORT_TIMEOUT_MS = 4000;

async function readState(key, fallback) {
  try {
    const response = await (await caches.open(STATE_CACHE)).match(key);
    return response ? await response.json() : fallback;
  } catch {
    return fallback;
  }
}
async function writeState(key, value) {
  try {
    await (await caches.open(STATE_CACHE)).put(key, new Response(JSON.stringify(value)));
  } catch {
    // Best effort: without it the relay keeps sending every clear, as before.
  }
}

async function rememberIdentity(data) {
  if (!data.browserId || !data.proof) return;
  const known = await readState(IDENTITY_KEY, null);
  if (known?.browserId === data.browserId && known?.proof === data.proof) return;
  await writeState(IDENTITY_KEY, { browserId: data.browserId, proof: data.proof, hello: false });
}

/** One report to the relay: its answer, { refused: true } if it will never be taken, or null. */
async function postCard(identity, report) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), REPORT_TIMEOUT_MS);
  try {
    const response = await fetch("/api/card", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ browserId: identity.browserId, proof: identity.proof, ...report }),
      signal: controller.signal,
    });
    if (response.status === 400 || response.status === 403) return { refused: true };
    return response.ok ? await response.json() : null;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** Closes this alarm's card if it is still the one from that alert (or older). */
async function closeCardFrom(occurrenceId, sentAt) {
  const tag = `ringwise-${occurrenceId}`;
  const cards = await self.registration.getNotifications({ tag });
  if (cards.some((n) => ALARM_CARDS.has(n.data?.kind) && Number(n.data?.sentAt || 0) <= sentAt)) closeAfterPush(tag, CLOSE_CARD_AFTER_PUSH_MS, sentAt);
}

async function reportCard(state, occurrenceId, sentAt, { tries = 1 } = {}) {
  const identity = await readState(IDENTITY_KEY, null);
  if (!identity || !occurrenceId) return;
  const report = { state, occurrenceId, sentAt };
  for (let attempt = 0; attempt < tries; attempt++) {
    if (attempt) await pause(attempt === 1 ? 1000 : 3000);
    const answer = await postCard(identity, report);
    if (answer) {
      if (answer.close) await closeCardFrom(occurrenceId, sentAt);
      return;
    }
  }
  const pending = (await readState(PENDING_KEY, [])).filter((r) => r.occurrenceId !== occurrenceId);
  await writeState(PENDING_KEY, [...pending, report].slice(-20));
}

async function sendPendingReports(justShown = null) {
  const identity = await readState(IDENTITY_KEY, null);
  if (!identity) return;
  if (!identity.hello) {
    // From now on the relay skips clears for alarms this browser does not show.
    if ((await postCard(identity, { state: "hello" }))?.ok) await writeState(IDENTITY_KEY, { ...identity, hello: true });
  }
  // Every alarm card still up is checked again: one whose alarm already ended (its "shown" report
  // was lost, its close timer never ran, or its clear expired while asleep) is told to close.
  for (const n of await self.registration.getNotifications()) {
    const info = n.data || {};
    if (!ALARM_CARDS.has(info.kind) || !info.occurrenceId || info.occurrenceId === justShown) continue; // that one is reported next
    const answer = await postCard(identity, { state: "shown", occurrenceId: info.occurrenceId, sentAt: Number(info.sentAt) || 0 });
    if (answer?.close) await closeCardFrom(info.occurrenceId, Number(info.sentAt) || 0);
  }
  const pending = await readState(PENDING_KEY, []);
  if (!pending.length) return;
  const left = [];
  for (const [index, report] of pending.entries()) {
    if (index >= 3) { left.push(report); continue; } // a few per event, so a long outage never piles up waits
    const answer = await postCard(identity, report);
    if (!answer) left.push(report);
    else if (answer.close) await closeCardFrom(report.occurrenceId, report.sentAt);
  }
  await writeState(PENDING_KEY, left);
}

async function reportClosed(notification) {
  const info = notification.data || {};
  if (!ALARM_CARDS.has(info.kind) || !info.occurrenceId) return;
  await reportCard("closed", info.occurrenceId, Number(info.sentAt) || 0, { tries: 3 });
}

function queueReport(task) {
  const report = reportQueue.then(task);
  reportQueue = report.catch(() => {});
  return report;
}

async function tellPages(message) {
  const pages = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
  for (const page of pages) page.postMessage(message);
}

function pushData(event) {
  try {
    const payload = event.data ? event.data.json() : {};
    return payload.data || payload;
  } catch {
    return {};
  }
}

/** Shows what the push asks for; returns { tag } when it showed an alarm card. */
async function handlePush(data) {
  if (data.type !== "alert") {
    // Not ours to interpret, but a push must show something.
    return show("Ringwise Remote", { body: "Open the page for details.", icon: ICON, tag: "ringwise-other" });
  }
  const now = Date.now();
  const at = Number(data.at) || 0;
  const zoneId = data.zoneId || undefined;
  const tag = tagFor(data);
  const title = data.title || "Alarm";
  const device = data.device || "the phone";
  if (data.kind !== "test" && await isOutdated(data.occurrenceId, Number(data.sentAt) || 0)) return quietLateNote(data);
  await tellPages({ type: "ringwise-alert", kind: data.kind, occurrenceId: data.occurrenceId });

  // A ping from the ring this follows, arriving late, must not bring "Ringing" back.
  if (data.kind === "clear" || data.kind === "missed" || data.kind === "check") {
    await noteCleared(data.occurrenceId, data.ringingSince);
  }

  if (data.kind === "clear") {
    const handled = data.note ? `${data.note}.` : "Handled on the phone.";
    const open = await self.registration.getNotifications({ tag });
    if (await strictAboutSilentPush()) {
      // Firefox and Safari count a notification shown for this push: the card turns into a quiet
      // note in place, which goes a split second later (it used to stay).
      if (!open.length) return brieflyNote(`Handled: ${title}`, handled, { always: true });
      // The note replaces the card in place: the relay hears now that the card is gone.
      for (const n of open) if (ALARM_CARDS.has(n.data?.kind)) queueReport(() => reportClosed(n));
      await show(`Handled: ${title}`, { body: handled, tag, silent: true, icon: ICON, data: { url: "/" } });
      closeAfterPush(tag, CLOSE_NOTE_AFTER_PUSH_MS);
      return undefined;
    }
    if (open.length) {
      closeAfterPush(tag, CLOSE_CARD_AFTER_PUSH_MS, Number(data.sentAt) || Infinity);
      return undefined;
    }
    return brieflyNote(`Handled: ${title}`, handled);
  }

  const snooze = Number(data.snooze) || 0;
  const options = {
    tag,
    renotify: true,
    requireInteraction: true,
    icon: ICON,
    badge: BADGE,
    timestamp: now,
    data: { url: "/", occurrenceId: data.occurrenceId, kind: data.kind, snooze, sentAt: Number(data.sentAt) || 0 },
  };
  if (data.kind === "ringing") {
    const since = Number(data.ringingSince) || at;
    const cleared = (await loadCleared())[data.occurrenceId];
    // A late ping from a ring already handled: leaves what is shown (a check keeps Yes, done).
    if (cleared && since <= cleared) return quietLateNote(data);
    await show(`Ringing: ${title}`, {
      ...options,
      body: `${timeText(at, zoneId)} alarm, ringing on ${device} for ${minutesSince(since, now)}. Nobody has stopped it yet.`,
      vibrate: [400, 200, 400, 200, 400],
      actions: snooze ? [{ action: "snooze", title: `Snooze ${snooze} min` }, { action: "open", title: "Open" }] : [],
    });
    return { tag };
  }
  if (data.kind === "missed") {
    await show(`Missed: ${title}`, {
      ...options,
      body: `${timeText(at, zoneId)} alarm rang out on ${device} with nobody stopping it. Tap to open.`,
      vibrate: [300, 150, 300],
    });
    return { tag };
  }
  if (data.kind === "check") {
    const due = Number(data.dueAt) || 0;
    const again = due > now ? `Asks again at ${timeText(due, zoneId)} unless you confirm.` : "Unless you confirm, it asks again now.";
    // The phone resends a check some browser refused; where it already shows, update it quietly.
    const shown = (await self.registration.getNotifications({ tag }))
      .some((n) => n.data?.kind === "check" && Number(n.data?.dueAt) === due);
    await show(`Have you done it? ${title}`, {
      ...options,
      renotify: !shown,
      data: { ...options.data, dueAt: due },
      body: `${timeText(at, zoneId)} alarm, dismissed on ${device}. ${again}`,
      vibrate: [200, 100, 200],
      actions: [{ action: "confirm", title: "Yes, done" }, { action: "open", title: "Open" }],
    });
    return { tag };
  }
  return show("Ringwise alerts work here", {
    ...options,
    // Exercise the same persistence request as ringing/missed alerts. macOS still
    // controls desktop presentation (including Focus and screen-sharing suppression).
    body: "This is a test. Phone 0.2.93 or later sends alerts when ringing starts, then every minute until stopped. Delivery time depends on the connection.",
  });
}

// One push at a time, from reading the order note to showing the notification: two arriving
// together (a clear and an older check) must not both pass the order check.
let pushQueue = Promise.resolve();
// Reports to the relay run in their own queue: a slow or unreachable relay never holds up the
// next alert (review 2026-11-24). The push event stays open until its report is done.
let reportQueue = Promise.resolve();
self.addEventListener("push", (event) => {
  pushOpened();
  const data = pushData(event);
  const run = pushQueue.then(() => handlePush(data));
  pushQueue = run.catch(() => {});
  const reported = run.then((card) => {
    if (data.type !== "alert") return undefined;
    const report = reportQueue.then(async () => {
      await rememberIdentity(data);
      await sendPendingReports(card ? data.occurrenceId : null); // earlier reports first, so this one is not tried again here
      if (card) await reportCard("shown", data.occurrenceId, Number(data.sentAt) || 0, { tries: 3 });
    });
    reportQueue = report.catch(() => {});
    return report;
  }).catch(() => {});
  const done = Promise.all([run, reported]);
  // Counted closed a moment after it ends, once Chrome has looked at what shows.
  done.finally(() => setTimeout(pushClosed, 0));
  event.waitUntil(done);
});

// The Remote page opened: check the alarm cards still up against the relay.
self.addEventListener("message", (event) => {
  if (event.data?.type !== "ringwise-check-cards") return;
  event.waitUntil(queueReport(() => sendPendingReports()));
});

// Rohit closed an alarm card (swiped it away, or cleared it): the relay stops sending that
// alarm's "stopped" push here. Not fired when this worker closes a card itself.
self.addEventListener("notificationclose", (event) => {
  event.waitUntil(queueReport(() => reportClosed(event.notification)));
});

self.addEventListener("notificationclick", (event) => {
  const info = event.notification.data || {};
  event.notification.close();
  const reported = queueReport(() => reportClosed(event.notification));
  const snooze = event.action === "snooze" && info.kind === "ringing" && info.occurrenceId && info.snooze
    ? { occurrenceId: info.occurrenceId, minutes: info.snooze } : null;
  // "Yes, done" on a check: the page sends it once the phone's state shows that check.
  const confirm = event.action === "confirm" && info.kind === "check" && info.occurrenceId
    ? { occurrenceId: info.occurrenceId } : null;
  const url = new URL("/", self.location.origin);
  if (snooze) {
    url.searchParams.set("snooze", snooze.occurrenceId);
    url.searchParams.set("min", String(snooze.minutes));
  }
  if (confirm) url.searchParams.set("done", confirm.occurrenceId);
  event.waitUntil((async () => {
    const pages = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    const page = pages.find((p) => new URL(p.url).origin === self.location.origin);
    if (page) {
      await page.focus().catch(() => {});
      page.postMessage({ type: "ringwise-open", snooze, confirm });
    } else {
      await self.clients.openWindow(url.href);
    }
    await reported;
  })());
});
