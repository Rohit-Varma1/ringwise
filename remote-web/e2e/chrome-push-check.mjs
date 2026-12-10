// Real-Chrome check of the alert service worker (public/sw.js) with real Web Push through Google's
// push service, on a Mac. Checks that Chrome never posts its own "This site has been updated in the
// background" popup (macOS usernoted log: req "#1user_visible_auto_notification") and that each
// scenario's expected notifications appear and go away. A scenario passes only if every push it
// sent reached the worker and every expectation was recorded; anything else is FAIL or NOT RUN.
//
// Setup (once, outside the repo):  mkdir /tmp/push-deps && cd /tmp/push-deps && npm i web-push@3 puppeteer-core@23
// Run:  PUSH_DEPS=/tmp/push-deps node remote-web/e2e/chrome-push-check.mjs [scenario ...]
// It opens a throwaway Chrome profile (the window off screen, except pageInFront, which needs a
// small visible window for ~20 s); test notifications titled "Test alarm" flash on the Mac.
// Ask before running it: the notifications are distracting. The whole run stops after
// DEADLINE_MS (default 3 min) including cleanup; scenarios not finished by then are NOT RUN.
import http from 'node:http';
import { spawn } from 'node:child_process';
import { readFileSync, mkdtempSync, rmSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import path from 'node:path';

const require = createRequire(path.join(process.env.PUSH_DEPS || '/tmp/push-deps', 'x.js'));
const webpush = require('web-push');
const puppeteer = require('puppeteer-core');
const swPath = process.env.SW_PATH || new URL('../public/sw.js', import.meta.url).pathname; // SW_PATH: another worker, for a control run
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const DEADLINE_MS = Number(process.env.DEADLINE_MS) || 180000;
const startedAt = Date.now();
const live = new Set(); // cleanups to run if the deadline hits mid-scenario
setTimeout(async () => {
  console.log(`DEADLINE ${DEADLINE_MS / 1000} s reached: stopping; unfinished scenarios are NOT RUN`);
  await Promise.all([...live].map((f) => f().catch(() => {})));
  process.exit(2);
}, DEADLINE_MS - 15000).unref();

const PROBE = `const __log = (m) => fetch('/log', { method: 'POST', body: m }).catch(() => {});
const __show = self.registration.showNotification.bind(self.registration);
self.registration.showNotification = (t, o) => __show(t, o).then((r) => { __log('shown|' + o.tag + '|' + t + '|' + (o.body || '')); return r; });
const __close = Notification.prototype.close;
Notification.prototype.close = function () { __log('closed|' + this.tag); return __close.call(this); };
self.addEventListener('push', (e) => { let id = ''; try { id = e.data.json().probeId; } catch {} __log('push|' + id); });
`;
const PAGE = `<!doctype html><title>t</title><script>
window.ready = navigator.serviceWorker.register('/sw.js').then(() => navigator.serviceWorker.ready);
window.subscribe = async (key) => JSON.stringify(await (await window.ready).pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key }));
window.closeAll = async () => (await (await window.ready).getNotifications()).forEach((n) => n.close());
</script>`;

async function scenarioRun(name, body) {
  const events = []; // { t, what, tag, title, body, id }
  const server = http.createServer((req, res) => {
    if (req.url === '/log') {
      let b = ''; req.on('data', (c) => { b += c; }); req.on('end', () => {
        const [what, a, c, d] = b.split('|');
        events.push(what === 'push' ? { t: Date.now(), what, id: a } : { t: Date.now(), what, tag: a, title: c, body: d });
        res.writeHead(204); res.end();
      });
      return;
    }
    if (req.url === '/sw.js') { res.writeHead(200, { 'content-type': 'text/javascript' }); return res.end(PROBE + readFileSync(swPath)); }
    if (req.url === '/') { res.writeHead(200, { 'content-type': 'text/html' }); return res.end(PAGE); }
    res.writeHead(404); res.end();
  }).listen(0, '127.0.0.1');
  await new Promise((r) => server.on('listening', r));
  const origin = `http://localhost:${server.address().port}`;
  const macLines = []; let logOutput = 0;
  const log = spawn('/usr/bin/log', ['stream', '--style', 'compact', '--predicate', 'process == "usernoted"']);
  log.stdout.on('data', (d) => { logOutput += String(d).length; macLines.push(...String(d).split('\n').filter((l) => l.includes(`localhost:${server.address().port}`))); });
  await sleep(800);
  const keys = webpush.generateVAPIDKeys();
  webpush.setVapidDetails('mailto:test@example.invalid', keys.publicKey, keys.privateKey);
  const profile = mkdtempSync(path.join(tmpdir(), 'ringwise-push-'));
  const visible = name === 'pageInFront';
  const browser = await puppeteer.launch({
    executablePath: '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', headless: false, userDataDir: profile,
    args: ['--no-first-run', '--no-default-browser-check', visible ? '--window-position=0,0' : '--window-position=-2400,-2400', '--window-size=320,240'],
  });
  const problems = [];
  let seq = 0;
  // Bounded: a hung browser.close() must not outlive the deadline (its process is killed instead).
  const cleanup = async () => { await Promise.race([browser.close().catch(() => {}), sleep(5000)]); browser.process()?.kill('SIGKILL'); log.kill(); server.close(); rmSync(profile, { recursive: true, force: true }); };
  live.add(cleanup);
  try {
    await browser.defaultBrowserContext().overridePermissions(origin, ['notifications']);
    const page = await browser.newPage();
    await page.goto(origin);
    const sub = JSON.parse(await page.evaluate((k) => window.subscribe(k), keys.publicKey));
    await page.goto('about:blank');
    const t0 = Date.now();
    const ctx = {
      page, origin, events, problems,
      async send(data) {
        const probeId = `p${++seq}`;
        const sentAt = data.sentAt ?? (t0 + seq * 10);
        await webpush.sendNotification(sub, JSON.stringify({ type: 'alert', occurrenceId: 'occ1', title: 'Test alarm', ringingSince: 1000, at: Date.now(), ...data, sentAt, probeId }), { TTL: 120, urgency: 'high' });
        const start = Date.now();
        while (!events.some((e) => e.what === 'push' && e.id === probeId)) {
          if (Date.now() - start > 30000) throw new Error(`NOT RUN: push ${probeId} (${data.kind}) never reached the worker`);
          await sleep(100);
        }
        return events.find((e) => e.what === 'push' && e.id === probeId).t;
      },
      async front() { await page.goto(origin); await page.bringToFront(); },
      async away() { await page.goto('about:blank'); },
      async closeCards() { await page.goto(origin); await page.evaluate(() => window.closeAll()); await page.goto('about:blank'); },
      expect(ok, what) { if (!ok) problems.push(what); },
      shownAfter(t) { return events.filter((e) => e.what === 'shown' && e.t >= t); },
      closedAfter(t, tag) { return events.find((e) => e.what === 'closed' && e.tag === tag && e.t >= t); },
    };
    await body(ctx);
    await sleep(3000);
  } catch (error) {
    problems.push(String(error.message || error));
  } finally {
    await cleanup();
    live.delete(cleanup);
  }
  // Evidence the macOS log really was read: every notification the worker showed must appear in it.
  const shownTags = [...new Set(events.filter((e) => e.what === 'shown').map((e) => e.tag))];
  const missing = shownTags.filter((tag) => !macLines.some((l) => l.includes('Delivering <') && l.includes(`#1${tag}"`)));
  if (!logOutput) problems.push('NOT RUN: the macOS log capture produced no output');
  else if (missing.length) problems.push(`NOT RUN: shown but absent from the macOS log (capture not usable): ${missing.join(', ')}`);
  const chromePopups = macLines.filter((l) => l.includes('Delivering <') && l.includes('#1user_visible_auto_notification')).length;
  const notRun = problems.some((p) => p.startsWith('NOT RUN') || /\b410\b|expired/.test(p));
  if (chromePopups) problems.push(`Chrome posted its own popup ${chromePopups}x`);
  const macPosts = [...new Set(macLines.filter((l) => l.includes('Delivering <')).map((l) => (l.match(/#1([^"]+)"/) || [])[1]))];
  return { name, verdict: notRun ? 'NOT RUN' : problems.length ? 'FAIL' : 'PASS', problems, chromePopups, macPosts };
}

const scenarios = {
  // The alarm is stopped on the phone while its Ringing card shows.
  async ringThenClear(c) {
    await c.send({ kind: 'ringing', snooze: 5 });
    await sleep(1500);
    const cleared = await c.send({ kind: 'clear', note: 'Dismissed' });
    await sleep(3000);
    const closed = c.closedAfter(cleared, 'ringwise-occ1');
    c.expect(closed && closed.t - cleared >= 1200 && closed.t - cleared <= 3000, `card closed ${closed ? closed.t - cleared + ' ms' : 'never'} after the clear (want ~1500)`);
    c.expect(!c.shownAfter(cleared).length, `shown after clear: ${c.shownAfter(cleared).map((e) => e.title)}`);
  },
  // The card was already closed (by hand, or never shown while the Mac slept).
  async clearNothingOpen(c) {
    const cleared = await c.send({ kind: 'clear', occurrenceId: 'occ2', note: 'Dismissed' });
    await sleep(2500);
    const notes = c.shownAfter(cleared);
    c.expect(notes.length === 1 && notes[0].tag === 'ringwise-handled' && notes[0].title === 'Handled: Test alarm', `notes: ${JSON.stringify(notes.map((e) => e.tag + ' ' + e.title))}`);
    const closed = c.closedAfter(cleared, 'ringwise-handled');
    c.expect(closed && closed.t - notes[0].t <= 1000, `note closed ${closed ? closed.t - notes[0].t + ' ms' : 'never'} after it showed (want ~400)`);
  },
  // Review case: card closed by hand while still ringing, then an older ping arrives late.
  async lateOlderPing(c) {
    const now = Date.now();
    await c.send({ kind: 'ringing', snooze: 5, sentAt: now + 2000 });
    await sleep(1500);
    await c.closeCards();
    const late = await c.send({ kind: 'ringing', snooze: 5, sentAt: now + 1000 });
    await sleep(2500);
    const notes = c.shownAfter(late);
    c.expect(notes.length === 1 && notes[0].tag === 'ringwise-handled' && notes[0].title === 'Ringwise: Test alarm' && !/handled/i.test(notes[0].body),
      `late older ping showed: ${JSON.stringify(notes.map((e) => e.tag + ' ' + e.title + ' / ' + e.body))}`);
  },
  // A ping from a ring already stopped arrives after its clear.
  async lateRingAfterClear(c) {
    await c.send({ kind: 'ringing', snooze: 5 });
    await sleep(1500);
    await c.send({ kind: 'clear', note: 'Dismissed' });
    await sleep(3000);
    const late = await c.send({ kind: 'ringing', snooze: 5, sentAt: 1 });
    await sleep(2500);
    const notes = c.shownAfter(late);
    c.expect(notes.length === 1 && notes[0].tag === 'ringwise-handled' && notes[0].title === 'Ringwise: Test alarm', `notes: ${JSON.stringify(notes.map((e) => e.tag + ' ' + e.title))}`);
  },
  // Another alarm's card is up: a clear for a different alarm needs nothing extra.
  async otherOpen(c) {
    await c.send({ kind: 'ringing', occurrenceId: 'occA', snooze: 5 });
    await sleep(1500);
    const cleared = await c.send({ kind: 'clear', occurrenceId: 'occB', note: 'Dismissed' });
    await sleep(2500);
    c.expect(!c.shownAfter(cleared).length, `shown: ${c.shownAfter(cleared).map((e) => e.title)}`);
    c.expect(!c.closedAfter(cleared, 'ringwise-occA'), 'the other alarm\'s card was closed');
  },
  // The Remote page is open in front: Chrome exempts it, so no note at all.
  async pageInFront(c) {
    // A ring first, on another alarm, so this run has site-specific evidence in the macOS log.
    await c.send({ kind: 'ringing', occurrenceId: 'occ4', snooze: 5 });
    await sleep(1500);
    await c.closeCards();
    await c.front();
    const state = await c.page.evaluate(() => document.visibilityState);
    if (state !== 'visible') throw new Error(`NOT RUN: test page reports ${state}, not visible`);
    const cleared = await c.send({ kind: 'clear', occurrenceId: 'occ3', note: 'Dismissed' });
    await sleep(2500);
    c.expect(!c.shownAfter(cleared).length, `shown with the page in front: ${c.shownAfter(cleared).map((e) => e.title)}`);
  },
};

const names = process.argv.slice(2).length ? process.argv.slice(2) : Object.keys(scenarios);
const results = [];
for (const name of names) {
  if (Date.now() - startedAt > DEADLINE_MS - 45000) { console.log(`NOT RUN ${name} (no time left before the deadline)`); results.push({ verdict: 'NOT RUN' }); continue; }
  let result;
  for (let attempt = 1; attempt <= 2; attempt++) { // a fresh subscription is sometimes refused (410)
    result = await scenarioRun(name, scenarios[name]);
    result.attempt = attempt;
    if (result.verdict !== 'NOT RUN') break;
  }
  results.push(result);
  console.log(`${result.verdict.padEnd(7)} ${name} (attempt ${result.attempt}) mac posts: ${result.macPosts.join(', ') || 'none'}; Chrome popups: ${result.chromePopups}${result.problems.length ? '\n        ' + result.problems.join('\n        ') : ''}`);
}
process.exit(results.every((r) => r.verdict === 'PASS') ? 0 : 1);
