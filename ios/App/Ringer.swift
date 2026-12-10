import ActivityKit
import AlarmKit
import AppIntents
import CryptoKit
import SwiftUI

struct RingMeta: AlarmMetadata {}

/// Keeps iOS holding exactly the alarms it should. Everything it ever asked iOS for is written down
/// first, so nothing it set can be forgotten.
@MainActor
final class Ringer: ObservableObject {
    struct Info: Codable {
        var alarmID: String; var title: String; var at: Int?; var parent: String?; var seconds: Int?
        /// A single date: the normal time of the ring it stands for now (nil in older files).
        var normal: Int?
        /// When it was handed to iOS (nil in older files).
        var heldFrom: Int?
        /// iOS took it: false while it is only written down, before iOS answered (nil in older files,
        /// whose entries were all ones iOS held). One never taken never counts as rung.
        var accepted: Bool?
    }
    struct Saved: Codable {
        var on = false
        var uid = ""
        var install = UUID().uuidString
        var snooze = 10
        var known: [UUID: Info] = [:]
        var skips: Set<Skip> = []
        var extras: [Extra] = []
        /// The cloud still has to be told that this iPhone no longer rings.
        var tellOff = false
        /// When ringing here was switched on.
        var since: Int?
        /// What really rang here (see `Rung`): RingChange.key(alarm, normal time) to when it rang.
        var rang: [String: Int] = [:]

