import { after, before, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from "@firebase/rules-unit-testing";
import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  serverTimestamp,
  setDoc,
  Timestamp,
  updateDoc,
  writeBatch,
} from "firebase/firestore";

const projectId = "demo-ringwise-sync";
let environment;

before(async () => {
  environment = await initializeTestEnvironment({
    projectId,
    firestore: {
      host: "127.0.0.1",
      port: 8088,
      rules: fs.readFileSync(new URL("../firebase/firestore.rules", import.meta.url), "utf8"),
    },
  });
});

beforeEach(async () => {
  await environment.clearFirestore();
});

after(async () => {
  await environment.cleanup();
});

function alarm(overrides = {}) {
  return {
    schemaVersion: 1,
    recordId: "alarm-1",
    revision: 1,
    baseRevision: null,
    deleted: false,
    payload: "encrypted-or-versioned-alarm-payload",
    payloadHash: "sha256-fingerprint",
    commandId: "command-1",
    deviceId: "device-1",
    clientUpdatedAt: Timestamp.now(),
    serverUpdatedAt: serverTimestamp(),
    ...overrides,
  };
}

function alarmDocument(database, userId = "alice", alarmId = "alarm-1") {
  return doc(database, "users", userId, "alarms", alarmId);
}

function redditSetup(overrides = {}) {
  return {
    schemaVersion: 1,
    revision: 1,
    baseRevision: null,
    setupJson: '{"schemaVersion":1,"alerts":[]}',
    setupHash: "sha256-fingerprint",
    deviceId: "device-1",
    clientUpdatedAt: Timestamp.now(),
    serverUpdatedAt: serverTimestamp(),
    ...overrides,
  };
}

function redditSetupDocument(database, userId = "alice") {
  return doc(database, "users", userId, "redditSetups", "current");
}

const redditReceiptId = "a".repeat(64);

function redditReadReceipt(overrides = {}) {
  return {
    schemaVersion: 1,
    notificationKey: "post:abc123",
    keyHash: redditReceiptId,
    deviceId: "device-1",
    clientOpenedAt: Timestamp.now(),
    serverOpenedAt: serverTimestamp(),
    ...overrides,
  };
}

function redditReadReceiptDocument(database, userId = "alice", receiptId = redditReceiptId) {
  return doc(database, "users", userId, "redditReadReceipts", receiptId);
}

test("unauthenticated clients cannot read or create alarms", async () => {
  const database = environment.unauthenticatedContext().firestore();

  await assertFails(setDoc(alarmDocument(database), alarm()));
  await assertFails(getDoc(alarmDocument(database)));
});

test("a signed-in user cannot access another user's alarms", async () => {
  const database = environment.authenticatedContext("alice").firestore();

  await assertFails(setDoc(alarmDocument(database, "bob"), alarm()));
  await assertFails(getDoc(alarmDocument(database, "bob")));
});

test("the owner can create and read a valid alarm", async () => {
  const database = environment.authenticatedContext("alice").firestore();
  const reference = alarmDocument(database);

  await assertSucceeds(setDoc(reference, alarm()));
  await assertSucceeds(getDoc(reference));
});

test("unknown fields and oversized payloads are rejected", async () => {
  const database = environment.authenticatedContext("alice").firestore();

  await assertFails(setDoc(alarmDocument(database), alarm({ unexpected: true })));
  await assertFails(
    setDoc(alarmDocument(database), alarm({ payload: "x".repeat(262145) })),
  );
});

test("stale revisions cannot overwrite an alarm but its direct successor can", async () => {
  const database = environment.authenticatedContext("alice").firestore();
  const reference = alarmDocument(database);
  await assertSucceeds(setDoc(reference, alarm()));

  await assertFails(
    setDoc(reference, alarm({ revision: 2, baseRevision: 99, commandId: "stale" })),
  );
  await assertSucceeds(
    setDoc(reference, alarm({ revision: 2, baseRevision: 1, commandId: "next" })),
  );
});

test("physical deletion is denied and a revisioned tombstone is accepted", async () => {
  const database = environment.authenticatedContext("alice").firestore();
  const reference = alarmDocument(database);
  await assertSucceeds(setDoc(reference, alarm()));

  await assertFails(deleteDoc(reference));
  await assertSucceeds(
    setDoc(
      reference,
      alarm({
        revision: 2,
        baseRevision: 1,
        deleted: true,
        payload: null,
        payloadHash: null,
        commandId: "delete-1",
      }),
    ),
  );
});

