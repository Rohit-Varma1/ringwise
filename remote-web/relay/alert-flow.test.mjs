// The relay and the browsers' service worker together, in Node (no browser, no device): the phone
// posts alerts, the relay's pushes are handed to simulated browsers running the real public/sw.js,
// and their card reports go back to the real /api/card handler over an in-memory Firestore.
// Only ringing, missed and "Have you done it?" notify, on every browser.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import { handleAlert, handleCard, resetRelayCachesForTests } from './relay.js';

const workerSource = readFileSync(new URL('../public/sw.js', import.meta.url), 'utf8');
const PROJECT = 'example-firebase-project';
const UID = 'owner-uid';
const enc = new TextEncoder();
const b64u = (bytes) => Buffer.from(bytes).toString('base64url');
const rsa = () => crypto.subtle.generateKey({ name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify']);
const googleKeys = await rsa();
const serviceKeys = await rsa();
const googleJwk = { ...(await crypto.subtle.exportKey('jwk', googleKeys.publicKey)), kid: 'k1', alg: 'RS256', use: 'sig' };
const pkcs8 = Buffer.from(await crypto.subtle.exportKey('pkcs8', serviceKeys.privateKey)).toString('base64');
// CARDS_EMULATOR=http://127.0.0.1:8089 runs the card store against the real Firestore emulator.
const EMULATOR = process.env.CARDS_EMULATOR;
const env = {
  ALLOWED_UID: UID, FIREBASE_PROJECT_ID: PROJECT, ...(EMULATOR ? { FIRESTORE_BASE: `${EMULATOR}/v1` } : {}),
  FCM_SERVICE_ACCOUNT: JSON.stringify({ client_email: 'relay@x.iam.gserviceaccount.com', private_key: `-----BEGIN PRIVATE KEY-----\n${pkcs8}\n-----END PRIVATE KEY-----\n`, token_uri: 'https://oauth2.googleapis.com/token' }),
};
let now = Date.parse('2026-11-24T07:00:00Z');
async function idToken() {
  const t = Math.floor(now / 1000);
  const header = b64u(enc.encode(JSON.stringify({ alg: 'RS256', kid: 'k1', typ: 'JWT' })));
  const claims = b64u(enc.encode(JSON.stringify({ iss: `https://securetoken.google.com/${PROJECT}`, aud: PROJECT, sub: UID, iat: t - 60, exp: t + 3000, auth_time: t - 600 })));
  return `${header}.${claims}.${b64u(await crypto.subtle.sign('RSASSA-PKCS1-v1_5', googleKeys.privateKey, enc.encode(`${header}.${claims}`)))}`;
}

// In-memory Firestore (remoteBrowsers list + remoteCards docs with updateMask and preconditions).
function firestore() {
  const docs = new Map();
  let writes = 0;
  return (u, init) => {
    if (u.endsWith(':commit')) {
      const write = JSON.parse(init.body).writes[0];
      const cid = decodeURIComponent(write.update.name.split('/remoteCards/')[1]);
      const cur = docs.get(cid);
      if (write.currentDocument.exists === false && cur) return new Response('{"error":{"status":"ALREADY_EXISTS"}}', { status: 409 });
      if (write.currentDocument.updateTime && cur?.updateTime !== write.currentDocument.updateTime) return new Response('{"error":{"status":"FAILED_PRECONDITION"}}', { status: 400 });
      const fields = structuredClone(cur?.fields || {});
      for (const path of write.updateMask.fieldPaths) {
        const [top, sub] = path.split('.');
        if (sub) {
          fields.cards ??= { mapValue: { fields: {} } };
          const v = write.update.fields.cards?.mapValue?.fields?.[sub];
          if (v) fields.cards.mapValue.fields[sub] = v; else delete fields.cards.mapValue.fields[sub];
        } else if (write.update.fields[top]) fields[top] = write.update.fields[top]; else delete fields[top];
      }
      docs.set(cid, { fields, updateTime: `u${++writes}` });
      return new Response('{}');
    }
    const url = new URL(u);
    const id = decodeURIComponent(url.pathname.split('/remoteCards/')[1]);
    const doc = docs.get(id);
    if (!init.method || init.method === 'GET') {
      return doc ? new Response(JSON.stringify({ fields: doc.fields, updateTime: doc.updateTime })) : new Response('{"error":{"status":"NOT_FOUND"}}', { status: 404 });
    }
    const exists = url.searchParams.get('currentDocument.exists');
    const updateTime = url.searchParams.get('currentDocument.updateTime');
    if (exists === 'false' && doc) return new Response('{"error":{"status":"ALREADY_EXISTS"}}', { status: 409 });
    if (updateTime && doc?.updateTime !== updateTime) return new Response('{"error":{"status":"FAILED_PRECONDITION"}}', { status: 400 });
    const fields = structuredClone(doc?.fields || {});
    const body = JSON.parse(init.body).fields;
    for (const path of url.searchParams.getAll('updateMask.fieldPaths')) {
      const [top, sub] = path.split('.');
      if (sub) {
        fields.cards ??= { mapValue: { fields: {} } };
        const v = body.cards?.mapValue?.fields?.[sub];
        if (v) fields.cards.mapValue.fields[sub] = v; else delete fields.cards.mapValue.fields[sub];
      } else if (body[top]) fields[top] = body[top]; else delete fields[top];
    }
    docs.set(id, { fields, updateTime: `u${++writes}` });
    return new Response('{}');
  };
}

// A browser running the real worker. Pushes wait in `queue` while it sleeps; like Web Push with a
// Topic, a newer push for the same alarm replaces a waiting one.
function browser(id, token, { strict = false } = {}) {
  const events = {}, active = new Map(), cache = new Map(), timers = [], shown = [], queue = [], visibleAtEnd = [];
  const b = { id, token, active, shown, queue, visibleAtEnd, timers, awake: true };
  const context = vm.createContext({
    URL, Response, Date, Intl, AbortController, clearTimeout,
    setTimeout: (fn, ms) => (ms === 1500 || ms === 400 ? timers.push({ fn, ms }) : setTimeout(fn, 0)),
    fetch: async (url, init) => {
      if (b.dropShown && JSON.parse(init.body).state === 'shown') throw new TypeError('network error');
      return handleCard(new Request(`https://ringwise-remote.pages.dev${url}`, init), env, { fetch: relayFetch, now: () => now });
    },
    caches: { open: async () => ({ match: async (k) => cache.get(k)?.clone(), put: async (k, v) => cache.set(k, v) }) },
    self: {
      location: { origin: 'https://ringwise-remote.pages.dev' },
      addEventListener: (name, fn) => { events[name] = fn; },
      registration: {
        pushManager: { getSubscription: async () => ({ endpoint: strict ? 'https://updates.push.services.mozilla.com/x' : 'https://fcm.googleapis.com/fcm/send/x' }) },
        showNotification: async (title, options) => { const n = { title, ...options }; shown.push(n); active.set(options.tag, n); },
        getNotifications: async ({ tag } = {}) => [...active.entries()].filter(([t]) => tag === undefined || t === tag).map(([t, n]) => ({ ...n, close: () => active.delete(t) })),
      },
      clients: { matchAll: async () => [], openWindow: async () => {} },
    },
  });
  vm.runInContext(workerSource, context);
  const dispatch = async (name, extra) => { let pending; events[name]({ ...extra, waitUntil: (p) => { pending = p; } }); await pending; };
  b.deliver = async (data) => {
    await dispatch('push', { data: { json: () => ({ data }) } });
    visibleAtEnd.push(active.size);
    await new Promise((r) => setTimeout(r, 1));
  };
  // Web Push drops a waiting push once its TTL has passed.
  b.wake = async () => { b.awake = true; for (const item of queue.splice(0)) if (item.expires > now) await b.deliver(item.data); };
  b.later = async () => {
    for (let round = 0; round < 5 && timers.length; round++) {
      for (const t of timers.splice(0)) t.fn();
      for (let i = 0; i < 10; i++) await new Promise((r) => setImmediate(r));
      await new Promise((r) => setTimeout(r, 1));
    }
  };
  b.openPage = () => dispatch('message', { data: { type: 'ringwise-check-cards' } });
  b.dropTimers = () => { timers.length = 0; }; // the worker was stopped before its close ran
  b.closeByHand = async (tag) => { const n = active.get(tag); active.delete(tag); await dispatch('notificationclose', { notification: { data: n.data } }); };
  return b;
}

let browsers, cards, fcmSends, failCommits = 0;
async function relayFetch(url, init = {}) {
  const u = String(url);
  if (u.endsWith(':commit') && failCommits > 0) { failCommits--; return new Response('{"error":{"status":"UNAVAILABLE"}}', { status: 503 }); }
  if (u.includes('/remoteCards/') || u.endsWith(':commit')) {
    if (!EMULATOR) return cards(u, init);
    const r = await fetch(u, { ...init, headers: { ...init.headers, authorization: 'Bearer owner' } }); if (process.env.CARDS_DEBUG && !r.ok) console.log('CARDS', init.method || 'GET', r.status, u.slice(-60), (await r.clone().text()).slice(0, 200)); return r;
  }
  if (u.includes('/remoteBrowsers')) {
    return new Response(JSON.stringify({ documents: browsers.map((b) => ({ name: `projects/${PROJECT}/databases/(default)/documents/users/${UID}/remoteBrowsers/${b.id}`, fields: { token: { stringValue: b.token } } })) }));
  }
  if (u.includes('securetoken@system')) return new Response(JSON.stringify({ keys: [googleJwk] }), { headers: { 'cache-control': 'max-age=20000' } });
  if (u === 'https://oauth2.googleapis.com/token') return new Response(JSON.stringify({ access_token: 'ya29.fake', expires_in: 3599 }));
  if (u.startsWith('https://fcm.googleapis.com/')) {
    const message = JSON.parse(init.body).message;
    fcmSends.push(message);
    const target = browsers.find((b) => b.token === message.token);
    if (target.awake) await target.deliver(message.data);
    else {
      const i = target.queue.findIndex((q) => q.data.occurrenceId === message.data.occurrenceId);
      if (i >= 0) target.queue.splice(i, 1);
      target.queue.push({ data: message.data, expires: now + Number(message.webpush.headers.TTL) * 1000 });
    }
    return new Response('{"name":"m"}');
  }
  return new Response('not found', { status: 404 });
}

const OCC = 'alarm-7:2026-11-24T07:00';
async function phone(kind, extra = {}) {
  const request = new Request('https://ringwise-remote.pages.dev/api/alert', {
    method: 'POST', headers: { authorization: `Bearer ${await idToken()}`, 'content-type': 'application/json' },
    body: JSON.stringify({ kind, occurrenceId: OCC, title: 'Morning walk', at: now, ringingSince: now - 1000, snooze: 10, ...extra }),
  });
  const response = await handleAlert(request, env, { fetch: relayFetch, now: () => now });
  return response.json();
}
const clearsTo = () => fcmSends.filter((m) => m.data.kind === 'clear').map((m) => m.token).sort();

test.beforeEach(async () => {
  resetRelayCachesForTests(); cards = firestore(); fcmSends = []; failCommits = 0;
  if (EMULATOR) await fetch(`${EMULATOR}/emulator/v1/projects/${PROJECT}/databases/(default)/documents`, { method: 'DELETE' });
});

test('first ring after this change: workers say hello, and the first clear still reaches everyone', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing');
  assert.match(mac.active.get(`ringwise-${OCC}`).title, /^Ringing: Morning walk/);
  now += 30_000;
  const answer = await phone('clear', { note: 'Dismissed' });
  assert.equal(answer.sent, 2);
  await mac.later(); await fold.later();
  assert.equal(mac.active.size + fold.active.size, 0, 'both cards gone');
  assert.equal(mac.shown.concat(fold.shown).some((n) => /^Handled|^Ringwise:/.test(n.title)), false, 'no note anywhere');
});

const postedAfter = (b, n, re) => b.shown.slice(n).filter((x) => re.test(x.title));

// Review 2026-11-24: the Mac must never wake to a "Ringing" for an alarm already stopped.
test('the Mac asleep while it rang: it never wakes to a stale Ringing', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later(); // hello from both
  fcmSends = [];
  now += 3600_000;
  mac.awake = false;
  await phone('ringing', { ringingSince: now });
  now += 20_000;
  await phone('clear', { note: 'Dismissed', ringingSince: now - 20_000 });
  // The ring may still be waiting for the Mac, so the clear goes there too and replaces it.
  assert.deepEqual(clearsTo(), ['fold', 'mac']);
  const before = mac.shown.length;
  now += 30_000;
  await mac.wake();
  await mac.later();
  assert.deepEqual(postedAfter(mac, before, /^Ringing/), [], 'no Ringing after the stop');
  assert.ok(postedAfter(mac, before, /./).every((x) => x.silent && /^Handled/.test(x.title)), 'at most a quiet Handled note');
  assert.equal(mac.active.size, 0, 'and it goes');
  assert.equal(mac.visibleAtEnd.every((n) => n > 0), true, 'Chrome saw something at the end of every push');
});

