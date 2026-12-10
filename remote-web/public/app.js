// Ringwise Remote (web, phone 0.2.75).
// Reads users/{uid}/remote/state, which the ringing phone publishes, and sends one command at a
// time to users/{uid}/remoteCommands/{id}. The relay (/api/wake) then wakes the phone with a push;
// the phone carries the command out through the same code as its widget and answers it in the
// same document. The page shows a change as done only once the phone has answered.
// Alerts (phone 0.2.76): "Alert me here" registers this browser for Web Push; the ringing phone
// then alerts it when a ring starts and every minute until stopped (phone 0.2.93+, sw.js shows them).
import { initializeApp } from "https://www.gstatic.com/firebasejs/12.17.1/firebase-app.js";
import {
  getAuth, onAuthStateChanged, signInWithPopup, GoogleAuthProvider, signOut,
  connectAuthEmulator, signInWithEmailAndPassword,
} from "https://www.gstatic.com/firebasejs/12.17.1/firebase-auth.js";
import {
  initializeFirestore, memoryLocalCache, connectFirestoreEmulator, doc, onSnapshot, setDoc,
  serverTimestamp, deleteDoc, runTransaction, getDocFromServer, Timestamp,
} from "https://www.gstatic.com/firebasejs/12.17.1/firebase-firestore.js";
import {
  getMessaging, getToken, deleteToken, isSupported as messagingSupported,
} from "https://www.gstatic.com/firebasejs/12.17.1/firebase-messaging.js";

import { setUpCreate } from "./create.js";

const config = {
  // Placeholder values: put your own Firebase web app's config here (the Android app reads
  // mobile/google-services.json, the iOS app ios/App/Cloud.swift). Access is controlled by
  // Firestore's security rules and the relay's account check, not by this key.
  apiKey: "AIzaDemoKeyReplaceWithYourOwnFirebase00",
  authDomain: "example-firebase-project.firebaseapp.com",
  projectId: "example-firebase-project",
  messagingSenderId: "000000000000",
  appId: "1:000000000000:web:0000000000000000",
};

const params = new URLSearchParams(location.search);
const LOCAL = location.hostname === "localhost" || location.hostname === "127.0.0.1";
const EMULATOR = LOCAL && params.has("emulator");
// Tests may point the page at a local relay.
const WAKE_URL = (LOCAL && params.get("wake")) || "/api/wake";
const ALERT_URL = (LOCAL && params.get("alert")) || "/api/alert";

const app = initializeApp(config);
const auth = getAuth(app);
const db = initializeFirestore(app, { localCache: memoryLocalCache() });
if (EMULATOR) {
  connectAuthEmulator(auth, "http://127.0.0.1:9099", { disableWarnings: true });
  connectFirestoreEmulator(db, "127.0.0.1", 8088);
}

const $ = (id) => document.getElementById(id);
const SLOW_MS = 25_000;          // no answer yet: say the phone may be asleep or offline
// Heard from the phone this recently but no answer: it is probably on, so don't blame sleep or
// a dead network; the page can't tell why (on 2026-11-15 it was Play services' push link).
const RECENT_MS = 30 * 60_000;
// The phone refuses anything older than 3 min (allowing its clock to run up to 30 s slow), so
// after 4 min nothing more should change; the page still keeps listening for a late answer.
const GIVE_UP_MS = 240_000;
const PING_EVERY_MS = 60_000;    // at most one automatic check a minute
const SKIP_UNDO_MS = 10 * 60_000;
const DISMISS_CONFIRM_MS = 5000;
// The rules refuse a delete reaching the server over 60 s after its tap (confirmedAt, this
// device's clock, which may run up to 30 s ahead), so after 90 s a delete not on the server never
// will be.
const DELETE_LAND_LIMIT_MS = 90_000;

const state = {
  user: null,
  phone: null,          // the state document
  phoneError: "",
  loaded: false,
  rows: new Map(),      // row key -> { phase, text, commandId, undo }
  ping: null,           // { phase, sentAt, text }
  lastPingAt: 0,
  skipped: [],          // recent skips made here, for Undo
  openLater: null,      // row key with its Later chips open
  confirmDismiss: null, // occurrence id waiting for the second tap
  confirmDelete: null,  // { key, revision } of the card asking "Delete …?"
};
let unsubscribers = [];
let ticker = 0;

