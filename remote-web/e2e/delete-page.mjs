// Delete on the remote page, in headless Chrome against the auth + Firestore emulators.
// Run from remote-web/e2e (Java from Android Studio on PATH, firebase from firebase-tests):
//   node serve.mjs ../public &   # page + stand-in /wake on 127.0.0.1:8131
//   firebase --config firebase.json --project example-firebase-project emulators:start --only auth,firestore &
//   node delete-page.mjs                 # screenshots go to $TMPDIR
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
async function publish(alarms) {
  await env.withSecurityRulesDisabled((ctx) => setDoc(doc(ctx.firestore(), "users", uid, "remote", "state"), {
    schemaVersion: 1, deviceId: "dev", deviceName: "Pixel 11 Pro", appVersion: "0.2.95-dev", zoneId: "America/Chicago", battery: 80, charging: false,
    reason: "test", moveChoices: [5, 15, 30, 60], snoozeChoices: [5, 10], alarms, ringing: [], missed: [], checks: [], publishedAt: Timestamp.now() }));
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

const chrome = spawn("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome", ["--headless=new", "--remote-debugging-port=9333", `--user-data-dir=${process.env.TMPDIR || "/tmp"}/ringwise-delete-page-chrome`, "--no-first-run", "--window-size=412,900", "about:blank"], { stdio: "ignore" });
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
check("cards show with a Delete button", await until(`document.querySelectorAll('article.card [data-act="askDelete"]').length === 2`));
await shot("1-list-412");

await click("Morning meds", "askDelete");
check("Delete opens the question, not a command", await until(`!!document.querySelector(".ask-delete")`) && (await commands()).length === 0);
const askText = await js(`document.querySelector(".ask-delete").innerText`);
check("repeating alarm says every repeat", /Delete “Morning meds”\?/.test(askText) && /every repeat/.test(askText), JSON.stringify(askText));
check("Cancel has focus", await js(`document.activeElement?.dataset.act === "cancelDelete"`));
await shot("2-ask-repeating-412");
await click("Morning meds", "cancelDelete");
check("Cancel closes it and sends nothing", await until(`!document.querySelector(".ask-delete")`) && (await commands()).length === 0);

await click("Morning meds", "askDelete"); await until(`!!document.querySelector(".ask-delete")`);
await js(`document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" }))`);
check("Escape closes it and sends nothing", await until(`!document.querySelector(".ask-delete")`) && (await commands()).length === 0);

await click("Morning meds", "askDelete"); await until(`!!document.querySelector(".ask-delete")`);
await click("Morning meds", "later");
check("Later closes the question", await until(`!document.querySelector(".ask-delete") && !!document.querySelector(".chips")`));
await click("Morning meds", "askDelete");
check("Delete closes Later", await until(`!!document.querySelector(".ask-delete") && !document.querySelector(".chips")`));

// Edited on the phone while the question is open: the question closes, nothing is sent.
await publish([{ ...alarmA, revision: 4 }, alarmB]);
check("edit on the phone closes an open question", await until(`!document.querySelector(".ask-delete")`) && (await commands()).length === 0);
// What Rohit can do after an edit with the same time: one tap on Delete asks about the new version.
await publish([alarmA, alarmB]); await sleep(500);
await click("Morning meds", "askDelete");
check("question opens again on the restored alarm", await until(`!!document.querySelector(".ask-delete")`));
await publish([{ ...alarmA, revision: 5 }, alarmB]);
check("edit closes it", await until(`!document.querySelector(".ask-delete")`));
await click("Morning meds", "askDelete");
check("one tap after an edit opens the question", await until(`!!document.querySelector(".ask-delete")`, 3000));
check("and it is about the new revision", await js(`window.__ringwiseRemote.state.confirmDelete?.revision === 5`));
await click("Morning meds", "cancelDelete"); await until(`!document.querySelector(".ask-delete")`);
check("nothing sent so far", (await commands()).length === 0);

// Connection trouble while confirming. The server refuses a delete reaching it over 60 s after the tap.
const statusOf = (title) => js(`(${card(title)})?.querySelector(".status")?.innerText || ""`);
const online = (on) => cdp("Network.emulateNetworkConditions", { offline: !on, latency: 0, downloadThroughput: -1, uploadThroughput: -1 });
const forAlarm = async (alarmId) => (await commands()).filter((x) => x.alarmId === alarmId);
const question = `!!document.querySelector(".ask-delete")`;
const alarmC = { ...alarmB, occurrenceId: "occC", alarmId: "alarmC", title: "Water plants", scheduledAt: now + 6 * H, effectiveAt: now + 6 * H };
const alarmD = { ...alarmB, occurrenceId: "occD", alarmId: "alarmD", title: "Book dentist", scheduledAt: now + 7 * H, effectiveAt: now + 7 * H };
await publish([{ ...alarmA, revision: 5 }, alarmB, alarmC, alarmD]);
await until(`document.querySelectorAll("article.card").length === 4`);
await cdp("Network.enable");

// 1. Late: this device's clock 2 min behind stands in for a retry that reaches the server after the limit.
await click("Call the bank", "askDelete"); await until(question);
await js(`(() => { const real = Date.now; Date.now = () => real() - 120000; (${card("Call the bank")}).querySelector('[data-act="delete"]').click(); Date.now = real; return true; })()`);
check("late delete: server refuses, page checks and says nothing was deleted",
  await until(`/server refused it, so nothing was deleted/.test((${card("Call the bank")})?.querySelector(".status")?.innerText || "")`, 30000), JSON.stringify(await statusOf("Call the bank")));
check("late delete never lands", (await forAlarm("alarmB")).length === 0);

// 2. A short drop (1.5 s) while confirming: the transaction's retry gets through and the page follows it.
await click("Water plants", "askDelete"); await until(question);
await online(false); await click("Water plants", "delete"); await sleep(1500); await online(true);
const shortDropLanded = await (async () => { const end = Date.now() + 30000; while (Date.now() < end) { if ((await forAlarm("alarmC")).length) return true; await sleep(300); } return false; })();
check("short drop: the delete lands once", shortDropLanded && (await forAlarm("alarmC")).length === 1);
check("short drop: the page waits for the phone, not failed", await until(`/waiting for the phone's answer|Waking the phone|Sending/.test((${card("Water plants")})?.querySelector(".status")?.innerText || "")`, 15000), JSON.stringify(await statusOf("Water plants")));
await answer((await forAlarm("alarmC"))[0].id, "done", "Deleted “Water plants” permanently.");
check("short drop: the phone's answer shows", await until(`/permanently/.test((${card("Water plants")})?.querySelector(".status")?.innerText || "")`));

// 3. Lost reply: the server takes the delete but its answer never reaches the browser.
await click("Book dentist", "askDelete"); await until(question);
let dropped = 0;
onPaused = (params) => {
  if (!dropped++) cdp("Fetch.failRequest", { requestId: params.requestId, errorReason: "ConnectionReset" });
  else cdp("Fetch.continueRequest", { requestId: params.requestId });
};
await cdp("Fetch.enable", { patterns: [{ urlPattern: "*:commit*", requestStage: "Response" }] });
await click("Book dentist", "delete");
await (async () => { const end = Date.now() + 20000; while (Date.now() < end && !dropped) await sleep(200); })();
check("lost reply: a commit reply was dropped", dropped >= 1, `dropped=${dropped}`);
check("lost reply: the page finds it on the server and waits for the phone",
  await until(`/waiting for the phone's answer|Waking the phone|It did reach the server/.test((${card("Book dentist")})?.querySelector(".status")?.innerText || "")`, 30000), JSON.stringify(await statusOf("Book dentist")));
await cdp("Fetch.disable");
const dentist = await forAlarm("alarmD");
check("lost reply: exactly one delete on the server", dentist.length === 1, `count=${dentist.length}`);
if (dentist[0]) await answer(dentist[0].id, "done", "Deleted “Book dentist” permanently.");
check("lost reply: the phone's answer shows", await until(`/permanently/.test((${card("Book dentist")})?.querySelector(".status")?.innerText || "")`));

// 4. Offline for good while confirming: never claims either way while it can't check, then says
//    nothing was deleted once the server is reachable and the limit has passed. Never lands later.
await until(`!(${card("Call the bank")})?.querySelector(".status")`, 20000);
await click("Call the bank", "askDelete"); await until(question);
await online(false); await click("Call the bank", "delete");
check("offline: page says it is waiting to check, not that nothing was sent",
  await until(`/Waiting for the connection to check|Checking whether it did/.test((${card("Call the bank")})?.querySelector(".status")?.innerText || "")`, 60000), JSON.stringify(await statusOf("Call the bank")));
await sleep(20000);
check("offline: still no claim after 20 s offline", !/nothing was deleted|reach the server\./.test(await statusOf("Call the bank")), JSON.stringify(await statusOf("Call the bank")));
// Over 10 min offline (the page's clock pushed 11 min ahead): it says the outcome is unknown and to
// check the phone, and keeps checking, so a connection coming back later still settles it.
await js(`(() => { const real = Date.now; Date.now = () => real() + 660000; return true; })()`);
check("over 10 min offline: says unknown, check the alarm on the phone",
  await until(`/not known whether this was sent. Check the alarm on the phone/.test((${card("Call the bank")})?.querySelector(".status")?.innerText || "")`, 15000), JSON.stringify(await statusOf("Call the bank")));
await online(true);
check("back online after that: says it never reached the server",
  await until(`/never reached the server, so nothing was deleted/.test((${card("Call the bank")})?.querySelector(".status")?.innerText || "")`, 60000), JSON.stringify(await statusOf("Call the bank")));
await js(`(() => { const real = Date.now; Date.now = () => real() - 660000; return true; })()`);
check("back online: the offline delete never lands", (await forAlarm("alarmB")).length === 0);
await until(`!(${card("Call the bank")})?.querySelector(".status")`, 20000);
await clearCommands();
await publish([{ ...alarmA, revision: 5 }, alarmB]);
await until(`document.querySelectorAll("article.card").length === 2`);

await click("Call the bank", "askDelete"); await until(`!!document.querySelector(".ask-delete")`);
const askB = await js(`document.querySelector(".ask-delete").innerText`);
check("one-time alarm does not mention repeats", /This removes the alarm\./.test(askB) && !/repeat/.test(askB), JSON.stringify(askB));
await width(1280); await sleep(300); await shot("3-ask-onetime-1280"); await width(412); await sleep(300);
await shot("3b-ask-onetime-412");
await js(`window.__btn = (${card("Call the bank")}).querySelector('[data-act="delete"]'); window.__btn.click(); window.__btn.click(); true`);
await sleep(1200);
let sent = await commands();
check("double tap sends one delete command", sent.length === 1, JSON.stringify(sent.map((c) => c.action)));
const c = sent[0] || {};
check("command names the alarm and revision shown", c.action === "delete" && c.alarmId === "alarmB" && c.revision === 1 && c.scheduledAt === alarmB.scheduledAt && c.status === "pending" && c.title === "Call the bank", JSON.stringify({ action: c.action, alarmId: c.alarmId, revision: c.revision }));
const pendingText = await js(`(${card("Call the bank")}).querySelector(".status")?.innerText`);
check("card waits for the phone", /waiting for the phone's answer|Waking/.test(pendingText || ""), JSON.stringify(pendingText));
check("card's buttons are off while waiting", await js(`[...(${card("Call the bank")}).querySelectorAll(".actions button")].every((b) => b.disabled)`));
await shot("4-waiting-412");
await answer(c.id, "done", "Deleted “Call the bank” permanently.");
check("phone's answer shows", await until(`document.getElementById("toast").textContent.includes("Deleted “Call the bank” permanently.") && /permanently/.test((${card("Call the bank")})?.querySelector(".status")?.innerText || "")`));
await shot("5-done-412");
await publish([{ ...alarmA, revision: 5 }]);
check("card goes when the phone republishes", await until(`!(${card("Call the bank")})`));

// A refusal from the phone (edited since / ringing) shows as a failure on the card.
await click("Morning meds", "askDelete"); await until(`!!document.querySelector(".ask-delete")`);
await click("Morning meds", "delete"); await sleep(1000);
sent = (await commands()).filter((x) => x.alarmId === "alarmA");
check("delete for the repeating alarm sent with its new revision", sent.length === 1 && sent[0].revision === 5);
await answer(sent[0].id, "failed", "“Morning meds” was changed on the phone since the page loaded, so it was not deleted.");
check("refusal shows on the card and the card stays", await until(`/was not deleted/.test((${card("Morning meds")})?.querySelector(".status")?.innerText || "")`));
await shot("6-refused-412");
// A moved alarm: Skip, Later, Normal time and Delete on one card at phone width.
await publish([{ ...alarmA, revision: 5, moved: true, effectiveAt: alarmA.effectiveAt + 30 * 60_000 }]);
check("moved card shows Normal time and Delete", await until(`!!(${card("Morning meds")})?.querySelector('[data-act="restore"]') && !!(${card("Morning meds")})?.querySelector('[data-act="askDelete"]')`));
check("four buttons fit inside the card", await js(`(() => { const c = (${card("Morning meds")}).getBoundingClientRect(); return [...(${card("Morning meds")}).querySelectorAll(".actions button")].every((b) => { const r = b.getBoundingClientRect(); return r.left >= c.left && r.right <= c.right; }); })()`));
await shot("7-moved-four-buttons-412");
check("footer no longer promises nothing changes", await js(`/check the alarm before trying again/.test(document.querySelector(".foot").innerText) && !/nothing is changed/.test(document.querySelector(".foot").innerText)`));
check("no page errors", consoleLines.length === 0, consoleLines.join(" | "));
ws.close(); chrome.kill(); await env.cleanup();
console.log(`\n${results.filter((r) => r[1]).length}/${results.length} passed`);
process.exit(results.every((r) => r[1]) ? 0 : 1);