test('the Mac asleep long after the ring: no clear, and it wakes to nothing at all', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  fcmSends = [];
  now += 3600_000;
  mac.awake = false;
  await phone('ringing', { ringingSince: now });
  now += 120_000; // the ring's push (75 s) has expired for the sleeping Mac
  await phone('clear', { note: 'Dismissed', ringingSince: now - 120_000 });
  assert.deepEqual(clearsTo(), ['fold'], 'nothing can be waiting for the Mac: no clear there');
  const before = mac.shown.length;
  await mac.wake();
  await mac.later();
  assert.deepEqual(mac.shown.slice(before), [], 'nothing shown on the Mac');
});

test('Missed reaches every browser; Mark done clears only where it still shows', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  fcmSends = [];
  now += 3600_000;
  const ringStart = now;
  await phone('ringing', { ringingSince: ringStart });
  now += 300_000;
  await phone('missed', { ringingSince: ringStart });
  assert.match(mac.active.get(`ringwise-${OCC}`).title, /^Missed: Morning walk/);
  assert.match(fold.active.get(`ringwise-${OCC}`).title, /^Missed: Morning walk/);
  await fold.closeByHand(`ringwise-${OCC}`);
  now += 4 * 24 * 3600_000; // left up over a long weekend on the Mac
  await phone('clear', { note: 'Marked done', ringingSince: ringStart }); // the phone sends the ring's own start
  assert.deepEqual(clearsTo(), ['mac']);
  await mac.later();
  assert.equal(mac.active.size + fold.active.size, 0);
  assert.equal(mac.shown.concat(fold.shown).some((n) => /^Handled|^Ringwise:/.test(n.title)), false);
});

