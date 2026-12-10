import Foundation

/// What the editor edits: every repeat the Pixel knows.
struct Draft: Equatable, Sendable {
    enum Kind: String, CaseIterable, Identifiable, Sendable {
        case once, daily, weekly, monthly, yearly, dates, hourly, interval, onOff
        var id: String { rawValue }
        var title: String {
            switch self {
            case .once: "Once"
            case .daily: "Daily"
            case .weekly: "Weekly"
            case .monthly: "Monthly"
            case .yearly: "Yearly"
            case .dates: "Chosen dates"
            case .hourly: "Every few hours"
            case .interval: "Every few minutes"
            case .onOff: "Days on, days off"
            }
        }
    }
    enum End: String, CaseIterable, Identifiable, Sendable { case never, onDate, count; var id: String { rawValue } }

    var label = ""
    var kind = Kind.once
    var time = 8 * 3600
    var every = 1
    var days: Set<Int> = []
    var byWeekday = false
    var monthDays: Set<Int> = [1]
    var ordinal = 1
    var weekday = 6
    var shift = 0
    var month = 1
    var overflow = Overflow.clamp
    var dates: Set<Day> = []
    var until = 23 * 3600 + 59 * 60 // the Pixel's default
    var minutes = 15
    var on = 5
    var off = 2
    var start: Day
    var end = End.never
    var endDate: Day
    var count = 10
    /// A Pixel schedule can have a last date and a number of rings at once; the date is kept while the number stays chosen.
    private var alsoEnds: Day?

    init(now: Int, zone: TimeZone) {
        let today = localDay(now, zone), d = today.ymd
        start = today; endDate = today + 30
        dates = [today + 1]; days = [today.weekday]; monthDays = [d.d]; month = d.m; weekday = today.weekday
        let secs = now + zone.secondsFromGMT(for: Date(timeIntervalSince1970: TimeInterval(now))) - today.n * 86_400
        // The next full hour; late in the evening that is tomorrow.
        let hour = secs / 3600 + 1
        time = hour % 24 * 3600
        if hour >= 24 { start = today + 1 }
    }

    init(_ a: Alarm) {
        let s = a.schedule
        label = a.label; start = s.start; endDate = s.end ?? s.start + 30; count = s.max ?? 10
        end = s.max != nil ? .count : s.end != nil ? .onDate : .never
        if s.max != nil { alsoEnds = s.end }
        days = [s.start.weekday]; monthDays = [s.start.ymd.d]; month = s.start.ymd.m; dates = [s.start]; weekday = s.start.weekday
        switch s.rule {
        case .once(let d, let t): kind = .once; time = t; start = d
        case .daily(let t, let n): kind = .daily; time = t; every = n
        case .weekly(let t, let d, let n): kind = .weekly; time = t; days = d; every = n
        case .monthly(let t, let p, let n):
            kind = .monthly; time = t; every = n
            switch p {
            case .dayOfMonth(let d, let o): monthDays = [d]; overflow = o
            case .daysOfMonth(let d, let o): monthDays = d; overflow = o
            case .nthWeekday(let o, let w, let x): byWeekday = true; ordinal = o; weekday = w; shift = x
            }
        case .yearly(let t, let m, let d, let n, let o): kind = .yearly; time = t; month = m; monthDays = d; every = n; overflow = o
        case .dates(let t, let d): kind = .dates; time = t; dates = d
        case .hourly(let f, let t, let n, let d): kind = .hourly; time = f; until = t; every = n; days = d
        case .interval(let f, let m): kind = .interval; time = f; minutes = m
        case .onOff(let t, let x, let y): kind = .onOff; time = t; on = x; off = y
        }
    }

    /// The same but for the name.
    func sameSchedule(_ o: Draft) -> Bool { var x = o; x.label = label; return x == self }

