import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const workerSource = readFileSync(new URL('../public/sw.js', import.meta.url), 'utf8');
const pageSource = readFileSync(new URL('../public/app.js', import.meta.url), 'utf8');

function worker({ strict = false, hasTab = true, visible = false, realTimers = false, relay = () => ({ ok: true, close: false }) } = {}) {
  const events = {}, shown = [], active = new Map(), cache = new Map(), messages = [], opened = [];
  // Timers the worker sets (closing a card after its push), run by later(). visibleAtEnd: how many
  // notifications showed when each push handler finished, which is what Chrome checks.
  const timers = [], visibleAtEnd = [];
  let focused = 0;
  const page = { url: 'https://ringwise-remote.pages.dev/', visibilityState: visible ? 'visible' : 'hidden', focus: async () => { focused++; }, postMessage: m => messages.push(m) };
  // Reports the worker sends to the relay's /api/card; relay(report) answers (null = network error).
  const reports = [];
  const fetch = async (url, init) => {
    const report = JSON.parse(init.body);
    reports.push({ url, ...report, shownBefore: shown.length });
    const reply = relay(report);
    if (reply === 'hang') return new Promise(() => {});
    const answer = await reply;
    if (answer === null) throw new TypeError('network error');
    return new Response(JSON.stringify(answer), { status: answer.status || 200 });
  };
  // Card and note closes are kept for later(); the report timeout and retry pause run at once.
  const fakeTimeout = realTimers ? setTimeout : (fn, ms) => (ms === 1500 || ms === 400 ? timers.push({ fn, ms }) : setTimeout(fn, 0));
  const context = vm.createContext({ URL, Response, Date, Intl, AbortController, fetch, setTimeout: fakeTimeout, clearTimeout, caches: {
    open: async () => ({ match: async k => cache.get(k)?.clone(), put: async (k, v) => cache.set(k, v) }),
  }, self: {
    location: { origin: 'https://ringwise-remote.pages.dev' },
    addEventListener: (name, fn) => { events[name] = fn; },
    registration: {
      pushManager: { getSubscription: async () => ({ endpoint: strict ? 'https://push.services.mozilla.com/id' : 'https://fcm.googleapis.com/id' }) },
      showNotification: async (title, options) => { const n = { title, ...options }; shown.push(n); active.set(options.tag, n); },
      getNotifications: async ({ tag } = {}) => [...active.entries()]
        .filter(([t]) => tag === undefined || t === tag)
        .map(([t, n]) => ({ ...n, close: () => active.delete(t) })),
    },
    clients: { matchAll: async () => hasTab ? [page] : [], openWindow: async url => opened.push(url) },
  } });
  vm.runInContext(workerSource, context);
  async function dispatch(name, extra) {
    let pending;
    events[name]({ ...extra, waitUntil: p => { pending = p; } });
    await pending;
    if (name === 'push') visibleAtEnd.push(active.size);
    await new Promise(r => setTimeout(r, 1)); // the worker counts the push finished a tick later
  }
  return { shown, active, messages, opened, timers, visibleAtEnd, reports, get focused() { return focused; },
    pushNoWait: (data) => { events.push({ data: { json: () => ({ data: { type: 'alert', occurrenceId: 'one', ringingSince: 100, ...data } }) }, waitUntil: () => {} }); },
    closeByHand: (tag) => { const n = active.get(tag); active.delete(tag); return dispatch('notificationclose', { notification: { data: n.data } }); },
    // Lets the worker's timers fire, then lets what they queued finish.
    later: async () => {
      for (let round = 0; round < 5 && timers.length; round++) {
        for (const t of timers.splice(0)) t.fn();
        for (let i = 0; i < 5; i++) await new Promise(r => setImmediate(r));
        await new Promise(r => setTimeout(r, 1));
      }
    },
    push: data => dispatch('push', { data: { json: () => ({ data: { type: 'alert', occurrenceId: 'one', ringingSince: 100, ...data } }) } }),
    // Both pushes handed to the worker before either finishes, as when two arrive together.
    pushTogether: (...list) => {
      const pending = [];
      for (const data of list) events.push({ data: { json: () => ({ data: { type: 'alert', occurrenceId: 'one', ringingSince: 100, ...data } }) }, waitUntil: p => pending.push(p.then(() => visibleAtEnd.push(active.size))) });
      return Promise.all(pending).then(() => new Promise(r => setTimeout(r, 1)));
    },
    click: (data, action = '') => dispatch('notificationclick', { action, notification: { data, close() {} } }),
  };
}