test('a card Rohit closed by hand gets no clear; Missed and Have you done it? still arrive', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  fcmSends = [];
  now += 3600_000;
  await phone('ringing', { ringingSince: now });
  await mac.closeByHand(`ringwise-${OCC}`);
  now += 60_000;
  await phone('check', { dueAt: now + 600_000, ringingSince: now - 60_000 });
  assert.match(mac.active.get(`ringwise-${OCC}`).title, /^Have you done it\?/, 'the check reaches the Mac again');
  assert.match(fold.active.get(`ringwise-${OCC}`).title, /^Have you done it\?/);
  await fold.closeByHand(`ringwise-${OCC}`);
  now += 60_000;
  await phone('clear', { ringingSince: now - 120_000 });
  assert.deepEqual(clearsTo(), ['mac'], 'Fold closed its check by hand: no clear there');
  await mac.later();
  assert.equal(mac.active.size + fold.active.size, 0);
  assert.equal(mac.shown.concat(fold.shown).some((n) => /^Handled|^Ringwise:/.test(n.title)), false);
});

test('Firefox with its card up: the clear comes, and its quiet note goes a moment later', async () => {
  const firefox = browser('browserFirefox1', 'ff', { strict: true });
  browsers = [firefox];
  await phone('ringing'); now += 60_000; await phone('clear'); await firefox.later();
  now += 3600_000;
  await phone('ringing', { ringingSince: now });
  now += 30_000;
  await phone('clear', { ringingSince: now - 30_000 });
  assert.match(firefox.active.get(`ringwise-${OCC}`).title, /^Handled:/);
  await firefox.later();
  assert.equal(firefox.active.size, 0, 'the note no longer stays');
});

