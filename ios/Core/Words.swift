import Foundation

/// The Pixel's schedule line, in the same words.
enum Words {
    static let shortDays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    static let longDays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    static let months = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
    static let ordinals = ["", "first", "second", "third", "fourth", "fifth"]

    static func time(_ s: Int) -> String {
        let h = s / 3600, m = s % 3600 / 60
        return "\(h % 12 == 0 ? 12 : h % 12):\(m < 10 ? "0" : "")\(m) \(h < 12 ? "AM" : "PM")"
    }
    static func date(_ d: Day) -> String { let x = d.ymd; return "\(months[x.m - 1].prefix(3)) \(x.d), \(x.y)" }
    static func list(_ n: Set<Int>) -> String { n.sorted().map(String.init).joined(separator: ", ") }

    static func rule(_ r: Rule) -> String {
        switch r {
        case .once(let d, _): return "Once · \(date(d))"
        case .daily(_, let n): return n == 1 ? "Every day" : "Every \(n) days"
        case .weekly(_, let days, let n):
            let d = days.sorted().map { shortDays[$0 - 1] }.joined(separator: " ")
            return n == 1 ? (days.count == 7 ? "Every day" : d) : "\(d) · every \(n) weeks"
        case .monthly(_, let p, let n):
            let w: String
            switch p {
            case .dayOfMonth(let d, _): w = "day \(d)"
            case .daysOfMonth(let d, _): w = "days \(list(d))"
            case .nthWeekday(let o, let day, let shift):
                let base = "\(o == -1 ? "last" : ordinals[o]) \(longDays[day - 1])"
                if shift == 0 { w = base } else {
                    let ring = longDays[((day - 1 + shift) % 7 + 7) % 7]
                    w = abs(shift) == 1 ? "\(ring) \(shift > 0 ? "after" : "before") the \(base)" : "\(ring), \(abs(shift)) days \(shift > 0 ? "after" : "before") the \(base)"
                }
            }
            return n == 1 ? "Monthly · \(w)" : "Every \(n) months · \(w)"
        case .yearly(_, let m, let d, let n, _):
            let w = "\(months[m - 1]) \(list(d))"
            return n == 1 ? "Yearly · \(w)" : "Every \(n) years · \(w)"
        case .dates(_, let d): return d.count == 1 ? "1 date" : "\(d.count) specific dates"
        case .hourly(let from, let to, let n, let days):
            let d = days.count == 7 ? "" : " · " + days.sorted().map { shortDays[$0 - 1] }.joined(separator: " ")
            return (n == 1 ? "Every hour" : "Every \(n) hours") + ", \(time(from)) to \(time(to))\(d)"
        case .interval(_, let m): return m % 60 == 0 ? (m == 60 ? "Every hour" : "Every \(m / 60) hours") : "Every \(m) minutes"
        case .onOff(_, let on, let off): return "\(on) days on · \(off) days off"
        }
    }

    static func schedule(_ s: Schedule, today: Day) -> String {
        var parts = [rule(s.rule)]
        var oneOff = false
        if case .once = s.rule { oneOff = true }
        if case .dates = s.rule { oneOff = true }
        if s.start > today, !oneOff { parts.append("starts \(date(s.start))") }
        if let m = s.max { parts.append(m == 1 ? "1 time" : "\(m) times") } else if let e = s.end { parts.append("until \(date(e))") }
        return parts.joined(separator: " · ")
    }
}
