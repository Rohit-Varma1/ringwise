// Appearance themes on the real page, in headless WebKit, Chrome and Firefox against the auth + Firestore
// emulators. Same setup as create-page.mjs (serve.mjs + emulators), then:
//   PLAYWRIGHT=<folder of an installed playwright> OUT=<folder for pictures> node theme-page.mjs [webkit chromium firefox]
import { createRequire } from "node:module"; import fs from "node:fs";
const require = createRequire(new URL("../../firebase-tests/package.json", import.meta.url));
const { initializeTestEnvironment } = require("@firebase/rules-unit-testing");
const { doc, setDoc, getDocs, deleteDoc, updateDoc, collection, Timestamp } = require("firebase/firestore");
const playwright = require(process.env.PLAYWRIGHT);
const OUT = process.env.OUT || process.env.TMPDIR || "/tmp";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0, total = 0;
const check = (name, ok, detail = "") => { total++; if (!ok) failed++; console.log(`${ok ? "PASS" : "FAIL"} ${name} ${ok ? "" : detail}`); };
const env = await initializeTestEnvironment({ projectId: "example-firebase-project", firestore: { host: "127.0.0.1", port: 8088, rules: fs.readFileSync(new URL("../../firebase/firestore.rules", import.meta.url), "utf8") } });
await env.clearFirestore();
const password = "secret123", H = 3600_000, M = 60_000, ZONE = "America/Chicago";
const email = `theme${Date.now()}@ringwise.test`;
const uid = (await (await fetch("http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=x", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email, password, returnSecureToken: true }) })).json()).localId;
const now = Date.now();
const alarm = (id, at, title, extra = {}) => ({ occurrenceId: `o${id}`, alarmId: `a${id}`, revision: 1, scheduledAt: at, effectiveAt: at, nextScheduledAt: at + 24 * H, updatedAt: now, title, state: "SCHEDULED", moved: false, snoozeCount: 0, ...extra });
const STATE = {
  schemaVersion: 1, deviceId: "dev", deviceName: "Pixel 11 Pro", appVersion: "0.2.101-dev", zoneId: ZONE, battery: 82, charging: false, reason: "t",
  moveChoices: [5, 15, 30, 60], snoozeChoices: [5, 10, 15, 30, 60, 120],
  alarms: [
    alarm("A", now + 90 * M, "Apply lotion at night", { moved: true, scheduledAt: now }),
    alarm("B", now + 11 * H, "Wake up now"),
    alarm("C", now + 25 * H, "Pick up package from mailbox", { nextScheduledAt: null, snoozeCount: 1, moved: true, scheduledAt: now + 24 * H }),
  ],
  ringing: [{ occurrenceId: "ring1", alarmId: "aR", revision: 1, scheduledAt: now - M, effectiveAt: now - M, updatedAt: now, title: "Go for haircut appointment", snoozeCount: 0 }],
  checks: [{ occurrenceId: "chk1", alarmId: "aK", revision: 1, scheduledAt: now - 15 * M, effectiveAt: now - 15 * M, updatedAt: now, title: "Pick up package from mailbox", dueAt: now + 5 * M }],
  missed: [{ occurrenceId: "mis1", alarmId: "aM", revision: 1, scheduledAt: now - 3 * H, effectiveAt: now - 3 * H, updatedAt: now, title: "Water the plants" }],
};
const publish = (extra = {}) => env.withSecurityRulesDisabled((ctx) => setDoc(doc(ctx.firestore(), "users", uid, "remote", "state"), { ...STATE, publishedAt: Timestamp.now(), ...extra }));
async function pendingDraft(ms = 9000) { const end = Date.now() + ms; while (Date.now() < end) { let found = null; await env.withSecurityRulesDisabled(async (ctx) => { found = (await getDocs(collection(ctx.firestore(), "users", uid, "remoteCommands"))).docs.find((d) => d.data().action === "draftAlarm" && d.data().status === "pending"); }); if (found) return found.id; await sleep(120); } return null; }
const answer = (id, data) => env.withSecurityRulesDisabled((ctx) => updateDoc(doc(ctx.firestore(), "users", uid, "remoteCommands", id), { handledBy: "dev", handledAt: Timestamp.now(), ...data }));
// Worst-case contrast of an element's text against what is behind it: every gradient stop of every
// see-through layer down to the first solid one is tried, and the lowest ratio is returned.
const contrast = (page, selector) => page.evaluate((sel) => {
  const el = document.querySelector(sel); if (!el) return -1;
  const rgba = (t) => { const m = t.match(/rgba?\(([^)]+)\)/); if (!m) return null; const v = m[1].split(/[ ,\/]+/).filter(Boolean).map(Number); return [v[0], v[1], v[2], v.length > 3 ? v[3] : 1]; };
  const all = (t) => (t.match(/rgba?\([^)]+\)/g) || []).map(rgba);
  const layers = [];
  for (let e = el; e; e = e.parentElement) {
    const cs = getComputedStyle(e); const options = [];
    const color = rgba(cs.backgroundColor); if (color && color[3] > 0) options.push(color);
    const stops = all(cs.backgroundImage); if (stops.length) options.push(...stops);
    if (!options.length) continue;
    layers.push(options);
    if (options.every((o) => o[3] >= 1)) break;
  }
  layers.push([[0, 0, 0, 1]]);
  const over = (top, under) => top.slice(0, 3).map((c, i) => c * top[3] + under[i] * (1 - top[3])).concat(1);
  let backs = [[0, 0, 0, 1]];
  for (const options of layers.reverse()) backs = backs.flatMap((b) => options.map((o) => over(o, b)));
  const lum = (c) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(c[0]) + 0.7152 * f(c[1]) + 0.0722 * f(c[2]); };
  const text = rgba(getComputedStyle(el).color);
  return Math.min(...backs.map((b) => { const t = over(text, b); const a = lum(t), c = lum(b); return (Math.max(a, c) + 0.05) / (Math.min(a, c) + 0.05); }));
}, selector);
async function commands() { let list = []; await env.withSecurityRulesDisabled(async (ctx) => { list = (await getDocs(collection(ctx.firestore(), "users", uid, "remoteCommands"))).docs.map((d) => d.data()); }); return list.filter((c) => c.action !== "ping"); }
const clear = () => env.withSecurityRulesDisabled(async (ctx) => { for (const d of (await getDocs(collection(ctx.firestore(), "users", uid, "remoteCommands"))).docs) await deleteDoc(d.ref); });
const THEMES = ["classic", "graphite", "dusk", "dusk-sans"];
const BARS = { classic: "#06070B", enamel: "#2E1835", graphite: "#1B1C1E", dusk: "#1C1C36", "dusk-sans": "#1C1C36" };