test("a stale write aborts its entire first-sync batch", async () => {
  const database = environment.authenticatedContext("alice").firestore();
  const existing = alarmDocument(database);
  const newAlarm = alarmDocument(database, "alice", "alarm-2");
  await assertSucceeds(setDoc(existing, alarm()));

  const batch = writeBatch(database);
  batch.set(
    existing,
    alarm({ revision: 2, baseRevision: 99, commandId: "stale-in-batch" }),
  );
  batch.set(
    newAlarm,
    alarm({ recordId: "alarm-2", commandId: "new-in-batch" }),
  );

  await assertFails(batch.commit());
  const newSnapshot = await assertSucceeds(getDoc(newAlarm));
  const existingSnapshot = await assertSucceeds(getDoc(existing));
  assert.equal(newSnapshot.exists(), false);
  assert.equal(existingSnapshot.data().revision, 1);
});

test("new devices start with ringing disabled and remain private to the owner", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  const reference = doc(alice, "users", "alice", "devices", "device-1");
  const initialDevice = {
    deviceId: "device-1",
    name: "Pixel test phone",
    ringEnabled: false,
    active: true,
    protocolVersion: 1,
    createdAt: serverTimestamp(),
    lastSeenAt: serverTimestamp(),
  };

  await assertSucceeds(setDoc(reference, initialDevice));
  await assertFails(
    setDoc(doc(bob, "users", "alice", "devices", "device-2"), {
      ...initialDevice,
      deviceId: "device-2",
    }),
  );
  await assertSucceeds(
    updateDoc(reference, {
      ringEnabled: true,
      lastSeenAt: serverTimestamp(),
    }),
  );
});

test("a new device cannot opt into ringing in its create request", async () => {
  const database = environment.authenticatedContext("alice").firestore();
  const reference = doc(database, "users", "alice", "devices", "device-1");

  await assertFails(
    setDoc(reference, {
      deviceId: "device-1",
      name: "Unsafe phone",
      ringEnabled: true,
      active: true,
      protocolVersion: 1,
      createdAt: serverTimestamp(),
      lastSeenAt: serverTimestamp(),
    }),
  );
});

test("reddit setup is private, revisioned, and cannot be deleted", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  const reference = redditSetupDocument(alice);

  await assertFails(setDoc(redditSetupDocument(bob, "alice"), redditSetup()));
  await assertSucceeds(setDoc(reference, redditSetup()));
  await assertFails(
    setDoc(reference, redditSetup({ revision: 2, baseRevision: 99 })),
  );
  await assertSucceeds(
    setDoc(reference, redditSetup({ revision: 2, baseRevision: 1 })),
  );
  await assertFails(deleteDoc(reference));
});

test("reddit setup rejects unknown and oversized fields", async () => {
  const database = environment.authenticatedContext("alice").firestore();

  await assertFails(
    setDoc(redditSetupDocument(database), redditSetup({ unexpected: true })),
  );
  await assertFails(
    setDoc(
      redditSetupDocument(database),
      redditSetup({ setupJson: "x".repeat(262145) }),
    ),
  );
});

test("reddit read receipts are private, idempotent, and cannot be deleted", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  const reference = redditReadReceiptDocument(alice);

  await assertFails(
    setDoc(redditReadReceiptDocument(bob, "alice"), redditReadReceipt()),
  );
  await assertSucceeds(setDoc(reference, redditReadReceipt()));
  await assertSucceeds(
    setDoc(reference, redditReadReceipt({ deviceId: "device-2" })),
  );
  await assertFails(deleteDoc(reference));
});

test("reddit read receipts reject mismatched ids and malformed shapes", async () => {
  const database = environment.authenticatedContext("alice").firestore();

  await assertFails(
    setDoc(
      redditReadReceiptDocument(database, "alice", "b".repeat(64)),
      redditReadReceipt(),
    ),
  );
  await assertFails(
    setDoc(
      redditReadReceiptDocument(database),
      redditReadReceipt({ notificationKey: "x".repeat(4097) }),
    ),
  );
  await assertFails(
    setDoc(
      redditReadReceiptDocument(database),
      redditReadReceipt({ unexpected: true }),
    ),
  );
});