test('Test requests persistence and re-alerts without fake alarm actions', async () => {
  const w = worker();
  await w.push({ kind: 'test' });
  assert.equal(w.shown[0].requireInteraction, true);
  assert.equal(w.shown[0].renotify, true);
  assert.equal(w.shown[0].actions, undefined);
  await w.push({ kind: 'test' });
  assert.equal(w.active.size, 1);
});

test('real rings keep actions, replace by alarm, and missed stays persistent', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', snooze: 5 });
  assert.equal(w.shown[0].requireInteraction, true);
  assert.equal(w.shown[0].actions[0].action, 'snooze');
  await w.push({ kind: 'ringing', snooze: 5 });
  assert.equal(w.active.size, 1);
  await w.push({ kind: 'ringing', occurrenceId: 'two' });
  assert.equal(w.active.size, 2);
  await w.push({ kind: 'missed' });
  assert.equal(w.shown.at(-1).requireInteraction, true);
  assert.equal(w.active.size, 2);
});

test('clear closes Chrome alert and suppresses late ping from same ring', async () => {
  const w = worker();
  await w.push({ kind: 'ringing' });
  await w.push({ kind: 'clear' });
  await w.later();
  assert.equal(w.active.size, 0);
  await w.push({ kind: 'ringing' });
  assert.equal(w.active.has('ringwise-one'), false, 'the late ping does not bring Ringing back');
  assert.equal(w.shown.filter(n => /^Ringing:/.test(n.title)).length, 1);
  await w.later();
  assert.equal(w.active.size, 0);
  await w.push({ kind: 'ringing', ringingSince: 200 });
  assert.equal(w.active.size, 1);
});

// Chrome posts its own "This site has been updated in the background" when a push handler
// finishes with nothing on screen. Chrome shows it when a push handler finishes with nothing of the site on screen.
test('on Chrome no push ever finishes with nothing on screen, and handled alerts still go away', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', snooze: 5 });
  await w.push({ kind: 'clear', note: 'Dismissed' });
  assert.match(w.active.get('ringwise-one').title, /^Ringing:/, 'the card stays until the clear has finished');
  assert.deepEqual(w.timers.map(t => t.ms), [1500]);
  await w.later();
  assert.equal(w.active.size, 0, 'then it closes, with no Handled note in its place');
  assert.equal(w.shown.some(n => /^Handled:/.test(n.title)), false);

  // A clear for an alarm this browser no longer shows (closed by hand, or the Mac slept through the
  // ring): a quiet note for a split second instead of Chrome's message.
  await w.push({ kind: 'clear', occurrenceId: 'gone', title: 'Pills', note: 'Dismissed' });
  assert.equal(w.active.get('ringwise-handled').title, 'Handled: Pills');
  assert.equal(w.active.get('ringwise-handled').silent, true);
  assert.deepEqual(w.timers.map(t => t.ms), [400]);
  await w.later();
  assert.equal(w.active.size, 0);

  // A late ping with nothing on screen does the same.
  await w.push({ kind: 'ringing', occurrenceId: 'gone', ringingSince: 50 });
  assert.equal(w.active.has('ringwise-gone'), false);
  await w.later();
  assert.equal(w.active.size, 0);

  // With another alarm's card up, a clear shows nothing extra: that card satisfies Chrome.
  await w.push({ kind: 'ringing', occurrenceId: 'other', ringingSince: 900 });
  await w.push({ kind: 'clear', occurrenceId: 'gone2' });
  assert.deepEqual([...w.active.keys()], ['ringwise-other']);
  assert.equal(w.visibleAtEnd.every(n => n > 0), true, `visible after each push: ${w.visibleAtEnd}`);
});

// Review 2026-11-24: an older ping arriving after a newer one (card closed by hand meanwhile) said
// "Handled … Already handled on the phone" while the alarm was still ringing.
test('a late older ping never claims the alarm was handled without a clear, check or missed', async () => {
  for (const strict of [false, true]) {
    const w = worker({ strict });
    await w.push({ kind: 'ringing', title: 'Morning', ringingSince: 100, sentAt: 2000 });
    w.active.delete('ringwise-one'); // closed by hand; the alarm is still ringing on the phone
    await w.push({ kind: 'ringing', title: 'Morning', ringingSince: 100, sentAt: 1000 });
    const note = w.shown.at(-1);
    assert.doesNotMatch(note.title, /Handled/, `strict=${strict}: ${note.title}`);
    assert.doesNotMatch(note.body, /handled/i);
    assert.equal(note.silent, true);
  }
});

