// New alarm (typed) on the real page, in headless WebKit, Chrome and Firefox against the auth + Firestore
// emulators. The phone's answers are this test's own (the phone side: RemoteTypedAlarmTest, RemoteTypedAlarmDeviceTest).
// Same setup as delete-page.mjs (serve.mjs + emulators), then:
//   PLAYWRIGHT=<folder of an installed playwright> node create-page.mjs [webkit chromium firefox]
import { createRequire } from "node:module"; import fs from "node:fs";
const require = createRequire(new URL("../../firebase-tests/package.json", import.meta.url));
const { initializeTestEnvironment } = require("@firebase/rules-unit-testing");
const { doc, setDoc, getDocs, updateDoc, deleteDoc, collection, Timestamp } = require("firebase/firestore");
const playwright = require(process.env.PLAYWRIGHT);
const OUT = process.env.OUT || process.env.TMPDIR || "/tmp";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0, total = 0;
const check = (name, ok, detail = "") => { total++; if (!ok) failed++; console.log(`${ok ? "PASS" : "FAIL"} ${name} ${ok ? "" : detail}`); };
const env = await initializeTestEnvironment({ projectId: "example-firebase-project", firestore: { host: "127.0.0.1", port: 8088, rules: fs.readFileSync(new URL("../../firebase/firestore.rules", import.meta.url), "utf8") } });
await env.clearFirestore();
const password = "secret123", H = 3600_000, ZONE = "America/Chicago";
const signUp = async (name) => { const email = `${name}${Date.now()}@ringwise.test`; return { email, uid: (await (await fetch("http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=x", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email, password, returnSecureToken: true }) })).json()).localId }; };
const me = await signUp("create"), other = await signUp("other");
const alarm = (id, hours, title) => ({ occurrenceId: `o${id}`, alarmId: `a${id}`, revision: 1, scheduledAt: Date.now() + hours * H, effectiveAt: Date.now() + hours * H, nextScheduledAt: Date.now() + (hours + 24) * H, updatedAt: Date.now(), title, state: "SCHEDULED", moved: false, snoozeCount: 0 });
const publish = (extra = {}, uid = me.uid) => env.withSecurityRulesDisabled((ctx) => setDoc(doc(ctx.firestore(), "users", uid, "remote", "state"), { schemaVersion: 1, deviceId: "dev", deviceName: "Google Pixel 11 Pro", appVersion: "0.2.101-dev", zoneId: ZONE, battery: 88, charging: false, reason: "t", moveChoices: [5, 15, 30], snoozeChoices: [5, 10, 15], alarms: [alarm("A", 2, "Take allergy medicine"), alarm("B", 5, "Weigh in before breakfast and note it")], ringing: [], missed: [], checks: [], publishedAt: Timestamp.now(), ...extra }));
let all = [];
async function commands(action) { let list = []; await env.withSecurityRulesDisabled(async (ctx) => { list = (await getDocs(collection(ctx.firestore(), "users", me.uid, "remoteCommands"))).docs.map((d) => ({ id: d.id, ...d.data() })); }); all = list; return list.filter((c) => c.action !== "ping" && (!action || c.action === action)); }
const clear = () => env.withSecurityRulesDisabled(async (ctx) => { for (const d of (await getDocs(collection(ctx.firestore(), "users", me.uid, "remoteCommands"))).docs) await deleteDoc(d.ref); });
const answer = (id, data) => env.withSecurityRulesDisabled((ctx) => updateDoc(doc(ctx.firestore(), "users", me.uid, "remoteCommands", id), { handledBy: "dev", handledAt: Timestamp.now(), ...data }));
async function pending(action, ms = 9000) { const end = Date.now() + ms; while (Date.now() < end) { const c = (await commands(action)).find((x) => x.status === "pending"); if (c) return c; await sleep(120); } return null; }
const at = (days, h, m = 0) => { const d = new Date(Date.now() + days * 24 * H); const s = new Intl.DateTimeFormat("en-CA", { timeZone: ZONE }).format(d); const guess = new Date(`${s}T${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}:00-06:00`); return guess.getTime(); };
const preview = (items, readAt = Date.now()) => ({ status: "done", message: "ok", reply: { kind: "preview", readAt, zone: ZONE, fingerprint: "f".repeat(64), items } });
const GYM = [{ label: "Gym", repeat: "", rings: [at(1, 7)] }];
const LAUNDRY = [{ label: "Laundry", repeat: "Monthly · second saturday", rings: [at(11, 9), at(39, 9), at(67, 9)] }];

