// The alerts box (closed while alerts work, opened from the bell) on the real page, in headless
// WebKit, Chrome and Firefox, against the auth + Firestore emulators. Push itself is a stand-in here.
// Same setup as delete-page.mjs (serve.mjs + emulators), then:
//   PLAYWRIGHT=<folder of an installed playwright> node alerts-page.mjs [webkit chromium firefox]
import { createRequire } from "node:module"; import fs from "node:fs";
const require = createRequire(new URL("../../firebase-tests/package.json", import.meta.url));
const { initializeTestEnvironment } = require("@firebase/rules-unit-testing");
const { doc, setDoc, getDocs, collection, Timestamp } = require("firebase/firestore");
const playwright = require(process.env.PLAYWRIGHT);
const OUT = process.env.OUT || process.env.TMPDIR || "/tmp";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0, total = 0;
const check = (name, ok, detail = "") => { total++; if (!ok) failed++; console.log(`${ok ? "PASS" : "FAIL"} ${name} ${detail}`); };

const env = await initializeTestEnvironment({ projectId: "example-firebase-project", firestore: { host: "127.0.0.1", port: 8088, rules: fs.readFileSync(new URL("../../firebase/firestore.rules", import.meta.url), "utf8") } });
await env.clearFirestore();
const email = `alerts${Date.now()}@ringwise.test`, password = "secret123";
const uid = (await (await fetch("http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=x", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email, password, returnSecureToken: true }) })).json()).localId;
const now = Date.now(), M = 60_000;
const alarm = (id, mins, title) => ({ occurrenceId: `occ${id}`, alarmId: `alarm${id}`, revision: 1, scheduledAt: now + mins * M, effectiveAt: now + mins * M, nextScheduledAt: now + mins * M + 1440 * M, updatedAt: now, title, state: "SCHEDULED", moved: false, snoozeCount: 0 });
const ALARMS = [alarm("A", 89, "Take vitamin C tablet"), alarm("B", 160, "Water the plants and note it"), alarm("C", 189, "Take allergy medicine")];
const publish = (extra = {}) => env.withSecurityRulesDisabled((ctx) => setDoc(doc(ctx.firestore(), "users", uid, "remote", "state"), {
  schemaVersion: 1, deviceId: "dev", deviceName: "Google Pixel 11 Pro", appVersion: "0.2.100-dev", zoneId: "America/Chicago", battery: 100, charging: false,
  reason: "test", moveChoices: [5, 15, 30, 60], snoozeChoices: [5, 10, 15, 20, 30, 40, 50, 60, 90, 120], alarms: ALARMS, ringing: [], missed: [], checks: [], publishedAt: Timestamp.now(), ...extra }));
async function count(name) { let n = 0; await env.withSecurityRulesDisabled(async (ctx) => { n = (await getDocs(collection(ctx.firestore(), "users", uid, name))).size; }); return n; }

const ON = { on: true, browserId: "b" + "x".repeat(24), token: "t".repeat(140), writtenAt: now };
const IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1";
const STUB = `export const getMessaging = () => ({}); export const isSupported = async () => { await new Promise(r => setTimeout(r, window.__slow || 0)); return window.__supported !== false; };
export const getToken = async () => { if (window.__tokenFails) throw new Error("no push service"); return "t".repeat(140); }; export const deleteToken = async () => true;`;