// ---------- formatting ----------
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);
const zone = () => state.phone?.zoneId || undefined;
function timeParts(ms) {
  const parts = new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit", timeZone: zone() }).formatToParts(new Date(ms));
  const main = parts.filter((p) => p.type !== "dayPeriod").map((p) => p.value).join("").trim();
  const period = parts.find((p) => p.type === "dayPeriod")?.value || "";
  return { main, period };
}
const timeHtml = (ms) => { const t = timeParts(ms); return `${esc(t.main)}${t.period ? `<small>${esc(t.period)}</small>` : ""}`; };
const timeText = (ms) => { const t = timeParts(ms); return `${t.main}${t.period ? ` ${t.period}` : ""}`; };
function dayKey(ms) {
  return new Intl.DateTimeFormat("en-CA", { timeZone: zone(), year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date(ms));
}
function dayLabel(ms) {
  const today = dayKey(Date.now());
  const tomorrow = dayKey(Date.now() + 86_400_000);
  const key = dayKey(ms);
  if (key === today) return "Today";
  if (key === tomorrow) return "Tomorrow";
  return new Intl.DateTimeFormat(undefined, { weekday: "short", day: "numeric", month: "short", timeZone: zone() }).format(new Date(ms));
}
function minutesLabel(m) {
  const h = Math.floor(m / 60), r = m % 60;
  if (!h) return `${r} min`;
  return r ? `${h} h ${r} min` : `${h} h`;
}
/** "5 min", "1 h", "1½ h": short enough for a grid of one-tap snooze buttons. */
function snoozeLabel(m) {
  if (m < 60) return `${m} min`;
  const h = Math.floor(m / 60), r = m % 60;
  return r === 0 ? `${h} h` : r === 30 ? `${h}½ h` : `${h} h ${r} min`;
}
function chipLabel(m) { return m < 60 ? `+${m}m` : (m % 60 ? `+${(m / 60).toFixed(1)}h` : `+${m / 60}h`); }
function untilLabel(ms) {
  const mins = Math.round((ms - Date.now()) / 60000);
  if (mins <= 0) return "now";
  if (mins < 60) return `in ${mins} min`;
  const h = Math.floor(mins / 60), r = mins % 60;
  if (h < 24) return r ? `in ${h} h ${r} min` : `in ${h} h`;
  const d = Math.round(h / 24);
  return `in ${d} day${d === 1 ? "" : "s"}`;
}
// How soon a repeating alarm rings again if this one is skipped, as the phone widget and the Watch
// show it beside a ↻ (RepeatGap in the app): the nearest whole unit, coarsening as the gap grows.
function repeatGap(gapMs) {
  const minutes = Math.max(1, Math.round(Math.max(0, gapMs) / 60_000));
  const hours = Math.round(minutes / 60), days = Math.round(minutes / 1_440), months = Math.round(days / 30.44);
  if (minutes < 60) return [minutes, "m", "minute"];
  if (hours < 24) return [hours, "h", "hour"];
  if (days < 45) return [days, "d", "day"];
  if (months < 12) return [months, "mo", "month"];
  return [Math.round(days / 365.25), "y", "year"];
}
function repeatBadgeHtml(nextScheduledAt) {
  if (!nextScheduledAt) return "";
  const [n, short, unit] = repeatGap(nextScheduledAt - Date.now());
  const spoken = `Repeats; if skipped, rings again in ${n} ${unit}${n === 1 ? "" : "s"}`;
  return `<span class="repeat" title="${esc(spoken)}" aria-label="${esc(spoken)}">↻${n}${short}</span>`;
}
function agoLabel(ms) {
  const s = Math.max(0, Math.round((Date.now() - ms) / 1000));
  if (s < 10) return "just now";
  if (s < 60) return `${s} s ago`;
  const m = Math.round(s / 60);
  if (m < 60) return `${m} min ago`;
  const h = Math.round(m / 60);
  if (h < 48) return `${h} h ago`;
  return `${Math.round(h / 24)} days ago`;
}
// The state comes from the phone; times and choices are used only as real numbers.
const nums = (list) => (Array.isArray(list) ? list : []).map(Number).filter((n) => Number.isInteger(n) && n > 0 && n <= 720);
const valid = (list) => (Array.isArray(list) ? list : []).filter((a) => a && Number.isFinite(Number(a.effectiveAt)))
  .map((a) => ({ ...a, effectiveAt: Number(a.effectiveAt), scheduledAt: Number(a.scheduledAt) || 0, nextScheduledAt: a.nextScheduledAt == null ? null : Number(a.nextScheduledAt) }));
const publishedMs = () => state.phone?.publishedAt?.toMillis?.() || 0;
const heardRecently = () => publishedMs() > 0 && Date.now() - publishedMs() < RECENT_MS;
const OPEN_HINT = "Try opening Ringwise on the phone so it can check for pending requests. If this keeps happening, restarting Google Play services on the phone may help.";
/** Said when a command or check has had no answer for SLOW_MS. */
function noAnswerText() {
  if (heardRecently()) return `Heard from the phone ${agoLabel(publishedMs())}, but it hasn't answered this yet. ${OPEN_HINT} Still waiting…`;
  return "No answer yet: the phone may be asleep, offline or switched off. Still waiting…";
}
const rowKey = (a) => `${a.alarmId}:${a.scheduledAt}`;

// ---------- auth ----------
$("google").addEventListener("click", async () => {
  $("signin-error").hidden = true;
  try {
    await signInWithPopup(auth, new GoogleAuthProvider());
  } catch (error) {
    if (error?.code === "auth/popup-closed-by-user" || error?.code === "auth/cancelled-popup-request") return;
    $("signin-error").textContent = error?.code === "auth/unauthorized-domain"
      ? "This web address is not allowed to sign in yet (Firebase Authentication › Settings › Authorized domains)."
      : `Sign-in failed: ${error?.code || error?.message || error}`;
    $("signin-error").hidden = false;
  }
});
$("signout").addEventListener("click", async () => {
  // Alarm names should not keep arriving on a browser nobody is signed in to.
  create.forget();
  if (loadAlerts().on && state.user) await turnAlertsOff().catch(() => {});
  signOut(auth);
});
$("avatar").addEventListener("click", (event) => {
  event.stopPropagation();
  const menu = $("menu");
  menu.hidden = !menu.hidden;
  $("avatar").setAttribute("aria-expanded", String(!menu.hidden));
});
document.addEventListener("click", () => { $("menu").hidden = true; $("avatar").setAttribute("aria-expanded", "false"); });

onAuthStateChanged(auth, (user) => {
  unsubscribers.forEach((u) => u());
  unsubscribers = [];
  clearInterval(ticker);
  Object.assign(state, { user, phone: null, phoneError: "", loaded: false, ping: null, skipped: [], openLater: null, confirmDismiss: null, confirmDelete: null });
  state.rows.clear();
  Object.assign(alerts, { open: null, seen: "" });
  $("signin").hidden = !!user;
  $("app").hidden = !user;
  create.signedIn(user?.uid || "");
  if (!user) return;
  $("avatar").textContent = (user.displayName || user.email || "?").trim().charAt(0).toUpperCase();
  $("menu-email").textContent = user.email || user.uid;
  unsubscribers.push(onSnapshot(doc(db, "users", user.uid, "remote", "state"), (snapshot) => {
    state.loaded = true;
    state.phoneError = "";
    const previous = publishedMs();
    state.phone = snapshot.exists() ? snapshot.data() : null;
    render();
    applyPendingSnooze();
    applyPendingConfirm();
  }, (error) => {
    state.loaded = true;
    state.phoneError = error?.code === "permission-denied"
      ? "This account cannot read the phone's alarms."
      : `Cannot reach Firebase (${error?.code || error}).`;
    render();
  }));
  ticker = setInterval(tick, 1000);
  render();
  ping(true);
  refreshAlerts();
});

document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible" && state.user) ping(true);
});

function tick() {
  // Keeps "heard … ago", countdowns and slow-answer notes current.
  const now = Date.now();
  if (pendingSnooze) applyPendingSnooze();
  if (pendingConfirm) applyPendingConfirm();
  create.tick();
  let changed = false;
  for (const [key, row] of state.rows) {
    if (row.phase === "pending" && now - row.sentAt > SLOW_MS) { row.phase = "slow"; changed = true; }
    if ((row.phase === "pending" || row.phase === "slow") && now - row.sentAt > GIVE_UP_MS) {
      // Still listening: if the phone does answer late, its answer replaces this line.
      row.phase = "expired";
      // A delete can reach the server up to 60 s after its tap, so its 3 minutes may not be over.
      row.text = row.action === "delete"
        ? "The phone has not answered in 4 minutes. Check the alarm on the phone before trying again. If it answers late, it will show here."
        : "The phone has not answered in 4 minutes. It refuses commands that old, so nothing should change. If it answers late, it will show here.";
      row.finishedAt = now + 60_000;
      changed = true;
    }
    if ((row.phase === "done" || row.phase === "failed" || row.phase === "expired") && now - row.finishedAt > 12_000) {
      state.rows.delete(key);
      changed = true;
    }
  }
  state.skipped = state.skipped.filter((s) => now - s.at < SKIP_UNDO_MS && s.effectiveAt > now);
  if (state.ping && state.ping.phase === "pending" && now - state.ping.sentAt > SLOW_MS) { state.ping.phase = "slow"; changed = true; }
  // The list is redrawn only when something changed (or once a minute for countdowns), so a
  // click is never lost to a redraw; the phone line is cheap and updates every second.
  if (changed || now - lastContentRender > 60_000) render();
  else if (state.user) renderPhone();
}
let lastContentRender = 0;

