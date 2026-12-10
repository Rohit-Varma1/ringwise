import CryptoKit
import Foundation

/// One alarm as the phones store it in the cloud; the same strictness as the Pixel's reader.
enum Payload {
    static let weekdays = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"]
    static let months = ["JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY", "JUNE", "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER"]

    static func decode(_ text: String) throws -> Alarm {
        guard let root = try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any] else { throw Bad("not an object") }
        let r = O(root)
        guard try r.string("format") == "com.rohitvarma.ringwise.sync.alarm" else { throw Bad("format") }
        guard try r.int("schemaVersion") == 1 else { throw Bad("needs another version of Ringwise") }
        let a = try r.object("alarm")
        let label = try a.string("label"), id = try a.string("id")
        let position = try a.int("rotationPosition"), revision = try a.int("revision")
        var steps: [Step] = [], advance = Advance.each
        if let plan = try a.optionalObject("rotationPlan") {
            guard let mode = Advance(rawValue: try plan.string("advanceMode")) else { throw Bad("advanceMode") }
            advance = mode
            let ids = try plan.objects("steps").map { try $0.string("id") }
            guard Set(ids).count == ids.count, ids.allSatisfy({ !$0.trimmingCharacters(in: .whitespaces).isEmpty }) else { throw Bad("step ids") }
            steps = try plan.objects("steps").map { Step(title: try $0.string("title"), repeats: try $0.positive("repeatCount")) }
            guard steps.count >= 2, steps.allSatisfy({ !$0.title.trimmingCharacters(in: .whitespaces).isEmpty }) else { throw Bad("steps") }
        }
        guard !id.trimmingCharacters(in: .whitespaces).isEmpty, !label.trimmingCharacters(in: .whitespaces).isEmpty,
              position >= 0, revision > 0, !steps.isEmpty || position == 0 else { throw Bad("alarm") }
        if let mode = try a.optionalString("wakeConfirmationMode"), !["USE_APP_SETTING", "ALWAYS", "NEVER"].contains(mode) { throw Bad("wakeConfirmationMode") }
        if let link = try a.optionalObject("googleTaskLink") { _ = try link.string("taskListId"); _ = try link.optionalString("taskId") }
        let created = try Stamp.parse(a.string("createdAt")), updated = try Stamp.parse(a.string("updatedAt"))
        guard updated >= created else { throw Bad("updatedAt before createdAt") }
        return Alarm(id: id, label: label, enabled: try a.bool("enabled"), schedule: try schedule(try a.object("schedule")),
                     steps: steps, position: position, revision: revision, advance: advance, updatedAt: Int(updated.timeIntervalSince1970))
    }

    static func schedule(_ s: O) throws -> Schedule {
        let zoneID = try s.string("zoneId")
        let start = try Day(iso: s.string("startDate"))
        let end = try s.optionalString("endDateInclusive").map { try Day(iso: $0) }
        let max = try s.optionalInt("maxOccurrences")
        if let end, end < start { throw Bad("end before start") }
        if let max, max <= 0 { throw Bad("maxOccurrences") }
        return Schedule(zoneID: zoneID, zone: try zone(id: zoneID), start: start, end: end, max: max,
                        excluded: Set(try s.strings("excludedDates").map { try Day(iso: $0) }), rule: try rule(try s.object("rule")))
    }

    static func rule(_ r: O) throws -> Rule {
        func time(_ name: String = "time") throws -> Int { try clock(iso: r.string(name)) }
        func days() throws -> Set<Int> {
            let d = Set(try r.strings("days").map { try index($0, weekdays) })
            if d.isEmpty { throw Bad("days") }
            return d
        }
        switch try r.string("type") {
        case "once": return .once(try Day(iso: r.string("date")), try time())
        case "daily": return .daily(try time(), every: try r.positive("everyDays"))
        case "weekly": return .weekly(try time(), days: try days(), every: try r.positive("everyWeeks"))
        case "monthly": return .monthly(try time(), try pattern(try r.object("pattern")), every: try r.positive("everyMonths"))
        case "yearly":
            let d: Set<Int>
            if let many = try r.optionalInts("daysOfMonth") { d = Set(many) } else { d = [try r.int("dayOfMonth")] }
            guard !d.isEmpty, d.allSatisfy({ (1...31).contains($0) }) else { throw Bad("daysOfMonth") }
            return .yearly(try time(), month: try index(r.string("month"), months), days: d, every: try r.positive("everyYears"), try overflow(r))
        case "specificDates":
            let d = Set(try r.strings("dates").map { try Day(iso: $0) })
            if d.isEmpty { throw Bad("dates") }
            return .dates(try time(), d)
        case "hourlyWindow":
            let from = try time("startTime"), to = try time("endTimeInclusive")
            if to < from { throw Bad("window") }
            return .hourly(from: from, to: to, every: try r.positive("everyHours"), days: try days())
        case "fixedInterval": return .interval(from: try time("startTime"), minutes: try r.positive("everyMinutes"))
        case "onOffCycle": return .onOff(try time(), on: try r.positive("onDays"), off: try r.positive("offDays"))
        default: throw Bad("unknown repeat")
        }
    }

    static func pattern(_ p: O) throws -> Pattern {
        func nth(_ shift: Int) throws -> Pattern {
            let o = try p.int("ordinal")
            guard (1...5).contains(o) || o == -1, (-6...6).contains(shift) else { throw Bad("ordinal") }
            return .nthWeekday(o, try index(p.string("dayOfWeek"), weekdays), shift)
        }
        switch try p.string("type") {
        case "dayOfMonth":
            let d = try p.int("day")
            guard (1...31).contains(d) else { throw Bad("day") }
            return .dayOfMonth(d, try overflow(p))
        case "daysOfMonth":
            let d = Set(try p.ints("days"))
            guard !d.isEmpty, d.allSatisfy({ (1...31).contains($0) }) else { throw Bad("days") }
            return .daysOfMonth(d, try overflow(p))
        case "nthWeekday": return try nth(0)
        case "nthWeekdayShifted": return try nth(try p.int("dayOffset"))
        default: throw Bad("unknown monthly pattern")
        }
    }

    static func overflow(_ o: O) throws -> Overflow {
        guard let v = Overflow(rawValue: try o.string("overflowPolicy")) else { throw Bad("overflowPolicy") }
        return v
    }
    static func index(_ name: String, _ list: [String]) throws -> Int {
        guard let i = list.firstIndex(of: name) else { throw Bad(name) }
        return i + 1
    }
    static func sha256(_ text: String) -> String { SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined() }
}

