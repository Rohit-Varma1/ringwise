// New alarm, whole path: the real page in headless Chrome and the real app on an Android emulator
// (RemoteControlE2EHarness with a cleartext build, see docs/remote-control.md) on the Firebase emulators.
//   PLAYWRIGHT=… ANDROID=emulator-5570 node create-phone.mjs      (emulators and serve.mjs running)
import { createRequire } from "node:module"; import { spawn } from "node:child_process"; import fs from "node:fs";
const require = createRequire(new URL("../../firebase-tests/package.json", import.meta.url));
const { initializeTestEnvironment } = require("@firebase/rules-unit-testing");
const { doc, getDoc } = require("firebase/firestore");
const playwright = require(process.env.PLAYWRIGHT); const OUT = process.env.OUT || "/tmp"; const SERIAL = process.env.ANDROID;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0; const check = (name, ok, detail = "") => { if (!ok) failed++; console.log(`${ok ? "PASS" : "FAIL"} ${name} ${detail}`); };
const env = await initializeTestEnvironment({ projectId: "example-firebase-project", firestore: { host: "127.0.0.1", port: 8088, rules: fs.readFileSync(new URL("../../firebase/firestore.rules", import.meta.url), "utf8") } });
await env.clearFirestore();
const email = `e2e${Date.now()}@ringwise.test`, password = "secret123";
const { localId: uid } = await (await fetch("http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=x", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email, password, returnSecureToken: true }) })).json();
const harness = spawn("adb", ["-s", SERIAL, "shell", "am", "instrument", "-w", "-e", "remoteE2E", "true", "-e", "seconds", "110", "-e", "ringInMinutes", "60", "-e", "email", email, "-e", "password", password, "-e", "class", "com.rohitvarma.ringwise.mobile.remote.RemoteControlE2EHarness", "com.rohitvarma.ringwise.test/androidx.test.runner.AndroidJUnitRunner"], { stdio: ["ignore", "inherit", "inherit"] });
const ended = new Promise((r) => harness.on("exit", r));
let st; const read = async () => { await env.withSecurityRulesDisabled(async (c) => { st = (await getDoc(doc(c.firestore(), "users", uid, "remote", "state"))).data(); }); return st; };
for (let i = 0; i < 60 && !(await read()); i++) await sleep(1000);
check("the app published on the emulators", !!st, st?.appVersion);
const browser = await playwright.chromium.launch(); const ctx = await browser.newContext({ viewport: { width: 412, height: 900 }, deviceScaleFactor: 2, locale: "en-US" }); const page = await ctx.newPage();
await page.goto("http://127.0.0.1:8131/?emulator&wake=/wake"); await page.waitForFunction(() => !!window.__ringwiseRemote);
await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [email, password]); await page.waitForSelector("article.card", { timeout: 30000 });
const phase = () => page.evaluate(() => window.__ringwiseRemote.create.state.phase);
const until = async (want, ms = 25000) => { const end = Date.now() + ms; while (Date.now() < end) { if ([].concat(want).includes(await phase())) return true; await sleep(150); } return false; };
const text = () => page.evaluate(() => document.getElementById("create").innerText.replace(/\s+/g, " "));
const listed = async (title, n = 1, ms = 15000) => { const end = Date.now() + ms; while (Date.now() < end) { if ((await read()).alarms.filter((a) => a.title === title).length === n) return true; await sleep(300); } return false; };
await page.click("#new-alarm");
const say = async (words) => { await page.fill("#create-text", words); await page.keyboard.press("Enter"); await sleep(300); };
for (const [words, title, expect] of [["tomorrow 7 am gym", "Gym", /7:00\s*AM Gym .*once/], ["in 45 minutes check the oven", "Check the oven", /Check the oven .*once/], ["every Monday 8 pm take out trash", "Take out trash", /8:00\s*PM Take out trash Mon.*Weekly · Mon then Mon/]]) {
  await say(words); check(`"${words}" is read by the app`, await until("preview") && expect.test(await text()), await text());
  check("  nothing set by looking", !(await read()).alarms.some((a) => a.title === title));
  const t0 = Date.now(); await page.click("#create-set"); check("  set", await until("done"), `${Date.now() - t0} ms`);
  check("  in the phone's next alarms once", await listed(title, 1, 6000) || (title === "Take out trash" && st.alarms.length >= 12), st.alarms.some((a) => a.title === title) ? "" : `(beyond the ${st.alarms.length} rings the page lists)`);
  if (title === "Gym") await page.screenshot({ path: `${OUT}/phone-done.png` });
  await page.click('[data-create="undo"]'); check("  undone, gone from the phone", await until("idle") && await listed(title, 0), await text());
}
await say("gym tomorrow 6:30"); check("AM or PM asked by the app", await until("ask") && /6:30 AM or PM\?/.test(await text()), await text());
await page.click('[data-pick="PM"]'); check("answered", await until("preview") && /6:30\s*PM Gym/.test(await text()), await text());
await page.click('[data-create="edit"]');
await say("every 2nd Saturday 9 am laundry"); await until(["preview", "ask", "idle"]); console.log("INFO every 2nd Saturday ->", await phase(), await text());
await page.screenshot({ path: `${OUT}/phone-2ndsat.png` });
if (await phase() !== "idle") await page.click('[data-create="edit"]');
await say("tomorrow 11 am and 6 pm call mom"); check("two alarms", await until("preview") && /Set 2 alarms/.test(await text()), await text());
await page.click("#create-set"); check("  both set", await until("done") && await listed("Call mom", 2));
await page.click('[data-create="undo"]'); check("  both undone", await until("idle") && await listed("Call mom", 0));
await say("banana"); await until(["ask", "idle"]); console.log("INFO banana ->", await phase(), await text());
await browser.close(); await ended; await env.cleanup();
console.log(failed ? `${failed} FAILED` : "all passed"); process.exit(failed ? 1 : 0);