/** One visit: its own context unless given one. */
async function visit(browser, { saved = null, permission = "granted", answer = "granted", supported = true, tokenFails = false, slow = 0, standalone = true, ua = IPHONE, width = 402, height = 874, context = null, zoom = 1, reduced = false } = {}) {
  const own = context || await browser.newContext({ viewport: { width, height }, userAgent: ua, deviceScaleFactor: 2, reducedMotion: reduced ? "reduce" : "no-preference" });
  const page = await own.newPage();
  const errors = []; page.on("pageerror", (e) => { if (!/Fetch API cannot load http: \/127\.0\.0\.1:8088/.test(String(e))) errors.push(String(e)); }); // WebKit reports the emulator connection a reload cuts
  if (process.env.DEBUG) { page.on("console", (m) => console.log("  console", m.text())); page.on("requestfailed", (r) => console.log("  failed", r.url(), r.failure()?.errorText)); page.on("pageerror", (e) => console.log("  error", e)); }
  const v = { page, context: own, errors, tests: 0, reply: { status: 200, body: { sent: 1 } } };
  await page.route("**/firebase-messaging.js", (r) => r.fulfill({ contentType: "text/javascript", headers: { "access-control-allow-origin": "*" }, body: STUB }));
  await page.route((u) => u.pathname === "/alert", async (r) => { v.tests++; await sleep(400); if (v.reply === "offline") return r.abort(); r.fulfill({ status: v.reply.status, contentType: "application/json", body: JSON.stringify(v.reply.body) }); });
  await page.addInitScript(({ saved, permission, answer, supported, tokenFails, slow, standalone, zoom }) => {
    class N { static permission = permission; static async requestPermission() { N.permission = answer; return answer; } }
    Object.defineProperty(window, "Notification", { value: N, configurable: true, writable: true });
    // No real worker: in WebKit a page with one skips this test's stand-ins.
    const registration = { active: null };
    Object.defineProperty(navigator, "serviceWorker", { configurable: true, value: { ready: Promise.resolve(registration), register: async () => registration, addEventListener() {} } });
    if (!("PushManager" in window)) window.PushManager = class {};
    Object.defineProperty(navigator, "standalone", { value: standalone, configurable: true });
    Object.assign(window, { __supported: supported, __tokenFails: tokenFails, __slow: slow });
    if (saved && !sessionStorage.seeded) { localStorage.setItem("ringwiseRemote.alerts", JSON.stringify(saved)); sessionStorage.seeded = 1; }
    if (zoom !== 1) addEventListener("DOMContentLoaded", () => { document.documentElement.style.zoom = zoom; });
  }, { saved, permission, answer, supported, tokenFails, slow, standalone, zoom });
  await page.goto("http://127.0.0.1:8131/?emulator&wake=/wake&alert=/alert");
  await page.waitForFunction(() => !!window.__ringwiseRemote);
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p), [email, password]);
  if (!slow) await page.waitForFunction(() => !document.getElementById("bell").classList.contains("checking"));
  await page.waitForFunction(() => document.querySelectorAll("article.card").length >= 3);
  await sleep(500);
  v.open = () => page.evaluate(() => document.getElementById("alerts").classList.contains("open"));
  v.height = () => page.evaluate(() => Math.round(document.getElementById("alerts").getBoundingClientRect().height));
  v.text = () => page.evaluate(() => document.getElementById("alerts").innerText);
  v.label = () => page.getAttribute("#bell", "aria-label");
  v.act = (a) => page.click(`#alerts [data-alerts="${a}"]`);
  v.bell = async () => { await page.click("#bell"); await sleep(400); };
  v.saved = () => page.evaluate(() => JSON.parse(localStorage.getItem("ringwiseRemote.alerts") || "{}"));
  v.shot = (n) => page.screenshot({ path: `${OUT}/${n}.png` });
  v.first = () => page.evaluate(() => Math.round(document.querySelector("article.card").getBoundingClientRect().top));
  v.fits = () => page.evaluate(() => { const w = innerWidth; return document.documentElement.scrollWidth <= w + 1 && [...document.querySelectorAll("#bell,#avatar,.brand,#alerts.open button,#alerts.open .text")].every((e) => { const r = e.getBoundingClientRect(); return r.left >= -1 && r.right <= w + 1 && r.width > 0; }); });
  v.focus = () => page.evaluate(() => document.activeElement.id || document.activeElement.dataset.alerts || document.activeElement.tagName);
  v.done = async () => { check("  no page errors", errors.length === 0, errors.join(" | ")); await (context ? page.close() : own.close()); };
  return v;
}