/// A JSON object read strictly. Numbers are whole numbers; true/false is never a number.
struct O {
    let v: [String: Any]
    init(_ v: [String: Any]) { self.v = v }
    private func some(_ n: String) -> Any? { let x = v[n]; return x is NSNull ? nil : x }
    private func need(_ n: String) throws -> Any { guard let x = some(n) else { throw Bad("missing \(n)") }; return x }
    private static func isBool(_ x: Any) -> Bool { CFGetTypeID(x as CFTypeRef) == CFBooleanGetTypeID() }
    private static func whole(_ x: Any, _ n: String) throws -> Int {
        guard !isBool(x), let d = x as? NSNumber, d.doubleValue == d.doubleValue.rounded(), abs(d.doubleValue) < 9e15 else { throw Bad(n) }
        return d.intValue
    }
    func string(_ n: String) throws -> String { guard let s = try need(n) as? String else { throw Bad(n) }; return s }
    func optionalString(_ n: String) throws -> String? { guard let x = some(n) else { return nil }; guard let s = x as? String else { throw Bad(n) }; return s }
    func int(_ n: String) throws -> Int { try O.whole(need(n), n) }
    func optionalInt(_ n: String) throws -> Int? { try some(n).map { try O.whole($0, n) } }
    func positive(_ n: String) throws -> Int { let i = try int(n); guard i > 0 else { throw Bad(n) }; return i }
    func bool(_ n: String) throws -> Bool { let x = try need(n); guard O.isBool(x), let b = x as? Bool else { throw Bad(n) }; return b }
    func object(_ n: String) throws -> O { guard let d = try need(n) as? [String: Any] else { throw Bad(n) }; return O(d) }
    func optionalObject(_ n: String) throws -> O? { guard let x = some(n) else { return nil }; guard let d = x as? [String: Any] else { throw Bad(n) }; return O(d) }
    func objects(_ n: String) throws -> [O] { guard let a = try need(n) as? [[String: Any]] else { throw Bad(n) }; return a.map(O.init) }
    func strings(_ n: String) throws -> [String] { guard let a = try need(n) as? [String] else { throw Bad(n) }; return a }
    func ints(_ n: String) throws -> [Int] { guard let a = try need(n) as? [Any] else { throw Bad(n) }; return try a.map { try O.whole($0, n) } }
    func optionalInts(_ n: String) throws -> [Int]? { some(n) == nil ? nil : try ints(n) }
}