const redditPostId = "c".repeat(64);
function redditPost(overrides = {}) {
  return {
    schemaVersion: 1,
    notificationKey: "post:abc123",
    keyHash: redditPostId,
    url: "https://www.reddit.com/r/android/comments/abc123/example/",
    title: "An example post",
    subreddit: "r/android",
    capturedAt: 1793040000000,
    postTime: 1793040000000,
    phones: ["Pixel"],
    serverUpdatedAt: serverTimestamp(),
    ...overrides,
  };
}

function redditPostDocument(database, userId = "alice", postId = redditPostId) {
  return doc(database, "users", userId, "redditPosts", postId);
}

test("reddit posts are private, mergeable, and deletable by the owner", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  const reference = redditPostDocument(alice);

  await assertFails(setDoc(redditPostDocument(bob, "alice"), redditPost()));
  await assertSucceeds(setDoc(reference, redditPost()));
  await assertFails(getDoc(redditPostDocument(bob, "alice")));
  await assertSucceeds(getDoc(reference));
  await assertSucceeds(
    setDoc(reference, redditPost({ phones: ["Pixel", "Samsung"] }), { merge: true }),
  );
  await assertFails(deleteDoc(redditPostDocument(bob, "alice")));
  await assertSucceeds(deleteDoc(reference));
});

test("reddit posts reject mismatched ids, changed keys and malformed shapes", async () => {
  const database = environment.authenticatedContext("alice").firestore();

  await assertFails(
    setDoc(redditPostDocument(database, "alice", "d".repeat(64)), redditPost()),
  );
  await assertFails(setDoc(redditPostDocument(database), redditPost({ unexpected: true })));
  await assertFails(setDoc(redditPostDocument(database, "alice", "Z".repeat(64)),
      redditPost({ keyHash: "Z".repeat(64) })));
  await assertFails(setDoc(redditPostDocument(database), redditPost({ title: "" })));
  await assertFails(setDoc(redditPostDocument(database), redditPost({ title: "x".repeat(2001) })));
  await assertFails(setDoc(redditPostDocument(database), redditPost({ phones: [] })));
  await assertFails(setDoc(redditPostDocument(database), redditPost({ capturedAt: "soon" })));
  await assertFails(
    setDoc(redditPostDocument(database), redditPost({ serverUpdatedAt: Timestamp.now() })),
  );
  await assertSucceeds(setDoc(redditPostDocument(database), redditPost()));
  await assertFails(
    setDoc(redditPostDocument(database), redditPost({ notificationKey: "post:other" })),
  );
});

test("a receipt and the post's deletion commit together", async () => {
  const database = environment.authenticatedContext("alice").firestore();
  await assertSucceeds(setDoc(redditPostDocument(database), redditPost()));
  const batch = writeBatch(database);
  batch.set(redditReadReceiptDocument(database, "alice", redditPostId),
      redditReadReceipt({ keyHash: redditPostId }));
  batch.delete(redditPostDocument(database));
  await assertSucceeds(batch.commit());
  assert.equal((await getDoc(redditPostDocument(database))).exists(), false);
});

// Remote control (phone 0.2.75).

function remoteState(overrides = {}) {
  return {
    schemaVersion: 1,
    deviceId: "device-1",
    deviceName: "Pixel 11 Pro",
    appVersion: "0.2.75-dev",
    zoneId: "Asia/Kolkata",
    battery: 64,
    charging: true,
    reason: "wake",
    moveChoices: [5, 10, 15],
    snoozeChoices: [5, 10],
    alarms: [{ alarmId: "alarm-1", title: "Meds" }],
    ringing: [],
    missed: [],
    checks: [],
    publishedAt: serverTimestamp(),
    ...overrides,
  };
}

function remotePush(overrides = {}) {
  return {
    schemaVersion: 1,
    deviceId: "device-1",
    token: "fcm-token",
    updatedAt: serverTimestamp(),
    ...overrides,
  };
}

const remoteCommandId = "cmd_0123456789abcdef";

function remoteCommand(overrides = {}) {
  return {
    schemaVersion: 1,
    action: "skip",
    alarmId: "alarm-1",
    occurrenceId: "occurrence-1",
    scheduledAt: 1793100000000,
    revision: 3,
    expectedUpdatedAt: 0,
    expectedEffectiveAt: 1793100000000,
    minutes: 0,
    title: "Meds",
    status: "pending",
    createdAt: serverTimestamp(),
    ...overrides,
  };
}