// ---------- commands ----------
function newId() {
  const bytes = crypto.getRandomValues(new Uint8Array(18));
  return "w" + btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function wake() {
  const token = await state.user.getIdToken();
  const response = await fetch(WAKE_URL, { method: "POST", headers: { authorization: `Bearer ${token}` } });
  if (response.ok) return null;
  const body = await response.json().catch(() => ({}));
  return body.error || `http-${response.status}`;
}

const WAKE_ERRORS = {
  "phone-not-registered": "The phone has not registered for pushes yet. Open Ringwise on it once.",
  "phone-push-address-stale": "The phone's push address is out of date. Open Ringwise on it once.",
  "relay-not-configured": "The relay is not set up yet (push key missing).",
  "not-allowed": "This account is not the one allowed to control the phone.",
  "too-many": "Too many requests in a minute. Wait a moment.",
};

// New alarms, typed: create.js.
const create = setUpCreate({ db, phone: () => state.phone, loaded: () => state.loaded && !state.phoneError, wake, wakeErrors: WAKE_ERRORS, newId, toast, esc, zone });

/**
 * Sends one command and follows it until the phone answers. `key` ties the progress line to a
 * card; while a card has a command in flight its buttons stay off, so nothing is sent twice.
 */
async function send(action, target, extra = {}) {
  if (!state.user) return;
  const key = extra.key || (target ? rowKey(target) : "__ping");
  const existing = state.rows.get(key);
  if (existing && ["pending", "slow", "unsure"].includes(existing.phase)) return;
  const id = newId();
  const command = {
    schemaVersion: 1,
    action,
    alarmId: target?.alarmId || "",
    occurrenceId: target?.occurrenceId || "",
    scheduledAt: Number(target?.scheduledAt || 0),
    revision: Number(target?.revision || 0),
    expectedUpdatedAt: Number(target?.updatedAt || 0),
    expectedEffectiveAt: Number(target?.effectiveAt || 0),
    minutes: Number(extra.minutes || 0),
    title: String(target?.title || "").slice(0, 200),
    status: "pending",
    createdAt: serverTimestamp(),
  };
  const confirmedAtMs = Date.now();
  if (action === "delete") command.confirmedAt = Timestamp.fromMillis(confirmedAtMs);
  const row = { phase: "pending", text: extra.sending || "Sending to the phone…", commandId: id, sentAt: Date.now(), action, target };
  state.rows.set(key, row);
  state.openLater = null;
  state.confirmDismiss = null;
  state.confirmDelete = null;
  render();
  const reference = doc(db, "users", state.user.uid, "remoteCommands", id);
  try {
    // A delete is written in a transaction, which fails while offline instead of waiting in the
    // browser: a queued write would get its server time (the phone's 3-minute clock) only when
    // the connection came back, long after this page had said nothing would change.
    if (action === "delete") await runTransaction(db, async (transaction) => { transaction.set(reference, command); });
    else await setDoc(reference, command);
  } catch (error) {
    if (action !== "delete") {
      Object.assign(row, { phase: "failed", text: `Could not send (${error?.code || error}).`, finishedAt: Date.now() });
      render();
      return;
    }
    // A failed delete may still have reached the server (its reply lost, then a retry refused
    // because the command already existed), so it is checked there rather than assumed either way.
    Object.assign(row, { phase: "unsure", text: "Couldn't confirm the server got this. Checking whether it did…" });
    render();
    const landed = await deleteLanded(reference, confirmedAtMs, row);
    if (!landed) {
      Object.assign(row, {
        phase: "failed",
        finishedAt: Date.now(),
        text: landed === null
          ? "Still can't reach the server, so it's not known whether this was sent. Check the alarm on the phone."
          : error?.code === "permission-denied"
            ? "The server refused it, so nothing was deleted. If this keeps happening, check this device's clock."
            : "It never reached the server, so nothing was deleted. Try again.",
      });
      render();
      return;
    }
    Object.assign(row, { phase: "pending", text: "It did reach the server." });
  }
  const stop = onSnapshot(reference, (snapshot) => {
    const data = snapshot.data();
    if (!data || data.status === "pending") return;
    stop();
    const phase = data.status === "done" ? "done" : data.status === "expired" ? "expired" : "failed";
    Object.assign(row, { phase, text: data.message || data.status, finishedAt: Date.now() });
    // A late answer (after the 4-minute line was cleared) comes back to its card, unless a
    // newer command for that card has taken the line since.
    if (!state.rows.has(key)) state.rows.set(key, row);
    if (phase !== "done") toast(data.message || data.status);
    if (phase === "done" && action === "skip" && target) {
      state.skipped.unshift({ ...target, at: Date.now() });
    }
    if (phase === "done" && action === "undoSkip" && target) {
      // The alarm is back in the list: drop its skipped row and the old "Skipped" line.
      state.skipped = state.skipped.filter((s) => rowKey(s) !== rowKey(target));
      state.rows.delete(rowKey(target));
      setTimeout(() => { state.rows.delete(key); render(); }, 4000);
    }
    if (phase === "done" && action === "delete" && target) {
      // Its card goes with the phone's next state; an Undo row for a skip of it could only fail.
      state.skipped = state.skipped.filter((s) => s.alarmId !== target.alarmId);
    }
    if (phase === "done") toast(data.message);
    render();
  }, () => {});
  row.stop = stop;
  row.text = "Waking the phone…";
  render();
  const problem = await wake().catch(() => "network");
  if (problem && (row.phase === "pending" || row.phase === "slow")) {
    row.text = `${WAKE_ERRORS[problem] || `The phone could not be woken (${problem}).`} Waiting for its next check…`;
    row.phase = "slow";
  } else if (row.phase === "pending") {
    row.text = "Wake-up sent, waiting for the phone's answer…";
  }
  render();
}

/**
 * After a failed delete: true once it is seen on the server, false once it is not there past the
 * point the rules would still take it. Keeps checking while the page is open (every 30 s after
 * 10 min), so a connection that comes back much later still settles it; null on sign-out.
 */
async function deleteLanded(reference, confirmedAtMs, row) {
  const started = Date.now();
  while (state.user) {
    const long = Date.now() - started > 600_000;
    try {
      const snapshot = await getDocFromServer(reference);
      if (snapshot.exists()) return true;
      if (Date.now() > confirmedAtMs + DELETE_LAND_LIMIT_MS) return false;
      row.text = "It hasn't reached the server so far. Checking until it no longer could…";
    } catch {
      row.text = long
        ? "Still can't reach the server, so it's not known whether this was sent. Check the alarm on the phone before trying again. This updates when the connection is back."
        : "Couldn't confirm the server got this. Waiting for the connection to check…";
    }
    render();
    await new Promise((resolve) => setTimeout(resolve, long ? 30_000 : 3000));
  }
  return null;
}

async function ping(auto) {
  if (!state.user) return;
  if (auto && Date.now() - state.lastPingAt < PING_EVERY_MS) return;
  state.lastPingAt = Date.now();
  state.ping = { phase: "pending", sentAt: Date.now() };
  render();
  const id = newId();
  try {
    const reference = doc(db, "users", state.user.uid, "remoteCommands", id);
    await setDoc(reference, {
      schemaVersion: 1, action: "ping", alarmId: "", occurrenceId: "", scheduledAt: 0, revision: 0,
      expectedUpdatedAt: 0, expectedEffectiveAt: 0, minutes: 0, title: "", status: "pending",
      createdAt: serverTimestamp(),
    });
    // Follows the phone's own answer to this check (not the clock), like any other command.
    const sentAt = state.ping.sentAt;
    const stop = onSnapshot(reference, (snapshot) => {
      const data = snapshot.data();
      if (!data || data.status === "pending") return;
      stop();
      if (state.ping?.sentAt !== sentAt) return;
      state.ping = data.status === "done"
        ? { ...state.ping, phase: "done" }
        : { ...state.ping, phase: "slow", text: data.message };
      render();
    }, () => {});
    const problem = await wake().catch(() => "network");
    if (problem && state.ping?.phase === "pending") {
      state.ping = { ...state.ping, phase: "slow", text: WAKE_ERRORS[problem] || `Could not wake the phone (${problem}).` };
    }
  } catch (error) {
    state.ping = { phase: "slow", sentAt: Date.now(), text: `Could not check (${error?.code || error}).` };
  }
  render();
}

// ---------- rendering ----------
function render() {
  if (!state.user) return;
  renderPhone();
  renderAlerts();
  renderAiPair();
  renderContent();
  lastContentRender = Date.now();
}

function renderPhone() {
  const phone = state.phone;
  const ping = state.ping;
  let dot = "old", title = "Phone", line = "";
  if (state.phoneError) {
    dot = "bad"; line = esc(state.phoneError);
  } else if (!state.loaded) {
    dot = "wait"; line = "Loading…";
  } else if (!phone) {
    dot = ping?.phase === "pending" ? "wait" : "bad";
    line = "No phone has published yet. Open Ringwise 0.2.75 or later on the phone that rings, signed in to sync.";
  } else {
    title = esc(phone.deviceName || "Phone");
    const age = Date.now() - publishedMs();
    const battery = phone.battery >= 0
      ? `<span class="battery">${batteryIcon(phone.battery, phone.charging)} ${phone.battery}%${phone.charging ? " · charging" : ""}</span>` : "";
    if (ping?.phase === "pending") {
      dot = "wait"; line = `Checking the phone… · last heard ${agoLabel(publishedMs())}`;
    } else if (ping?.phase === "slow") {
      dot = "bad";
      line = ping.text ? `${esc(ping.text)} Last heard ${agoLabel(publishedMs())}.`
        : heardRecently() ? `Heard ${agoLabel(publishedMs())}, no answer yet. Try opening Ringwise on the phone.`
          : `Not answering: it may be asleep, offline or switched off. Last heard ${agoLabel(publishedMs())}.`;
    } else {
      dot = age < 120_000 ? "ok" : age < 30 * 60_000 ? "ok" : "old";
      line = `Heard ${agoLabel(publishedMs())}`;
    }
    if (battery) line += ` · ${battery}`;
  }
  const busy = ping?.phase === "pending";
  $("phone").innerHTML = `
    <div class="icon"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="6" y="2" width="12" height="20" rx="3"/><path d="M11 18h2"/></svg><span class="dot ${dot}"></span></div>
    <div class="text"><b>${title}</b><div class="line dim">${line}</div></div>
    <button class="check" data-act="ping" type="button" ${busy ? "disabled" : ""}>${busy ? "Checking…" : "Check"}</button>`;
}

function batteryIcon(level, charging) {
  const w = Math.max(1, Math.round(12 * level / 100));
  const color = level <= 15 && !charging ? "#FF6B47" : charging ? "#5ED6A0" : "currentColor";
  return `<svg width="20" height="12" viewBox="0 0 20 12" aria-hidden="true"><rect x=".75" y=".75" width="16" height="10.5" rx="2.5" fill="none" stroke="currentColor" stroke-width="1.5" opacity=".7"/><rect x="18" y="4" width="1.6" height="4" rx=".8" fill="currentColor" opacity=".7"/><rect x="2.5" y="2.5" width="${w}" height="7" rx="1.2" fill="${color}"/></svg>`;
}

function statusHtml(key) {
  const row = state.rows.get(key);
  if (!row) return "";
  const icon = row.phase === "done"
    ? `<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="#06261A" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12l5 5L20 7"/></svg>`
    : row.phase === "failed" || row.phase === "expired"
      ? `<svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="#2A0A04" stroke-width="4" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>` : "";
  let text = row.text;
  if (row.phase === "slow" && !/Waiting for its next check/.test(text)) {
    text = noAnswerText();
  }
  return `<div class="status ${row.phase}" role="status"><span class="mark">${icon}</span><span>${esc(text)}</span></div>`;
}

const inFlight = (key) => ["pending", "slow", "unsure"].includes(state.rows.get(key)?.phase);

function renderContent() {
  const phone = state.phone;
  if (!phone) { $("content").innerHTML = ""; return; }
  const parts = [];
  const ringing = valid(phone.ringing);
  if (ringing.length) {
    parts.push(`<section class="section"><h2>Ringing now</h2>`);
    for (const r of ringing) {
      const key = `ring:${r.occurrenceId}`;
      const busy = inFlight(key);
      const confirming = state.confirmDismiss === r.occurrenceId;
      // Every length the phone offers (it publishes up to 16), each one tap, wrapping onto rows.
      const listed = [...new Set(nums(phone.snoozeChoices))];
      const snoozes = listed.length ? listed : [5, 10];
      parts.push(`<article class="card pane ringing ${busy ? "busy" : ""}">
        <div class="head"><div class="time">${timeHtml(r.effectiveAt)}</div>
          <div class="meta"><span class="pill"><i></i>Ringing</span><div class="title">${esc(r.title)}</div></div></div>
        <div class="snooze-label dim">Snooze</div>
        <div class="snoozes" role="group" aria-label="Snooze">
          ${snoozes.map((m) => `<button class="chip snooze" type="button" data-act="snooze" data-key="${esc(key)}" data-min="${m}" aria-label="Snooze ${esc(minutesLabel(m))}" ${busy ? "disabled" : ""}>${esc(snoozeLabel(m))}</button>`).join("")}
        </div>
        <div class="actions">
          <button class="btn danger ${confirming ? "confirm" : ""}" type="button" data-act="dismiss" data-key="${esc(key)}" ${busy ? "disabled" : ""}>${confirming ? "Tap again to dismiss" : "Dismiss"}</button>
        </div>${statusHtml(key)}</article>`);
    }
    parts.push(`</section>`);
  }
  // "Have you done it?": dismissed alarms that ask again until confirmed. Right under Ringing, since
  // each one rings again by itself when its time comes.
  const checks = valid(phone.checks);
  if (checks.length) {
    parts.push(`<section class="section"><h2>Have you done it? ${checks.length > 1 ? `<span class="count">${checks.length}</span>` : ""}</h2>`);
    for (const c of checks) {
      const key = `check:${c.occurrenceId}`;
      const busy = inFlight(key);
      const due = Number(c.dueAt) || 0;
      const again = due > Date.now() ? `Asks again at ${esc(timeText(due))} unless you confirm` : "Asking again now unless you confirm";
      parts.push(`<article class="card pane donecheck ${busy ? "busy" : ""}">
        <div class="head"><div class="time">${timeHtml(c.effectiveAt)}</div>
          <div class="meta"><span class="pill"><i></i>Waiting for you</span><div class="title">${esc(c.title)}</div><div class="when dim">${again}</div></div></div>
        <div class="actions"><button class="btn primary" type="button" data-act="confirmAwake" data-key="${esc(key)}" ${busy ? "disabled" : ""}>Yes, done</button></div>
        ${statusHtml(key)}</article>`);
    }
    parts.push(`</section>`);
  }
  const missed = valid(phone.missed);
  if (missed.length) {
    parts.push(`<section class="section"><h2>Missed <span class="count">${missed.length}</span></h2>`);
    for (const m of missed) {
      const key = `missed:${m.occurrenceId}`;
      const busy = inFlight(key);
      parts.push(`<article class="card pane missed">
        <div class="head"><div class="time">${timeHtml(m.effectiveAt)}</div>
          <div class="meta"><div class="title">${esc(m.title)}</div><div class="when dim">Missed · ${esc(dayLabel(m.effectiveAt))}</div></div></div>
        <div class="actions"><button class="btn primary" type="button" data-act="done" data-key="${esc(key)}" ${busy ? "disabled" : ""}>Mark done</button></div>
        ${statusHtml(key)}</article>`);
    }
    parts.push(`</section>`);
  }
  const alarms = valid(phone.alarms).filter((a) => a.effectiveAt > Date.now() - 60_000);
  // A question about an alarm that has since changed or gone is forgotten, so the next tap on
  // Delete asks about the alarm as it is now.
  if (state.confirmDelete && !alarms.some((a) => rowKey(a) === state.confirmDelete.key
    && Number(a.revision) === Number(state.confirmDelete.revision))) state.confirmDelete = null;
  parts.push(`<section class="section"><h2>Next alarms <span class="count">${alarms.length}</span></h2>`);
  for (const s of state.skipped) {
    const key = `undo:${rowKey(s)}`;
    const busy = inFlight(key);
    parts.push(`<div class="ghost"><span class="t"><s>${esc(timeText(s.effectiveAt))}</s> · ${esc(s.title)} <span class="dim">skipped</span></span>
      <button class="btn" type="button" data-act="undoSkip" data-key="${esc(key)}" ${busy ? "disabled" : ""}>Undo</button></div>${statusHtml(key)}`);
  }
  if (!alarms.length) {
    parts.push(`<div class="empty pane dim">No upcoming alarms on the phone.</div>`);
  }
  for (const a of alarms) {
    const key = rowKey(a);
    const busy = inFlight(key);
    const open = state.openLater === key;
    const limit = a.nextScheduledAt ? a.nextScheduledAt - a.effectiveAt : Infinity;
    const choices = nums(phone.moveChoices || []).filter((m) => m * 60_000 < limit);
    // A snooze is stored as a move; it is shown as Snoozed only, and offers no Normal time
    // (that would put a snoozed alarm back to a time already past).
    const snoozed = a.state === "SNOOZED";
    const moved = a.moved && !snoozed;
    // Normal time only while that time is still ahead (a moved snooze's has passed).
    const canRestore = moved && a.scheduledAt > Date.now() + 60_000;
    // Asks on the card first, and only about the alarm as shown: a new revision closes the question.
    const deleting = state.confirmDelete?.key === key && Number(state.confirmDelete.revision) === Number(a.revision);
    const badges = `${moved ? `<span class="badge moved">Moved</span>` : ""}${snoozed ? `<span class="badge snoozed">Snoozed</span>` : ""}`;
    parts.push(`<article class="card pane ${busy ? "busy" : ""}">
      <div class="head"><div class="time">${timeHtml(a.effectiveAt)}</div>
        <div class="meta"><div class="title">${repeatBadgeHtml(a.nextScheduledAt)}${esc(a.title)}${badges}</div>
          <div class="when dim">${esc(dayLabel(a.effectiveAt))} · ${esc(untilLabel(a.effectiveAt))}</div></div></div>
      <div class="actions">
        <button class="btn" type="button" data-act="skip" data-key="${esc(key)}" ${busy ? "disabled" : ""}>Skip</button>
        <button class="btn ${open ? "on" : ""}" type="button" data-act="later" data-key="${esc(key)}" ${busy || !choices.length ? "disabled" : ""} aria-expanded="${open}">Later</button>
        ${canRestore ? `<button class="btn" type="button" data-act="restore" data-key="${esc(key)}" ${busy ? "disabled" : ""}>Normal time</button>` : ""}
        <button class="btn quiet ${deleting ? "on" : ""}" type="button" data-act="askDelete" data-key="${esc(key)}" ${busy ? "disabled" : ""} aria-expanded="${deleting}">Delete</button>
      </div>
      ${deleting && !busy ? `<div class="ask-delete" role="group" aria-label="Delete alarm">
        <div class="q">Delete “${esc(a.title)}”?</div>
        <div class="dim">${a.nextScheduledAt ? "This removes the alarm and every repeat, not just this one." : "This removes the alarm."} It can't be undone from here.</div>
        <div class="actions"><button class="btn" type="button" data-act="cancelDelete" data-key="${esc(key)}">Cancel</button>
          <button class="btn danger" type="button" data-act="delete" data-key="${esc(key)}">Delete alarm</button></div>
      </div>` : ""}
      ${open ? `<div class="chips">${choices.map((m) => `<button class="chip" type="button" data-act="move" data-key="${esc(key)}" data-min="${m}">${chipLabel(m)}<span class="to">${esc(timeText(a.effectiveAt + m * 60_000))}</span></button>`).join("")}</div>` : ""}
      ${statusHtml(key)}</article>`);
  }
  parts.push(`</section>`);
  $("content").innerHTML = parts.join("");
}

function findTarget(key) {
  const phone = state.phone || {};
  if (key.startsWith("ring:")) return (phone.ringing || []).find((r) => `ring:${r.occurrenceId}` === key);
  if (key.startsWith("missed:")) return (phone.missed || []).find((m) => `missed:${m.occurrenceId}` === key);
  if (key.startsWith("check:")) return (phone.checks || []).find((c) => `check:${c.occurrenceId}` === key);
  if (key.startsWith("undo:")) return state.skipped.find((s) => `undo:${rowKey(s)}` === key);
  return (phone.alarms || []).find((a) => rowKey(a) === key);
}

let dismissTimer = 0;
document.addEventListener("click", (event) => {
  const button = event.target.closest("[data-act]");
  if (!button || button.disabled) return;
  const act = button.dataset.act;
  if (act === "ping") { ping(false); return; }
  const key = button.dataset.key;
  const target = findTarget(key);
  if (!target) return;
  const minutes = Number(button.dataset.min || 0);
  switch (act) {
    case "skip": send("skip", target); break;
    case "later":
      state.openLater = state.openLater === key ? null : key;
      state.confirmDelete = null;
      render();
      break;
    case "askDelete":
      state.confirmDelete = state.confirmDelete?.key === key && Number(state.confirmDelete.revision) === Number(target.revision)
        ? null : { key, revision: target.revision };
      state.openLater = null;
      render();
      if (state.confirmDelete) document.querySelector(`[data-act="cancelDelete"][data-key="${CSS.escape(key)}"]`)?.focus();
      break;
    case "cancelDelete": state.confirmDelete = null; render(); break;
    case "delete":
      // Only from the open question, for the alarm exactly as it was asked about.
      if (state.confirmDelete?.key !== key || Number(state.confirmDelete.revision) !== Number(target.revision)) {
        state.confirmDelete = null; render(); break;
      }
      send("delete", target, { sending: "Deleting on the phone…" });
      break;
    case "move": send("moveLater", target, { minutes, sending: `Moving it ${minutesLabel(minutes)} later…` }); break;
    case "restore": send("restore", target); break;
    case "undoSkip": send("undoSkip", target, { key }); break;
    case "snooze": send("snooze", target, { key, minutes }); break;
    case "done": send("done", target, { key }); break;
    case "confirmAwake": send("confirmAwake", target, { key }); break;
    case "dismiss":
      if (state.confirmDismiss === target.occurrenceId) {
        clearTimeout(dismissTimer);
        send("dismiss", target, { key });
      } else {
        state.confirmDismiss = target.occurrenceId;
        clearTimeout(dismissTimer);
        dismissTimer = setTimeout(() => { state.confirmDismiss = null; render(); }, DISMISS_CONFIRM_MS);
        render();
      }
      break;
  }
});

document.addEventListener("keydown", (event) => {
  // Escape closes the account menu first (back to its button), and only then a Delete question.
  if (event.key === "Escape" && !$("menu").hidden) {
    event.preventDefault();
    $("menu").hidden = true; $("avatar").setAttribute("aria-expanded", "false"); $("avatar").focus();
    return;
  }
  if (event.key === "Escape" && state.confirmDelete) { state.confirmDelete = null; render(); }
});

let toastTimer = 0;
function toast(text) {
  const el = $("toast");
  el.textContent = text;
  el.classList.remove("hide");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.add("hide"), 3500);
}