    /// Why it can't be saved, in words; nil when it can.
    func problem(zone: TimeZone, zoneID: String, now: Int, excluded: Set<Day> = []) -> String? {
        switch kind {
        case .weekly, .hourly: if days.isEmpty { return "Choose at least one day." }
        case .monthly: if !byWeekday, monthDays.isEmpty { return "Choose at least one day of the month." }
        case .yearly: if monthDays.isEmpty { return "Choose at least one day." }
        case .dates: if dates.isEmpty { return "Choose at least one date." }
        default: break
        }
        if kind == .hourly, until < time { return "The last time is before the first." }
        if every < 1 || minutes < 1 || on < 1 || off < 1 || count < 1 { return "Numbers must be at least 1." }
        if end == .onDate, kind != .once, endDate < effectiveStart(now: now, zone: zone) { return "It ends before it starts." }
        guard let s = try? Payload.schedule(O(schedule(now: now, zone: zone, zoneID: zoneID, excluded: excluded))) else { return "This can't be saved." }
        return s.next(after: now) == nil ? "It would never ring." : nil
    }

    /// A one-time alarm whose time has passed today rings tomorrow, as on the Pixel.
    func onceDate(now: Int, zone: TimeZone) -> Day {
        let today = localDay(now, zone), d = max(start, today)
        return d > today || instant(d, time, zone) > now ? d : today + 1
    }
    private func effectiveStart(now: Int, zone: TimeZone) -> Day { kind == .once ? onceDate(now: now, zone: zone) : kind == .dates ? min(start, dates.min() ?? start) : start }

    func schedule(now: Int, zone: TimeZone, zoneID: String, excluded: Set<Day>) -> [String: Any] {
        ["zoneId": zoneID, "startDate": effectiveStart(now: now, zone: zone).iso, "rule": rule(now: now, zone: zone),
         "endDateInclusive": kind == .once || end == .never ? NSNull() : end == .onDate ? endDate.iso as Any : alsoEnds.map { $0.iso as Any } ?? NSNull(),
         "maxOccurrences": kind != .once && end == .count ? count as Any : NSNull(),
         "excludedDates": excluded.sorted().map(\.iso)]
    }

    func rule(now: Int, zone: TimeZone) -> [String: Any] {
        let t = Draft.time(time)
        func dayNames(_ d: Set<Int>) -> [String] { d.sorted().map { Payload.weekdays[$0 - 1] } }
        switch kind {
        case .once: return ["type": "once", "date": onceDate(now: now, zone: zone).iso, "time": t]
        case .daily: return ["type": "daily", "time": t, "everyDays": every]
        case .weekly: return ["type": "weekly", "time": t, "days": dayNames(days), "everyWeeks": every]
        case .monthly:
            var p: [String: Any]
            if byWeekday {
                p = ["type": shift == 0 ? "nthWeekday" : "nthWeekdayShifted", "ordinal": ordinal, "dayOfWeek": Payload.weekdays[weekday - 1]]
                if shift != 0 { p["dayOffset"] = shift }
            } else { p = ["type": "daysOfMonth", "days": monthDays.sorted(), "overflowPolicy": overflow.rawValue] }
            return ["type": "monthly", "time": t, "everyMonths": every, "pattern": p]
        case .yearly: return ["type": "yearly", "time": t, "month": Payload.months[month - 1], "dayOfMonth": monthDays.min() ?? 1, "daysOfMonth": monthDays.sorted(), "everyYears": every, "overflowPolicy": overflow.rawValue]
        case .dates: return ["type": "specificDates", "time": t, "dates": dates.sorted().map(\.iso)]
        case .hourly: return ["type": "hourlyWindow", "startTime": t, "endTimeInclusive": Draft.time(until), "everyHours": every, "days": dayNames(days)]
        case .interval: return ["type": "fixedInterval", "startTime": t, "everyMinutes": minutes]
        case .onOff: return ["type": "onOffCycle", "time": t, "onDays": on, "offDays": off]
        }
    }

    static func time(_ s: Int) -> String {
        func p(_ n: Int) -> String { n < 10 ? "0\(n)" : "\(n)" }
        return "\(p(s / 3600)):\(p(s % 3600 / 60))" + (s % 60 == 0 ? "" : ":\(p(s % 60))")
    }
}

extension Day {
    var iso: String { let d = ymd; func p(_ n: Int, _ w: Int) -> String { let x = String(n); return String(repeating: "0", count: max(0, w - x.count)) + x }; return "\(p(d.y, 4))-\(p(d.m, 2))-\(p(d.d, 2))" }
}