async function newPage(ctx, { blockStorage = false, signIn = true } = {}) {
  const page = await ctx.newPage(); const errors = [];
  page.on("pageerror", (e) => { if (!/8088|access control/i.test(String(e))) errors.push(String(e)); });
  await page.addInitScript(() => { const registration = { active: null }; Object.defineProperty(navigator, "serviceWorker", { configurable: true, value: { ready: Promise.resolve(registration), register: async () => registration, addEventListener() {} } }); });
  if (blockStorage) await page.addInitScript(() => { Object.defineProperty(window, "localStorage", { configurable: true, get() { throw new DOMException("blocked", "SecurityError"); } }); });
  await page.goto("http://127.0.0.1:8131/?emulator&wake=/wake");
  await page.waitForFunction(() => !!window.__ringwiseRemote);
  if (signIn) {
    await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [email, password]);
    await page.waitForSelector("article.card");
  }
  return { page, errors };
}
const look = (page) => page.evaluate(() => ({ theme: document.documentElement.getAttribute("data-theme"), variant: document.documentElement.getAttribute("data-variant"), bar: document.querySelector('meta[name="theme-color"]').content, checked: [...document.querySelectorAll("[data-theme-pick]")].filter((b) => b.getAttribute("aria-checked") === "true").map((b) => b.dataset.themePick), stored: (() => { try { return localStorage.getItem("ringwise-theme"); } catch { return "blocked"; } })() }));
const want = (id) => ({ classic: [null, null], enamel: ["enamel", null], graphite: ["graphite", null], dusk: ["dusk", null], "dusk-sans": ["dusk", "sans"] })[id];
const openMenu = async (page) => { if (await page.evaluate(() => document.getElementById("menu").hidden)) await page.click("#avatar"); };
const pick = async (page, id) => { await openMenu(page); await page.click(`[data-theme-pick="${id}"]`); };
const overflow = (page) => page.evaluate(() => { // inside a box that cuts off its overflow (a long title ends in …), nothing shows past it
  const clipped = (e) => { for (let p = e.parentElement; p; p = p.parentElement) if (getComputedStyle(p).overflowX !== "visible") { const r = p.getBoundingClientRect(); return r.right <= document.documentElement.clientWidth + 1; } return false; };
  const w = document.documentElement.clientWidth; const bad = [...document.querySelectorAll("#app *")].filter((e) => { const r = e.getBoundingClientRect(); return r.width && r.height && (r.right > w + 1 || r.left < -1) && !e.closest(".ambient") && !clipped(e); }); return document.documentElement.scrollWidth <= w + 1 && !bad.length ? "" : bad.slice(0, 5).map((e) => e.id || e.className).join(",") + " sw" + document.documentElement.scrollWidth + "/" + w; });