// Review round 2: stopped promptly, laptop opened an hour later. The clear that replaced the
// waiting ring must have expired with it: nothing at all on wake.
test('stopped promptly, laptop opened an hour later: nothing at all', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  mac.awake = false;
  await phone('ringing', { ringingSince: now });
  now += 15_000;
  await phone('clear', { note: 'Dismissed', ringingSince: now - 15_000 });
  const before = mac.shown.length;
  now += 3600_000;
  await mac.wake();
  await mac.later();
  assert.deepEqual(mac.shown.slice(before).map((n) => n.title), [], 'no Ringing, no Handled, nothing');
});

// Review round 2: one card-store write fails right after the ring was sent (the "on its way"
// note is lost); the store is back by the dismiss. The Mac must still not wake to a stale Ringing.
test('a lost "on its way" note still never lets the Mac wake to a stale Ringing', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  mac.awake = false;
  failCommits = 1; // the Mac's note fails (browsers are sent in order: Mac first)
  await phone('ringing', { ringingSince: now });
  assert.equal(failCommits, 0, 'the failure was used');
  now += 20_000;
  await phone('clear', { note: 'Dismissed', ringingSince: now - 20_000 });
  const before = mac.shown.length;
  now += 10_000;
  await mac.wake();
  await mac.later();
  assert.deepEqual(mac.shown.slice(before).filter((n) => /^Ringing/.test(n.title)), [], 'no stale Ringing');
  assert.equal(mac.active.size, 0);
});

