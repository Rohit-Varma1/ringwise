import Foundation

/// One ring's skip or move, shared with the account's other phones through
/// `users/{uid}/ringChanges/{alarmId}_{scheduledAt}` (the Pixel's RingChangeEntity). Times are in
/// seconds here and milliseconds in the cloud. A change applies while its ring is still one of the
/// alarm's rings, and only to the alarm's version it was made on or a later one.
struct RingChange: Codable, Hashable, Sendable {
    enum Kind: String, Codable, Sendable { case skip, move, normal }
    var alarmID: String
    /// The ring's normal time.
    var at: Int
    var kind: Kind
    /// The moved time (a move, or a skip of a moved ring so Undo brings it back).
    var moved: Int?
    var alarmRevision: Int
    /// The cloud version this copy agrees with (0: never in the cloud).
    var version: Int
    var deviceID: String
    /// When the tap was made, in milliseconds: the later tap wins.
    var changedAt: Int

    var key: String { RingChange.key(alarmID, at) }
    static func key(_ alarmID: String, _ at: Int) -> String { "\(alarmID)_\(at * 1000)" }
    /// The alarm and the normal time (seconds) back from a key; nil for anything else.
    static func parse(_ key: String) -> (alarmID: String, at: Int)? {
        guard let u = key.lastIndex(of: "_"), let ms = Int(key[key.index(after: u)...]), ms % 1000 == 0 else { return nil }
        return (String(key[..<u]), ms / 1000)
    }
}

/// One ring iOS holds, or held, for this iPhone: what is needed to tell which rings it really rang.
struct HeldRing: Sendable {
    var alarmID: String
    /// A single date, and the normal time of the occurrence it rings for (nil: set before that was kept).
    var at: Int?
    var normal: Int?
    /// A repeat as iOS itself holds it: local time of day and weekdays (1 = Monday).
    var seconds: Int?
    var days: Set<Int> = []
    /// When it was handed to iOS (nil: before that was kept).
    var heldFrom: Int?
    /// iOS took it (or still holds it). A single date written down but never taken (Ringwise stopped
    /// before iOS answered, or iOS refused it) never rang.
    var accepted = true
}

/// The rings this iPhone has really rung, by `RingChange.key(alarm, normal time)`, to the instant they
/// rang. A ring rung here is never rung again here, at its normal time or at a moved one.
enum Rung {
    /// How long a rung ring is remembered (changes are forgotten as long after their ring).
    static let kept = 2 * 86_400

    /// From what iOS holds or held: a single date whose time came rang (Ringwise forgets one it took out
    /// before its time), and a repeat rang at each of its own instants since it was handed over. Extras
    /// ("ring again") and `ignoring` (the reminder) are no ring of an alarm.
    static func keys(_ held: [HeldRing], since: Int?, now: Int, zone: TimeZone, ignoring: Set<String> = []) -> [String: Int] {
        var out: [String: Int] = [:]
        for h in held where !ignoring.contains(h.alarmID) && !h.alarmID.hasPrefix("extra-") {
            if let at = h.at {
                if h.accepted, at <= now, at >= now - kept { out[RingChange.key(h.alarmID, h.normal ?? at)] = at }
                continue
            }
            guard let s = h.seconds, !h.days.isEmpty else { continue }
            let from = Swift.max(h.heldFrom ?? since ?? now, now - kept), last = localDay(now, zone)
            var d = localDay(from, zone)
            while d <= last {
                if h.days.contains(d.weekday) {
                    let t = instant(d, s, zone)
                    if t >= from, t <= now { out[RingChange.key(h.alarmID, t)] = t }
                }
                d = d + 1
            }
        }
        return out
    }

    /// `rang` with `new` added, and anything rung longer ago than `kept` forgotten.
    static func merged(_ rang: [String: Int], _ new: [String: Int], now: Int) -> [String: Int] {
        rang.merging(new) { Swift.max($0, $1) }.filter { $0.value >= now - kept }
    }

    /// Alarm id to the normal times rung here.
    static func normals(_ rang: Set<String>) -> [String: Set<Int>] {
        var out: [String: Set<Int>] = [:]
        for k in rang { if let p = RingChange.parse(k) { out[p.alarmID, default: []].insert(p.at) } }
        return out
    }
}

/// This iPhone's copy of every ring change, and which of its own still have to reach the cloud.
struct ChangeBook: Codable, Sendable {
    /// Old files also hold `seenAt`, which is no longer read (decoding skips it).
    struct Entry: Codable, Sendable {
        var change: RingChange; var updateTime: String?; var pending: Bool
        /// This iPhone only: the moved time it still keeps, because the change that replaced its move
        /// came when its own new time had already passed (moved to 9:30, "normal time" heard at 8:15).
        /// A late change never silences a ring still ahead.
        var keep: Int? = nil
        /// The change this one replaced. A change made on a version of the alarm this iPhone hasn't
        /// read yet (the Pixel moved 8:00 back to normal because it edited the alarm to 10:00) doesn't
        /// count until that version arrives: until then the one before it does (the 9:30 move).
        var previous: RingChange? = nil
    }
    var uid = ""
    var entries: [String: Entry] = [:]

