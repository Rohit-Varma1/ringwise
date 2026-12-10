// New alarms, typed (phone 0.2.101). One line goes to the phone, which reads it with the Type alarm
// shortcut's own parser and answers what it means; nothing is saved until Set. Set sends the same
// words back with the moment they were read, under one key: the phone makes that key's alarms once,
// however often it is sent, so "Try again" after a lost answer can never make a second alarm.
// Everything is written in a transaction (fails offline instead of waiting in the browser), and Set
// and Undo carry the time of the tap, which the rules and the phone both hold against.
import { doc, onSnapshot, runTransaction, getDocFromServer, serverTimestamp, Timestamp } from "https://www.gstatic.com/firebasejs/12.17.1/firebase-firestore.js";

const MAX_TEXT = 300;
const NEEDS = [0, 2, 101];
const SLOW_MS = 25_000, GIVE_UP_MS = 240_000, LAND_LIMIT_MS = 90_000;
const KEEP_MS = 24 * 3600_000;   // answered commands stay 2 days on the server, so a saved one can be looked up
const UNDO_KEEP_MS = 10 * 60_000;
const EXAMPLES = ["tomorrow 7 am gym", "in 45 minutes check the oven", "every Monday 8 pm take out trash"];

export function setUpCreate({ db, phone, loaded, wake, wakeErrors, newId, toast, esc, zone }) {
  const $ = (id) => document.getElementById(id);
  const fresh = () => ({ open: false, phase: "idle", words: "", answers: [], question: "", note: "", noteKind: "",
    preview: null, key: "", cmd: null, earlier: [], denied: null, revisions: [], doneText: "", doneAt: 0 });
  let c = fresh();
  let uid = "";
  let seq = 0;            // a newer step makes an older one's answer meaningless
  let unfollow = null;    // listening for the answer to the command on its way
  let unfollowEarlier = []; // and to earlier tries of the same Set
  const input = $("create-text");

  // ---------- kept across reloads: a Set or Undo on its way, and a finished one with its Undo ----------
  const storeKey = () => `ringwiseRemote.create.${uid}`;
  const KEPT = ["setting", "unsure", "unknown", "done", "undoing"];
  function keep() {
    try {
      if (KEPT.includes(c.phase)) localStorage.setItem(storeKey(), JSON.stringify({ ...c, open: undefined, savedAt: Date.now() }));
      else localStorage.removeItem(storeKey());
    } catch { /* private window */ }
  }
  function restore() {
    let saved = null;
    try { saved = JSON.parse(localStorage.getItem(storeKey()) || "null"); } catch { /* none */ }
    if (!saved || !KEPT.includes(saved.phase)) return;
    const age = Date.now() - (saved.cmd?.at || saved.doneAt || 0);
    if (age > KEEP_MS || (saved.phase === "done" && Date.now() - saved.doneAt > UNDO_KEEP_MS)) { try { localStorage.removeItem(storeKey()); } catch { /* none */ } return; }
    c = { ...fresh(), ...saved, open: true, note: "", noteKind: "" };
    if (c.phase !== "done") resume();
  }

  /** Signed in (or out, with ""): nothing of one account is shown to another. */
  function signedIn(id) {
    stop();
    uid = id;
    c = fresh();
    input.value = "";
    if (uid) restore();
    render();
  }
  /** Signed out by hand: the words don't stay on this browser. */
  function forget() { try { localStorage.removeItem(storeKey()); } catch { /* none */ } }
  function stop() { seq++; unfollow?.(); unfollow = null; unfollowEarlier.forEach((u) => u()); unfollowEarlier = []; }

  function phoneTooOld() {
    const version = String(phone()?.appVersion || "");
    const parts = version.match(/^(\d+)\.(\d+)\.(\d+)/)?.slice(1).map(Number);
    if (!parts) return false;
    for (let i = 0; i < 3; i++) if (parts[i] !== NEEDS[i]) return parts[i] < NEEDS[i];
    return false;
  }

  // ---------- sending ----------
  const reference = (id) => doc(db, "users", uid, "remoteCommands", id);
  function body(action, at) {
    const command = { schemaVersion: 1, action, alarmId: "", occurrenceId: "", scheduledAt: 0, revision: 0, expectedUpdatedAt: 0,
      expectedEffectiveAt: 0, minutes: 0, title: "", status: "pending", createdAt: serverTimestamp(),
      request: { text: c.words, answers: c.answers, key: c.key, readAt: c.preview?.readAt || 0, fingerprint: c.preview?.fingerprint || "",
        revisions: action === "undoAlarm" ? c.revisions : [] } };
    if (action !== "draftAlarm") command.confirmedAt = Timestamp.fromMillis(at);
    return command;
  }

  /** Writes it; true once on the server, false once it can't be, null when this step is over. */
  async function write(action, mine) {
    const { id, at } = c.cmd;
    const command = body(action, at);
    try {
      await runTransaction(db, async (t) => { t.set(reference(id), command); });
      return mine === seq ? true : null;
    } catch (error) {
      if (mine !== seq) return null;
      if (action === "draftAlarm") { c.error = error; return false; }
      c.error = error;
      return landed(mine);
    }
  }

  /** A failed write may still have arrived (its reply lost), so the server is asked, never assumed. */
  async function landed(mine) {
    const { id, at } = c.cmd;
    const started = Date.now();
    while (mine === seq) {
      try {
        const snapshot = await getDocFromServer(reference(id));
        if (mine !== seq) return null;
        if (snapshot.exists()) return true;
        if (Date.now() > at + LAND_LIMIT_MS) return false;
        unsure("It hasn't reached the server so far. Checking until it no longer could…");
      } catch {
        if (mine !== seq) return null;
        unsure(Date.now() - started > 600_000
          ? "Still can't reach the server, so it's not known whether this was sent. This updates when the connection is back."
          : "Couldn't confirm the server got this. Waiting for the connection to check…");
      }
      await new Promise((r) => setTimeout(r, Date.now() - started > 600_000 ? 30_000 : 3000));
    }
    return null;
  }
  function unsure(text) {
    if (c.phase === "setting") c.phase = "unsure";
    say(text, "wait"); keep(); render();
  }
  const say = (text, kind = "") => { c.note = text; c.noteKind = kind; };

  async function wakePhone(mine, id) {
    const problem = await wake().catch(() => "network");
    if (mine !== seq || c.cmd?.id !== id || !waiting()) return;
    if (problem) say(`${wakeErrors[problem] || `The phone could not be woken (${problem}).`} Waiting for its next check…`, "slow");
    else if (c.noteKind !== "slow") say(waitText(), "wait");
    render();
  }
  const waiting = () => ["reading", "setting", "unsure", "undoing"].includes(c.phase);
  const phoneName = () => phone()?.deviceName?.replace(/^Google /, "") || "the phone";
  const waitText = () => c.phase === "reading" ? `${phoneName()} is reading it…`
    : c.phase === "undoing" ? "Waiting for the phone to undo it…" : "Waiting for the phone to set it…";

  function follow(mine, id, onAnswer) {
    unfollow?.();
    unfollow = onSnapshot(reference(id), (snapshot) => {
      const data = snapshot.data();
      if (mine !== seq || !data || data.status === "pending") return;
      unfollow?.(); unfollow = null;
      onAnswer(data);
      keep();
      render();
    }, () => {});
  }

  /**
   * Earlier tries of the same Set that got no answer: whichever try the phone says it set wins, however
   * late, and a later try's refusal is believed only once every earlier one is answered too.
   */
  function followEarlier(mine) {
    for (const { id } of c.earlier) {
      unfollowEarlier.push(onSnapshot(reference(id), (snapshot) => {
        const data = snapshot.data();
        if (mine !== seq || !data || data.status === "pending") return;
        if (data.status === "done") { stop(); onSet(data); }
        else if (c.earlier.some((e) => e.id === id)) {
          c.earlier = c.earlier.filter((e) => e.id !== id);
          if (!c.earlier.length && c.denied && c.phase === "unknown") onSet(c.denied);
        }
        keep();
        render();
      }, () => {}));
    }
  }

  async function run(action, onAnswer, onNotSent) {
    stop();
    const mine = seq;
    if (action === "setAlarm") followEarlier(mine);
    c.cmd = { id: newId(), at: Date.now(), action };
    say(action === "draftAlarm" ? "Sending it to the phone…" : waitText(), "wait");
    keep();
    render();
    const ok = await write(action, mine);
    if (ok === null || mine !== seq) return;
    if (!ok) { onNotSent(); keep(); render(); return; }
    arrived(action, mine, onAnswer);
  }
  function arrived(action, mine, onAnswer) {
    if (c.phase === "unsure") { c.phase = "setting"; say(waitText(), "wait"); keep(); render(); }
    follow(mine, c.cmd.id, onAnswer);
    wakePhone(mine, c.cmd.id);
  }

  // ---------- 1. reading the words ----------
  function check() {
    if (!["idle", "ask"].includes(c.phase)) return;
    const text = input.value.trim().replace(/\s+/g, " ").slice(0, MAX_TEXT);
    if (!text) { input.focus(); return; }
    if (blocked()) return;
    const before = { phase: c.phase, words: c.words, answers: c.answers, text };
    if (c.phase === "ask") c.answers = [...c.answers, text]; else { c.words = text; c.answers = []; }
    c.phase = "reading"; c.preview = null; c.key = "";
    const back = (message) => { c.phase = before.phase; c.words = before.words; c.answers = before.answers; input.value = before.text; say(message, "bad"); focusLater(); };
    c.back = back;
    run("draftAlarm", (data) => {
      const reply = data.reply || {};
      if (data.status === "done" && reply.kind === "ask") {
        c.phase = "ask"; c.question = String(reply.question || "Anything else?"); input.value = ""; say("");
        focusLater();
      } else if (data.status === "done" && reply.kind === "preview" && Array.isArray(reply.items) && reply.items.length) {
        c.phase = "preview"; c.preview = reply; c.key = newId(); say("");
        requestAnimationFrame(() => { if (mayTakeFocus()) $("create-set")?.focus({ preventScroll: true }); });
      } else if (before.phase === "ask") {
        // Keep the whole request in the box so it can be fixed, not retyped.
        c.phase = "idle"; input.value = [c.words, ...c.answers].join(" ").slice(0, MAX_TEXT); c.answers = [];
        say(data.message || "The phone could not read that.", "bad"); focusLater();
      } else {
        back(data.message || "The phone could not read that.");
      }
    }, () => back(`It couldn't be sent (${c.error?.code || c.error?.message || "no connection"}). Check the connection and try again.`));
  }
  function blocked() {
    const why = navigator.onLine === false ? "This device is offline, so nothing was sent."
      : phoneTooOld() ? `This needs Ringwise 0.2.101 or later on the phone (it has ${phone().appVersion}).`
        : loaded() && !phone() ? "No phone has published yet, so there is nothing to set it on." : "";
    if (why) { say(why, "bad"); render(); }
    return !!why;
  }
  function cancelReading() {
    if (c.phase !== "reading") return;
    stop();
    c.back?.("");
    render();
  }

  // ---------- 2. setting it ----------
  function set() {
    if (!["preview", "unknown"].includes(c.phase) || !c.key || blocked()) return;
    c.earlier = c.phase === "unknown" && c.cmd && !c.cmd.settled ? [...c.earlier, c.cmd] : c.phase === "unknown" ? c.earlier : [];
    c.denied = null;
    c.retry = c.phase === "unknown"; // an earlier try may have been set: only its own key may go again
    const retry = c.retry;
    c.phase = "setting";
    run("setAlarm", onSet, () => {
      // Never reached the server. If an earlier try might have, only the same key may go again.
      c.cmd.settled = true;
      c.phase = retry ? "unknown" : "preview";
      say(c.error?.code === "permission-denied"
        ? `The server refused it${retry ? "" : ", so nothing was set"}. If this keeps happening, check this device's clock.`
        : retry ? "This try never reached the server." : "It never reached the server, so nothing was set. Try again.", "bad");
    });
  }
  function onSet(data) {
    if (data.status === "done") {
      c.earlier = []; c.denied = null;
      c.phase = "done"; c.doneAt = Date.now(); c.doneText = data.message || "Set."; c.revisions = data.reply?.revisions || []; say("");
      toast(c.doneText);
    } else if (c.earlier.length) {
      // Only this try's answer: an earlier one may still turn out to have been set.
      c.denied = { status: data.status, message: data.message || "" }; c.cmd.settled = true; c.phase = "unknown";
      say("The phone refused this try, but hasn't answered an earlier one, which it may have set. Its answer shows here. Try again is safe: it can't make a second alarm.", "slow");
    } else {
      // The phone answered that nothing was set.
      c.denied = null;
      c.phase = "preview"; say(data.message || "The phone did not set it.", "bad");
      if (/Check it again/.test(data.message || "")) edit(data.message);
    }
  }

  /** After a reload: finds out what came of the one on its way. */
  async function resume() {
    const mine = seq;
    const action = c.cmd?.action;
    if (!action) { c = fresh(); return; }
    say("Finding out what came of this…", "wait");
    render();
    const unknown = c.phase === "unknown" || !!c.retry;
    if (action === "setAlarm") followEarlier(mine);
    if (c.cmd.settled) { c.phase = "unknown"; say("Waiting for the phone's answer to an earlier try, which it may have set. Try again is safe: it can't make a second alarm.", "slow"); keep(); render(); return; }
    const ok = await landed(mine);
    if (ok === null || mine !== seq) return;
    if (ok) {
      if (unknown) c.phase = "setting";
      arrived(action, mine, action === "undoAlarm" ? onUndo : onSet);
      return;
    }
    if (action === "undoAlarm") { c.phase = "done"; say("The undo never reached the server, so the alarm is still set.", "bad"); }
    else { c.cmd.settled = true; c.phase = unknown ? "unknown" : "preview"; say(unknown ? "That try never reached the server." : "It never reached the server, so nothing was set.", "bad"); }
    keep(); render();
  }

  // ---------- 3. undoing it ----------
  function undo() {
    if (c.phase !== "done" || !c.revisions.length || blocked()) return;
    c.phase = "undoing";
    run("undoAlarm", onUndo, () => { c.phase = "done"; say("The undo never reached the server, so the alarm is still set.", "bad"); });
  }
  function onUndo(data) {
    if (data.status === "done") { toast(data.message); c = { ...fresh(), open: true, note: data.message, noteKind: "good" }; input.value = ""; focusLater(); }
    else { c.phase = "done"; say(data.message || "It could not be undone.", "bad"); }
  }

  function edit(message = "") {
    if (!["preview", "ask"].includes(c.phase)) return;
    input.value = [c.words, ...c.answers].join(" ").slice(0, MAX_TEXT);
    Object.assign(c, { phase: "idle", answers: [], preview: null, key: "", question: "" });
    say(message, message ? "bad" : "");
    focusLater();
  }
  function another() {
    if (!["done", "unknown"].includes(c.phase)) return;
    stop(); c = { ...fresh(), open: true }; input.value = ""; keep(); focusLater(); render();
  }
  function toggle(open = !c.open) {
    c.open = open;
    if (open) focusLater();
    else if (c.phase === "done" || (c.phase === "idle" && c.note)) { if (c.phase === "done") { stop(); c = fresh(); input.value = ""; keep(); } else say(""); }
    render();
    if (!open) $("new-alarm").focus({ preventScroll: true });
  }
  function focusLater() { requestAnimationFrame(() => { if (c.open && !$("create-form").hidden && mayTakeFocus()) input.focus({ preventScroll: true }); }); }
  // A reply arriving while the account menu is open (choosing a theme) must not pull focus to Set
  // underneath it, where Enter would set the alarm. The menu keeps it until it closes.
  function mayTakeFocus() { const menu = $("menu"); return !menu || (menu.hidden && !menu.contains(document.activeElement)); }

  /** Once a second: slow answers, and giving up waiting. */
  function tick() {
    if (!waiting() || c.phase === "unsure" || !unfollow) return;
    const age = Date.now() - c.cmd.at;
    if (age > GIVE_UP_MS) {
      if (c.phase === "reading") { stop(); c.back?.("The phone has not answered in 4 minutes. Try opening Ringwise on it, then check again."); }
      else if (c.phase === "undoing") { c.phase = "done"; say("The phone has not answered in 4 minutes. It may still have undone it: look in Next alarms or on the phone. A late answer shows here.", "bad"); }
      else { c.phase = "unknown"; say("The phone has not answered in 4 minutes. It may have set it just before losing its connection. Try again is safe: it can't make a second alarm. A late answer shows here.", "slow"); }
      keep(); render();
    } else if (age > SLOW_MS && c.noteKind === "wait") {
      say("No answer yet: the phone may be asleep or offline. Still waiting…", "slow"); render();
    }
  }

  // ---------- drawing ----------
  const fmt = (options, ms) => new Intl.DateTimeFormat(undefined, { ...options, timeZone: c.preview?.zone || zone() }).format(new Date(ms));
  const dayText = (ms) => fmt({ weekday: "short", day: "numeric", month: "short", ...(new Date(ms).getFullYear() === new Date().getFullYear() ? {} : { year: "numeric" }) }, ms);
  function timeHtml(ms) {
    const parts = new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit", timeZone: c.preview?.zone || zone() }).formatToParts(new Date(ms));
    const main = parts.filter((p) => p.type !== "dayPeriod").map((p) => p.value).join("").trim();
    const period = parts.find((p) => p.type === "dayPeriod")?.value;
    return `${esc(main)}${period ? `<small>${esc(period)}</small>` : ""}`;
  }
  const timeText = (ms) => fmt({ hour: "numeric", minute: "2-digit" }, ms);
  function ringText(ms, first) { return dayText(ms) === dayText(first) ? timeText(ms) : timeText(ms) === timeText(first) ? dayText(ms) : `${dayText(ms)} ${timeText(ms)}`; }
  function zoneLine() {
    const name = c.preview?.zone || "";
    let short = "";
    try { short = new Intl.DateTimeFormat(undefined, { timeZone: name, timeZoneName: "short" }).formatToParts(new Date(c.preview.items[0].rings[0])).find((p) => p.type === "timeZoneName")?.value || ""; } catch { /* unknown zone */ }
    const here = Intl.DateTimeFormat().resolvedOptions().timeZone;
    return `${phoneName()}'s time: ${name.split("/").pop().replace(/_/g, " ")}${short ? ` (${short})` : ""}${here === name ? "" : ". This device is in another time zone."}`;
  }
  function itemHtml(item) {
    const rings = (Array.isArray(item.rings) ? item.rings : []).map(Number).filter(Number.isFinite);
    if (!rings.length) return "";
    const more = rings.slice(1).map((ms) => ringText(ms, rings[0])).join(" · ");
    return `<li><div class="time">${timeHtml(rings[0])}</div><div class="meta"><div class="name">${esc(item.label)}</div>
      <div class="when">${esc(dayText(rings[0]))}${item.repeat ? ` · ${esc(item.repeat)}` : " · once"}</div>
      ${more ? `<div class="when dim">then ${esc(more)}</div>` : ""}</div></li>`;
  }

  function render() {
    const section = $("create");
    if (!section) return;
    section.className = `create foldable alerts ${c.open ? "open" : ""}`;
    section.inert = !c.open;
    const button = $("new-alarm");
    button.setAttribute("aria-expanded", String(c.open));
    button.classList.toggle("busy", waiting() && !c.open);
    const typing = ["idle", "ask", "reading"].includes(c.phase);
    $("create-form").hidden = !typing;
    const asking = c.phase === "ask" || (c.phase === "reading" && c.answers.length > 0);
    input.readOnly = c.phase === "reading";
    input.placeholder = asking ? "Your answer" : "e.g. tomorrow 7 am gym";
    input.setAttribute("aria-label", asking ? c.question : "New alarm");
    const submit = $("create-check");
    submit.textContent = c.phase === "reading" ? "Checking…" : asking ? "Answer" : "Check";
    submit.disabled = c.phase === "reading";

    const said = [c.words, ...c.answers];
    if (c.phase === "reading" && asking) said.pop();
    let top = "", below = "";
    if (asking) {
      const ampm = c.phase === "ask" && /AM or PM\?$/.test(c.question);
      top = `<div class="said dim">“${esc(said.join(" · "))}”</div><div class="question">${esc(c.question)}</div>
        ${ampm ? `<div class="picks"><button class="chip" type="button" data-create="pick" data-pick="AM">AM</button><button class="chip" type="button" data-create="pick" data-pick="PM">PM</button></div>` : ""}`;
    } else if (c.phase === "idle" && !c.note) {
      below = `<div class="examples dim">Type it as you would on the phone. Nothing is set until you see it and press Set.
        <div class="picks">${EXAMPLES.map((e) => `<button class="chip" type="button" data-create="example" data-pick="${esc(e)}">${esc(e)}</button>`).join("")}</div></div>`;
    }
    if (c.preview && !typing) {
      const many = c.preview.items.length > 1;
      const label = c.phase === "done" || c.phase === "undoing" ? "Set on the phone" : many ? `${c.preview.items.length} alarms` : "The phone understood";
      top = `<div class="said dim">${c.phase === "done" ? "" : `“${esc(said.join(" · "))}”`}</div><div class="label ${c.phase === "done" ? "good" : ""}">${esc(label)}</div>
        <ul class="items">${c.preview.items.map(itemHtml).join("")}</ul><div class="zone dim">${esc(zoneLine())}</div>`;
    }
    const note = c.note ? `<div class="cnote ${c.noteKind}" role="status"><span class="mark"></span><span>${esc(c.note)}</span></div>` : "";
    let buttons = "";
    const b = (act, text, cls = "", id = "") => `<button class="btn ${cls}" type="button" data-create="${act}" ${id ? `id="${id}"` : ""}>${text}</button>`;
    if (c.phase === "reading") buttons = b("cancel", "Cancel");
    else if (c.phase === "ask") buttons = b("edit", "Start over");
    else if (c.phase === "preview") buttons = b("set", c.preview.items.length > 1 ? `Set ${c.preview.items.length} alarms` : "Set alarm", "primary", "create-set") + b("edit", "Change");
    else if (c.phase === "unknown") buttons = b("set", "Try again", "primary", "create-set") + b("another", "Close this");
    else if (c.phase === "done") buttons = (c.revisions.length ? b("undo", "Undo") : "") + b("another", "Add another");
    put($("create-top"), top);
    put($("create-below"), `${note}${below}${buttons ? `<div class="actions">${buttons}</div>` : ""}`);
  }
  // Redrawn only when it changed, so a tap is never lost and keyboard focus stays.
  function put(el, html) {
    if (el.drawn === html) return;
    const act = el.contains(document.activeElement) ? document.activeElement.dataset.create : "";
    el.innerHTML = html; el.drawn = html;
    if (act) (el.querySelector(`[data-create="${act}"]`) || el.querySelector("[data-create]"))?.focus({ preventScroll: true });
  }

  $("new-alarm").addEventListener("click", () => toggle());
  $("create-close").addEventListener("click", () => toggle(false));
  $("create-form").addEventListener("submit", (event) => { event.preventDefault(); check(); });
  input.addEventListener("input", () => { if (c.phase === "idle" && c.note) { say(""); render(); } });
  $("create").addEventListener("click", (event) => {
    const button = event.target.closest("[data-create]");
    if (!button) return;
    switch (button.dataset.create) {
      case "pick": input.value = button.dataset.pick; check(); break;
      case "example": input.value = button.dataset.pick; input.focus(); break;
      case "cancel": cancelReading(); break;
      case "edit": edit(); render(); break;
      case "set": set(); break;
      case "undo": undo(); break;
      case "another": another(); break;
    }
  });
  document.addEventListener("keydown", (event) => {
    if (event.key !== "Escape" || !c.open) return;
    // That Escape closes the account menu (app.js), whichever listener runs first.
    if (event.defaultPrevented || !document.getElementById("menu")?.hidden) return;
    if (c.phase === "reading") cancelReading();
    else if ($("create").contains(document.activeElement)) toggle(false);
  });
  return { signedIn, forget, tick, render, get state() { return c; } };
}