async function visit(browser, { width = 412, height = 900, tz = ZONE, context = null, account = me, zoom = 1 } = {}) {
  const ctx = context || await browser.newContext({ viewport: { width, height }, deviceScaleFactor: 2, timezoneId: tz, locale: "en-US" });
  const page = await ctx.newPage(); const errors = [];
  page.on("pageerror", (e) => { if (!/8088|access control/i.test(String(e))) errors.push(String(e)); });
  // No real worker: in WebKit a page with one skips this test's cut connections.
  await page.addInitScript(() => { const registration = { active: null }; Object.defineProperty(navigator, "serviceWorker", { configurable: true, value: { ready: Promise.resolve(registration), register: async () => registration, addEventListener() {} } }); });
  await page.addInitScript((z) => { if (z !== 1) addEventListener("DOMContentLoaded", () => { document.documentElement.style.zoom = z; }); }, zoom);
  await page.goto("http://127.0.0.1:8131/?emulator&wake=/wake");
  await page.waitForFunction(() => !!window.__ringwiseRemote);
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [account.email, password]);
  await page.waitForSelector("#app:not([hidden])");
  return { page, ctx, errors };
}
const phase = (page) => page.evaluate(() => window.__ringwiseRemote.create.state.phase);
async function until(page, want, ms = 12000) { const end = Date.now() + ms; while (Date.now() < end) { if ([].concat(want).includes(await phase(page))) return true; await sleep(100); } return false; }
const text = (page) => page.evaluate(() => document.getElementById("create").innerText);
const fits = (page) => page.evaluate(() => { const w = document.documentElement.clientWidth; const bad = [...document.querySelectorAll("header.top *, #create *")].filter((e) => { const r = e.getBoundingClientRect(); return r.width && r.height && (r.right > w + 1 || r.left < -1); }); return document.documentElement.scrollWidth <= w + 1 && !bad.length ? "" : bad.map((e) => e.id || e.className).join(",") + " sw" + document.documentElement.scrollWidth + "/" + w; });
async function open(page) { if (!(await page.evaluate(() => window.__ringwiseRemote.create.state.open))) await page.click("#new-alarm"); await page.waitForTimeout(350); }
async function toPreview(page, words, items) {
  await open(page); await page.fill("#create-text", words); await page.press("#create-text", "Enter");
  const c = await pending("draftAlarm"); await answer(c.id, preview(items)); await until(page, "preview"); return c;
}
const btn = (page, act) => page.click(`[data-create="${act}"]`);