    /// A tap here: skip, move, or back to normal. Normal for a ring nobody else knows was changed
    /// has nothing to tell.
    /// `madeAt` (ms): when the tap was made, if long before (an old skip shared after the update).
    mutating func record(_ alarm: Alarm, at: Int, kind: RingChange.Kind, moved: Int?, device: String, nowMs: Int, madeAt: Int? = nil) {
        let key = RingChange.key(alarm.id, at)
        let old = entries[key]
        if kind == .normal && old == nil { return }
        let c = RingChange(alarmID: alarm.id, at: at, kind: kind, moved: kind == .normal || moved == at ? nil : moved, alarmRevision: alarm.revision,
                           version: old?.change.version ?? 0, deviceID: device, changedAt: Swift.max(madeAt ?? nowMs, (old?.change.changedAt ?? 0) + 1))
        entries[key] = Entry(change: c, updateTime: old?.updateTime, pending: true)
    }

    /// Takes the cloud's copy if it is newer, unless this iPhone's own waiting tap is later.
    /// `armed`: keys of rings this iPhone has handed iOS at their moved time; only those are kept
    /// after a late change (a silent iPhone holds no timer, so it keeps nothing).
    mutating func merge(_ remote: RingChange, updateTime: String, now: Int = Int(Date().timeIntervalSince1970), armed: Set<String> = []) {
        guard let local = entries[remote.key] else { entries[remote.key] = Entry(change: remote, updateTime: updateTime, pending: false); return }
        guard remote.version > local.change.version else { return }
        if local.pending, local.change.changedAt > remote.changedAt {
            var c = local.change; c.version = remote.version
            entries[remote.key] = Entry(change: c, updateTime: updateTime, pending: true, keep: local.keep)
        } else {
            entries[remote.key] = Entry(change: remote, updateTime: updateTime, pending: false,
                                        keep: armed.contains(remote.key) ? ChangeBook.kept(local: local, remote: remote, now: now) : nil,
                                        previous: local.change.alarmRevision < remote.alarmRevision ? local.change : local.previous)
        }
    }

    /// The moved time a phone keeps when a move or normal time from another phone arrives after its
    /// own new time passed, while this phone's moved ring is still ahead. Only a skip silences late.
    static func kept(local: Entry, remote: RingChange, now: Int) -> Int? {
        guard remote.kind != .skip, (remote.moved ?? remote.at) <= now else { return nil }
        let mine = local.keep ?? (local.change.kind == .move ? local.change.moved : nil)
        guard let m = mine, m > now else { return nil }
        return m
    }