// Review round 2: ring, clear, the alarm rings again (newer ring, card closed by hand), then a
// delayed ping from the first ring: it said "Handled: Morning" while Morning was ringing again.
test('a delayed ping after a re-ring never says Handled', async () => {
  for (const strict of [false, true]) {
    const w = worker({ strict });
    await w.push({ kind: 'ringing', title: 'Morning', ringingSince: 100, sentAt: 1000 });
    await w.push({ kind: 'clear', title: 'Morning', ringingSince: 100, sentAt: 2000 });
    await w.later();
    await w.push({ kind: 'ringing', title: 'Morning', ringingSince: 500, sentAt: 3000 });
    w.active.delete('ringwise-one');
    for (const late of [{ ringingSince: 100, sentAt: 1500 }, { ringingSince: 100, sentAt: 3500 }]) {
      await w.push({ kind: 'ringing', title: 'Morning', ...late });
      const note = w.shown.at(-1);
      assert.equal(note.title, 'Ringwise: Morning', `strict=${strict}`);
      assert.doesNotMatch(note.body, /handled/i);
      assert.equal(w.active.has('ringwise-one'), false, 'no Ringing card revived by the old ring');
      await w.later();
    }
  }
});

test('with the page in front, a clear with nothing on screen shows no note (Chrome exempts a visible tab)', async () => {
  const w = worker({ visible: true });
  await w.push({ kind: 'clear', occurrenceId: 'gone' });
  await w.push({ kind: 'ringing', occurrenceId: 'gone', ringingSince: 50 });
  assert.equal(w.shown.length, 0);
  assert.equal(w.timers.length, 0);
  // A card still closes after its clear.
  await w.push({ kind: 'ringing', ringingSince: 900 });
  await w.push({ kind: 'clear', ringingSince: 900 });
  await w.later();
  assert.equal(w.active.size, 0);
  assert.equal(w.shown.length, 1);
});

test('a newer ring of the same alarm during the wait after a clear keeps its card', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', ringingSince: 100, sentAt: 1000 });
  await w.push({ kind: 'clear', ringingSince: 100, sentAt: 2000 });
  await w.push({ kind: 'ringing', ringingSince: 500, sentAt: 3000 });
  await w.later();
  assert.match(w.active.get('ringwise-one').title, /^Ringing:/);
  // And a quiet note that a ring replaced is not closed under it.
  const n = worker();
  await n.push({ kind: 'clear', occurrenceId: 'x' });
  await n.push({ kind: 'ringing', occurrenceId: 'y', ringingSince: 700 });
  await n.later();
  assert.deepEqual([...n.active.keys()], ['ringwise-y']);
});

test('strict push services keep a quiet Handled fallback', async () => {
  const w = worker({ strict: true });
  await w.push({ kind: 'clear' });
  assert.match(w.shown[0].title, /^Handled:/);
  assert.equal(w.shown[0].silent, true);
});

test('Test click focuses existing tab or opens page with no snooze', async () => {
  for (const hasTab of [true, false]) {
    const w = worker({ hasTab });
    await w.click({ kind: 'test' });
    assert.equal(w.focused, hasTab ? 1 : 0);
    assert.equal(w.opened.length, hasTab ? 0 : 1);
    if (hasTab) assert.equal(w.messages.at(-1).snooze, null);
    else assert.equal(w.opened[0], 'https://ringwise-remote.pages.dev/');
  }
});

test('real Snooze click forwards the occurrence to existing or new page', async () => {
  const w = worker();
  await w.click({ kind: 'ringing', occurrenceId: 'one', snooze: 5 }, 'snooze');
  assert.equal(w.messages.at(-1).snooze.occurrenceId, 'one');
  const other = worker({ hasTab: false });
  await other.click({ kind: 'ringing', occurrenceId: 'one', snooze: 5 }, 'snooze');
  assert.equal(new URL(other.opened[0]).searchParams.get('snooze'), 'one');
});