async function suite(kind) {
  const n = (s) => `${kind}: ${s}`;
  const browser = await playwright[kind].launch(); await clear(); await publish();
  let { page, ctx, errors } = await visit(browser);
  await page.waitForSelector("article.card");
  check(n("closed at first, takes no room, hidden from keyboard"), await page.evaluate(() => document.getElementById("create").inert && document.getElementById("create").getBoundingClientRect().height < 1));
  await page.screenshot({ path: `${OUT}/${kind}-0-closed.png` });
  await page.click("#new-alarm"); await page.waitForTimeout(400);
  check(n("opens with the box focused"), await page.evaluate(() => document.activeElement.id === "create-text"));
  await page.screenshot({ path: `${OUT}/${kind}-1-open.png` });
  await page.press("#create-text", "Enter"); await sleep(400);
  await page.fill("#create-text", "   "); await page.press("#create-text", "Enter"); await sleep(500);
  check(n("empty or blank sends nothing"), (await commands()).length === 0);
  await page.click('[data-create="example"]');
  check(n("an example fills the box and sends nothing"), await page.inputValue("#create-text") === "tomorrow 7 am gym" && (await commands()).length === 0);
  // Typing survives a phone update.
  await page.fill("#create-text", "every 2nd Saturday"); await publish({ battery: 70 }); await sleep(700);
  check(n("phone update keeps the typing and the focus"), await page.evaluate(() => document.activeElement.id === "create-text") && await page.inputValue("#create-text") === "every 2nd Saturday");

  // Read -> preview -> set -> undo
  await page.fill("#create-text", "every 2nd Saturday 9 am laundry");
  await page.evaluate(() => { const f = document.getElementById("create-form"); f.requestSubmit(); f.requestSubmit(); });
  let c = await pending("draftAlarm"); await sleep(400);
  check(n("pressing Check twice sends one reading, with no tap time"), (await commands()).length === 1 && c.request.text === "every 2nd Saturday 9 am laundry" && !("confirmedAt" in c));
  check(n("says the phone is reading"), /reading it/.test(await text(page)), await text(page));
  await page.screenshot({ path: `${OUT}/${kind}-2-reading.png` });
  await answer(c.id, preview(LAUNDRY));
  check(n("preview shows"), await until(page, "preview"));
  await page.waitForTimeout(200); await page.screenshot({ path: `${OUT}/${kind}-3-preview-repeat.png` });
  let t = await text(page);
  check(n("preview: name, time, date, repeat, later rings, the phone's zone"), /Laundry/.test(t) && /9:00\s*AM/.test(t) && /Sat/.test(t) && /second saturday/.test(t) && /then /.test(t) && /Chicago/.test(t), t);
  check(n("nothing is set by looking"), (await commands("setAlarm")).length === 0);
  check(n("Set has the keyboard focus"), await page.evaluate(() => document.activeElement.id === "create-set"));
  await page.evaluate(() => { const b = document.getElementById("create-set"); b.click(); b.click(); });
  c = await pending("setAlarm"); await sleep(400);
  check(n("Set twice sends one Set, with the words, moment, key and tap time"), (await commands("setAlarm")).length === 1 && c.request.text === "every 2nd Saturday 9 am laundry" && c.request.readAt > 0 && c.request.fingerprint.length === 64 && c.request.key.length >= 16 && !!c.confirmedAt);
  check(n("not called set before the phone answers"), (await phase(page)) === "setting" && !/Set on the phone/.test(await text(page)));
  await page.screenshot({ path: `${OUT}/${kind}-4-setting.png` });
  await answer(c.id, { status: "done", message: "Set “Laundry”.", reply: { kind: "set", revisions: [1] } });
  check(n("set once the phone answers"), await until(page, "done")); await page.waitForTimeout(250);
  await page.screenshot({ path: `${OUT}/${kind}-5-done.png` });
  const key = c.request.key;
  await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote); await page.waitForSelector("#app:not([hidden])");
  check(n("Undo is still there after a reload"), await until(page, "done") && await page.isVisible('[data-create="undo"]'));
  await page.evaluate(() => { const b = document.querySelector('[data-create="undo"]'); b.click(); b.click(); });
  c = await pending("undoAlarm"); await sleep(300);
  check(n("Undo twice sends one, for the same alarms"), (await commands("undoAlarm")).length === 1 && c.request.key === key && c.request.revisions[0] === 1 && !!c.confirmedAt);
  await answer(c.id, { status: "failed", message: "“Laundry” was changed on the phone since the page loaded, so it was not deleted." });
  check(n("a refused undo says so and stays set"), await until(page, "done") && /was not deleted/.test(await text(page)));
  await btn(page, "undo"); c = await pending("undoAlarm"); await answer(c.id, { status: "done", message: "Undone. The alarm is gone." });
  check(n("undone, ready for the next"), await until(page, "idle") && /Undone/.test(await text(page)));

  // Questions
  await clear(); await open(page); await page.fill("#create-text", "gym tomorrow 6:30"); await page.press("#create-text", "Enter");
  c = await pending("draftAlarm"); await answer(c.id, { status: "done", message: "6:30 AM or PM?", reply: { kind: "ask", question: "6:30 AM or PM?" } });
  check(n("the phone's question shows with AM and PM"), await until(page, "ask") && (await page.$$('[data-create="pick"]')).length === 2 && /6:30 AM or PM\?/.test(await text(page)));
  await page.waitForTimeout(150); await page.screenshot({ path: `${OUT}/${kind}-6-question.png` });
  await page.click('[data-create="pick"][data-pick="PM"]'); c = await pending("draftAlarm");
  check(n("the answer goes with the same words"), c.request.text === "gym tomorrow 6:30" && c.request.answers.join() === "PM");
  await answer(c.id, preview(GYM)); await until(page, "preview"); await btn(page, "edit");
  check(n("Change brings the words back to edit"), await page.inputValue("#create-text") === "gym tomorrow 6:30 PM" && (await phase(page)) === "idle");
  await clear(); await page.press("#create-text", "Enter"); c = await pending("draftAlarm"); await answer(c.id, { status: "done", message: "q", reply: { kind: "ask", question: "What time?" } }); await until(page, "ask");
  await page.fill("#create-text", "banana"); await page.press("#create-text", "Enter"); await sleep(300); c = await pending("draftAlarm"); await answer(c.id, { status: "failed", message: "Please type a time like 7:30 PM" });
  check(n("a refused answer keeps every word to fix"), await until(page, "idle") && await page.inputValue("#create-text") === "gym tomorrow 6:30 PM banana" && /Please type a time/.test(await text(page)));
  await page.screenshot({ path: `${OUT}/${kind}-7-refused.png` });

  // Two alarms, a hostile name
  await clear(); await toPreview(page, "tomorrow 11 am and 6 pm call mom", [{ label: "<img src=x onerror=window.hit=1>Call mom", repeat: "", rings: [at(1, 11)] }, { label: "Call mom", repeat: "", rings: [at(1, 18)] }]);
  check(n("two alarms are listed and counted; names are only text"), /Set 2 alarms/.test(await text(page)) && (await page.$$("#create .items li")).length === 2 && !(await page.evaluate(() => window.hit)));
  await page.screenshot({ path: `${OUT}/${kind}-8-two.png` });
  // Refused by the phone at Set: says so, back to the words
  await btn(page, "set"); c = await pending("setAlarm"); await answer(c.id, { status: "failed", message: "The first ring shown has already passed, so nothing was set. Check it again." });
  check(n("Set refused by the phone: says nothing was set, words back"), await until(page, "idle") && /nothing was set/.test(await text(page)) && /call mom/.test(await page.inputValue("#create-text")));
  // Too late at the phone
  await clear(); await toPreview(page, "tomorrow 7 am gym", GYM); await btn(page, "set"); c = await pending("setAlarm");
  await answer(c.id, { status: "expired", message: "Reached the phone too late (over 3 min), so nothing was changed." });
  check(n("expired: nothing set, Set offered again"), await until(page, "preview") && /too late/.test(await text(page)));

  // Reload while setting: found again, never sent twice
  await clear(); await btn(page, "set"); c = await pending("setAlarm"); await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote); await page.waitForSelector("#app:not([hidden])");
  check(n("reload while setting: still waiting, not sent again"), await until(page, "setting") && (await commands("setAlarm")).length === 1);
  await answer(c.id, { status: "done", message: "Set “Gym”.", reply: { kind: "set", revisions: [1] } });
  check(n("reload while setting: the answer arrives"), await until(page, "done"));
  await btn(page, "another");

  // No answer for 4 minutes: unknown, Try again has the same key, late answer still counts
  await clear(); await toPreview(page, "tomorrow 7 am gym", GYM); await btn(page, "set"); c = await pending("setAlarm");
  await page.evaluate(() => { const real = Date.now; window.__real = real; Date.now = () => real() + 30_000; }); await sleep(1500);
  check(n("no answer for 25 s: says so"), /No answer yet/.test(await text(page)), await text(page));
  await page.evaluate(() => { Date.now = () => window.__real() + 250_000; });
  check(n("no answer for 4 min: not claimed either way"), await until(page, "unknown") && /may have set it/.test(await text(page)) && !/nothing was set/.test(await text(page)), await text(page));
  await page.evaluate(() => { Date.now = window.__real; }); await page.screenshot({ path: `${OUT}/${kind}-9-unknown.png` });
  await btn(page, "set"); await sleep(1500);
  const sets = await commands("setAlarm");
  check(n("Try again sends the same alarms' key"), sets.length === 2 && sets[0].request.key === sets[1].request.key && sets[0].id !== sets[1].id, JSON.stringify(sets.map((s) => [s.id, s.request.key])));
  await answer(sets.find((s) => s.id !== c.id).id, { status: "done", message: "Set “Gym”.", reply: { kind: "set", revisions: [1] } });
  check(n("and its answer settles it"), await until(page, "done")); await btn(page, "another");
  await clear(); await toPreview(page, "tomorrow 7 am gym", GYM); await btn(page, "set"); c = await pending("setAlarm");
  await page.evaluate(() => { const real = Date.now; window.__real = real; Date.now = () => real() + 250_000; }); await until(page, "unknown"); await page.evaluate(() => { Date.now = window.__real; });
  await answer(c.id, { status: "done", message: "Set “Gym”.", reply: { kind: "set", revisions: [1] } });
  check(n("a late answer settles it"), await until(page, "done")); await btn(page, "another");

  // Several tries of one Set: the one the phone says it set wins, whatever another try is answered.
  const giveUp = async () => { await page.evaluate(() => { window.__real ||= Date.now; Date.now = () => window.__real() + 250_000; }); await until(page, "unknown"); await page.evaluate(() => { Date.now = window.__real; }); };
  const OK = { status: "done", message: "Set “Gym”.", reply: { kind: "set", revisions: [1] } }, LATE = { status: "expired", message: "Reached the phone too late (over 3 min), so nothing was changed." };
  const twoTries = async () => {
    await clear(); await toPreview(page, "tomorrow 7 am gym", GYM); await btn(page, "set"); const first = await pending("setAlarm"); await giveUp();
    await btn(page, "set"); let second; const end = Date.now() + 9000; while (!second && Date.now() < end) { second = (await commands("setAlarm")).find((x) => x.id !== first.id); await sleep(120); }
    await until(page, "setting"); await sleep(900); return [first, second];
  };
  const again = async () => { await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote); await page.waitForSelector("#app:not([hidden])"); await sleep(1200); };
  let [one, two] = await twoTries(); await answer(one.id, OK);
  check(n("two tries: the first one's success shows"), await until(page, "done")); await answer(two.id, LATE); await sleep(900);
  check(n("two tries: the retry expiring afterwards changes nothing"), (await phase(page)) === "done" && await page.isVisible('[data-create="undo"]')); await btn(page, "another");
  [one, two] = await twoTries(); await answer(two.id, LATE);
  check(n("two tries: the retry expires first, not claimed unset"), await until(page, "unknown") && /may have set/.test(await text(page)) && !/nothing was changed/.test(await text(page)), await text(page));
  await answer(one.id, OK); check(n("two tries: then the first one's success shows"), await until(page, "done")); await btn(page, "another");
  [one, two] = await twoTries(); await answer(two.id, LATE); await until(page, "unknown"); await again();
  check(n("two tries, reload: still waiting for the first, not sent again"), (await phase(page)) === "unknown" && (await commands("setAlarm")).length === 2, await text(page));
  await answer(one.id, OK); check(n("two tries, reload: the first one's success shows"), await until(page, "done")); await btn(page, "another");
  [one, two] = await twoTries(); await again(); await until(page, "setting"); await answer(one.id, OK);
  check(n("two tries, reload while both wait: the first one's success shows"), await until(page, "done")); await btn(page, "another");
  [one, two] = await twoTries(); await answer(one.id, LATE); await sleep(900);
  check(n("two tries: the first refused, the retry still waits"), (await phase(page)) === "setting"); await answer(two.id, OK);
  check(n("two tries: and its success shows"), await until(page, "done")); await btn(page, "another");
  [one, two] = await twoTries(); await answer(two.id, LATE); await until(page, "unknown"); await answer(one.id, LATE);
  check(n("two tries, both refused: nothing set, Set offered again"), await until(page, "preview") && /nothing was changed/.test(await text(page)), await text(page)); await btn(page, "edit");
  // Third try after a refused second: the same key, and the first still counts.
  [one, two] = await twoTries(); await answer(two.id, LATE); await until(page, "unknown"); await btn(page, "set"); await sleep(1500);
  check(n("three tries: one key"), new Set((await commands("setAlarm")).map((x) => x.request.key)).size === 1 && (await commands("setAlarm")).length === 3);
  await answer(one.id, OK); check(n("three tries: the first one's success shows"), await until(page, "done")); await btn(page, "another");

  // Pressed before the phone's state has loaded: sent, not told that there is no phone.
  await clear(); await page.evaluate(() => { const st = window.__ringwiseRemote.state; st.phone = null; st.loaded = false; });
  await open(page); await page.fill("#create-text", "tea at 5 pm"); await page.press("#create-text", "Enter"); c = await pending("draftAlarm");
  check(n("pressed before the page has loaded the phone: sent"), !!c && !/No phone/.test(await text(page)), await text(page)); await btn(page, "cancel");
  await page.evaluate(() => { const st = window.__ringwiseRemote.state; st.loaded = true; }); await clear(); await page.press("#create-text", "Enter"); await sleep(500);
  check(n("no phone at all: says so, sends nothing"), /No phone has published/.test(await text(page)) && (await commands("draftAlarm")).length === 0); await publish(); await sleep(600);

  // Offline: Check and Set send nothing, then or later
  await clear(); await toPreview(page, "tomorrow 7 am gym", GYM); await ctx.setOffline(true); await btn(page, "set"); await sleep(800);
  check(n("offline Set: refused at once"), (await phase(page)) === "preview" && /offline, so nothing was sent/.test(await text(page)), await text(page));
  await btn(page, "edit"); await page.press("#create-text", "Enter"); await sleep(300);
  await ctx.setOffline(false); await sleep(5000);
  check(n("offline: nothing lands after reconnecting"), (await commands("setAlarm")).length === 0);
  // Connection lost though the browser thinks it is online; the reply comes back later.
  await clear(); await toPreview(page, "tomorrow 7 am gym", GYM);
  await page.route(/127\.0\.0\.1:8088.*(:commit|:batchGet|Write\/channel)/, (r) => r.abort());
  await btn(page, "set");
  check(n("connection cut: waits to check, no claim"), await until(page, "unsure", 70000) && !/nothing was set/.test(await text(page)), await text(page));
  await page.screenshot({ path: `${OUT}/${kind}-10-unsure.png` });
  await page.evaluate(() => { const real = Date.now; window.__real = real; Date.now = () => real() + 100_000; });
  await page.unroute(/127\.0\.0\.1:8088.*(:commit|:batchGet|Write\/channel)/);
  check(n("connection back past the limit: says nothing was set, and it isn't"), await until(page, "preview", 40000) && /never reached the server, so nothing was set/.test(await text(page)) && (await commands("setAlarm")).length === 0, await text(page));
  await page.evaluate(() => { Date.now = window.__real; });
  // A lost reply: the Set arrived, its confirmation did not.
  let cut = 0;
  await page.route(/127\.0\.0\.1:8088.*:commit/, async (r) => { if (cut++) return r.continue(); await r.fetch().catch(() => {}); r.abort(); });
  await btn(page, "set"); c = await pending("setAlarm", 20000);
  check(n("lost reply: found on the server, one Set"), !!c && await until(page, ["setting"], 40000) && (await commands("setAlarm")).length === 1 && cut >= 1, `cut=${cut} ${await text(page)}`);
  await page.unroute(/127\.0\.0\.1:8088.*:commit/);
  await sleep(1500); await answer(c.id, { status: "done", message: "Set “Gym”.", reply: { kind: "set", revisions: [1] } });
  check(n("lost reply: the phone's answer shows"), await until(page, "done", 15000)); await btn(page, "another");
  // The server refuses a late tap (this device's clock 2 min behind).
  await clear(); await toPreview(page, "tomorrow 7 am gym", GYM);
  await page.evaluate(() => { const real = Date.now; Date.now = () => real() - 120_000; document.getElementById("create-set").click(); Date.now = real; });
  check(n("a late Set is refused and never lands"), await until(page, "preview", 60000) && (await commands("setAlarm")).length === 0 && await (async () => { const end = Date.now() + 30000; while (Date.now() < end) { if (/server refused it, so nothing was set/.test(await text(page))) return true; await sleep(200); } return false; })(), await text(page));

  // Cancel while reading; its late answer changes nothing
  await btn(page, "edit"); await clear(); await page.fill("#create-text", "tea in 5 minutes"); await page.press("#create-text", "Enter"); c = await pending("draftAlarm"); await btn(page, "cancel");
  await answer(c.id, preview(GYM)); await sleep(800);
  check(n("Cancel while reading: words kept, late answer ignored"), (await phase(page)) === "idle" && await page.inputValue("#create-text") === "tea in 5 minutes");
  await page.press("#create-text", "Enter"); await sleep(200); await page.keyboard.press("Escape"); await sleep(200);
  check(n("Escape cancels reading"), (await phase(page)) === "idle");
  await page.focus("#create-text"); await page.keyboard.press("Escape"); await page.waitForTimeout(400);
  check(n("Escape closes it, focus back on the button"), await page.evaluate(() => !window.__ringwiseRemote.create.state.open && document.activeElement.id === "new-alarm"));
  // Older phone
  await publish({ appVersion: "0.2.100-dev" }); await sleep(600); await clear(); await open(page); await page.press("#create-text", "Enter"); await sleep(500);
  check(n("older Ringwise on the phone: says update, sends nothing"), /needs Ringwise 0\.2\.101/.test(await text(page)) && (await commands()).length === 0, await text(page));
  await publish();
  // Everything else still works with the panel open, and other cards' actions too
  await publish({ ringing: [{ occurrenceId: "r1", alarmId: "aR", revision: 1, scheduledAt: Date.now(), effectiveAt: Date.now(), updatedAt: Date.now(), title: "Ringing one", snoozeCount: 0 }] });
  await page.waitForSelector('[data-act="snooze"]'); await clear(); await page.click('[data-act="snooze"]');
  check(n("a ring can be snoozed while the panel is open"), !!(await pending("snooze")));
  await page.click('[data-act="skip"]'); check(n("skip still sends"), !!(await pending("skip")));
  const alertsShut = () => page.evaluate(() => document.getElementById("alerts").inert); const was = await alertsShut();
  await page.click("#bell"); await page.waitForTimeout(300); check(n("the bell still opens and closes alerts"), (await alertsShut()) !== was); await page.click("#bell");
  await publish();
  // Sign-out leaves nothing for the next account
  await clear(); await page.fill("#create-text", "secret words"); await page.click("#avatar"); await page.click("#signout"); await page.waitForSelector("#signin:not([hidden])");
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p), [other.email, password]); await page.waitForSelector("#app:not([hidden])");
  check(n("another account sees none of it"), await page.inputValue("#create-text") === "" && (await phase(page)) === "idle" && await page.evaluate(() => !localStorage.getItem("ringwiseRemote.create.x") && Object.keys(localStorage).every((k) => !k.startsWith("ringwiseRemote.create"))));
  check(n("no page errors"), errors.length === 0, errors.join(" | "));
  await ctx.close();

  // Sizes
  for (const [w, zoom] of [[275, 1], [320, 1], [360, 1], [402, 1], [412, 1], [720, 1], [1280, 1], [412, 1.5]]) {
    await clear(); await publish(); const v = await visit(browser, { width: w, zoom, tz: w === 720 ? "Asia/Kolkata" : ZONE });
    await v.page.waitForSelector("article.card"); await open(v.page); let bad = await fits(v.page);
    await v.page.screenshot({ path: `${OUT}/${kind}-size-${w}-${zoom}-open.png` });
    await toPreview(v.page, "every 2nd Saturday 9 am laundry and a very long name to see how it wraps on a narrow phone screen", [{ ...LAUNDRY[0], label: "Laundry and a very long name to see how it wraps on a narrow phone screen" }]);
    await v.page.waitForTimeout(350); bad = bad || await fits(v.page); await v.page.screenshot({ path: `${OUT}/${kind}-size-${w}-${zoom}-preview.png` });
    check(n(`nothing cut off at ${w} wide, ${zoom * 100}%`), bad === "", bad);
    if (w === 720) { const tt = await text(v.page); check(n("laptop in another zone: the phone's time and zone are shown"), /9:00\s*AM/.test(tt) && /another time zone/.test(tt), tt); }
    await v.ctx.close();
  }
  await browser.close();
}
for (const kind of process.argv.slice(2).length ? process.argv.slice(2) : ["webkit", "chromium", "firefox"]) await suite(kind);
await env.cleanup();
console.log(`\n${total - failed}/${total} passed`);
process.exit(failed ? 1 : 0);