for (const engine of process.argv.slice(2).length ? process.argv.slice(2) : ["webkit", "chromium", "firefox"]) {
  console.log(`\n== ${engine}`);
  const browser = await playwright[engine].launch();
  await publish();
  let v = await visit(browser, { saved: ON });
  check("on: box closed, takes no room", !(await v.open()) && (await v.height()) === 0, `height=${await v.height()} first alarm at ${await v.first()}`);
  check("on: bell says so with a green dot", (await v.label()) === "Alerts on" && await v.page.locator("#bell .dot.ok").count() === 1);
  check("on: closed box's buttons can't be reached", await v.page.evaluate(() => { const b = document.querySelector('#alerts [data-alerts="off"]'); b.focus(); return document.activeElement !== b && getComputedStyle(b).visibility === "hidden"; }));
  await v.shot(`${engine}-on-closed`);
  const tests0 = v.tests, browsers0 = await count("remoteBrowsers");
  await v.bell();
  check("bell opens it with Test and Turn off", await v.open() && /Test/.test(await v.text()) && /Turn off/.test(await v.text()), `first alarm at ${await v.first()}`);
  check("aria-expanded true", await v.page.getAttribute("#bell", "aria-expanded") === "true");
  await v.shot(`${engine}-on-open`);
  await publish({ battery: 90 }); await sleep(600); await v.page.evaluate(() => window.__ringwiseRemote.render());
  check("phone update and redraw keep it open", await v.open());
  await v.bell(); check("bell closes it", !(await v.open()) && (await v.height()) === 0);
  await v.bell(); await v.page.focus('#alerts [data-alerts="toggle"]'); await v.page.keyboard.press("Enter"); await sleep(400);
  check("× closes it, focus goes to the bell", !(await v.open()) && (await v.focus()) === "bell", await v.focus());
  check("opening and closing sends and changes nothing", v.tests === tests0 && await count("remoteBrowsers") === browsers0 && (await v.saved()).on === true && !(await v.saved()).later);
  await v.page.focus("#bell"); await v.page.keyboard.press("Enter"); await sleep(400);
  check("keyboard opens it", await v.open());
  await v.page.focus('#alerts [data-alerts="test"]');
  await v.page.evaluate(() => { const b = document.querySelector('#alerts [data-alerts="test"]'); b.click(); b.click(); document.querySelector('#alerts [data-alerts="test"]').click(); });
  await sleep(1500); if (process.env.DEBUG) { console.log(await v.text(), v.tests); await v.shot("dbg"); }
  await v.page.waitForFunction(() => /Test sent/.test(document.getElementById("alerts").innerText));
  check("rapid Test taps send one; result shows", v.tests === tests0 + 1, `sent=${v.tests - tests0}`);
  check("focus is back on Test", (await v.focus()) === "test", await v.focus());
  v.reply = "offline"; await v.act("test"); await v.page.waitForFunction(() => /could not be sent/.test(document.getElementById("alerts").innerText));
  await v.page.evaluate(() => window.__ringwiseRemote.render());
  check("no network: failure stays, still 'on'", await v.open() && /could not be sent/.test(await v.text()) && (await v.label()) === "Alerts on");
  v.reply = { status: 200, body: { sent: 0 } }; await v.act("test"); await v.page.waitForFunction(() => /not registered any more/.test(document.getElementById("alerts").innerText));
  check("not registered: says so, bell turns red", /may not reach/.test(await v.text()) && (await v.label()) === "Alerts need attention" && await v.page.locator("#bell .dot.bad").count() === 1);
  await v.shot(`${engine}-problem`);
  await v.act("toggle"); await sleep(400); check("problem can be hidden, bell stays red", !(await v.open()) && await v.page.locator("#bell .dot.bad").count() === 1);
  await v.bell(); v.reply = { status: 200, body: { sent: 1 } }; await v.act("test"); await v.page.waitForFunction(() => /Test sent/.test(document.getElementById("alerts").innerText));
  check("a test that gets through clears it", (await v.label()) === "Alerts on");
  await v.page.reload(); await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("on")); await sleep(500);
  check("reload starts closed", !(await v.open()) && (await v.height()) === 0);
  await v.bell(); await v.act("off"); await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("setup")); await sleep(400);
  check("Turn off: closes, bell says off, only this browser's registration goes", !(await v.open()) && (await v.label()) === "Alerts off" && await count("remoteBrowsers") === 0 && !(await v.saved()).on);
  await v.shot(`${engine}-off-closed`);
  await v.page.reload(); await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("setup")); await sleep(400);
  check("turned off stays quiet next visit", !(await v.open()));
  await v.bell(); check("bell offers it again", await v.open() && /Alert me here/.test(await v.text()));
  await v.act("on"); await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("on")); await sleep(400);
  check("re-enabling works and stays open for a test", await v.open() && /Test/.test(await v.text()) && await count("remoteBrowsers") === 1 && (await v.saved()).on === true);
  await v.page.evaluate(() => document.getElementById("avatar").click()); await v.page.evaluate(() => document.getElementById("signout").click());
  await v.page.waitForFunction(() => document.getElementById("app").hidden);
  await v.page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p), [email, password]);
  await v.page.waitForFunction(() => !document.getElementById("app").hidden && document.getElementById("bell").classList.contains("setup")); await sleep(500);
  check("sign out turns it off; signing in again offers it", await v.open() && await count("remoteBrowsers") === 0);
  await v.done();

  v = await visit(browser, { permission: "default" });
  check("first visit: short offer is open", await v.open() && /Get a notification here/.test(await v.text()), `height=${await v.height()}`);
  await v.shot(`${engine}-setup`);
  await v.act("toggle"); await sleep(400); check("hidden by ×", !(await v.open()));
  await v.page.reload(); await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("setup")); await sleep(400);
  check("stays hidden next visit", !(await v.open())); await v.done();
  v = await visit(browser, { permission: "default", answer: "denied" });
  await v.act("on"); await v.page.waitForFunction(() => /blocked/.test(document.getElementById("alerts").innerText));
  check("permission denied: next steps and Try again", await v.open() && /Try again/.test(await v.text()) && await v.fits()); await v.shot(`${engine}-denied`); await v.done();
  v = await visit(browser, { permission: "default", answer: "default" });
  await v.act("on"); await v.page.waitForFunction(() => /did not show a permission prompt/.test(document.getElementById("alerts").innerText));
  check("permission prompt dismissed: says what to do", await v.open() && /Alert me here/.test(await v.text())); await v.done();
  v = await visit(browser, { saved: ON, permission: "denied" });
  check("was on, now blocked: opens by itself", await v.open() && (await v.label()) === "Alerts need attention");
  await v.act("toggle"); await sleep(300); await publish({ battery: 70 }); await sleep(500);
  check("stays hidden through updates", !(await v.open()));
  await v.page.reload(); await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("problem")); await sleep(400);
  check("comes back next visit", await v.open()); await v.done();
  v = await visit(browser, { saved: ON, permission: "default" });
  check("was on, permission reset: opens, one tap turns on", await v.open() && /stopped here/.test(await v.text()));
  await v.act("on"); await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("on")); await v.done();
  v = await visit(browser, { saved: ON, tokenFails: true }); await sleep(500);
  check("registration fails on open: opens by itself with the reason", await v.open() && /Could not refresh/.test(await v.text()) && /may not reach/.test(await v.text())); await v.done();
  v = await visit(browser, { saved: ON, slow: 3000 });
  check("while checking: nothing flashes", !(await v.open()) && (await v.height()) === 0 && (await v.label()) === "Alerts");
  await v.page.waitForFunction(() => document.getElementById("bell").classList.contains("on")); check("then stays closed", !(await v.open())); await v.done();
  v = await visit(browser, { standalone: false, supported: false });
  check("iPhone Safari tab: Home Screen steps", await v.open() && /Add to Home Screen/.test(await v.text())); await v.done();
  v = await visit(browser, { supported: false, ua: "Mozilla/5.0 (Windows NT 10.0) Firefox/140.0" });
  check("can't have alerts: closed, bell explains", !(await v.open()) && (await v.label()) === "Alerts not available here");
  await v.bell(); check("  its reason", /cannot show alerts/.test(await v.text())); await v.done();
  v = await visit(browser, { saved: ON, reduced: true });
  check("reduced motion: no animation", await v.page.evaluate(() => getComputedStyle(document.getElementById("alerts")).transitionDuration.split(",").every((d) => parseFloat(d) === 0))); await v.done();

  await publish({ ringing: [{ occurrenceId: "ringA", alarmId: "alarmR", revision: 1, scheduledAt: now - M, effectiveAt: now - M, updatedAt: now, title: "Take vitamins", snoozeCount: 0 }],
    missed: [{ occurrenceId: "missA", alarmId: "alarmM", revision: 1, scheduledAt: now - 30 * M, effectiveAt: now - 30 * M, updatedAt: now, title: "Missed one" }],
    checks: [{ occurrenceId: "chkA", alarmId: "alarmK", revision: 1, scheduledAt: now - 20 * M, effectiveAt: now - 20 * M, updatedAt: now, title: "Check one", dueAt: now + 9 * M }] });
  v = await visit(browser, { saved: ON });
  check("ringing, check, missed and Check button all there with the box closed", await v.page.evaluate(() => ["snooze", "dismiss", "confirmAwake", "done", "skip", "later", "askDelete", "ping"].every((a) => document.querySelector(`[data-act="${a}"]`)?.getBoundingClientRect().height > 20)));
  const acts = () => env.withSecurityRulesDisabled(async (ctx) => { acts.list = (await getDocs(collection(ctx.firestore(), "users", uid, "remoteCommands"))).docs.map((d) => d.data().action); }).then(() => acts.list);
  const had = (await acts()).length;
  await v.page.click('[data-act="snooze"][data-min="5"]'); await v.page.click('[data-act="confirmAwake"]'); await v.page.click('[data-act="done"]'); await v.page.click('[data-act="skip"]'); await sleep(1500);
  const sent = (await acts()); check("snooze, Yes done, Mark done and Skip each send their one command", ["snooze", "confirmAwake", "done", "skip"].every((a) => sent.filter((x) => x === a).length >= 1) && sent.length === had + 4, `${sent.length - had}`);
  await v.shot(`${engine}-ringing`); await v.done(); await publish();
  await env.clearFirestore(); await publish();

  for (const [name, width, height, zoom] of [["320", 320, 640, 1], ["iPhone 402", 402, 874, 1], ["Pixel 412", 412, 915, 1], ["fold 720", 720, 840, 1], ["Mac 1280", 1280, 800, 1], ["402 text 150%", 402, 874, 1.5]]) {
    let ok = true;
    for (const opts of [{ saved: ON }, { permission: "default" }, { saved: ON, permission: "denied" }]) {
      v = await visit(browser, { ...opts, width, height, zoom }); ok &&= await v.fits();
      if (!(await v.open())) { await v.bell(); ok &&= await v.fits(); }
      await v.shot(`${engine}-${name.replace(/\W+/g, "-")}-${opts.permission || "on"}`); await v.context.close();
    }
    check(`nothing cut off: ${name}`, ok);
  }
  await browser.close();
}
await env.cleanup();
console.log(`\n${total - failed}/${total} passed`);
process.exit(failed ? 1 : 0);