test('a check asks Have you done it? with Yes, done, and ignores a late ping from the dismissed ring', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', snooze: 5 });
  const due = Date.now() + 10 * 60_000;
  await w.push({ kind: 'check', title: 'Take vitamin D tablet', dueAt: due, ringingSince: 100 });
  const check = w.shown.at(-1);
  assert.equal(check.title, 'Have you done it? Take vitamin D tablet');
  assert.match(check.body, /Asks again at .* unless you confirm\./);
  assert.equal(check.actions.map(a => a.title).join('|'), 'Yes, done|Open');
  assert.equal(check.requireInteraction, true);
  assert.equal(w.active.size, 1, 'replaces the ringing alert for the same alarm');
  // A ping from the ring that was dismissed arrives late: the check stays.
  await w.push({ kind: 'ringing', ringingSince: 100 });
  assert.equal(w.active.get('ringwise-one').title, 'Have you done it? Take vitamin D tablet');
  // It rings again (a newer ring): Ringing replaces the check.
  await w.push({ kind: 'ringing', ringingSince: 500, snooze: 5 });
  assert.match(w.active.get('ringwise-one').title, /^Ringing:/);
  // Answered on the phone: cleared.
  await w.push({ kind: 'check', ringingSince: 500 });
  await w.push({ kind: 'clear', ringingSince: 500 });
  await w.later();
  assert.equal(w.active.size, 0);
});

test('a check delayed past its clear, or past a newer ring, does not come back', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', sentAt: 1000 });
  await w.push({ kind: 'clear', sentAt: 3000 });
  await w.push({ kind: 'check', dueAt: Date.now() + 600_000, sentAt: 2000 });
  await w.later();
  assert.equal(w.active.size, 0, 'the late check stays gone after its clear');
  const r = worker();
  await r.push({ kind: 'check', dueAt: Date.now() + 600_000, sentAt: 2000 });
  await r.push({ kind: 'ringing', ringingSince: 500, sentAt: 4000 });
  await r.push({ kind: 'check', dueAt: Date.now() + 600_000, sentAt: 3000 });
  assert.match(r.active.get('ringwise-one').title, /^Ringing:/, 'the newer ring stays on top');
});

test('a clear and an older check arriving together still leave nothing, for one alarm or two', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', sentAt: 1000 });
  await w.pushTogether({ kind: 'clear', sentAt: 3000 }, { kind: 'check', dueAt: Date.now() + 600_000, sentAt: 2000 });
  await w.later();
  assert.equal(w.active.size, 0);
  // Two alarms at once share the order note without losing either.
  const t = worker();
  await t.pushTogether(
    { kind: 'check', occurrenceId: 'a', dueAt: Date.now() + 600_000, sentAt: 2000 },
    { kind: 'check', occurrenceId: 'b', dueAt: Date.now() + 600_000, sentAt: 2100 });
  await t.pushTogether({ kind: 'check', occurrenceId: 'a', sentAt: 1500 }, { kind: 'clear', occurrenceId: 'b', sentAt: 3000 });
  await t.later();
  assert.equal(t.active.has('ringwise-a'), true, 'a keeps its check (the older push is ignored)');
  assert.equal(t.active.has('ringwise-b'), false, 'b is cleared');
});

test('on strict push services an outdated ping leaves the check and its Yes, done in place', async () => {
  const w = worker({ strict: true });
  await w.push({ kind: 'ringing', ringingSince: 100, sentAt: 1000 });
  await w.push({ kind: 'check', title: 'Pills', dueAt: Date.now() + 600_000, ringingSince: 100, sentAt: 2000 });
  await w.push({ kind: 'ringing', ringingSince: 100, sentAt: 1500 });
  await w.push({ kind: 'ringing', ringingSince: 100, sentAt: 2500 });
  const check = w.active.get('ringwise-one');
  assert.equal(check.title, 'Have you done it? Pills');
  assert.equal(check.actions[0].title, 'Yes, done');
  // The late pings show a quiet note in its own slot (Firefox counts it), gone a moment later.
  assert.equal(w.active.get('ringwise-handled').title, 'Ringwise: Alarm');
  assert.equal(w.active.get('ringwise-handled').silent, true);
  await w.later();
  assert.equal(w.active.has('ringwise-handled'), false);
  assert.equal(w.active.get('ringwise-one').actions[0].title, 'Yes, done');
});