function remoteAnswer(overrides = {}) {
  return {
    status: "done",
    message: "Skipped once.",
    handledBy: "device-1",
    handledAt: serverTimestamp(),
    ...overrides,
  };
}

const remoteDoc = (database, name, userId = "alice") => doc(database, "users", userId, "remote", name);
const commandDoc = (database, userId = "alice", id = remoteCommandId) =>
  doc(database, "users", userId, "remoteCommands", id);

test("remote state and push address are private to the owner", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  const guest = environment.unauthenticatedContext().firestore();

  await assertSucceeds(setDoc(remoteDoc(alice, "state"), remoteState()));
  await assertSucceeds(setDoc(remoteDoc(alice, "push"), remotePush()));
  await assertSucceeds(getDoc(remoteDoc(alice, "state")));
  await assertSucceeds(getDoc(remoteDoc(alice, "push")));
  for (const database of [bob, guest]) {
    await assertFails(getDoc(remoteDoc(database, "state", "alice")));
    await assertFails(getDoc(remoteDoc(database, "push", "alice")));
    await assertFails(setDoc(remoteDoc(database, "state", "alice"), remoteState()));
    await assertFails(setDoc(remoteDoc(database, "push", "alice"), remotePush()));
  }
  // Republishing replaces the whole state.
  await assertSucceeds(setDoc(remoteDoc(alice, "state"), remoteState({ battery: -1, reason: "sync" })));
  await assertSucceeds(deleteDoc(remoteDoc(alice, "push")));
  // Other names under remote are closed.
  await assertFails(setDoc(remoteDoc(alice, "other"), remotePush()));
});

test("remote state and push reject malformed shapes", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const state = remoteDoc(alice, "state");
  await assertFails(setDoc(state, remoteState({ unexpected: true })));
  await assertFails(setDoc(state, remoteState({ battery: 101 })));
  await assertFails(setDoc(state, remoteState({ battery: "full" })));
  await assertFails(setDoc(state, remoteState({ publishedAt: Timestamp.now() })));
  await assertFails(setDoc(state, remoteState({ alarms: new Array(41).fill({}) })));
  await assertFails(setDoc(state, remoteState({ deviceName: "" })));
  const { zoneId, ...withoutZone } = remoteState();
  await assertFails(setDoc(state, withoutZone));
  const push = remoteDoc(alice, "push");
  await assertFails(setDoc(push, remotePush({ token: "" })));
  await assertFails(setDoc(push, remotePush({ token: "x".repeat(4097) })));
  await assertFails(setDoc(push, remotePush({ updatedAt: Timestamp.now() })));
  await assertFails(setDoc(push, remotePush({ extra: 1 })));
});