// ---------- review round 3 ----------
// The Mac showed the first ring, then went offline before the minute's repeat. Its card is still
// up, so the clear must last (6 h): an hour later it still removes the card.
test('a card already up, browser offline before the repeat: an hour later the card is still removed', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  const ringStart = now;
  await phone('ringing', { ringingSince: ringStart });
  assert.match(mac.active.get(`ringwise-${OCC}`).title, /^Ringing/);
  mac.awake = false;
  now += 60_000;
  await phone('ringing', { ringingSince: ringStart }); // the repeat waits for the Mac
  now += 20_000;
  await phone('clear', { note: 'Stopped', ringingSince: ringStart });
  now += 3600_000;
  const before = mac.shown.length;
  await mac.wake();
  await mac.later();
  assert.equal(mac.active.size, 0, 'no Ringing card left an hour later');
  assert.deepEqual(mac.shown.slice(before).map((n) => n.title), [], 'and nothing new shown');
});

// Asleep through the whole alarm, which then turned Missed (or asked Have you done it?); marked
// done later. Opened an hour after that: nothing at all.
for (const kind of ['missed', 'check']) {
  test(`asleep through the alarm, ${kind === 'missed' ? 'Missed' : 'Have you done it?'} then done: nothing an hour later`, async () => {
    const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
    browsers = [mac, fold];
    await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
    now += 3600_000;
    mac.awake = false;
    const ringStart = now;
    await phone('ringing', { ringingSince: ringStart });
    now += 300_000;
    await phone(kind, { ringingSince: ringStart, dueAt: now + 600_000 });
    now += 600_000;
    await phone('clear', { note: 'Marked done', ringingSince: ringStart });
    now += 3600_000;
    const before = mac.shown.length;
    await mac.wake();
    await mac.later();
    assert.deepEqual(mac.shown.slice(before).map((n) => n.title), [], 'nothing shown on wake');
  });
}

// Swiped the first card away, then slept; the record of the next repeat failed once.
test('swiped away, asleep, one failed write for the repeat: no Ringing after dismissal', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  const ringStart = now;
  await phone('ringing', { ringingSince: ringStart });
  await mac.closeByHand(`ringwise-${OCC}`);
  mac.awake = false;
  now += 60_000;
  failCommits = 1;
  await phone('ringing', { ringingSince: ringStart });
  now += 20_000;
  await phone('clear', { note: 'Stopped', ringingSince: ringStart });
  now += 10_000;
  const before = mac.shown.length;
  await mac.wake();
  await mac.later();
  assert.deepEqual(mac.shown.slice(before).filter((n) => /^Ringing/.test(n.title)), [], 'no Ringing after dismissal');
});