/// A cloud record (Firestore REST), checked like the Pixel's FirestoreAlarmCodec.
enum CloudRecord {
    enum Result { case alarm(Alarm, text: String), deleted, unreadable(String) }
    private static let fields: Set<String> = ["schemaVersion", "recordId", "revision", "baseRevision", "deleted", "payload", "payloadHash", "commandId", "deviceId", "clientUpdatedAt", "serverUpdatedAt"]

    static func read(_ document: [String: Any]) -> Result {
        do {
            guard let name = document["name"] as? String, let id = name.split(separator: "/").last.map(String.init),
                  let f = document["fields"] as? [String: [String: Any]] else { throw Bad("record") }
            guard Set(f.keys) == fields else { throw Bad("fields") }
            func str(_ n: String) throws -> String { guard let s = f[n]?["stringValue"] as? String else { throw Bad(n) }; return s }
            func int(_ n: String) throws -> Int { guard let s = f[n]?["integerValue"] as? String, let i = Int(s) else { throw Bad(n) }; return i }
            guard try int("schemaVersion") == 1, try str("recordId") == id, try int("revision") > 0 else { throw Bad("record") }
            guard let deleted = f["deleted"]?["booleanValue"] as? Bool else { throw Bad("deleted") }
            if deleted {
                guard f["payload"]?["stringValue"] == nil, f["payloadHash"]?["stringValue"] == nil else { throw Bad("deleted with payload") }
                return .deleted
            }
            let text = try str("payload")
            guard Payload.sha256(text) == (try str("payloadHash")) else { throw Bad("hash") }
            let alarm = try Payload.decode(text)
            guard alarm.id == id, alarm.revision == (try int("revision")) else { throw Bad("does not match its record") }
            return .alarm(alarm, text: text)
        } catch { return .unreadable("\(error)") }
    }
}

/// Instants as java.time.Instant writes them: up to nine decimals, always Z.
enum Stamp {
    static func parse(_ t: String) throws -> Date {
        guard t.hasSuffix("Z"), let sep = t.firstIndex(of: "T") else { throw Bad("instant \(t)") }
        let day = try Day(iso: String(t[..<sep]))
        let parts = t[t.index(after: sep)...].dropLast().split(separator: ".", omittingEmptySubsequences: false).map(String.init)
        guard parts.count <= 2, !parts.isEmpty else { throw Bad("instant \(t)") }
        let secs = try clock(iso: parts[0])
        var fraction = 0.0
        if parts.count == 2 { guard !parts[1].isEmpty, parts[1].count <= 9, parts[1].allSatisfy(\.isNumber), let f = Double("0." + parts[1]) else { throw Bad("instant \(t)") }; fraction = f }
        return Date(timeIntervalSince1970: Double(day.n * 86_400 + secs) + fraction)
    }
    /// To the millisecond.
    static func write(_ d: Date) -> String {
        let ms = Int((d.timeIntervalSince1970 * 1000).rounded(.down)), s = ms / 1000
        let y = Day(s / 86_400).ymd, t = s % 86_400
        func p(_ n: Int, _ w: Int = 2) -> String { let x = String(n); return String(repeating: "0", count: max(0, w - x.count)) + x }
        let base = "\(p(y.y, 4))-\(p(y.m))-\(p(y.d))T\(p(t / 3600)):\(p(t % 3600 / 60)):\(p(t % 60))"
        return ms % 1000 == 0 ? base + "Z" : base + "." + p(ms % 1000, 3) + "Z"
    }
}
