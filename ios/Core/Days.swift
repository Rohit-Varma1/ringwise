import Foundation

/// A calendar date as days since 1970-01-01, like java.time.LocalDate.
struct Day: Hashable, Comparable, Codable, Sendable {
    var n: Int
    init(_ n: Int) { self.n = n }
    init(_ y: Int, _ m: Int, _ d: Int) {
        let y2 = m <= 2 ? y - 1 : y
        let era = (y2 >= 0 ? y2 : y2 - 399) / 400
        let yoe = y2 - era * 400
        let doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1
        n = era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468
    }
    init(iso: String) throws {
        let p = iso.split(separator: "-", omittingEmptySubsequences: false).map(String.init)
        guard p.count == 3, p[0].count == 4, p[1].count == 2, p[2].count == 2, let y = Int(p[0]), let m = Int(p[1]), let d = Int(p[2]),
              (1...12).contains(m), d >= 1, d <= Day.length(y, m) else { throw Bad("date \(iso)") }
        self.init(y, m, d)
    }
    var ymd: (y: Int, m: Int, d: Int) {
        let z = n + 719_468
        let era = (z >= 0 ? z : z - 146_096) / 146_097
        let doe = z - era * 146_097
        let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        let mp = (5 * doy + 2) / 153
        let m = mp + (mp < 10 ? 3 : -9)
        return (yoe + era * 400 + (m <= 2 ? 1 : 0), m, doy - (153 * mp + 2) / 5 + 1)
    }
    /// 1 Monday … 7 Sunday.
    var weekday: Int { ((n + 3) % 7 + 7) % 7 + 1 }
    var monday: Day { Day(n - weekday + 1) }
    static func length(_ y: Int, _ m: Int) -> Int {
        [31, (y % 4 == 0 && y % 100 != 0) || y % 400 == 0 ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31][m - 1]
    }
    static func < (a: Day, b: Day) -> Bool { a.n < b.n }
    static func + (a: Day, b: Int) -> Day { Day(a.n + b) }
}

struct Bad: Error, CustomStringConvertible { let description: String; init(_ s: String) { description = s } }

/// Seconds since midnight.
func clock(iso: String) throws -> Int {
    let p = iso.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
    guard p.count == 2 || p.count == 3, p.allSatisfy({ $0.count == 2 }), let h = Int(p[0]), let m = Int(p[1]), let s = p.count == 3 ? Int(p[2]) : 0,
          (0..<24).contains(h), (0..<60).contains(m), (0..<60).contains(s) else { throw Bad("time \(iso)") }
    return h * 3600 + m * 60 + s
}

func zone(id: String) throws -> TimeZone {
    if id == "Z" { return TimeZone(secondsFromGMT: 0)! }
    if ["UTC", "GMT", "UT"].contains(id) { return TimeZone(secondsFromGMT: 0)! }
    var rest = id
    for prefix in ["UTC", "GMT", "UT"] where rest.hasPrefix(prefix + "+") || rest.hasPrefix(prefix + "-") { rest.removeFirst(prefix.count); break }
    if let sign = rest.first, sign == "+" || sign == "-" {
        let p = rest.dropFirst().split(separator: ":").compactMap { Int($0) }
        guard let h = p.first, h <= 18, p.count <= 3 else { throw Bad("zone \(id)") }
        let total = h * 3600 + (p.count > 1 ? p[1] * 60 : 0) + (p.count > 2 ? p[2] : 0)
        guard let z = TimeZone(secondsFromGMT: sign == "-" ? -total : total) else { throw Bad("zone \(id)") }
        return z
    }
    guard let z = TimeZone(identifier: id) else { throw Bad("zone \(id)") }
    return z
}

/// Wall-clock time to an instant as java.time does: a time skipped by a clock change moves forward
/// by the gap, and of a doubled time the earlier one is taken.
func instant(_ day: Day, _ seconds: Int, _ z: TimeZone) -> Int {
    let local = day.n * 86_400 + seconds
    func offset(_ t: Int) -> Int { z.secondsFromGMT(for: Date(timeIntervalSince1970: TimeInterval(t))) }
    let before = offset(local - 86_400 - offset(local))
    var best: Int?
    for o in Set([before, offset(local), offset(local + 86_400)]) where offset(local - o) == o { best = min(best ?? Int.max, local - o) }
    return best ?? local - before
}

func localDay(_ t: Int, _ z: TimeZone) -> Day {
    let local = t + z.secondsFromGMT(for: Date(timeIntervalSince1970: TimeInterval(t)))
    return Day(local >= 0 ? local / 86_400 : (local - 86_399) / 86_400)
}