test('a check resent after a refused browser updates quietly where it already shows', async () => {
  const w = worker();
  const due = Date.now() + 600_000;
  await w.push({ kind: 'check', dueAt: due, sentAt: 1000 });
  assert.equal(w.shown.at(-1).renotify, true);
  await w.push({ kind: 'check', dueAt: due, sentAt: 2000 });
  assert.equal(w.shown.at(-1).renotify, false);
  assert.equal(w.active.size, 1);
});

test('Yes, done on a check forwards the occurrence to the open page or opens it with done=', async () => {
  const w = worker();
  await w.click({ kind: 'check', occurrenceId: 'one' }, 'confirm');
  assert.equal(w.messages.at(-1).confirm.occurrenceId, 'one');
  assert.equal(w.messages.at(-1).snooze, null);
  const other = worker({ hasTab: false });
  await other.click({ kind: 'check', occurrenceId: 'one' }, 'confirm');
  assert.equal(new URL(other.opened[0]).searchParams.get('done'), 'one');
  // Tapping the notification itself, or Yes, done on another kind, only opens the page.
  const plain = worker({ hasTab: false });
  await plain.click({ kind: 'check', occurrenceId: 'one' });
  await plain.click({ kind: 'ringing', occurrenceId: 'one' }, 'confirm');
  assert.equal(plain.opened.join(' '), 'https://ringwise-remote.pages.dev/ https://ringwise-remote.pages.dev/');
});

function page(permission = 'denied', supported = true, saved = { on: true }) {
  const fake = () => ({ innerHTML: '', attrs: {}, setAttribute(k, v) { this.attrs[k] = v; } });
  const element = fake(), bell = fake();
  const context = vm.createContext({
    navigator: { userAgent: 'Chrome Mac OS X' }, isIos: () => false, isStandalone: () => false,
    browserName: () => 'Chrome', browserLabel: () => 'Chrome on Mac',
    esc: s => String(s).replaceAll('&', '&amp;').replaceAll('<', '&lt;'),
    $: id => (id === 'bell' ? bell : element), state: { user: {} },
    alerts: { supported, phase: 'idle', text: '', open: null, broken: false, seen: '' },
    Notification: { permission, requestPermission: async () => permission },
    loadAlerts: () => saved, saveAlerts: value => { saved = value; },
  });
  for (const [start, end] of [
    ['function unblockHint()', 'function newBrowserId()'],
    ['async function turnAlertsOn()', 'async function turnAlertsOff('],
    ['function alertsStatus()', "// Rohit's ai (on his Mac)"],
  ]) {
    const pos = pageSource.indexOf(start);
    vm.runInContext(pageSource.slice(pos, pageSource.indexOf(end, pos)), context);
  }
  return { context, element, bell, run: code => vm.runInContext(code, context), get open() { return !element.inert; }, get saved() { return saved; } };
}

test('denial explains blockers without diagnosing macOS or duplicating advice', async () => {
  const p = page();
  await vm.runInContext('turnAlertsOn()', p.context);
  assert.match(p.element.innerHTML, /Block Push API/);
  assert.doesNotMatch(p.element.innerHTML, /the block is in macOS|Cmd\+Q/);
  assert.equal(p.element.innerHTML.match(/Block Push API/g).length, 1);
  assert.match(p.element.innerHTML, /Try again/);
});

test('granted, default, unsupported, and loading states retain controls', () => {
  for (const [permission, supported, expected] of [
    ['granted', true, '>Test<'], ['default', true, 'Alert me here'],
    ['default', false, 'cannot show alerts'], ['default', null, 'Checking whether'],
  ]) {
    const p = page(permission, supported);
    vm.runInContext('renderAlerts()', p.context);
    assert.ok(p.element.innerHTML.includes(expected));
  }
});