// ---------- review round 4 ----------
// Ringing showed, the laptop went offline and slept through a snooze, the next ring and the
// dismissal. The snooze's clear was replaced in the push service by the next ring; the card is
// still up as far as the laptop has said, so the last clear lasts weeks and removes it.
test('slept through snooze, next ring and dismissal: the original Ringing card is still removed', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  const first = now;
  await phone('ringing', { ringingSince: first });
  assert.match(mac.active.get(`ringwise-${OCC}`).title, /^Ringing/);
  mac.awake = false;
  now += 30_000;
  await phone('clear', { note: 'Snoozed', ringingSince: first });
  now += 10 * 60_000;
  const second = now;
  await phone('ringing', { ringingSince: second });
  now += 30_000;
  await phone('clear', { note: 'Stopped', ringingSince: second });
  now += 3600_000;
  const before = mac.shown.length;
  await mac.wake();
  await mac.later();
  assert.equal(mac.active.size, 0, 'no Ringing card left');
  assert.deepEqual(mac.shown.slice(before).filter((n) => /^Ringing/.test(n.title)), [], 'no stale Ringing shown');
});

test('Ringing up, laptop asleep overnight (8 h) through the dismissal: the card is removed on wake', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  const ringStart = now;
  await phone('ringing', { ringingSince: ringStart });
  mac.awake = false;
  now += 30_000;
  await phone('clear', { note: 'Stopped', ringingSince: ringStart });
  now += 8 * 3600_000;
  await mac.wake();
  await mac.later();
  assert.equal(mac.active.size, 0);
});

test('a failed write while recording the swipe: still no note after dismissal', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  const ringStart = now;
  await phone('ringing', { ringingSince: ringStart });
  failCommits = 1;
  await mac.closeByHand(`ringwise-${OCC}`);
  assert.equal(failCommits, 0, 'the failure was used on the swipe');
  now += 20_000;
  const before = mac.shown.length;
  await phone('clear', { note: 'Stopped', ringingSince: ringStart });
  await mac.later();
  assert.deepEqual(mac.shown.slice(before).map((n) => n.title), [], 'no Handled note, nothing');
});


// ---------- review round 5 ----------
const OTHER = 'alarm-9:2026-11-24T19:00';
const warmUp = async (mac, fold) => { await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later(); };

test('a clear, then the same alarm rings again before the close runs: the new Ringing stays', async () => {
  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await warmUp(mac, fold);
  now += 3600_000;
  const first = now;
  await phone('ringing', { ringingSince: first });
  now += 10_000;
  await phone('clear', { note: 'Snoozed', ringingSince: first }); // its close waits
  now += 5 * 60_000;
  await phone('ringing', { ringingSince: now });                    // rings again before it runs
  await mac.later();
  assert.match(mac.active.get(`ringwise-${OCC}`)?.title || '', /^Ringing/, 'the new ring is still up');
});

test('Firefox: card turned into a note, then asleep through the snoozed ring and dismissal: nothing an hour later', async () => {
  const ff = browser('browserFirefox1', 'ff', { strict: true });
  browsers = [ff];
  await phone('ringing'); now += 60_000; await phone('clear'); await ff.later();
  now += 3600_000;
  const first = now;
  await phone('ringing', { ringingSince: first });
  now += 20_000;
  await phone('clear', { note: 'Snoozed', ringingSince: first });
  await ff.later();
  ff.awake = false;
  now += 10 * 60_000;
  const second = now;
  await phone('ringing', { ringingSince: second });
  now += 20_000;
  await phone('clear', { note: 'Stopped', ringingSince: second });
  now += 3600_000;
  const before = ff.shown.length;
  await ff.wake();
  await ff.later();
  assert.deepEqual(ff.shown.slice(before).map((n) => n.title), [], 'nothing shown an hour later');
});

test('its "shown" reports lost, asleep 8 h through the dismissal: the card goes when the worker next runs or the page opens', async () => {
  for (const nextRun of ['another alarm', 'page opened']) {
    resetRelayCachesForTests(); cards = firestore(); fcmSends = [];
    const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
    browsers = [mac, fold];
    await warmUp(mac, fold);
    now += 3600_000;
    const ringStart = now;
    mac.dropShown = true;
    await phone('ringing', { ringingSince: ringStart });
    mac.awake = false;
    now += 30_000;
    await phone('clear', { note: 'Stopped', ringingSince: ringStart });
    now += 8 * 3600_000;
    mac.dropShown = false;
    await mac.wake();
    await mac.later();
    // Documented: the card can still be up here, until the worker next runs.
    if (nextRun === 'page opened') await mac.openPage();
    else await phone('ringing', { occurrenceId: OTHER, ringingSince: now });
    await mac.later();
    assert.equal(mac.active.has(`ringwise-${OCC}`), false, `old card gone after: ${nextRun}`);
    if (nextRun === 'another alarm') assert.match(mac.active.get(`ringwise-${OTHER}`).title, /^Ringing/);
  }
});