    /// The older alarm list, while a newer one waits for its skips and moves: an alarm whose newer
    /// version rings at the same times (a rename, a rotation's next step) takes that version's
    /// number, so a change made on it applies; one whose times changed keeps its own, so a "back to
    /// normal" that belongs to the new times waits and the older move still counts.
    static func paired(_ older: [Alarm], newer: [Alarm], now: Int) -> [Alarm] {
        let byID = Dictionary(newer.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        return older.map { a in
            // The same schedule in every detail (rule, start, end, count, excluded days, zone).
            guard let n = byID[a.id], n.revision > a.revision, n.schedule == a.schedule else { return a }
            var x = a; x.revision = n.revision; return x
        }
    }

    /// Forgets every moved time kept only for this iPhone's own ring (ringing switched off). True if any.
    mutating func dropKept() -> Bool {
        var any = false
        for (k, e) in entries where e.keep != nil { entries[k]?.keep = nil; any = true }
        return any
    }

    /// Equal when the book holds the same changes in the same state (to skip needless redraws).
    var fingerprint: [String] {
        entries.map { k, e in "\(k)|\(e.change.version)|\(e.change.kind.rawValue)|\(e.change.moved ?? -1)|\(e.change.changedAt)|\(e.pending)|\(e.updateTime ?? "")|\(e.keep ?? -1)" }.sorted()
    }

    /// Every one of `changes` taken in (for checks).
    func merging(_ changes: [RingChange]) -> ChangeBook { var b = self; for c in changes { b.merge(c, updateTime: "t") }; return b }

    /// Changes two days past their ring are forgotten (the cloud's copy too, by whoever reads it).
    static func longPast(_ c: RingChange, now: Int) -> Bool { Swift.max(c.at, c.moved ?? 0) < now - 2 * 86_400 }

    /// An edit here took a changed ring out of the alarm's schedule: tell the others, so changing the
    /// time back later can't revive it on a phone that was offline meanwhile.
    mutating func retire(_ alarm: Alarm, device: String, nowMs: Int) {
        for e in entries.values where e.change.alarmID == alarm.id && e.change.kind != .normal && !alarm.schedule.has(e.change.at) {
            record(alarm, at: e.change.at, kind: .normal, moved: nil, device: device, nowMs: nowMs)
        }
    }

    /// What the list and the ringing go by: the shared truth. Which rings this iPhone already rang is
    /// its own record (`Rung`), applied only to what it hands iOS (Coverage.estimate's `rang`).
    func view(_ alarms: [Alarm]) -> ChangeView {
        var v = ChangeView()
        let byID = Dictionary(alarms.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        for e in entries.values {
            var c = e.change
            // Made on a version of the alarm not read here yet: the change before it counts meanwhile.
            if let a = byID[c.alarmID], c.alarmRevision > a.revision, let p = e.previous, p.alarmRevision <= a.revision { c = p }
            // A moved ring kept here after a late change rings at its kept time (see `keep`).
            if let k = e.keep, c.kind != .skip { c.kind = .move; c.moved = k }
            guard c.kind != .normal, let a = byID[c.alarmID], a.revision >= c.alarmRevision, a.schedule.has(c.at) else { continue }
            switch c.kind {
            case .skip:
                v.skipped[c.alarmID, default: [:]][c.at] = c.moved
            case .move:
                guard let m = c.moved, m != c.at else { continue }
                // Never past the alarm's following ring, the limit the Pixel keeps too.
                if let following = a.schedule.next(after: c.at), m >= following { continue }
                v.moved[c.alarmID, default: [:]][c.at] = m
            case .normal: break
            }
        }
        return v
    }

    /// A skip of one ring (by its normal time). The moved time it keeps for Undo is the book's, not what
    /// a screen drawn earlier showed: a Skip right after +10 keeps the move.
    mutating func skip(_ alarm: Alarm, normal: Int, device: String, nowMs: Int) {
        // A moved time already past isn't kept: the ring that was coming is the normal one (a late
        // earlier move's fallback), so Undo brings that back.
        let m = view([alarm]).moved[alarm.id]?[normal]
        record(alarm, at: normal, kind: .skip, moved: m.flatMap { $0 > nowMs / 1000 ? $0 : nil }, device: device, nowMs: nowMs)
    }

    /// Undo of a shared skip: back to the moved time the book kept with it, or to normal. False: the
    /// book holds no skip of that ring.
    @discardableResult mutating func unskip(_ alarm: Alarm, normal: Int, device: String, nowMs: Int) -> Bool {
        guard let m = view([alarm]).skipped[alarm.id]?[normal] else { return false }
        record(alarm, at: normal, kind: m == nil ? .normal : .move, moved: m, device: device, nowMs: nowMs)
        return true
    }
}

/// Why one ring can't be moved where asked: the Pixel's own refusals and words.
enum MoveRefusal: Error, Equatable, Sendable {
    case tooClose, crosses
    var words: String {
        switch self {
        case .tooClose: "That would move the alarm too close to now."
        case .crosses: "That would cross this alarm's next occurrence."
        }
    }
}

extension ChangeBook {
    /// A ring can't be moved to within this many seconds of now (the Pixel's MINIMUM_LEAD_SECONDS).
    static let moveLead = 30

    /// Where a move of one ring by `minutes` lands, counted from its `current` time (moved or not), as
    /// the Pixel works it out: refused at or within 30 s of now, or at or after the alarm's following
    /// normal ring. A result equal to `normal` is a move back to its normal time.
    static func moveTarget(_ alarm: Alarm, normal: Int, current: Int, minutes: Int, now: Int) -> Result<Int, MoveRefusal> {
        let target = current + minutes * 60
        if target <= now + moveLead { return .failure(.tooClose) }
        if let following = alarm.schedule.next(after: normal), target >= following { return .failure(.crosses) }
        return .success(target)
    }
}

/// The changes that count now, per alarm: normal time to moved time, and skipped normal times.
struct ChangeView: Sendable, Equatable {
    var moved: [String: [Int: Int]] = [:]
    /// Normal time to the moved time it had (nil: not moved).
    var skipped: [String: [Int: Int?]] = [:]

    /// Normal times that don't ring at their own time: skipped or moved.
    func quiet(_ id: String) -> Set<Int> { Set((moved[id] ?? [:]).keys).union((skipped[id] ?? [:]).keys) }
    /// A skip or move of a ring still to come.
    func any(_ id: String, after now: Int) -> Bool {
        (moved[id] ?? [:]).contains { Swift.max($0.key, $0.value) > now } || (skipped[id] ?? [:]).contains { Swift.max($0.key, $0.value ?? 0) > now }
    }

    /// The first skipped ring still to come (by when it would have rung), with its moved time.
    func nextSkipped(_ id: String, after now: Int) -> (normal: Int, moved: Int?)? {
        (skipped[id] ?? [:]).filter { ($0.value ?? $0.key) > now }.min { ($0.value ?? $0.key, $0.key) < ($1.value ?? $1.key, $1.key) }.map { ($0.key, $0.value) }
    }
    /// Every skipped ring still to come, soonest first (by when it would have rung).
    func skips(_ id: String, after now: Int) -> [(normal: Int, moved: Int?)] {
        (skipped[id] ?? [:]).filter { ($0.value ?? $0.key) > now }.sorted { ($0.value ?? $0.key, $0.key) < ($1.value ?? $1.key, $1.key) }.map { ($0.key, $0.value) }
    }

    /// The alarm's rings after `now`, as they really ring: moved ones at their moved time (even when
    /// the normal time has passed), skipped ones not at all. Each with its normal time.
    /// A move to an earlier time heard of only after that time passed (9:00 moved to 8:50, learnt at
    /// 8:55) still rings at its normal time: a late change never silences a ring still ahead. Unless
    /// `local` (which holds what this iPhone already rang) has it.
    /// `noFallback`: normal times whose fallback is not offered (this iPhone already rang them), while a
    /// moved time still ahead stays (the list shows another phone's 9:30 even if 8:00 rang here).
    func rings(_ a: Alarm, after now: Int, limit: Int, without local: Set<Int> = [], noFallback: Set<Int> = []) -> [(at: Int, normal: Int)] {
        guard limit > 0 else { return [] }
        let quietHere = quiet(a.id).union(local)
        var out = a.schedule.upcoming(after: now, limit: limit, without: quietHere.union(noFallback)).map { (at: $0, normal: $0) }
        for (normal, m) in moved[a.id] ?? [:] where !local.contains(normal) {
            if m > now { out.append((m, normal)) } else if normal > now, !noFallback.contains(normal) { out.append((normal, normal)) }
        }
        out.sort { ($0.at, $0.normal) < ($1.at, $1.normal) }
        // Two rings moved to one instant ring once.
        var seen = Set<Int>()
        out = out.filter { seen.insert($0.at).inserted }
        return Array(out.prefix(limit))
    }
}

extension Schedule {
    /// True when `at` is one of this schedule's rings.
    func has(_ at: Int) -> Bool { next(after: at - 1) == at }
}

/// The cloud's document for a change, and back.
enum ChangeDoc {
    static func fields(_ c: RingChange, base: Int?) -> [String: Any] {
        var f: [String: Any] = [
            "schemaVersion": ["integerValue": "1"],
            "alarmId": ["stringValue": c.alarmID],
            "scheduledAt": ["integerValue": String(c.at * 1000)],
            "kind": ["stringValue": c.kind.rawValue],
            "alarmRevision": ["integerValue": String(c.alarmRevision)],
            "version": ["integerValue": String(c.version)],
            "deviceId": ["stringValue": c.deviceID],
            "changedAt": ["integerValue": String(c.changedAt)],
        ]
        f["effectiveAt"] = c.moved.map { ["integerValue": String($0 * 1000)] } ?? ["nullValue": NSNull()]
        f["baseVersion"] = base.map { ["integerValue": String($0)] } ?? ["nullValue": NSNull()]
        return f
    }

    /// nil for anything malformed: one bad record never stops the others.
    static func read(_ d: [String: Any]) -> (RingChange, String)? {
        guard let f = d["fields"] as? [String: [String: Any]], let t = d["updateTime"] as? String,
              let name = d["name"] as? String, let id = name.split(separator: "/").last.map(String.init) else { return nil }
        func int(_ k: String) -> Int? { (f[k]?["integerValue"] as? String).flatMap(Int.init) ?? (f[k]?["integerValue"] as? Int) }
        func str(_ k: String) -> String? { f[k]?["stringValue"] as? String }
        guard int("schemaVersion") == 1, let alarm = str("alarmId"), let ms = int("scheduledAt"), ms % 1000 == 0,
              let kind = str("kind").flatMap(RingChange.Kind.init(rawValue:)), let rev = int("alarmRevision"), rev > 0,
              let version = int("version"), version > 0, let device = str("deviceId"), let changed = int("changedAt") else { return nil }
        let movedMs = int("effectiveAt")
        if kind == .move && movedMs == nil { return nil }
        // A moved time may carry milliseconds (the Pixel moves a ring from "now", e.g. Later +15 on a
        // ring that started at 1:30:18.4): taken to the whole second, never dropped.
        let c = RingChange(alarmID: alarm, at: ms / 1000, kind: kind, moved: movedMs.map { $0 / 1000 }, alarmRevision: rev, version: version, deviceID: device, changedAt: changed)
        guard c.key == id else { return nil }
        return (c, t)
    }
}
