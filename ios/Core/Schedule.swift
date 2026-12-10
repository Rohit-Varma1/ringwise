import Foundation

enum Overflow: String, Sendable { case clamp = "CLAMP_TO_LAST_DAY", skip = "SKIP" }

enum Pattern: Sendable, Equatable {
    case dayOfMonth(Int, Overflow)
    case daysOfMonth(Set<Int>, Overflow)
    case nthWeekday(Int, Int, Int) // ordinal, weekday, shift in days
}

enum Rule: Sendable, Equatable {
    case once(Day, Int)
    case daily(Int, every: Int)
    case weekly(Int, days: Set<Int>, every: Int)
    case monthly(Int, Pattern, every: Int)
    case yearly(Int, month: Int, days: Set<Int>, every: Int, Overflow)
    case dates(Int, Set<Day>)
    case hourly(from: Int, to: Int, every: Int, days: Set<Int>)
    case interval(from: Int, minutes: Int)
    case onOff(Int, on: Int, off: Int)
}

struct Schedule: Sendable, Equatable {
    var zoneID: String
    var zone: TimeZone
    var start: Day
    var end: Day?
    var max: Int?
    var excluded: Set<Day>
    var rule: Rule
}

struct Step: Sendable { var title: String; var repeats: Int }
enum Advance: String, Sendable { case each = "EACH_OCCURRENCE", confirmed = "ON_CONFIRMED_COMPLETION", manual = "MANUAL" }

struct Alarm: Identifiable, Sendable {
    var id: String
    var label: String
    var enabled: Bool
    var schedule: Schedule
    var steps: [Step]
    var position: Int
    var revision: Int
    var advance: Advance = .each
    var updatedAt = 0

    /// The rotating instruction the next ring would carry.
    var currentStep: String? { step(position) }
    func step(_ position: Int) -> String? {
        let total = steps.reduce(0) { $0 + $1.repeats }
        guard total > 0 else { return nil }
        var slot = position % total
        for s in steps { if slot < s.repeats { return s.title }; slot -= s.repeats }
        return nil
    }

    /// What a ring at this instant is called: with "each ring" the stored place belongs to the first
    /// ring after the alarm's last change, and moves on one step per ring.
    func title(at: Int) -> String {
        step(at: at).map { "\(label): \($0)" } ?? label
    }
    /// The rotating instruction of the ring at this instant (its normal time), as iOS is given it.
    func step(at: Int) -> String? {
        guard !steps.isEmpty else { return nil }
        let passed = advance == .each ? schedule.rings(after: updatedAt, through: at - 1).count : 0
        return step(position + passed)
    }
}

extension Schedule {
    /// The same as asking the Pixel's NextOccurrenceCalculator again and again, each time after the
    /// ring before: every ring is later than the last (a clock change can put two times on one
    /// instant), and each search looks a century past the ring before it.
    func walk(after: Int, _ take: (Int) -> Bool) {
        var after = after
        var day = max == nil ? Swift.max(start, localDay(after, zone)) : start
        var last = end ?? day + 36_525
        var ends = false
        switch rule {
        case .once(let d, _): last = min(last, d); ends = true
        case .dates(_, let ds): last = min(last, ds.max() ?? last); ends = true
        default: break
        }
        var count = 0
        while day <= last {
            if !excluded.contains(day) {
                for t in times(on: day) {
                    if let max, count >= max { return }
                    let at = instant(day, t, zone)
                    if at > after {
                        if !take(at) { return }
                        after = at
                        if end == nil, max == nil, !ends { last = Swift.max(start, localDay(at, zone)) + 36_525 }
                    }
                    count += 1
                }
            }
            day = day + 1
        }
    }

    func next(after: Int) -> Int? { var r: Int?; walk(after: after) { r = $0; return false }; return r }
    func upcoming(after: Int, limit: Int, without: Set<Int> = []) -> [Int] {
        var out: [Int] = []
        if limit > 0 { walk(after: after) { if !without.contains($0) { out.append($0) }; return out.count < limit } }
        return out
    }
    func rings(after: Int, through: Int) -> [Int] {
        var out: [Int] = []
        walk(after: after) { if $0 > through { return false }; out.append($0); return out.count < 5000 }
        return out
    }

    func times(on day: Day) -> [Int] {
        switch rule {
        case .once(let d, let t): return day == d ? [t] : []
        case .daily(let t, let every):
            let n = day.n - start.n
            return n >= 0 && n % every == 0 ? [t] : []
        case .weekly(let t, let days, let every):
            let weeks = (day.monday.n - start.monday.n) / 7
            return days.contains(day.weekday) && weeks >= 0 && weeks % every == 0 ? [t] : []
        case .monthly(let t, let pattern, let every):
            let a = start.ymd, b = day.ymd
            let months = (b.y - a.y) * 12 + b.m - a.m
            return months >= 0 && months % every == 0 && pattern.matches(day) ? [t] : []
        case .yearly(let t, let month, let days, let every, let overflow):
            let d = day.ymd
            guard d.m == month else { return [] }
            let years = d.y - start.ymd.y
            let length = Day.length(d.y, d.m)
            let hit = days.contains { $0 == d.d || ($0 > length && overflow == .clamp && d.d == length) }
            return years >= 0 && years % every == 0 && hit ? [t] : []
        case .dates(let t, let ds): return ds.contains(day) ? [t] : []
        case .hourly(let from, let to, let every, let days):
            guard days.contains(day.weekday) else { return [] }
            var out: [Int] = [], t = from
            while t <= to {
                out.append(t)
                let next = (t + (every % 24) * 3600) % 86_400
                if next <= t { break }
                t = next
            }
            return out
        case .interval(let from, let minutes):
            let anchor = start.n * 86_400 + from, dayStart = day.n * 86_400
            let since = (dayStart - anchor) / 60 // toward zero, as java does
            let first = since <= 0 ? 0 : (since + minutes - 1) / minutes
            var c = anchor + first * minutes * 60
            var out: [Int] = []
            while c >= dayStart && c < dayStart + 86_400 { out.append(c - dayStart); c += minutes * 60 }
            return out
        case .onOff(let t, let on, let off):
            let n = day.n - start.n
            return n >= 0 && n % (on + off) < on ? [t] : []
        }
    }
}

extension Pattern {
    func matches(_ day: Day) -> Bool {
        let d = day.ymd
        let length = Day.length(d.y, d.m)
        func hit(_ want: Int, _ o: Overflow) -> Bool { want <= length ? d.d == want : o == .clamp && d.d == length }
        switch self {
        case .dayOfMonth(let want, let o): return hit(want, o)
        case .daysOfMonth(let wants, let o): return wants.contains { hit($0, o) }
        case .nthWeekday(let ordinal, let weekday, let shift):
            return [-1, 0, 1].contains { monthShift in
                let index = d.y * 12 + d.m - 1 + monthShift
                let y = index / 12, m = index % 12 + 1
                let firstDay = Day(y, m, 1)
                let anchor: Day
                if ordinal == -1 {
                    let lastDay = Day(y, m, Day.length(y, m))
                    anchor = lastDay + -((lastDay.weekday - weekday + 7) % 7)
                } else {
                    anchor = firstDay + (weekday - firstDay.weekday + 7) % 7 + (ordinal - 1) * 7
                }
                return anchor.ymd.m == m && anchor + shift == day
            }
        }
    }
}