test('29 days offline with a card up, or a lost close timer: the next alarm removes the old card too', async () => {
  for (const cause of ['29 days offline', 'lost close timer']) {
    resetRelayCachesForTests(); cards = firestore(); fcmSends = [];
    const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
    browsers = [mac, fold];
    await warmUp(mac, fold);
    now += 3600_000;
    const ringStart = now;
    await phone('ringing', { ringingSince: ringStart });
    if (cause === '29 days offline') {
      mac.awake = false;
      now += 30_000;
      await phone('clear', { note: 'Stopped', ringingSince: ringStart });
      now += 29 * 24 * 3600_000;
      await mac.wake();                       // the 4-week clear expired: nothing arrives
    } else {
      now += 30_000;
      await phone('clear', { note: 'Stopped', ringingSince: ringStart });
      mac.dropTimers();                       // the worker stopped before its 1.5 s close
    }
    await mac.later();
    await phone('ringing', { occurrenceId: OTHER, ringingSince: now });
    await mac.later();
    assert.equal(mac.active.has(`ringwise-${OCC}`), false, `old card gone (${cause})`);
  }
});

// Review 2026-11-24: on the visit that brings a new worker, the page's first check message can reach
// the old worker (no handler); the page asks again when the new one takes over. Runs the page's own
// lines from app.js against a fake navigator: old worker active first, then the real new one.
test('page open during a worker update: the check reaches the new worker and the stale card goes', async () => {
  const pageSource = readFileSync(new URL('../public/app.js', import.meta.url), 'utf8');
  const start = pageSource.indexOf('navigator.serviceWorker?.ready.then((registration) => registration.active?.postMessage({ type: "ringwise-check-cards" }))');
  const end = pageSource.indexOf('navigator.serviceWorker?.addEventListener("message"');
  assert.ok(start > 0 && end > start, 'found the page lines');
  const pageLines = pageSource.slice(start, end);

  const mac = browser('browserMac01', 'mac'), fold = browser('browserFold01', 'fold');
  browsers = [mac, fold];
  await phone('ringing'); now += 60_000; await phone('clear'); await mac.later(); await fold.later();
  now += 3600_000;
  const ringStart = now;
  mac.dropShown = true; // its "shown" report is lost, so the relay gives the clear only 75 s
  await phone('ringing', { ringingSince: ringStart });
  mac.awake = false;
  now += 30_000;
  await phone('clear', { note: 'Stopped', ringingSince: ringStart });
  now += 8 * 3600_000;
  mac.dropShown = false;
  await mac.wake(); await mac.later();
  assert.ok(mac.active.has(`ringwise-${OCC}`), 'stale card still up before the page opens');

  const oldWorkerGot = [];
  const listeners = {};
  const sw = {
    controller: { postMessage: (m) => oldWorkerGot.push(m) },
    ready: Promise.resolve({ active: { postMessage: (m) => oldWorkerGot.push(m) } }),
    addEventListener: (name, fn) => { (listeners[name] ||= []).push(fn); },
  };
  vm.runInNewContext(pageLines, { navigator: { serviceWorker: sw } });
  await new Promise((r) => setTimeout(r, 1));
  assert.deepEqual(oldWorkerGot.map((m) => m.type), ['ringwise-check-cards'], 'the first ask went to the old worker');
  assert.ok(mac.active.has(`ringwise-${OCC}`), 'the old worker did nothing with it');

  // The new worker activates and claims the page.
  let checked;
  sw.controller = { postMessage: (m) => { if (m.type === 'ringwise-check-cards') checked = mac.openPage(); } };
  for (const fn of listeners.controllerchange || []) fn();
  await checked;
  await mac.later();
  assert.equal(mac.active.has(`ringwise-${OCC}`), false, 'the new worker removed the stale card');
});