// The alerts box takes no room unless it is useful.
test('the alerts box is closed unless there is something to set up or fix', () => {
  for (const [name, permission, supported, saved, open, label] of [
    ['working', 'granted', true, { on: true }, false, 'Alerts on'],
    ['loading', 'granted', null, { on: true }, false, 'Alerts'],
    ['never set up', 'default', true, {}, true, 'Alerts off'],
    ['hidden before', 'default', true, { later: true }, false, 'Alerts off'],
    ['turned off by hand', 'granted', true, { later: true }, false, 'Alerts off'],
    ['cannot have them', 'default', false, {}, false, 'Alerts not available here'],
    ['was on, now blocked', 'denied', true, { on: true }, true, 'Alerts need attention'],
    ['was on, permission reset', 'default', true, { on: true }, true, 'Alerts need attention'],
    ['was on, support gone', 'granted', false, { on: true }, true, 'Alerts need attention'],
    ['blocked, never on, hidden', 'denied', true, { later: true }, false, 'Alerts off'],
  ]) {
    const p = page(permission, supported, saved);
    p.run('renderAlerts()');
    assert.equal(p.open, open, name);
    assert.equal(p.bell.attrs['aria-label'], label, name);
    assert.equal(p.bell.attrs['aria-expanded'], String(open), name);
  }
});

test('the bell opens and closes the box; redraws keep it as left; a new problem opens it again', () => {
  const p = page('granted');
  p.run('renderAlerts()');
  p.run('toggleAlerts()');
  p.run('renderAlerts()');
  assert.equal(p.open, true);
  p.run('alerts.text = "Test sent."; toggleAlerts()');
  p.run('renderAlerts()');
  assert.equal(p.open, false);
  assert.doesNotMatch(p.element.innerHTML, /Test sent/, 'the old test line is gone next time');
  assert.equal(p.saved.later, undefined, 'closing while on hides nothing for later');
  p.run('alerts.broken = true; renderAlerts()');
  assert.equal(p.open, true);
  p.run('toggleAlerts()'); p.run('renderAlerts()');
  assert.equal(p.open, false);
  assert.match(p.bell.innerHTML, /dot bad/, 'the bell still says so');
});

test('hiding the set-up offer is remembered', () => {
  const p = page('default', true, {});
  p.run('renderAlerts()'); p.run('toggleAlerts()');
  assert.equal(p.open, false);
  assert.equal(p.saved.later, true);
  p.run('alerts.open = null; renderAlerts()'); // next visit
  assert.equal(p.open, false);
  p.run('toggleAlerts()');
  assert.equal(p.open, true);
});


// ---------- reporting cards to the relay (2026-11-24) ----------
const ID = { browserId: 'browserMac01', proof: 'proof-mac' };

test('after a card shows, the worker tells the relay (hello once, then shown with the alert time)', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', snooze: 5, sentAt: 1000, ...ID });
  assert.deepEqual(w.reports.map(r => r.state), ['hello', 'shown']);
  assert.ok(w.reports.every(r => r.shownBefore === 1 && r.url === '/api/card'), 'reports only after the card shows');
  assert.equal(w.reports[1].occurrenceId, 'one');
  assert.equal(w.reports[1].sentAt, 1000);
  assert.equal(w.reports[1].browserId, 'browserMac01');
  assert.equal(w.reports[1].proof, 'proof-mac');
  await w.push({ kind: 'ringing', snooze: 5, sentAt: 2000, ...ID });
  assert.deepEqual(w.reports.map(r => r.state), ['hello', 'shown', 'shown'], 'hello only once');
  await w.push({ kind: 'missed', sentAt: 3000, ...ID });
  await w.push({ kind: 'check', dueAt: Date.now() + 600_000, sentAt: 4000, ...ID });
  assert.equal(w.reports.filter(r => r.state === 'shown').length, 4);
});

test('pushes from a relay that sends no browser id cause no reports at all', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', snooze: 5 });
  await w.push({ kind: 'clear' });
  assert.equal(w.reports.length, 0);
});

test('when the relay says the alarm already ended, the card just shown closes after the push', async () => {
  const w = worker({ relay: (r) => ({ ok: true, close: r.state === 'shown' }) });
  await w.push({ kind: 'ringing', snooze: 5, sentAt: 1000, ...ID });
  assert.match(w.active.get('ringwise-one').title, /^Ringing:/, 'still up when the push ends (Chrome counts it)');
  await w.later();
  assert.equal(w.active.size, 0);
});

