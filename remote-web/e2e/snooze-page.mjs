// Snooze lengths on a ringing card, in headless Chrome against the auth + Firestore emulators.
// Same setup as delete-page.mjs (serve.mjs + emulators), then: node snooze-page.mjs
import { createRequire } from "node:module"; import { spawn } from "node:child_process"; import fs from "node:fs";
const require = createRequire(new URL("../../firebase-tests/package.json", import.meta.url));
const { initializeTestEnvironment } = require("@firebase/rules-unit-testing");
const { doc, setDoc, getDocs, collection, updateDoc, deleteDoc, Timestamp } = require("firebase/firestore");
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const results = []; const check = (name, ok, detail = "") => { results.push([name, ok, detail]); console.log(`${ok ? "PASS" : "FAIL"} ${name} ${detail}`); };

const env = await initializeTestEnvironment({ projectId: "example-firebase-project", firestore: { host: "127.0.0.1", port: 8088, rules: fs.readFileSync(new URL("../../firebase/firestore.rules", import.meta.url), "utf8") } });
await env.clearFirestore();
const email = `del${Date.now()}@ringwise.test`, password = "secret123";
const signUp = await (await fetch("http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=x", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email, password, returnSecureToken: true }) })).json();
const uid = signUp.localId;
const now = Date.now(); const H = 3600_000;
const alarmA = { occurrenceId: "occA", alarmId: "alarmA", revision: 3, scheduledAt: now + 2 * H, effectiveAt: now + 2 * H, nextScheduledAt: now + 26 * H, updatedAt: now, title: "Morning meds", state: "SCHEDULED", moved: false, snoozeCount: 0 };
const alarmB = { occurrenceId: "occB", alarmId: "alarmB", revision: 1, scheduledAt: now + 5 * H, effectiveAt: now + 5 * H, nextScheduledAt: null, updatedAt: now, title: "Call the bank", state: "SCHEDULED", moved: false, snoozeCount: 0 };
const HIS = [5, 10, 15, 20, 30, 40, 50, 60, 90, 120];
const ringA = { occurrenceId: "ringA", alarmId: "alarmR1", revision: 1, scheduledAt: now - 60_000, effectiveAt: now - 60_000, updatedAt: now - 30_000, title: "Take vitamins", snoozeCount: 0 };
const ringB = { ...ringA, occurrenceId: "ringB", alarmId: "alarmR2", updatedAt: now - 20_000 };
// The phone's state; `extra` overrides fields (undefined drops one, as an older phone would).
async function publish(alarms, extra = {}) {
  const state = { schemaVersion: 1, deviceId: "dev", deviceName: "Pixel 11 Pro", appVersion: "0.2.97-dev", zoneId: "America/Chicago", battery: 80, charging: false,
    reason: "test", moveChoices: [5, 15, 30, 60], snoozeChoices: HIS, alarms, ringing: [ringA], missed: [], checks: [], publishedAt: Timestamp.now(), ...extra };
  for (const k of Object.keys(state)) if (state[k] === undefined) delete state[k];
  await env.withSecurityRulesDisabled((ctx) => setDoc(doc(ctx.firestore(), "users", uid, "remote", "state"), state));
}
async function commands() {
  let list = [];
  await env.withSecurityRulesDisabled(async (ctx) => { list = (await getDocs(collection(ctx.firestore(), "users", uid, "remoteCommands"))).docs.map((d) => ({ id: d.id, ...d.data() })); });
  return list.filter((c) => c.action !== "ping");
}
async function clearCommands() {
  await env.withSecurityRulesDisabled(async (ctx) => {
    for (const d of (await getDocs(collection(ctx.firestore(), "users", uid, "remoteCommands"))).docs) await deleteDoc(d.ref);
  });
}
async function answer(id, status, message) {
  await env.withSecurityRulesDisabled((ctx) => updateDoc(doc(ctx.firestore(), "users", uid, "remoteCommands", id), { status, message, handledAt: Timestamp.now(), handledBy: "dev" }));
}
await publish([alarmA, alarmB]);