// ---------- alerts on this device ----------
const ALERTS_KEY = "ringwiseRemote.alerts";      // { on, browserId, token, writtenAt, later }
const TOKEN_REWRITE_MS = 24 * 3600_000;
// open: null = the box decides for itself (alertsOpen), true/false = opened or closed by hand.
// broken: alerts are switched on here but known not to arrive. seen: the last status drawn.
const alerts = { phase: "idle", text: "", supported: null, open: null, broken: false, seen: "" };
function loadAlerts() {
  try { return JSON.parse(localStorage.getItem(ALERTS_KEY) || "{}") || {}; } catch { return {}; }
}
function saveAlerts(value) {
  try { localStorage.setItem(ALERTS_KEY, JSON.stringify(value)); } catch { /* private window */ }
}
const isIos = () => /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
const isStandalone = () => window.matchMedia?.("(display-mode: standalone)").matches || navigator.standalone === true;
function browserLabel() {
  const ua = navigator.userAgent;
  const browser = /Edg\//.test(ua) ? "Edge" : /SamsungBrowser/.test(ua) ? "Samsung Internet" : /Firefox\//.test(ua) ? "Firefox"
    : /Chrome\//.test(ua) ? "Chrome" : /Safari\//.test(ua) ? "Safari" : "Browser";
  const device = /Android/.test(ua) ? "Android" : isIos() ? "iPhone" : /Mac OS X/.test(ua) ? "Mac" : /Windows/.test(ua) ? "Windows" : "this device";
  return `${browser} on ${device}`;
}
const browserName = () => browserLabel().split(" on ")[0];
function unblockHint() {
  const mac = /Mac OS X/.test(navigator.userAgent) && !isIos();
  const name = browserName();
  const os = mac ? `Check System Settings › Notifications › ${name} is allowed (Alerts style keeps it on screen), then ` : "";
  const site = name === "Safari" ? "Safari › Settings › Websites › Notifications: allow this site"
    : name === "Firefox" ? "click the icon left of the address and allow Notifications"
      : "click the icon left of the address › Site settings › Notifications: Allow";
  return `Check notification blockers first: AdGuard’s Stealth Mode › Browser API › Block Push API can block alerts even when permissions are allowed. ${os}${os ? site : site.charAt(0).toUpperCase() + site.slice(1)}, and reload this page.`;
}
function newBrowserId() {
  const bytes = crypto.getRandomValues(new Uint8Array(18));
  return "b" + btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

let workerRegistration = null;
async function worker() {
  if (!("serviceWorker" in navigator)) return null;
  workerRegistration ||= await navigator.serviceWorker.register("/sw.js");
  await navigator.serviceWorker.ready;
  return workerRegistration;
}
async function alertsSupported() {
  if (alerts.supported !== null) return alerts.supported;
  alerts.supported = !!(window.isSecureContext && "Notification" in window && "serviceWorker" in navigator
    && "PushManager" in window && await messagingSupported().catch(() => false));
  return alerts.supported;
}

/** Gets this browser's push address and stores it for the relay (as the owner, under the rules). */
async function registerBrowser(force) {
  const saved = loadAlerts();
  const registration = await worker();
  const token = await getToken(getMessaging(app), { serviceWorkerRegistration: registration });
  if (!token) throw new Error("no push address");
  const browserId = saved.browserId || newBrowserId();
  if (force || token !== saved.token || Date.now() - (saved.writtenAt || 0) > TOKEN_REWRITE_MS) {
    await setDoc(doc(db, "users", state.user.uid, "remoteBrowsers", browserId), {
      schemaVersion: 1, token, label: browserLabel(), updatedAt: serverTimestamp(),
    });
    saveAlerts({ on: true, browserId, token, writtenAt: Date.now() });
  } else {
    saveAlerts({ ...saved, on: true, browserId });
  }
  alerts.broken = false;
}

/** On sign-in: keeps a switched-on browser's push address current (it can rotate). */
async function refreshAlerts() {
  if (!(await alertsSupported())) { renderAlerts(); return; }
  worker().catch(() => {});
  if (loadAlerts().on && Notification.permission === "granted" && state.user) {
    // Rewritten on every visit: the relay forgets a browser whose push address went stale, and
    // the push address itself can change, so this keeps "Alerts on" true.
    registerBrowser(true).catch((error) => {
      alerts.phase = "error";
      alerts.broken = true;
      alerts.text = `Could not refresh alerts here (${error?.code || error?.message || error}).`;
      renderAlerts();
    });
  }
  renderAlerts();
}

async function turnAlertsOn() {
  alerts.phase = "busy"; alerts.text = "Turning alerts on…"; renderAlerts();
  try {
    const permission = await Notification.requestPermission();
    if (permission !== "granted") {
      // Denial can come from site/system permissions or an injected blocker.
      // The denied branch below already renders the troubleshooting instructions.
      alerts.phase = "error";
      alerts.text = permission === "denied"
        ? ""
        : `${browserName()} did not show a permission prompt. ${unblockHint()}`;
      renderAlerts();
      return;
    }
    await registerBrowser(true);
    // Stays open once, so the new alerts can be tested right away.
    alerts.phase = "idle"; alerts.text = ""; alerts.open = true;
    toast("Alerts are on for this device");
  } catch (error) {
    alerts.phase = "error";
    alerts.text = `Could not turn alerts on (${error?.code || error?.message || error}).`;
  }
  renderAlerts();
}

async function turnAlertsOff(later = false) {
  const saved = loadAlerts();
  alerts.phase = "busy"; alerts.text = "Turning alerts off…"; renderAlerts();
  try {
    if (saved.browserId) await deleteDoc(doc(db, "users", state.user.uid, "remoteBrowsers", saved.browserId));
    await deleteToken(getMessaging(app)).catch(() => {});
    // Turned off by hand, so the box doesn't come back offering it.
    saveAlerts({ browserId: saved.browserId, later });
    alerts.phase = "idle"; alerts.text = ""; alerts.broken = false;
    if (later) { alerts.open = false; toast("Alerts are off for this device"); }
  } catch (error) {
    alerts.phase = "error"; alerts.text = `Could not turn alerts off (${error?.code || error}).`;
  }
  renderAlerts();
}

async function testAlert() {
  const saved = loadAlerts();
  alerts.phase = "busy"; alerts.text = "Sending a test alert…"; renderAlerts();
  try {
    const token = await state.user.getIdToken();
    const response = await fetch(ALERT_URL, {
      method: "POST",
      headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
      body: JSON.stringify({ kind: "test", browserId: saved.browserId }),
    });
    const body = await response.json().catch(() => ({}));
    const gone = response.ok && !body.sent;
    if (response.ok) alerts.broken = gone;
    alerts.phase = response.ok && body.sent ? "idle" : "error";
    alerts.text = response.ok && body.sent ? "Test sent. It should appear in a few seconds."
      : response.ok ? "This device is not registered any more. Turn alerts off and on again."
        : `The test could not be sent (${body.error || response.status}).`;
  } catch (error) {
    alerts.phase = "error"; alerts.text = `The test could not be sent (${error?.message || error}).`;
  }
  renderAlerts();
}

/**
 * Where alerts stand on this device. "problem" is only for a device where they were switched on and
 * can't be relied on now; "setup" is one where they could be switched on; "none" can't have them.
 */
function alertsStatus() {
  if (alerts.supported === null) return "checking";
  const on = !!loadAlerts().on;
  if (!alerts.supported) return on ? "problem" : isIos() && !isStandalone() ? "setup" : "none";
  if (Notification.permission !== "granted") return on ? "problem" : "setup";
  return !on ? "setup" : alerts.broken ? "problem" : "on";
}
/** The box is closed while alerts work; it opens by itself only to be set up or when they broke. */
function alertsOpen(status) {
  return alerts.open ?? (status === "problem" || (status === "setup" && !loadAlerts().later));
}
function toggleAlerts() {
  const status = alertsStatus();
  alerts.open = !alertsOpen(status);
  if (!alerts.open) {
    if (status === "setup") saveAlerts({ ...loadAlerts(), later: true });
    if (alerts.phase !== "busy" && !alerts.broken) { alerts.phase = "idle"; alerts.text = ""; }
  }
  renderAlerts();
}

const BELL_LABELS = { checking: "Alerts", on: "Alerts on", setup: "Alerts off", none: "Alerts not available here", problem: "Alerts need attention" };
function renderAlerts() {
  const el = $("alerts");
  if (!el || !state.user) return;
  const status = alertsStatus();
  // A problem that starts while the box is closed opens it once more.
  if (status !== alerts.seen && status === "problem" && alerts.open === false) alerts.open = null;
  alerts.seen = status;
  const open = alertsOpen(status);
  const busy = alerts.phase === "busy";
  const off = status === "setup" || status === "none";
  const bell = $("bell");
  bell.className = `bellbtn glass ${status}`;
  bell.setAttribute("aria-expanded", String(open));
  bell.setAttribute("aria-label", BELL_LABELS[status]);
  bell.title = BELL_LABELS[status];
  const bellHtml = `<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9"/><path d="M10.3 21a1.94 1.94 0 0 0 3.4 0"/>${off ? `<path d="M3 3l18 18"/>` : ""}</svg>${status === "on" ? `<span class="dot ok"></span>` : status === "problem" ? `<span class="dot bad"></span>` : ""}`;
  if (bell.drawn !== bellHtml) { bell.innerHTML = bellHtml; bell.drawn = bellHtml; }

  let line = "", buttons = "";
  const onButton = (label) => `<button class="check primary" type="button" data-alerts="on" ${busy ? "disabled" : ""}>${label}</button>`;
  if (status === "checking") {
    line = "Checking whether this browser can show alerts…";
  } else if (!alerts.supported) {
    line = isIos() && !isStandalone()
      ? "On iPhone, add this page to the Home Screen (Share › Add to Home Screen), open it from there, then turn alerts on."
      : "This browser cannot show alerts from this page.";
  } else if (Notification.permission === "denied") {
    // The API reports the denial, not its cause; AdGuard can override this value.
    line = `${esc(browserName())} reports notifications as blocked. The browser does not identify the cause. ${esc(unblockHint())}`;
    buttons = onButton("Try again");
  } else if (loadAlerts().on && Notification.permission === "granted") {
    line = alerts.broken ? `<b>Alerts may not reach this device.</b>`
      : `<b>Alerts on</b> for ${esc(browserLabel())}: when ringing starts, then every minute.`;
    buttons = `<button class="check" type="button" data-alerts="test" ${busy ? "disabled" : ""}>Test</button>
      <button class="check" type="button" data-alerts="off" ${busy ? "disabled" : ""}>Turn off</button>`;
  } else if (status === "problem") {
    line = `<b>Alerts stopped here.</b> This browser wants your permission again.`;
    buttons = onButton("Alert me here");
  } else {
    line = "Get a notification here when an alarm rings on your phone.";
    buttons = onButton("Alert me here");
  }
  const note = alerts.text ? `<div class="note ${alerts.phase === "error" ? "bad" : ""}">${esc(alerts.text)}</div>` : "";
  const html = `<div class="fold"><div class="alerts-row ${status}"><div class="text dim">${line}${note}</div>
    <button class="close" type="button" data-alerts="toggle" aria-label="Hide alerts"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg></button>
    ${buttons ? `<div class="buttons">${buttons}</div>` : ""}</div></div>`;
  // Redrawn only when it changed, so a tap is never lost to a redraw.
  const focused = globalThis.document?.activeElement;
  const act = focused && el.contains?.(focused) ? focused.dataset.alerts : focused === globalThis.document?.body ? alerts.focus : "";
  if (el.drawn !== html) { el.innerHTML = html; el.drawn = html; }
  el.className = `alerts foldable ${open ? "open" : ""}`;
  el.inert = !open; // closed: its buttons can't be tapped, tabbed to or read out
  // Keyboard and VoiceOver keep their place: the same button after a redraw (also once it is back
  // on after being busy), the bell when the box closes.
  alerts.focus = "";
  if (!act || !globalThis.document) return;
  if (!open) { bell.focus(); return; }
  if (busy) { alerts.focus = act; return; }
  (el.querySelector(`[data-alerts="${act}"]`) || el.querySelector(".buttons button") || el.querySelector(".close")).focus();
}

// Rohit's ai (on his Mac) asks to set alarms (2026-11-20): one-time alarms two days before a plan's reset runs out.
// ai's Settings opens this page with ?ai=<one-time code>&to=<ai's address>; once he allows it, this page hands ai
// his sign-in (Firebase's refresh token) for this project, so it can send the phone a "create" command as him.
// Only ever to ai's own address on his Tailscale network, never anywhere a link names.
const AI_HOST = /\.example-tailnet\.ts\.net$/;
const aiPair = (() => {
  try {
    const params = new URLSearchParams(location.search);
    const code = params.get("ai"), to = params.get("to");
    if (code && to) {
      sessionStorage.setItem("aiPair", JSON.stringify({ code, to }));
      history.replaceState(null, "", location.pathname + location.hash);
    }
    return JSON.parse(sessionStorage.getItem("aiPair") || "null");
  } catch { return null; }
})();
const aiState = { phase: aiPair ? "ask" : "none", text: "" };
function aiAddressOk(to) {
  try { const u = new URL(to); return u.protocol === "https:" && AI_HOST.test(u.hostname); } catch { return false; }
}
function renderAiPair() {
  const el = $("aipair");
  if (!el) return;
  if (aiState.phase === "none" || !state.user) { el.innerHTML = ""; return; }
  const busy = aiState.phase === "busy";
  let line, buttons = "";
  if (!aiAddressOk(aiPair?.to || "")) {
    line = "This link asks to send your sign-in somewhere that isn't your ai, so nothing was sent.";
  } else if (aiState.phase === "done") {
    line = `<b>Done.</b> ai on your Mac can now set alarms on your phone. ${esc(aiState.text)}`;
  } else {
    line = "<b>ai on your Mac</b> asks to set alarms on your phone: a one-time alarm two days before a plan's reset runs out. It can only add alarms, as you.";
    buttons = `<button class="check primary" type="button" data-aipair="allow" ${busy ? "disabled" : ""}>Allow</button>
      <button class="check" type="button" data-aipair="no" ${busy ? "disabled" : ""}>Not now</button>`;
  }
  const note = aiState.phase === "error" ? `<div class="note bad">${esc(aiState.text)}</div>` : "";
  el.innerHTML = `<div class="alerts-row"><span class="bell">⏰</span><div class="text dim">${line}${note}</div><div class="buttons">${buttons}</div></div>`;
}
async function allowAi() {
  if (!aiPair || !aiAddressOk(aiPair.to) || !state.user) return;
  Object.assign(aiState, { phase: "busy", text: "" });
  renderAiPair();
  try {
    const body = { code: aiPair.code, uid: state.user.uid, refreshToken: state.user.refreshToken,
      apiKey: config.apiKey, projectId: config.projectId };
    // text/plain: a simple request, no preflight; ai answers it for this page's origin only
    const response = await fetch(new URL("/api/ringwise/pair", aiPair.to), {
      method: "POST", headers: { "content-type": "text/plain" }, body: JSON.stringify(body),
    });
    const answer = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(answer.msg || `ai answered ${response.status}`);
    sessionStorage.removeItem("aiPair");
    Object.assign(aiState, { phase: "done", text: answer.msg || "" });
  } catch (error) {
    Object.assign(aiState, { phase: "error", text: `Couldn't reach ai: ${error?.message || error}. Is the Mac on?` });
  }
  renderAiPair();
}
document.addEventListener("click", (event) => {
  const button = event.target.closest("[data-aipair]");
  if (!button || button.disabled) return;
  if (button.dataset.aipair === "allow") allowAi();
  else { sessionStorage.removeItem("aiPair"); aiState.phase = "none"; renderAiPair(); }
});

document.addEventListener("click", (event) => {
  const button = event.target.closest("[data-alerts]");
  if (!button || button.disabled) return;
  const act = button.dataset.alerts;
  if (act === "toggle") toggleAlerts();
  else if (act === "on") turnAlertsOn();
  else if (act === "off") turnAlertsOff(true);
  else if (act === "test") testAlert();
});

// "Snooze" on a ringing notification opens (or focuses) this page, which sends the snooze once
// the phone's state shows that alarm still ringing.
let pendingSnooze = null;
function queueSnooze(occurrenceId, minutes) {
  if (!occurrenceId || !(Number(minutes) > 0)) return;
  pendingSnooze = { occurrenceId: String(occurrenceId), minutes: Number(minutes), at: Date.now() };
  applyPendingSnooze();
}
function applyPendingSnooze() {
  if (!pendingSnooze || !state.phone) return;
  if (Date.now() - pendingSnooze.at > 120_000) {
    pendingSnooze = null;
    toast("The phone has not shown that alarm ringing, so nothing was snoozed.");
    return;
  }
  const target = (state.phone.ringing || []).find((r) => r.occurrenceId === pendingSnooze.occurrenceId);
  if (!target) {
    // Only a state the phone published after the tap can say the ring is over; an older one
    // may simply predate it. Keep waiting (the page checks the phone when it opens).
    if (publishedMs() > pendingSnooze.at) {
      pendingSnooze = null;
      toast("That alarm is no longer ringing.");
    }
    return;
  }
  const { minutes } = pendingSnooze;
  pendingSnooze = null;
  send("snooze", target, { key: `ring:${target.occurrenceId}`, minutes });
}
// "Yes, done" on a "Have you done it?" notification works the same way: sent once the phone's
// state shows that check still waiting.
let pendingConfirm = null;
function queueConfirm(occurrenceId) {
  if (!occurrenceId) return;
  pendingConfirm = { occurrenceId: String(occurrenceId), at: Date.now() };
  applyPendingConfirm();
}
function applyPendingConfirm() {
  if (!pendingConfirm || !state.phone) return;
  if (Date.now() - pendingConfirm.at > 120_000) {
    pendingConfirm = null;
    toast("The phone has not shown that check, so nothing was confirmed.");
    return;
  }
  const target = (state.phone.checks || []).find((c) => c.occurrenceId === pendingConfirm.occurrenceId);
  if (!target) {
    // As with snooze: only a state published after the tap can say the check has ended.
    if (publishedMs() > pendingConfirm.at) {
      pendingConfirm = null;
      toast("That check has already ended: it was answered, or the alarm is ringing again.");
    }
    return;
  }
  pendingConfirm = null;
  send("confirmAwake", target, { key: `check:${target.occurrenceId}` });
}
if (params.has("snooze") || params.has("done")) {
  if (params.has("snooze")) queueSnooze(params.get("snooze"), params.get("min"));
  if (params.has("done")) queueConfirm(params.get("done"));
  history.replaceState(null, "", location.pathname + (EMULATOR ? "?emulator" : ""));
}
// Lets the alerts worker check the alarm cards still showing here against the relay (one whose
// alarm already ended goes).
navigator.serviceWorker?.ready.then((registration) => registration.active?.postMessage({ type: "ringwise-check-cards" })).catch(() => {});
// On the visit that brings a new worker, the message above can reach the old one (which has no
// check): ask again once the new worker takes over this page (review 2026-11-24).
navigator.serviceWorker?.addEventListener("controllerchange", () => {
  navigator.serviceWorker.controller?.postMessage({ type: "ringwise-check-cards" });
});
navigator.serviceWorker?.addEventListener("message", (event) => {
  const message = event.data || {};
  if (message.type !== "ringwise-open") return;
  if (message.snooze) queueSnooze(message.snooze.occurrenceId, message.snooze.minutes);
  if (message.confirm) queueConfirm(message.confirm.occurrenceId);
});

// Test hooks (local emulator runs only).
if (EMULATOR) {
  window.__ringwiseRemote = {
    signIn: (email, password) => signInWithEmailAndPassword(auth, email, password),
    state,
    render,
    create,
  };
}