test('a report that does not get through is kept and sent with the next push', async () => {
  let up = false;
  const w = worker({ relay: () => (up ? { ok: true, close: false } : null) });
  await w.push({ kind: 'ringing', snooze: 5, sentAt: 1000, ...ID });
  assert.equal(w.reports.filter(r => r.state === 'shown').length, 3, 'tried three times');
  up = true;
  await w.push({ kind: 'ringing', occurrenceId: 'two', snooze: 5, sentAt: 1100, ...ID });
  const later = w.reports.slice(w.reports.findIndex(r => r.occurrenceId === 'one' && r.state === 'shown') + 2).map(r => `${r.state}:${r.occurrenceId ?? ''}`);
  assert.ok(later.includes('shown:one'), `the kept report went out: ${later}`);
  assert.ok(later.includes('hello:'), 'hello retried too');
});

test('Rohit closing or tapping an alarm card reports it closed; the worker\'s own closes do not', async () => {
  const w = worker();
  await w.push({ kind: 'ringing', snooze: 5, sentAt: 1000, ...ID });
  await w.closeByHand('ringwise-one');
  assert.deepEqual(w.reports.at(-1), { url: '/api/card', ...ID, state: 'closed', occurrenceId: 'one', sentAt: 1000, shownBefore: 1 });
  await w.push({ kind: 'ringing', occurrenceId: 'two', snooze: 5, sentAt: 2000, ...ID });
  await w.click({ kind: 'ringing', occurrenceId: 'two', snooze: 5, sentAt: 2000 }, 'snooze');
  assert.equal(w.reports.at(-1).state, 'closed');
  assert.equal(w.reports.at(-1).occurrenceId, 'two');
  assert.equal(w.focused, 1, 'the page still opens for the snooze');
  const count = w.reports.length;
  await w.push({ kind: 'clear', occurrenceId: 'three', sentAt: 3000, ...ID }); // shows and removes a note
  await w.later();
  assert.equal(w.reports.slice(count).some(r => r.state === 'closed'), false);
});

test('Firefox: a clear turns the card into a quiet Handled note that goes; it no longer stays', async () => {
  const w = worker({ strict: true });
  await w.push({ kind: 'ringing', snooze: 5, title: 'Pills' });
  await w.push({ kind: 'clear', title: 'Pills', note: 'Dismissed' });
  assert.equal(w.active.get('ringwise-one').title, 'Handled: Pills');
  assert.equal(w.active.get('ringwise-one').silent, true);
  assert.deepEqual(w.timers.map(t => t.ms), [400]);
  await w.later();
  assert.equal(w.active.size, 0);
  // Nothing showing: still a note (Firefox counts it), still gone a moment later.
  await w.push({ kind: 'clear', occurrenceId: 'gone', title: 'Pills' });
  assert.equal(w.active.get('ringwise-handled').title, 'Handled: Pills');
  await w.later();
  assert.equal(w.active.size, 0);
  assert.equal(w.visibleAtEnd.every(n => n > 0), true);
});

test('a relay that never answers does not hold up the next alert (review 2026-11-24)', async () => {
  const w = worker({ relay: () => 'hang' });
  w.pushNoWait({ kind: 'ringing', snooze: 5, sentAt: 1000, ...ID });
  for (let i = 0; i < 10; i++) await new Promise(r => setImmediate(r));
  w.pushNoWait({ kind: 'ringing', occurrenceId: 'two', title: 'Second', snooze: 5, sentAt: 1100, ...ID });
  for (let i = 0; i < 10; i++) await new Promise(r => setImmediate(r));
  assert.match(w.active.get('ringwise-two')?.title || '', /^Ringing: Second/, 'the second alarm shows while the first report hangs');
});

// Review 2026-11-24, with real timers: the ring's report took 2.1 s, which kept the clear's event
// open past its 1.5 s close, so the card went before the event ended (Chrome's popup condition).
test('a slow report never lets the card go before the clear has finished (real timers)', async () => {
  const slow = (r) => (r.state === 'shown' && r.sentAt === 1000
    ? new Promise(res => setTimeout(() => res({ ok: true, close: false }), 2100)) : { ok: true, close: false });
  const w = worker({ realTimers: true, relay: slow });
  const ring = w.push({ kind: 'ringing', snooze: 5, sentAt: 1000, ...ID });
  await new Promise(r => setTimeout(r, 50));
  await w.push({ kind: 'clear', sentAt: 2000, ...ID });
  await ring;
  assert.ok(w.visibleAtEnd.every(n => n > 0), `notifications showing as each push ended: ${w.visibleAtEnd}`);
  await new Promise(r => setTimeout(r, 2200));
  assert.equal(w.active.size, 0, 'the card still goes afterwards');
});