const chrome = spawn("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome", ["--headless=new", "--remote-debugging-port=9333", `--user-data-dir=${process.env.TMPDIR || "/tmp"}/ringwise-snooze-page-chrome`, "--no-first-run", "--window-size=412,900", "about:blank"], { stdio: "ignore" });
let target; for (let i = 0; i < 40 && !target; i++) { await sleep(300); try { target = (await (await fetch("http://127.0.0.1:9333/json")).json()).find((t) => t.type === "page"); } catch {} }
const ws = new WebSocket(target.webSocketDebuggerUrl); await new Promise((r) => ws.onopen = r);
let onPaused = () => {}; let seq = 0; const waiting = new Map(); const consoleLines = [];
ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && waiting.has(m.id)) { waiting.get(m.id)(m); waiting.delete(m.id); } if (m.method === "Fetch.requestPaused") onPaused(m.params); if (m.method === "Runtime.exceptionThrown") consoleLines.push(JSON.stringify(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text)); };
const cdp = (method, params = {}) => new Promise((r) => { const id = ++seq; waiting.set(id, r); ws.send(JSON.stringify({ id, method, params })); });
const js = async (expr) => (await cdp("Runtime.evaluate", { expression: expr, awaitPromise: true, returnByValue: true })).result?.result?.value;
async function width(w) { await cdp("Emulation.setDeviceMetricsOverride", { width: w, height: 900, deviceScaleFactor: 2, mobile: w < 600 }); }
async function shot(name) { const r = await cdp("Page.captureScreenshot", { format: "png", captureBeyondViewport: true }); fs.writeFileSync(`${process.env.TMPDIR || "/tmp"}/${name}.png`, Buffer.from(r.result.data, "base64")); }
const until = async (expr, ms = 8000) => { const end = Date.now() + ms; while (Date.now() < end) { if (await js(expr)) return true; await sleep(150); } return false; };
const card = (title) => `[...document.querySelectorAll("article.card")].find((c) => c.querySelector(".title")?.textContent.includes(${JSON.stringify(title)}))`;
const click = (title, act) => js(`(${card(title)})?.querySelector('[data-act="${act}"]')?.click() ?? "missing"`);

await cdp("Runtime.enable"); await cdp("Page.enable"); await width(412);
await cdp("Page.navigate", { url: "http://127.0.0.1:8131/?emulator&wake=/wake" });
await until("!!window.__ringwiseRemote");
await js(`window.__ringwiseRemote.signIn(${JSON.stringify(email)}, ${JSON.stringify(password)}).then(() => true)`);

const ringCard = (n = 0) => `document.querySelectorAll("article.ringing")[${n}]`;
const labels = (n = 0) => js(`[...(${ringCard(n)}).querySelectorAll('[data-act="snooze"]')].map((b) => b.innerText)`);
const minutesOn = (n = 0) => js(`[...(${ringCard(n)}).querySelectorAll('[data-act="snooze"]')].map((b) => Number(b.dataset.min))`);
check("ringing card shows", await until(`!!document.querySelector("article.ringing")`));
check("all ten of his lengths, in his order", JSON.stringify(await minutesOn()) === JSON.stringify(HIS), JSON.stringify(await labels()));
check("labels read plainly", JSON.stringify(await labels()) === JSON.stringify(["5 min","10 min","15 min","20 min","30 min","40 min","50 min","1 h","1½ h","2 h"]));
check("Dismiss sits on its own row under the grid", await js(`(() => { const c = ${ringCard()}; const d = c.querySelector('[data-act="dismiss"]').getBoundingClientRect(); const last = [...c.querySelectorAll('[data-act="snooze"]')].pop().getBoundingClientRect(); return d.top >= last.bottom; })()`));
const fits = (n = 0) => js(`(() => { const c = (${ringCard(n)}).getBoundingClientRect(); return [...(${ringCard(n)}).querySelectorAll("button")].every((b) => { const r = b.getBoundingClientRect(); return r.left >= c.left && r.right <= c.right && r.width >= 44 && r.height >= 40; }) && document.documentElement.scrollWidth <= innerWidth; })()`);
for (const w of [344, 360, 412, 884, 1280]) {
  await width(w); await sleep(400);
  check(`every button fits, at least 44 px wide, no sideways scroll at ${w} px`, await fits());
  await shot(`snooze-${w}`);
}
await width(412); await sleep(300);