        init() {}
        /// Every field may be missing from an older file: a missing one takes its default, so the list
        /// of what was set is never lost to an update.
        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            on = try c.decodeIfPresent(Bool.self, forKey: .on) ?? false
            uid = try c.decodeIfPresent(String.self, forKey: .uid) ?? ""
            install = try c.decodeIfPresent(String.self, forKey: .install) ?? UUID().uuidString
            snooze = try c.decodeIfPresent(Int.self, forKey: .snooze) ?? 10
            known = try c.decodeIfPresent([UUID: Info].self, forKey: .known) ?? [:]
            skips = try c.decodeIfPresent(Set<Skip>.self, forKey: .skips) ?? []
            extras = try c.decodeIfPresent([Extra].self, forKey: .extras) ?? []
            tellOff = try c.decodeIfPresent(Bool.self, forKey: .tellOff) ?? false
            since = try c.decodeIfPresent(Int.self, forKey: .since)
            rang = try c.decodeIfPresent([String: Int].self, forKey: .rang) ?? [:]
        }
    }
    @Published private(set) var saved: Saved
    @Published private(set) var permission = AlarmManager.shared.authorizationState
    @Published private(set) var setCount = 0
    /// Alarms in this LiveContainer that another copy of Ringwise set (its own list says so) …
    @Published private(set) var others: [UUID] = []
    /// … and those of other apps, which Ringwise never touches.
    @Published private(set) var strangers = 0
    @Published private(set) var ringing: [(id: UUID, title: String, snoozed: Bool)] = []
    /// The first ring that is not set; nil: all are.
    @Published private(set) var deadline: (at: Int, label: String)?
    @Published private(set) var problem: String?
    @Published private(set) var working = false
    nonisolated static let slots = 149 // plus one for the reminder: 150 were taken at once on Rohit's iPhone
    static let reminderID = "ringwise-refill"
    private let manager = AlarmManager.shared
    private var again: (() async -> Void)?
    /// Called when an alarm that held up a change has stopped ringing.
    var settled: (() -> Void)?
    /// Skips and moves from every phone (the list works them out; see ChangeBook).
    var changes = ChangeView()
    private var held: Set<UUID> = []

    /// Where every copy of Ringwise in this LiveContainer writes down what it set, so a later copy can
    /// tell the alarms of a deleted one from other apps'.
    private static let shared: URL? = {
        #if DEBUG
        if let p = ProcessInfo.processInfo.environment["RINGWISE_SHARED"] { return URL(fileURLWithPath: p) }
        #endif
        return ProcessInfo.processInfo.environment["LC_HOME_PATH"].map { URL(fileURLWithPath: $0).appendingPathComponent("Library/Application Support/Ringwise") }
    }()

    private static let file: URL = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("ringing.json")

    init() {
        #if DEBUG
        if ProcessInfo.processInfo.environment["RINGWISE_FORGET"] != nil { try? FileManager.default.removeItem(at: Ringer.file) } // as a fresh copy would start
        #endif
        if let d = try? Data(contentsOf: Ringer.file), let s = try? JSONDecoder().decode(Saved.self, from: d) { saved = s } else { saved = Saved(); _ = save() }
        look()
        Task { for await list in manager.alarmUpdates { self.seen(list) } }
        Task { for await p in manager.authorizationUpdates { self.permission = p } }
    }

    @discardableResult private func save() -> Bool {
        do {
            try FileManager.default.createDirectory(at: Ringer.file.deletingLastPathComponent(), withIntermediateDirectories: true)
            // Readable after the first unlock: the list must be there whenever Ringwise may run.
            try JSONEncoder().encode(saved).write(to: Ringer.file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            if let dir = Ringer.shared {
                try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                try? JSONEncoder().encode(Array(saved.known.keys)).write(to: dir.appendingPathComponent("set-\(saved.install).json"), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            }
            return true
        } catch { problem = "This iPhone could not save its list of set alarms."; return false }
    }

    /// The same for every copy in this LiveContainer, so a reinstalled Ringwise is not a second phone.
    static var deviceID: String {
        let v = UIDevice.current.identifierForVendor?.uuidString ?? "unknown"
        return "iphone-" + SHA256.hash(data: Data(("ringwise" + v).utf8)).prefix(12).map { String(format: "%02x", $0) }.joined()
    }

    func look() {
        permission = manager.authorizationState
        if let list = try? manager.alarms { seen(list) }
    }
    private func seen(_ list: [AlarmKit.Alarm]) {
        let mine = list.filter { saved.known[$0.id] != nil }
        setCount = mine.count
        let foreign = list.filter { saved.known[$0.id] == nil }.map(\.id)
        let copies = foreign.isEmpty ? [] : Ringer.copies(except: saved.install)
        others = foreign.filter(copies.contains)
        strangers = foreign.count - others.count
        if !held.isEmpty, !list.contains(where: { held.contains($0.id) && ($0.state == .alerting || $0.state == .countdown) }) { held = []; settled?() }
        ringing = mine.filter { $0.state == .alerting || $0.state == .countdown }.map { ($0.id, saved.known[$0.id]?.title ?? "Alarm", $0.state == .countdown) }
    }

    private static func copies(except install: String) -> Set<UUID> {
        guard let dir = shared, let files = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) else { return [] }
        var out = Set<UUID>()
        for f in files where f.lastPathComponent.hasPrefix("set-") && f.lastPathComponent != "set-\(install).json" {
            if let d = try? Data(contentsOf: f), let ids = try? JSONDecoder().decode([UUID].self, from: d) { out.formUnion(ids) }
        }
        return out
    }

    func ask() async -> Bool {
        if manager.authorizationState == .notDetermined { _ = try? await manager.requestAuthorization() }
        look()
        return permission == .authorized
    }

    // ---------- choices ----------
    func turnOn(uid: String) -> Bool { let was = saved; saved.on = true; saved.uid = uid; saved.tellOff = false; saved.since = Int(Date().timeIntervalSince1970); if save() { return true }; saved = was; return false }
    func setSnooze(_ m: Int) { saved.snooze = m; save() }
    func told() { saved.tellOff = false; save() }

    /// Silent first, whatever the cloud says. True: nothing of this copy is left in iOS.
    @discardableResult func turnOff() async -> Bool {
        saved.tellOff = saved.tellOff || saved.on
        saved.on = false; saved.skips = []; saved.extras = []; deadline = nil; again = nil
        save()
        // An alarm being handed to iOS right now would come after the cleaning: wait for it.
        while working { try? await Task.sleep(for: .milliseconds(50)) }
        guard !saved.on else { return false }
        return clear()
    }
    private func clear() -> Bool {
        guard let list = try? manager.alarms else { problem = "iOS did not give its list of alarms, so some may still ring. Open Ringwise again."; return false }
        // What rang stays written down, in case ringing is switched on again soon.
        noteRung(list, now: Int(Date().timeIntervalSince1970))
        for a in list where saved.known[a.id] != nil { remove(a) }
        guard let left = try? manager.alarms.filter({ saved.known[$0.id] != nil }) else { return false }
        saved.known = saved.known.filter { k in left.contains { $0.id == k.key } }
        save(); look()
        problem = left.isEmpty ? nil : "\(left.count) alarms could not be removed from iOS."
        return left.isEmpty
    }
    /// Takes it out of iOS. Once iOS no longer has it, it is forgotten at once, so a ring taken out
    /// before its time never counts as rung; one whose time had come is written down as rung first.
    /// One iOS still holds (the cancel failed) stays in the list.
    private func remove(_ a: AlarmKit.Alarm) {
        if a.state == .alerting { try? manager.stop(id: a.id) }
        try? manager.cancel(id: a.id)
        guard let i = saved.known[a.id], let list = try? manager.alarms, !list.contains(where: { $0.id == a.id }) else { return }
        let now = Int(Date().timeIntervalSince1970)
        if let h = Ringer.held(a, i) { saved.rang = Rung.merged(saved.rang, Rung.keys([h], since: saved.since, now: now, zone: .current, ignoring: [Ringer.reminderID]), now: now) }
        saved.known[a.id] = nil
        save()
    }

    /// Writes down what has rung here since the last look: single dates of the list whose time came
    /// (in iOS or gone from it), and each instant of a repeat iOS still holds, by iOS's own time and days.
    /// Writes down what has rung since the last look, before the list is drawn (so a ring that rang
    /// early isn't shown again on reopening).
    func noteRungNow() { if saved.on, let list = try? manager.alarms { noteRung(list, now: Int(Date().timeIntervalSince1970)) } }
    /// Rings this iPhone holds in iOS at a single date still ahead, by RingChange key of their normal time.
    var armedKeys: Set<String> {
        let now = Int(Date().timeIntervalSince1970)
        return Set(saved.known.values.compactMap { i in
            guard saved.on, i.accepted != false, let at = i.at, at > now, let n = i.normal else { return nil }
            return RingChange.key(i.alarmID, n)
        })
    }
    private func noteRung(_ list: [AlarmKit.Alarm], now: Int) {
        let inIOS = Dictionary(list.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let held = saved.known.compactMap { id, i in Ringer.held(inIOS[id], i) }
        let next = Rung.merged(saved.rang, Rung.keys(held, since: saved.since, now: now, zone: .current, ignoring: [Ringer.reminderID]), now: now)
        if next != saved.rang { saved.rang = next; save() }
    }
    /// One entry of the list as a ring to judge; a repeat only from iOS's own copy of it, never from
    /// the alarm's schedule now (it may have been edited since).
    /// A single date counts only if iOS took it: written down as taken, or in iOS's list now.
    private static func held(_ a: AlarmKit.Alarm?, _ i: Info) -> HeldRing? {
        if let at = i.at { return HeldRing(alarmID: i.alarmID, at: at, normal: i.normal, heldFrom: i.heldFrom, accepted: i.accepted != false || a != nil) }
        guard let a else { return nil }
        let o = old(a, i)
        if let at = o.at { return HeldRing(alarmID: i.alarmID, at: at, normal: i.normal, heldFrom: i.heldFrom) }
        return HeldRing(alarmID: i.alarmID, seconds: o.seconds, days: o.days, heldFrom: i.heldFrom)
    }

    /// Alarms nobody owns any more (a deleted copy of Ringwise); only by Rohit's tap.
    func removeOthers() { let theirs = Set(others); if let list = try? manager.alarms { for a in list where theirs.contains(a.id) { remove(a) } }; look() }

    /// Skips made here before they were shared (0.2.x): handed over to the shared ones once, then cleared.
    var oldSkips: Set<Skip> { saved.skips }
    func clearOldSkips() { if !saved.skips.isEmpty { saved.skips = []; save() } }
    func unskip(_ a: Alarm, at: Int) { if saved.skips.remove(Skip(alarmID: a.id, revision: a.revision, at: at)) != nil { save() } }
    func ringAgain(_ a: Alarm, minutes: Int) { saved.extras.append(Extra(key: "extra-" + UUID().uuidString, alarmID: a.id, title: a.label, at: Int(Date().timeIntervalSince1970) + minutes * 60)); save() }
    func removeExtra(_ e: Extra) { saved.extras.removeAll { $0.key == e.key }; save() }
    /// Stops what rings, and ends a snooze.
    func stop(_ id: UUID) { try? manager.stop(id: id); if saved.known[id]?.at != nil { try? manager.cancel(id: id) }; look() }

    // ---------- keeping iOS right ----------
    /// `all`: every alarm as last read (with the last good copy of any that could not be read now).
    func reconcile(_ all: [Alarm]) async {
        if working { again = { await self.reconcile(all) }; return }
        working = true
        await pass(all)
        working = false
        if let next = again { again = nil; await next() }
    }

    private func pass(_ all: [Alarm]) async {
        look()
        guard saved.on else { if !saved.known.isEmpty { _ = clear() }; return }
        guard permission == .authorized else { problem = nil; deadline = nil; return }
        let now = Int(Date().timeIntervalSince1970)
        let live = Set(all.filter(\.enabled).map(\.id))
        saved.skips = saved.skips.filter { $0.at > now - 86_400 }
        saved.extras.removeAll { $0.at <= now || !live.contains($0.alarmID) }
        let actual: [AlarmKit.Alarm]
        do { actual = try manager.alarms } catch { problem = "iOS did not give its list of alarms; nothing was changed."; return }
        // Whatever iOS holds, it took (Ringwise may have stopped before writing that down).
        for a in actual where saved.known[a.id] != nil && saved.known[a.id]?.accepted != true { saved.known[a.id]?.accepted = true }
        // What rang since the last pass, before anything is planned or taken out.
        noteRung(actual, now: now)
        let mine = actual.filter { saved.known[$0.id] != nil }
        // What rings or is snoozed stays, as long as its alarm is still on.
        let busy = mine.filter { a in
            guard a.state == .alerting || a.state == .countdown, let i = saved.known[a.id] else { return false }
            return i.alarmID == Ringer.reminderID || live.contains(i.parent ?? i.alarmID)
        }
        func planned() async -> Coverage {
            let s = saved, room = Ringer.slots - busy.filter { saved.known[$0.id]?.at != nil }.count, ch = changes, rang = Set(saved.rang.keys)
            return await Task.detached { Coverage.estimate(all, now: now, phone: .current, slots: room, skips: s.skips, extras: s.extras, install: s.install, snooze: s.snooze, changes: ch, rang: rang) }.value
        }
        let plan = await planned()
        // A repeating alarm that changed while it rings or is snoozed waits until that is over: iOS ties
        // its snooze to the old repeat, so taking one out would take both.
        held = []
        var waiting: Set<String> = []
        let wanted = Set(plan.planned.map(\.id))
        for a in busy where !wanted.contains(a.id) {
            guard let i = saved.known[a.id], Ringer.old(a, i).at == nil else { continue }
            held.insert(a.id); waiting.insert(i.alarmID)
        }
        guard saved.on else { return }
        let want = plan.planned.filter { !waiting.contains($0.alarmID) }
        let have = Set(actual.map(\.id)), keep = Set(want.map(\.id)).union(busy.map(\.id))
        let add = want.filter { !have.contains($0.id) }
        let parents = Dictionary(saved.extras.map { ($0.key, $0.alarmID) }, uniquingKeysWith: { a, _ in a })
        let stale = mine.filter { !keep.contains($0.id) && saved.known[$0.id]?.alarmID != Ringer.reminderID }
        // Written down before iOS is asked, as not yet taken (marked taken once iOS says so).
        for p in add { saved.known[p.id] = Info(alarmID: p.alarmID, title: p.title, at: Ringer.time(p), parent: parents[p.alarmID], seconds: Ringer.seconds(p), normal: p.normal, heldFrom: now, accepted: false) }
        // A slot iOS already holds may stand for another ring now (a moved ring at another's time).
        for p in want where have.contains(p.id) { saved.known[p.id]?.normal = p.normal; saved.known[p.id]?.accepted = true }
        guard save() else { return }
        // Alarms that are gone or quiet now go first; a changed one only once its new rings are set.
        let changing = Set(add.map(\.alarmID))
        func owner(_ a: AlarmKit.Alarm) -> String { saved.known[a.id]?.alarmID ?? "" }
        for a in stale where !changing.contains(owner(a)) && !waiting.contains(owner(a)) { remove(a) }
        var failed: Set<UUID> = [], refusal: String?
        for p in add {
            guard saved.on else { break }
            do { try await set(p); taken(p.id) } catch {
                // No room: the furthest single date makes way for a nearer ring, never anything else.
                if (error as? AlarmManager.AlarmError) == .maximumLimitReached, makeRoom(for: Ringer.time(p) ?? now, among: keep) {
                    do { try await set(p); taken(p.id); continue } catch {}
                }
                failed.insert(p.id); refusal = refusal ?? "\(error)"
            }
        }
        guard saved.on else { return } // switched off meanwhile: turnOff cleans up once this ends
        // Ring by ring: an old one goes when its replacement is set, and stays where it still covers.
        let changed = stale.filter { changing.contains(owner($0)) && !waiting.contains(owner($0)) }
        let verdict = Retire.decide(old: changed.compactMap { a in saved.known[a.id].map { Ringer.old(a, $0) } }, new: want.filter { changing.contains($0.alarmID) }, failed: failed, zone: .current)
        for a in changed where verdict.remove.contains(a.id) { remove(a) }
        if !verdict.undo.isEmpty, let list = try? manager.alarms { for a in list where verdict.undo.contains(a.id) { remove(a) } }

        // iOS's own list says what is really set.
        guard let after = try? manager.alarms else { problem = "iOS did not give its list of alarms, so what is set is not known. Open Ringwise again."; return }
        let there = Set(after.map(\.id))
        var firstOut = plan.firstLeftOut
        let soon = Int(Date().timeIntervalSince1970)
        for p in plan.planned where !there.contains(p.id) {
            let at = Ringer.time(p) ?? all.first { $0.id == p.alarmID }?.schedule.next(after: now) ?? now
            // A ring whose time came while this ran is not missing.
            if at > soon, at < firstOut?.at ?? Int.max { firstOut = (at, p.title) }
        }
        // The reminder goes by what is really set. The old one stays until the new one really is.
        let oldReminders = mine.filter { saved.known[$0.id]?.alarmID == Ringer.reminderID && $0.state == .scheduled }
        var reminder = reminder(firstOut?.at, now: soon)
        if let r = reminder, !there.contains(r.id) {
            saved.known[r.id] = Info(alarmID: Ringer.reminderID, title: r.title, at: Ringer.time(r), heldFrom: soon, accepted: false)
            save()
            do { try await set(r); taken(r.id) } catch {
                let full = (error as? AlarmManager.AlarmError) == .maximumLimitReached
                let inTime = oldReminders.contains { a in saved.known[a.id]?.at.map { $0 > soon && $0 < (firstOut?.at ?? 0) - 600 } ?? false }
                if !inTime {
                    // One that would come too late gives up its slot first; if that is not enough, the
                    // furthest date does, and is then the limit.
                    for a in oldReminders { remove(a) }
                    do { try await set(r); taken(r.id) } catch {
                        if full, let list = try? manager.alarms,
                           let far = list.filter({ $0.state == .scheduled && keep.contains($0.id) }).compactMap({ a in saved.known[a.id]?.at.map { (a, $0) } }).max(by: { $0.1 < $1.1 }),
                           let sooner = self.reminder(min(far.1, firstOut?.at ?? far.1), now: soon), let when = Ringer.time(sooner), when < far.1 {
                            let title = saved.known[far.0.id]?.title ?? "Alarm"
                            remove(far.0)
                            if far.1 < firstOut?.at ?? Int.max { firstOut = (far.1, title) }
                            saved.known[sooner.id] = Info(alarmID: Ringer.reminderID, title: sooner.title, at: when, heldFrom: soon, accepted: false)
                            save()
                            if (try? await set(sooner)) != nil { taken(sooner.id) }
                            reminder = sooner
                        }
                    }
                }
                if let x = reminder, !((try? manager.alarms) ?? []).contains(where: { $0.id == x.id }) { reminder = nil }
            }
        }
        guard saved.on else { return }
        let due = firstOut?.at
        // Out: every other reminder, unless the wanted one is missing and this one still comes in time.
        var kept = false
        for a in oldReminders where a.id != reminder?.id {
            let inTime = saved.known[a.id]?.at.map { t in due.map { t > soon && t < $0 - 600 } ?? false } ?? false
            if reminder == nil, inTime, !kept { kept = true } else { remove(a) }
        }
        let noReminder = due != nil && self.reminder(due, now: soon) != nil && reminder == nil && !kept
        guard let end = try? manager.alarms else { return }
        let left = Set(end.map(\.id))
        // A single date that rang and went while this ran is written down before it is forgotten.
        noteRung(end, now: Int(Date().timeIntervalSince1970))
        saved.known = saved.known.filter { left.contains($0.key) }
        save()
        deadline = firstOut
        let old = end.filter { saved.known[$0.id] != nil && !keep.contains($0.id) && $0.state == .scheduled && saved.known[$0.id]?.alarmID != Ringer.reminderID && !changed.map(\.id).contains($0.id) }.count
        problem = if let refusal, !failed.isEmpty || noReminder { "iOS refused \(failed.count + (noReminder ? 1 : 0)) alarms (\(refusal.prefix(80))). Earlier rings stay where they still cover them." }
            else if old > 0 { "\(old) old alarms could not be removed and may still ring." }
            else if !waiting.isEmpty { "An alarm that is ringing or snoozed was changed. The change is set when you open Ringwise after it stops." }
            else if noReminder { "iOS did not take the “open Ringwise” reminder." } else { nil }
        look()
    }
    private static func time(_ p: Planned) -> Int? { if case .at(let t) = p.when { t } else { nil } }
    private static func seconds(_ p: Planned) -> Int? { if case .weekly(let s, _) = p.when { s } else { nil } }
    /// What iOS itself holds for it, whatever version of Ringwise set it.
    private static func old(_ a: AlarmKit.Alarm, _ i: Info) -> Old {
        switch a.schedule {
        case .fixed(let d): return Old(id: a.id, alarmID: i.alarmID, at: Int(d.timeIntervalSince1970.rounded()), seconds: nil)
        case .relative(let r):
            let names: [Locale.Weekday] = [.monday, .tuesday, .wednesday, .thursday, .friday, .saturday, .sunday]
            var days = Set<Int>()
            if case .weekly(let w) = r.repeats { days = Set(w.compactMap { names.firstIndex(of: $0).map { $0 + 1 } }) }
            return Old(id: a.id, alarmID: i.alarmID, at: nil, seconds: r.time.hour * 3600 + r.time.minute * 60, days: days)
        default: return Old(id: a.id, alarmID: i.alarmID, at: i.at, seconds: i.seconds)
        }
    }

    /// iOS took it: written down at once, so only a ring iOS really held can count as rung.
    private func taken(_ id: UUID) {
        guard saved.known[id] != nil, saved.known[id]?.accepted != true else { return }
        saved.known[id]?.accepted = true
        save()
    }

    /// Takes the furthest single date out, if it is later than `at`.
    private func makeRoom(for at: Int, among ids: Set<UUID>) -> Bool {
        guard let list = try? manager.alarms else { return false }
        let far = list.filter { $0.state == .scheduled && ids.contains($0.id) }.compactMap { a in saved.known[a.id]?.at.map { (a, $0) } }.max { $0.1 < $1.1 }
        guard let far, far.1 > at else { return false }
        remove(far.0)
        return true
    }

    /// 10:00, three days before the first ring that is not set, or the last 10:00 before it.
    private func reminder(_ deadline: Int?, now: Int) -> Planned? {
        guard let deadline else { return nil }
        let z = TimeZone.current, day = localDay(deadline, z)
        for k in [3, 2, 1, 0] {
            let at = instant(day + -k, 36_000, z)
            if at > now + 3600, at < deadline - 600 { return Planned(install: saved.install, alarmID: Ringer.reminderID, title: "Open Ringwise to set more alarms", when: .at(at), snooze: saved.snooze) }
        }
        return nil
    }

    #if DEBUG
    private static var refuse: (from: Int, through: Int)? = ProcessInfo.processInfo.environment["RINGWISE_REFUSE"].flatMap { t in let n = t.split(separator: "-").compactMap { Int($0) }; return n.count == 2 ? (n[0], n[1]) : nil }
    private static var asked = 0
    private var snoozeSeconds: Int { ProcessInfo.processInfo.environment["RINGWISE_SNOOZE"].flatMap { Int($0) } ?? saved.snooze * 60 }
    #else
    private var snoozeSeconds: Int { saved.snooze * 60 }
    #endif
    private func set(_ p: Planned) async throws {
        #if DEBUG
        Ringer.asked += 1
        if let r = Ringer.refuse, (r.from...r.through).contains(Ringer.asked) { throw AlarmManager.AlarmError.maximumLimitReached }
        #endif
        let stop = AlarmButton(text: "Stop", textColor: .white, systemImageName: "stop.fill")
        let snooze = AlarmButton(text: "Snooze \(saved.snooze) min", textColor: .white, systemImageName: "zzz")
        // Only Apple's own buttons: in LiveContainer iOS cannot run this app's code from them.
        let presentation = AlarmPresentation(alert: .init(title: "\(p.title)", stopButton: stop, secondaryButton: snooze, secondaryButtonBehavior: .countdown), countdown: .init(title: "\(p.title)"))
        let schedule: AlarmKit.Alarm.Schedule
        switch p.when {
        case .at(let t): schedule = .fixed(Date(timeIntervalSince1970: TimeInterval(t)))
        case .weekly(let s, let days):
            let names: [Locale.Weekday] = [.monday, .tuesday, .wednesday, .thursday, .friday, .saturday, .sunday]
            schedule = .relative(.init(time: .init(hour: s / 3600, minute: s % 3600 / 60), repeats: .weekly(days.map { names[$0 - 1] })))
        }
        let c = AlarmManager.AlarmConfiguration(countdownDuration: .init(preAlert: nil, postAlert: TimeInterval(snoozeSeconds)), schedule: schedule,
                                                attributes: AlarmAttributes(presentation: presentation, metadata: RingMeta(), tintColor: Color.orange), sound: .default)
        _ = try await manager.schedule(id: p.id, configuration: c)
    }
}