/// Makes the text of one alarm record. Everything the iPhone does not edit is carried over untouched.
enum Writer {
    static func new(_ d: Draft, id: String, now: Date, zone: TimeZone) throws -> String {
        let secs = Int(now.timeIntervalSince1970), stamp = Stamp.write(now)
        let root: [String: Any] = ["format": "com.rohitvarma.ringwise.sync.alarm", "schemaVersion": 1, "alarm": [
            "id": id, "label": name(d.label), "enabled": true, "schedule": d.schedule(now: secs, zone: zone, zoneID: zone.identifier, excluded: []),
            "rotationPlan": NSNull(), "rotationPosition": 0, "googleTaskLink": NSNull(), "wakeConfirmationMode": "USE_APP_SETTING",
            "revision": 1, "createdAt": stamp, "updatedAt": stamp] as [String: Any]]
        return try text(root, id: id, revision: 1)
    }

    static func edit(_ old: String, now: Date, draft: Draft? = nil, enabled: Bool? = nil) throws -> String {
        guard var root = try JSONSerialization.jsonObject(with: Data(old.utf8)) as? [String: Any], var a = root["alarm"] as? [String: Any] else { throw Bad("record") }
        let before = try Payload.decode(old)
        if let d = draft {
            let was = Draft(before)
            if d.label != was.label { a["label"] = name(d.label) }
            var same = d; same.label = was.label
            if same != was {
                guard var s = a["schedule"] as? [String: Any] else { throw Bad("schedule") }
                let made = d.schedule(now: Int(now.timeIntervalSince1970), zone: before.schedule.zone, zoneID: before.schedule.zoneID, excluded: before.schedule.excluded)
                for k in ["startDate", "endDateInclusive", "maxOccurrences", "rule"] { s[k] = made[k] }
                a["schedule"] = s
            }
        }
        if let enabled { a["enabled"] = enabled }
        a["revision"] = before.revision + 1
        let created = try Stamp.parse(O(a).string("createdAt"))
        // Never before its creation: a phone with its clock ahead may have made it.
        a["updatedAt"] = now >= created ? Stamp.write(now) : a["createdAt"]
        if let u = a["updatedAt"] as? String, try Stamp.parse(u) < created { a["updatedAt"] = a["createdAt"] }
        root["alarm"] = a
        return try text(root, id: before.id, revision: before.revision + 1)
    }

    private static func name(_ s: String) -> String { let t = s.trimmingCharacters(in: .whitespacesAndNewlines); return t.isEmpty ? "Alarm" : t }

    /// Only a text our own strict reader accepts ever leaves the phone: one bad record stops the Pixel's whole sync.
    private static func text(_ root: [String: Any], id: String, revision: Int) throws -> String {
        let t = String(decoding: try JSONSerialization.data(withJSONObject: root, options: [.withoutEscapingSlashes, .sortedKeys]), as: UTF8.self)
        guard t.utf8.count <= 262_144 else { throw Bad("too long") }
        let back = try Payload.decode(t)
        guard back.id == id, back.revision == revision else { throw Bad("id") }
        return t
    }

    /// The body of a Firestore commit: written only if the record is still the one that was read.
    static func commit(document: String, recordID: String, text: String?, revision: Int, base: (revision: Int, updateTime: String)?, commandID: String, deviceID: String, now: Date) -> [String: Any] {
        func s(_ v: String?) -> [String: Any] { v.map { ["stringValue": $0] } ?? ["nullValue": NSNull()] }
        func i(_ v: Int?) -> [String: Any] { v.map { ["integerValue": String($0)] } ?? ["nullValue": NSNull()] }
        let fields: [String: Any] = ["schemaVersion": i(1), "recordId": s(recordID), "revision": i(revision), "baseRevision": i(base?.revision), "deleted": ["booleanValue": text == nil],
            "payload": s(text), "payloadHash": s(text.map(Payload.sha256)), "commandId": s(commandID), "deviceId": s(deviceID), "clientUpdatedAt": ["timestampValue": Stamp.write(now)]]
        let precondition: [String: Any] = base.map { ["updateTime": $0.updateTime] } ?? ["exists": false]
        return ["writes": [["update": ["name": document, "fields": fields], "updateTransforms": [["fieldPath": "serverUpdatedAt", "setToServerValue": "REQUEST_TIME"]], "currentDocument": precondition]]]
    }
}