// Each of his ten lengths sends exactly that snooze for this ring.
for (const m of HIS) {
  await clearCommands();
  await js(`(${ringCard()}).querySelector('[data-act="snooze"][data-min="${m}"]').click(); true`);
  let sent = []; const end = Date.now() + 8000; while (Date.now() < end && !sent.length) { sent = await commands(); await sleep(200); }
  const c = sent[0] || {};
  check(`${m} min sends snooze ${m} for this ring`, sent.length === 1 && c.action === "snooze" && c.minutes === m && c.occurrenceId === "ringA" && c.expectedUpdatedAt === ringA.updatedAt, JSON.stringify({ n: sent.length, action: c.action, minutes: c.minutes, occ: c.occurrenceId }));
  if (c.id) await answer(c.id, "done", `Snoozed “Take vitamins” for ${m}.`);
  await until(`!(${ringCard()}).querySelector('[data-act="snooze"]').disabled`, 8000);
}
await shot("snooze-answered-412");

// Double tap, and two lengths tapped quickly: one command.
await clearCommands();
// Each tap finds the button on the card as it is drawn at that moment (the first tap redraws it).
const tapLive = (m) => js(`(${ringCard()}).querySelector('[data-act="snooze"][data-min="${m}"]').click(); true`);
await tapLive(15); await tapLive(15); await tapLive(30);
await sleep(1500);
check("double tap or a second length tapped right after: only the first is sent", (await commands()).length === 1 && (await commands())[0].minutes === 15, JSON.stringify((await commands()).map((c) => c.minutes)));
check("grid is off while waiting", await js(`[...(${ringCard()}).querySelectorAll("button")].every((b) => b.disabled)`));
const one = (await commands())[0]; if (one) await answer(one.id, "failed", "“Take vitamins” is still ringing: the phone did not snooze it (snooze limit reached?).");
check("a refusal from the phone (supplied by the test) shows on the card", await until(`/snooze limit/.test((${ringCard()}).querySelector(".status")?.innerText || "")`));

// Dismiss, now on its own row: first tap asks, second tap sends one dismiss for this ring.
await sleep(13000); await clearCommands();
await js(`(${ringCard()}).querySelector('[data-act="dismiss"]').click(); true`); await sleep(500);
check("first Dismiss tap asks and sends nothing", /Tap again to dismiss/.test(await js(`(${ringCard()}).querySelector('[data-act="dismiss"]').innerText`)) && (await commands()).length === 0);
await js(`(${ringCard()}).querySelector('[data-act="dismiss"]').click(); true`); await sleep(1500);
const dis = await commands();
check("second tap sends one dismiss for this ring", dis.length === 1 && dis[0].action === "dismiss" && dis[0].occurrenceId === "ringA" && dis[0].expectedUpdatedAt === ringA.updatedAt, JSON.stringify(dis.map((c) => [c.action, c.occurrenceId])));
if (dis[0]) await answer(dis[0].id, "done", "Dismissed.");

// Two ringing alarms with the same name: each grid snoozes only its own ring.
await clearCommands();
await publish([], { ringing: [ringA, ringB] });
await until(`document.querySelectorAll("article.ringing").length === 2`);
await sleep(13000); // let the last status line clear
await js(`(${ringCard(1)}).querySelector('[data-min="60"]').click(); true`);
await sleep(1500);
const two = await commands();
check("same-named second ring: the command targets only it", two.length === 1 && two[0].occurrenceId === "ringB" && two[0].minutes === 60, JSON.stringify(two.map((c) => [c.occurrenceId, c.minutes])));
if (two[0]) await answer(two[0].id, "done", "Snoozed.");