test("remote commands are private, pending on create, and well formed", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();

  await assertFails(setDoc(commandDoc(bob, "alice"), remoteCommand()));
  await assertSucceeds(setDoc(commandDoc(alice), remoteCommand()));
  await assertFails(getDoc(commandDoc(bob, "alice")));
  await assertSucceeds(getDoc(commandDoc(alice)));
  await assertSucceeds(setDoc(commandDoc(alice, "alice", "ping_0123456789abcdef"),
    remoteCommand({ action: "ping", alarmId: "", occurrenceId: "", title: "" })));
  // ai sets a one-time alarm before a plan reset runs out (2026-11-20); never for another user
  const create = remoteCommand({ action: "create", alarmId: "", occurrenceId: "", revision: 0, expectedEffectiveAt: 0,
    scheduledAt: Date.now() + 2 * 86400000, title: "Claude weekly reset expires Thu" });
  await assertSucceeds(setDoc(commandDoc(alice, "alice", "create_0123456789abcd"), create));
  await assertFails(setDoc(commandDoc(bob, "alice", "create_bob_0123456789ab"), create));
  await assertFails(setDoc(commandDoc(alice, "alice", "create_long_0123456789a"), { ...create, title: "x".repeat(201) }));
  const ago = (seconds) => Timestamp.fromMillis(Date.now() - seconds * 1000);
  await assertSucceeds(setDoc(commandDoc(alice, "alice", "delete_0123456789ab"),
    remoteCommand({ action: "delete", confirmedAt: ago(1) })));
  for (const [name, confirmedAt] of [["missing", undefined], ["late", ago(75)], ["ahead", ago(-45)], ["text", "now"]]) {
    const command = remoteCommand({ action: "delete", confirmedAt });
    if (confirmedAt === undefined) delete command.confirmedAt;
    await assertFails(setDoc(commandDoc(alice, "alice", `delete_${name}_0123456789ab`), command));
  }
  await assertSucceeds(setDoc(commandDoc(alice, "alice", "delete_slowclk_0123456789"),
    remoteCommand({ action: "delete", confirmedAt: ago(40) })));
  await assertFails(setDoc(commandDoc(alice, "alice", "skip_confirmed_0123456789"),
    remoteCommand({ confirmedAt: ago(1) })));

  // A typed alarm: its words only on its own actions, its tap time on Set and Undo.
  const words = { text: "tomorrow 7 am gym", answers: ["am"], key: "wkey_0123456789abcdef", readAt: 1793100000000, fingerprint: "a".repeat(64), revisions: [1] };
  await assertSucceeds(setDoc(commandDoc(alice, "alice", "draft_0123456789abcd"), remoteCommand({ action: "draftAlarm", request: { ...words, key: "", fingerprint: "", revisions: [] } })));
  await assertFails(setDoc(commandDoc(bob, "alice", "draft_bob_0123456789"), remoteCommand({ action: "draftAlarm", request: words })));
  await assertFails(setDoc(commandDoc(alice, "alice", "draft_tap_0123456789a"), remoteCommand({ action: "draftAlarm", request: words, confirmedAt: ago(1) })));
  await assertFails(setDoc(commandDoc(alice, "alice", "draft_none_0123456789"), remoteCommand({ action: "draftAlarm" })));
  await assertFails(setDoc(commandDoc(alice, "alice", "skip_words_0123456789"), remoteCommand({ request: words })));
  for (const action of ["setAlarm", "undoAlarm"]) {
    await assertSucceeds(setDoc(commandDoc(alice, "alice", `${action}_ok_0123456789`), remoteCommand({ action, request: words, confirmedAt: ago(1) })));
    await assertFails(setDoc(commandDoc(alice, "alice", `${action}_no_0123456789`), remoteCommand({ action, request: words })));
    await assertFails(setDoc(commandDoc(alice, "alice", `${action}_late_0123456789`), remoteCommand({ action, request: words, confirmedAt: ago(75) })));
    await assertFails(setDoc(commandDoc(alice, "alice", `${action}_ahead_0123456789`), remoteCommand({ action, request: words, confirmedAt: ago(-45) })));
  }
  for (const [i, bad] of [{ text: "x".repeat(301) }, { answers: ["a", "b", "c", "d"] }, { answers: "am" }, { key: "has space here 12345" }, { readAt: "now" },
    { fingerprint: "a".repeat(65) }, { revisions: Array(25).fill(1) }, { more: 1 }].entries()) {
    await assertFails(setDoc(commandDoc(alice, "alice", `set_bad_${i}_0123456789`), remoteCommand({ action: "setAlarm", request: { ...words, ...bad }, confirmedAt: ago(1) })));
  }

  await assertFails(setDoc(commandDoc(alice, "alice", "short"), remoteCommand()));
  await assertFails(setDoc(commandDoc(alice, "alice", "bad.id_0123456789ab"), remoteCommand()));
  for (const bad of [
    { action: "deleteAll" },
    { status: "done" },
    { createdAt: Timestamp.now() },
    { minutes: 721 },
    { minutes: -5 },
    { title: "x".repeat(201) },
    { scheduledAt: "soon" },
    { unexpected: true },
  ]) {
    await assertFails(setDoc(commandDoc(alice, "alice", "bad_0123456789abcdef"), remoteCommand(bad)));
  }
});

