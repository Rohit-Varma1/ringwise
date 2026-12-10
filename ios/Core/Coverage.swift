import CryptoKit
import Foundation

/// A ring that stays quiet on this iPhone: one alarm's ring at one instant, for one version of it.
struct Skip: Codable, Hashable, Sendable { var alarmID: String; var revision: Int; var at: Int }
/// One extra ring on this iPhone ("ring again in 15 min").
struct Extra: Codable, Hashable, Sendable { var key: String; var alarmID: String; var title: String; var at: Int }

/// One alarm for iOS to hold.
struct Planned: Hashable, Sendable {
    enum When: Hashable, Sendable { case at(Int), weekly(seconds: Int, days: [Int]) }
    var id: UUID
    var alarmID: String
    var title: String
    var when: When
    /// A single date of an alarm: the normal time of the ring it is (its moved time is `when`). Not part
    /// of the id or of equality: the same slot may stand for another ring later, and stays set.
    var normal: Int?

    /// Same words, same time, same snooze, same copy of Ringwise: same id. So nothing is set twice.
    init(install: String, alarmID: String, title: String, when: When, snooze: Int, normal: Int? = nil) {
        let key = "\(install)|\(alarmID)|\(title)|\(when)|\(snooze)"
        var b = Array(SHA256.hash(data: Data(key.utf8)).prefix(16))
        b[6] = b[6] & 0x0F | 0x50; b[8] = b[8] & 0x3F | 0x80
        id = UUID(uuid: (b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7], b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]))
        self.alarmID = alarmID; self.title = title; self.when = when; self.normal = normal
    }
    static func == (l: Planned, r: Planned) -> Bool { l.id == r.id && l.alarmID == r.alarmID && l.title == r.title && l.when == r.when }
    func hash(into h: inout Hasher) { h.combine(id) }
}

/// What iOS should hold, and how far ahead that reaches.
struct Coverage: Sendable {
    var planned: [Planned] = []
    var repeatingSlots = 0
    var datedSlots = 0
    /// The first ring that would not fit; nil: every ring there is fits.
    var firstLeftOut: (at: Int, label: String)?
    var tooManyRepeating = false

    static func estimate(_ alarms: [Alarm], now: Int, phone: TimeZone, slots: Int, skips: Set<Skip> = [], extras: [Extra] = [],
                         install: String = "", snooze: Int = 10, changes: ChangeView = ChangeView(), rang: Set<String> = []) -> Coverage {
        var c = Coverage()
        func add(_ alarmID: String, _ title: String, _ when: Planned.When, normal: Int? = nil) {
            c.planned.append(Planned(install: install, alarmID: alarmID, title: title, when: when, snooze: snooze, normal: normal))
        }
        // Rings this iPhone already rang (`Rung`): never again, at their normal time or a moved one.
        let rung = Rung.normals(rang)
        for e in extras.sorted(by: { $0.at < $1.at }) where e.at > now {
            guard c.datedSlots < slots else { c.firstLeftOut = c.firstLeftOut ?? (e.at, e.title); continue }
            c.datedSlots += 1
            add(e.key, e.title, .at(e.at))
        }
        var dated: [(alarm: Alarm, skip: Set<Int>, next: [(at: Int, normal: Int)], used: Int)] = []
        for a in alarms.sorted(by: { $0.id < $1.id }) where a.enabled {
            let skip = Set(skips.filter { $0.alarmID == a.id && $0.revision == a.revision && $0.at > now }.map(\.at))
            let rungHere = rung[a.id] ?? []
            // A skipped or moved ring (from any phone), or one rung here before its normal time (moved
            // earlier), needs single dates: iOS repeats can't leave one out. Rings rung in the past don't.
            if skip.isEmpty, !rungHere.contains(where: { $0 > now }), !changes.any(a.id, after: now), let week = weekly(a, now: now, phone: phone) {
                guard c.datedSlots + c.repeatingSlots + week.count <= slots else {
                    c.tooManyRepeating = true
                    if let n = a.schedule.next(after: now), n < c.firstLeftOut?.at ?? Int.max { c.firstLeftOut = (n, a.label) }
                    continue
                }
                c.repeatingSlots += week.count
                for (t, days) in week.sorted(by: { $0.key < $1.key }) { add(a.id, a.label, .weekly(seconds: t, days: days.sorted())) }
            } else { dated.append((a, skip.union(rungHere), [], 0)) }
        }
        let free = max(0, slots - c.repeatingSlots - c.datedSlots)
        // No alarm can use more than the free slots, plus one to know what would come next.
        for i in dated.indices { dated[i].next = changes.rings(dated[i].alarm, after: now, limit: free + 1, without: dated[i].skip) }
        var used = 0
        while true {
            var best: Int?
            for i in dated.indices where dated[i].used < dated[i].next.count {
                guard let b = best else { best = i; continue }
                if dated[i].next[dated[i].used].at < dated[b].next[dated[b].used].at { best = i } // same instant: the lower id, as sorted
            }
            guard let b = best else { return c }
            let at = dated[b].next[dated[b].used].at, normal = dated[b].next[dated[b].used].normal
            if used == free {
                if at < c.firstLeftOut?.at ?? Int.max { c.firstLeftOut = (at, dated[b].alarm.label) }
                return c
            }
            used += 1; c.datedSlots += 1
            dated[b].used += 1
            add(dated[b].alarm.id, dated[b].alarm.title(at: normal), .at(at), normal: normal)
        }
    }

    /// Time of day to weekdays when iOS itself can hold the whole rule (every week on given days); nil otherwise.
    static func weekly(_ a: Alarm, now: Int, phone: TimeZone) -> [Int: Set<Int>]? {
        let s = a.schedule
        let today = localDay(now, s.zone)
        guard s.end == nil, s.max == nil, a.steps.isEmpty, s.start <= today, s.excluded.allSatisfy({ $0 < today }), same(s.zone, phone, now) else { return nil }
        switch s.rule {
        case .daily(_, let every): if every != 1 { return nil }
        case .weekly(_, _, let every): if every != 1 { return nil }
        case .hourly: break
        case .interval(_, let minutes): if 1440 % minutes != 0 || 1440 / minutes > 24 || s.start >= today { return nil }
        default: return nil
        }
        var week: [Int: Set<Int>] = [:]
        for k in 0..<7 { for t in s.times(on: today + k) { week[t, default: []].insert((today + k).weekday) } }
        // iOS repeats by hour and minute only.
        return week.isEmpty || week.count > 24 || week.keys.contains { $0 % 60 != 0 } ? nil : week
    }
    static func repeatingSlots(_ a: Alarm, now: Int, phone: TimeZone) -> Int? { weekly(a, now: now, phone: phone)?.count }

    /// Same clock all through the coming two years, whatever the zone is called.
    static func same(_ a: TimeZone, _ b: TimeZone, _ now: Int) -> Bool {
        if a.identifier == b.identifier { return true }
        return (0..<104).allSatisfy { w in
            let d = Date(timeIntervalSince1970: TimeInterval(now + w * 604_800))
            return a.secondsFromGMT(for: d) == b.secondsFromGMT(for: d)
        }
    }
}