// The most Ringwise's settings allow: 12 lengths, each 1 to 180 min, including an odd one (75).
await clearCommands();
const twelve = [1, 5, 10, 15, 20, 30, 45, 60, 75, 90, 120, 180];
await publish([], { snoozeChoices: twelve }); await sleep(800);
check("twelve (settings maximum) all show; 75 reads 1 h 15 min", JSON.stringify(await minutesOn()) === JSON.stringify(twelve) && (await labels()).includes("1 h 15 min") && (await labels()).includes("3 h"), JSON.stringify(await labels()));
for (const w of [344, 412]) { await width(w); await sleep(300); check(`twelve fit at ${w} px`, await fits()); await shot(`snooze-12-${w}`); }
await width(412);

// Synthetic: the 16 the state may carry (more than settings allow), and odd lists.
await clearCommands();
const sixteen = [1, 2, 3, 5, 10, 15, 20, 25, 30, 40, 45, 60, 90, 120, 240, 720];
await publish([], { snoozeChoices: sixteen }); await sleep(800);
check("synthetic sixteen all show", JSON.stringify(await minutesOn()) === JSON.stringify(sixteen), JSON.stringify(await labels()));
for (const w of [344, 412]) { await width(w); await sleep(300); check(`synthetic sixteen fit at ${w} px`, await fits()); await shot(`snooze-16-${w}`); }
await width(412);
await publish([], { snoozeChoices: [10] }); await sleep(800);
check("one choice shows one button", JSON.stringify(await minutesOn()) === "[10]");
await publish([], { snoozeChoices: [] }); await sleep(800);
check("empty list falls back to 5 and 10", JSON.stringify(await minutesOn()) === "[5,10]");
await publish([], { snoozeChoices: undefined }); await sleep(800);
check("older state without the list falls back to 5 and 10", JSON.stringify(await minutesOn()) === "[5,10]");
await publish([], { snoozeChoices: [5, 5, 10, 0, -3, 721, "x", 30] }); await sleep(800);
check("duplicates and bad numbers dropped", JSON.stringify(await minutesOn()) === "[5,10,30]", JSON.stringify(await minutesOn()));
await publish([], { snoozeChoices: [7, 25] }); await sleep(800);
check("new lengths in the phone's next state redraw the buttons", JSON.stringify(await minutesOn()) === "[7,25]");

// Later on an upcoming alarm is still its own list and command.
await clearCommands();
const up = { occurrenceId: "occU", alarmId: "alarmU", revision: 2, scheduledAt: now + 2 * H, effectiveAt: now + 2 * H, nextScheduledAt: null, updatedAt: now, title: "Water plants", state: "SCHEDULED", moved: false, snoozeCount: 0 };
await publish([up], { ringing: [] }); await until(`!document.querySelector("article.ringing")`);
await click("Water plants", "later"); await until(`!!document.querySelector(".chips")`);
check("Later still offers the move list, not snooze lengths", JSON.stringify(await js(`[...document.querySelectorAll('.chips [data-act="move"]')].map((b) => Number(b.dataset.min))`)) === "[5,15,30,60]");
await js(`document.querySelector('.chips [data-act="move"][data-min="30"]').click(); true`); await sleep(1200);
const mv = await commands();
check("Later sends moveLater, not snooze", mv.length === 1 && mv[0].action === "moveLater" && mv[0].minutes === 30);
check("no page errors", consoleLines.length === 0, consoleLines.join(" | "));
ws.close(); chrome.kill(); await env.cleanup();
console.log(`\n${results.filter((r) => r[1]).length}/${results.length} passed`);
process.exit(results.every((r) => r[1]) ? 0 : 1);