test("a remote command is answered once and only in its answer fields", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  await assertSucceeds(setDoc(commandDoc(alice), remoteCommand()));

  await assertFails(updateDoc(commandDoc(bob, "alice"), remoteAnswer()));
  await assertFails(updateDoc(commandDoc(alice), remoteAnswer({ status: "pending" })));
  await assertFails(updateDoc(commandDoc(alice), remoteAnswer({ action: "dismiss" })));
  await assertFails(updateDoc(commandDoc(alice), remoteAnswer({ handledAt: Timestamp.now() })));
  await assertFails(updateDoc(commandDoc(alice), remoteAnswer({ message: "x".repeat(301) })));
  // Only a typed alarm's answer carries a reply, and the words themselves never change.
  await assertFails(updateDoc(commandDoc(alice), remoteAnswer({ reply: { kind: "preview" } })));
  const request = { text: "tea", answers: [], key: "", readAt: 0, fingerprint: "", revisions: [] };
  const draft = () => commandDoc(alice, "alice", "draft_0123456789abcd");
  await assertSucceeds(setDoc(draft(), remoteCommand({ action: "draftAlarm", request })));
  await assertFails(updateDoc(draft(), remoteAnswer({ reply: "preview" })));
  await assertFails(updateDoc(draft(), remoteAnswer({ request: { ...request, text: "coffee" } })));
  await assertSucceeds(updateDoc(draft(), remoteAnswer({ reply: { kind: "preview", items: [] } })));
  await assertSucceeds(updateDoc(commandDoc(alice), remoteAnswer()));
  // Answered already: no second answer.
  await assertFails(updateDoc(commandDoc(alice), remoteAnswer({ status: "failed" })));
  await assertFails(deleteDoc(commandDoc(bob, "alice")));
  await assertSucceeds(deleteDoc(commandDoc(alice)));
});

test("alert browsers are private to the owner and well formed", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  const guest = environment.unauthenticatedContext().firestore();
  const browser = (database, id = "browserMac01", userId = "alice") =>
    doc(database, "users", userId, "remoteBrowsers", id);
  const valid = (overrides = {}) => ({
    schemaVersion: 1, token: "web-push-token", label: "Chrome on Mac", updatedAt: serverTimestamp(), ...overrides,
  });
  await assertSucceeds(setDoc(browser(alice), valid()));
  await assertSucceeds(getDoc(browser(alice)));
  await assertSucceeds(getDocs(collection(alice, "users", "alice", "remoteBrowsers")));
  await assertSucceeds(setDoc(browser(alice), valid({ token: "rotated" })));
  for (const database of [bob, guest]) {
    await assertFails(getDoc(browser(database)));
    await assertFails(getDocs(collection(database, "users", "alice", "remoteBrowsers")));
    await assertFails(setDoc(browser(database), valid()));
    await assertFails(deleteDoc(browser(database)));
  }
  await assertFails(setDoc(browser(alice, "short"), valid()));
  await assertFails(setDoc(browser(alice, "has.a.dot.in"), valid()));
  await assertFails(setDoc(browser(alice), valid({ extra: 1 })));
  await assertFails(setDoc(browser(alice), valid({ token: "" })));
  await assertFails(setDoc(browser(alice), valid({ label: "x".repeat(81) })));
  await assertFails(setDoc(browser(alice), valid({ updatedAt: Timestamp.now() })));
  await assertFails(setDoc(browser(alice), valid({ schemaVersion: 2 })));
  await assertSucceeds(deleteDoc(browser(alice)));
});

function swipeLog(overrides = {}) {
  return {
    schemaVersion: 1,
    build: "2026-11-02 swipe log",
    userAgent: "Mozilla/5.0 (Macintosh) Chrome/156",
    log: '{"wheel":[[1,2,0,1,"move",3]],"notes":[]}',
    createdAt: serverTimestamp(),
    ...overrides,
  };
}

function swipeLogDocument(database, userId = "alice", logId = "1762100000000-ab12") {
  return doc(database, "users", userId, "swipeLogs", logId);
}

test("swipe logs are private, written once, and deletable by the owner", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  const anonymous = environment.unauthenticatedContext().firestore();
  const reference = swipeLogDocument(alice);

  await assertFails(setDoc(swipeLogDocument(anonymous, "alice"), swipeLog()));
  await assertFails(setDoc(swipeLogDocument(bob, "alice"), swipeLog()));
  await assertSucceeds(setDoc(reference, swipeLog()));
  await assertSucceeds(getDoc(reference));
  await assertFails(getDoc(swipeLogDocument(bob, "alice")));
  await assertFails(setDoc(reference, swipeLog({ build: "changed" })));
  await assertFails(updateDoc(reference, { build: "changed" }));
  await assertFails(deleteDoc(swipeLogDocument(bob, "alice")));
  await assertSucceeds(deleteDoc(reference));
});