async function suite(kind) {
  const n = (s) => `${kind}: ${s}`;
  const browser = await playwright[kind].launch(); await clear(); await publish();
  const ctx = await browser.newContext({ viewport: { width: 412, height: 900 }, deviceScaleFactor: 2, timezoneId: ZONE, locale: "en-US" });
  let { page, errors } = await newPage(ctx);

  // First visit: Classic, nothing stored, theme picked before the body (script in <head>, not deferred).
  let l = await look(page);
  check(n("first visit is Classic with today's bar colour"), l.theme === null && l.bar === BARS.classic && l.stored === null, JSON.stringify(l));
  check(n("theme script runs in <head> before the page draws"), await page.evaluate(() => { const s = [...document.head.querySelectorAll("script")].find((x) => /theme\.js/.test(x.src)); return !!s && !s.async && !s.defer && s.type !== "module"; }));
  await openMenu(page);
  const names = await page.evaluate(() => [...document.querySelectorAll("[data-theme-pick]")].map((b) => b.textContent.trim()));
  check(n("menu lists the four themes, Classic ticked"), JSON.stringify(names) === JSON.stringify(["Classic", "Graphite", "Dusk", "Dusk sans"]) && JSON.stringify((await look(page)).checked) === '["classic"]', JSON.stringify(names));
  await page.screenshot({ path: `${OUT}/${kind}-menu-classic.png` });

  // Switching changes the look in place: the same card elements stay, nothing is sent.
  await page.evaluate(() => { window.__card = document.querySelector("article.card"); });
  for (const id of THEMES) {
    await pick(page, id);
    l = await look(page);
    const [t, v] = want(id);
    check(n(`${id}: page, bar colour, tick and saved choice`), l.theme === t && l.variant === v && l.bar === BARS[id] && JSON.stringify(l.checked) === JSON.stringify([id]) && l.stored === (id === "classic" ? null : id), JSON.stringify(l));
    check(n(`${id}: menu stays open while choosing`), await page.evaluate(() => !document.getElementById("menu").hidden));
  }
  check(n("switching redraws nothing (same card element)"), await page.evaluate(() => window.__card.isConnected && window.__card === document.querySelector("article.card")));
  check(n("switching sends nothing to the phone"), (await commands()).length === 0);
  await page.mouse.click(5, 880);
  check(n("click outside closes the menu"), await page.evaluate(() => document.getElementById("menu").hidden));

  // Mid-work: a typed alarm and the Dismiss question survive a switch.
  await page.click("#new-alarm"); await page.waitForTimeout(350);
  await page.fill("#create-text", "tomorrow 7 am gym");
  await page.click('[data-act="dismiss"]');
  check(n("Dismiss asks for a second tap"), (await page.textContent('[data-act="dismiss"]')).includes("Tap again"));
  await pick(page, "graphite"); await pick(page, "dusk");
  check(n("typed alarm kept across a switch"), (await page.inputValue("#create-text")) === "tomorrow 7 am gym" && await page.evaluate(() => window.__ringwiseRemote.create.state.open));
  check(n("Dismiss question kept across a switch"), (await page.textContent('[data-act="dismiss"]')).includes("Tap again"));
  check(n("still nothing sent"), (await commands()).length === 0);

  // Keyboard: Escape closes the menu (focus back on its button) and leaves New alarm open; Enter picks.
  await openMenu(page);
  await page.focus('[data-theme-pick="dusk"]'); await page.keyboard.press("Enter");
  check(n("Enter on a theme picks it"), (await look(page)).theme === "dusk");
  await page.keyboard.press("Escape");
  check(n("Escape closes the menu, focus on its button"), await page.evaluate(() => document.getElementById("menu").hidden && document.activeElement?.id === "avatar"));
  check(n("that Escape left New alarm open"), await page.evaluate(() => window.__ringwiseRemote.create.state.open));
  await page.keyboard.press("Enter"); await page.keyboard.press("Tab");
  // Safari's Tab skips buttons unless its "Press Tab to highlight each item" is on (Option-Tab):
  // there, focus the next theme the way Option-Tab would and check the ring the same way.
  if (kind === "webkit") await page.focus('[data-theme-pick="dusk-sans"]');
  check(n("keyboard focus on a theme shows a ring"), await page.evaluate(() => !!document.activeElement?.dataset.themePick && getComputedStyle(document.activeElement).outlineStyle !== "none"), await page.evaluate(() => document.activeElement?.outerHTML.slice(0, 80)));
  await page.keyboard.press("Escape");

  // Reload and a second tab keep it; a change in one tab reaches the other.
  await pick(page, "dusk-sans");
  await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote);
  l = await look(page);
  check(n("reload keeps Dusk sans"), l.theme === "dusk" && l.variant === "sans" && l.bar === BARS["dusk-sans"], JSON.stringify(l));
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [email, password]); await page.waitForSelector("article.card");
  const two = await newPage(ctx);
  check(n("a new tab opens in the same theme"), (await look(two.page)).variant === "sans");
  await pick(two.page, "graphite");
  await sleep(400);
  check(n("the first tab follows the other tab's change"), (await look(page)).theme === "graphite");
  await two.page.close();

  // Sign out and back in: the choice belongs to the browser, so it stays.
  await openMenu(page); await page.click("#signout");
  await page.waitForSelector("#signin:not([hidden])");
  check(n("sign-in page keeps the theme"), (await look(page)).theme === "graphite");
  await page.screenshot({ path: `${OUT}/${kind}-signin-graphite.png` });
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [email, password]); await page.waitForSelector("article.card");
  check(n("signed in again, still Graphite"), (await look(page)).theme === "graphite");

  // A saved value this page does not know, and storage that is blocked: Classic, no errors.
  await page.evaluate(() => localStorage.setItem("ringwise-theme", "bookcloth"));
  await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote);
  check(n("unknown saved theme falls back to Classic"), (await look(page)).theme === null);
  await page.evaluate(() => localStorage.setItem("ringwise-theme", "enamel"));
  await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote);
  check(n("Enamel (built, not offered) saved: Classic"), (await look(page)).theme === null);
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [email, password]); await page.waitForSelector("article.card");
  const blocked = await newPage(ctx, { blockStorage: true });
  check(n("blocked storage opens in Classic"), (await look(blocked.page)).theme === null);
  await pick(blocked.page, "graphite");
  check(n("blocked storage still switches for this visit"), (await look(blocked.page)).theme === "graphite");
  check(n("blocked storage: no page errors"), !blocked.errors.length, blocked.errors.join(" | "));
  await blocked.page.close();
  await pick(page, "classic");
  check(n("back to Classic clears the saved choice"), (await look(page)).stored === null && (await look(page)).theme === null);
  check(n("no page errors"), !errors.length, errors.join(" | "));

  // A phone reply arriving while Appearance is open keeps focus in the menu (review 2026-12-01: it
  // moved to Set underneath, where Enter would set the alarm).
  await page.click("#new-alarm"); await page.waitForTimeout(350);
  await page.fill("#create-text", "tomorrow 7 am gym"); await page.press("#create-text", "Enter");
  const draftId = await pendingDraft();
  await openMenu(page); await page.focus('[data-theme-pick="dusk"]');
  await answer(draftId, { status: "done", message: "ok", reply: { kind: "preview", readAt: Date.now(), zone: ZONE, fingerprint: "f".repeat(64), items: [{ label: "Gym", repeat: "", rings: [Date.now() + 12 * H] }] } });
  await page.waitForFunction(() => window.__ringwiseRemote.create.state.phase === "preview"); await page.waitForTimeout(300);
  check(n("a reply during Appearance leaves focus in the menu"), await page.evaluate(() => document.activeElement?.dataset.themePick === "dusk" && !document.getElementById("menu").hidden), await page.evaluate(() => document.activeElement?.outerHTML.slice(0, 80)));
  await page.keyboard.press("Enter");
  check(n("Enter there picks the theme and sets nothing"), (await look(page)).theme === "dusk" && !(await commands()).some((c) => c.action === "setAlarm"));
  await page.keyboard.press("Escape");
  await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote);
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [email, password]); await page.waitForSelector("article.card");
  await clear();

  // Text on coloured buttons and the Later time stay readable (4.5:1), also under the mouse.
  for (const id of THEMES.slice(1)) {
    await pick(page, id); await page.mouse.click(5, 880); await page.waitForTimeout(400); // buttons fade .15 s
    const first = page.locator("#content .section:last-child article.card").first();
    if (!(await first.locator(".chips").count())) await first.locator('[data-act="later"]').click();
    const worst = {};
    worst.yes = await contrast(page, '[data-act="confirmAwake"]');
    await page.hover('[data-act="confirmAwake"]'); await page.waitForTimeout(300); worst.yesHover = await contrast(page, '[data-act="confirmAwake"]');
    worst.done = await contrast(page, '[data-act="done"]');
    worst.dismiss = await contrast(page, '[data-act="dismiss"]');
    await page.hover('[data-act="dismiss"]'); await page.waitForTimeout(300); worst.dismissHover = await contrast(page, '[data-act="dismiss"]');
    worst.laterTime = await contrast(page, "#content .section:last-child article.card .chip .to");
    worst.laterTimeDark = await contrast(page, "#content .section:last-child article.card ~ article.card .actions .btn");
    await page.mouse.move(5, 880);
    const low = Object.entries(worst).filter(([, v]) => v < 4.5);
    check(n(`${id}: button text and Later time at least 4.5:1`), !low.length, JSON.stringify(worst));
  }
  // "Tap again to dismiss" (asked once per theme: switching keeps the question open; nothing is sent).
  await page.click('[data-act="dismiss"]');
  for (const id of THEMES.slice(1)) {
    await pick(page, id); await page.mouse.click(5, 880); await page.waitForTimeout(400);
    const r = await contrast(page, '[data-act="dismiss"].confirm');
    check(n(`${id}: "Tap again to dismiss" at least 4.5:1`), r >= 4.5, String(r));
  }
  check(n("contrast checks sent nothing"), (await commands()).length === 0);
  await page.reload(); await page.waitForFunction(() => !!window.__ringwiseRemote);
  await page.evaluate(([e, p]) => window.__ringwiseRemote.signIn(e, p).then(() => true), [email, password]); await page.waitForSelector("article.card");

  // Pictures of every theme at three widths with every kind of card, Later and Delete open on the
  // first alarm, the New alarm box open and the alerts box open; nothing may stick out sideways.
  await page.evaluate(() => { const c = window.__ringwiseRemote.create; if (c.state.open) document.getElementById("create-close").click(); });
  for (const id of THEMES) {
    await pick(page, id); await page.mouse.click(5, 5);
    for (const w of [320, 412, 1280]) {
      await page.setViewportSize({ width: w, height: 900 }); await page.waitForTimeout(200);
      const o = await overflow(page);
      check(n(`${id} ${w}px: nothing sticks out sideways`), !o, o);
      await page.screenshot({ path: `${OUT}/${kind}-${id}-${w}.png`, fullPage: true });
    }
    await page.setViewportSize({ width: 412, height: 900 });
    const first = page.locator("#content .section:last-child article.card").first();
    await first.locator('[data-act="later"]').click();
    await page.screenshot({ path: `${OUT}/${kind}-${id}-later.png`, fullPage: true });
    await first.locator('[data-act="askDelete"]').click();
    await page.screenshot({ path: `${OUT}/${kind}-${id}-delete.png`, fullPage: true });
    await first.locator('[data-act="cancelDelete"]').click();
    await page.click("#new-alarm"); await page.fill("#create-text", "every Sunday 10 am water the plants"); await page.click("#bell"); await page.waitForTimeout(400);
    await page.screenshot({ path: `${OUT}/${kind}-${id}-boxes.png`, fullPage: true });
    await page.click("#bell"); await page.click("#create-close"); await page.waitForTimeout(300);
  }
  check(n("pictures sent nothing to the phone"), (await commands()).length === 0);
  await pick(page, "classic");
  await browser.close();
}

for (const kind of process.argv.slice(2).length ? process.argv.slice(2) : ["webkit", "chromium", "firefox"]) {
  try { await suite(kind); } catch (e) { check(`${kind}: suite ran`, false, e.stack); }
}
console.log(`${total - failed}/${total} passed`);
await env.cleanup();
process.exit(failed ? 1 : 0);