test("swipe logs reject unknown fields, bad times and oversized logs", async () => {
  const alice = environment.authenticatedContext("alice").firestore();

  await assertFails(setDoc(swipeLogDocument(alice, "alice", "a"), swipeLog({ title: "a post title" })));
  await assertFails(setDoc(swipeLogDocument(alice, "alice", "b"), swipeLog({ createdAt: Timestamp.now() })));
  await assertFails(setDoc(swipeLogDocument(alice, "alice", "c"), swipeLog({ log: "" })));
  await assertFails(setDoc(swipeLogDocument(alice, "alice", "d"), swipeLog({ log: "x".repeat(900001) })));
  await assertFails(setDoc(swipeLogDocument(alice, "alice", "e"), swipeLog({ schemaVersion: 2 })));
  await assertFails(setDoc(swipeLogDocument(alice, "alice", "x".repeat(65)), swipeLog()));
  await assertSucceeds(setDoc(swipeLogDocument(alice, "alice", "f"), swipeLog({ log: "x".repeat(900000) })));
});

function ringChange(overrides = {}) {
  return {
    schemaVersion: 1,
    alarmId: "alarm-1",
    scheduledAt: 1800000000000,
    kind: "skip",
    effectiveAt: null,
    alarmRevision: 3,
    version: 1,
    baseVersion: null,
    deviceId: "pixel",
    changedAt: 1799990000000,
    serverUpdatedAt: serverTimestamp(),
    ...overrides,
  };
}

function ringChangeDocument(database, userId = "alice", id = "alarm-1_1800000000000") {
  return doc(database, "users", userId, "ringChanges", id);
}

test("ring changes are private and keyed by alarm and normal time", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const bob = environment.authenticatedContext("bob").firestore();
  await assertFails(setDoc(ringChangeDocument(bob, "alice"), ringChange()));
  await assertFails(setDoc(ringChangeDocument(alice, "alice", "alarm-1_1800000000001"), ringChange()));
  await assertFails(setDoc(ringChangeDocument(alice), ringChange({ version: 2 })));
  await assertFails(setDoc(ringChangeDocument(alice), ringChange({ kind: "snooze" })));
  await assertFails(setDoc(ringChangeDocument(alice), ringChange({ kind: "move", effectiveAt: null })));
  await assertFails(setDoc(ringChangeDocument(alice), ringChange({ kind: "normal", effectiveAt: 1800000600000 })));
  await assertFails(setDoc(ringChangeDocument(alice), ringChange({ extra: true })));
  await assertSucceeds(setDoc(ringChangeDocument(alice), ringChange()));
  await assertSucceeds(getDoc(ringChangeDocument(alice)));
  await assertFails(getDoc(ringChangeDocument(bob, "alice")));
});

test("a ring change replaces only the version it names", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const reference = ringChangeDocument(alice);
  await assertSucceeds(setDoc(reference, ringChange()));
  // Stale: an offline phone that still thinks the record is new.
  await assertFails(setDoc(reference, ringChange({ kind: "normal" })));
  await assertFails(setDoc(reference, ringChange({ kind: "normal", version: 3, baseVersion: 1 })));
  await assertFails(setDoc(reference, ringChange({ kind: "normal", version: 2, baseVersion: 2 })));
  await assertFails(setDoc(reference, ringChange({ scheduledAt: 1800000000001, version: 2, baseVersion: 1 })));
  await assertSucceeds(setDoc(reference, ringChange({ kind: "move", effectiveAt: 1800005400000, version: 2, baseVersion: 1 })));
  await assertSucceeds(setDoc(reference, ringChange({ kind: "normal", version: 3, baseVersion: 2 })));
});

test("ring changes are deleted only two days after their ring", async () => {
  const alice = environment.authenticatedContext("alice").firestore();
  const future = ringChangeDocument(alice);
  await assertSucceeds(setDoc(future, ringChange()));
  await assertFails(deleteDoc(future));
  const pastAt = Date.now() - 3 * 24 * 3600 * 1000;
  const past = ringChangeDocument(alice, "alice", `alarm-1_${pastAt}`);
  await assertSucceeds(setDoc(past, ringChange({ scheduledAt: pastAt })));
  await assertSucceeds(deleteDoc(past));
  // Moved to later than two days ago: kept.
  const movedPast = ringChangeDocument(alice, "alice", `alarm-1_${pastAt + 1}`);
  await assertSucceeds(setDoc(movedPast, ringChange({ scheduledAt: pastAt + 1, kind: "move", effectiveAt: Date.now() })));
  await assertFails(deleteDoc(movedPast));
});
