import Foundation

/// One alarm of ours that iOS holds and that is no longer wanted as it is: a single date, or a repeat.
struct Old: Sendable { var id: UUID; var alarmID: String; var at: Int?; var seconds: Int?; var days: Set<Int> = [] }

/// Which old alarms go once iOS has taken (or refused) their replacements. A ring iOS has taken is
/// never given up for an old one, unless the old one that stays rings at that very instant.
enum Retire {
    /// `remove`: old ones to take out. `undo`: new ones to take out again, as an old one that stays rings then.
    static func decide(old: [Old], new: [Planned], failed: Set<UUID>, zone: TimeZone) -> (remove: Set<UUID>, undo: Set<UUID>) {
        func date(_ p: Planned) -> Int? { if case .at(let t) = p.when { t } else { nil } }
        func week(_ p: Planned) -> (s: Int, days: [Int])? { if case .weekly(let s, let d) = p.when { (s, d) } else { nil } }
        func secs(_ t: Int) -> Int { let d = localDay(t, zone); return t + zone.secondsFromGMT(for: Date(timeIntervalSince1970: TimeInterval(t))) - d.n * 86_400 }
        var remove = Set<UUID>(), undo = Set<UUID>()
        let news = Dictionary(grouping: new, by: \.alarmID)
        for (alarm, olds) in Dictionary(grouping: old, by: \.alarmID) {
            let mine = news[alarm] ?? []
            let bad = mine.filter { failed.contains($0.id) }, good = mine.filter { !failed.contains($0.id) }
            guard !bad.isEmpty else { remove.formUnion(olds.map(\.id)); continue }
            // Only when the very next ring was refused does an old repeat stand in; a later one is shown as the deadline.
            let firstBad = bad.compactMap(date).min().flatMap { $0 == mine.compactMap(date).min() ? $0 : nil }
            // Days of refused dates that still lack a stand-in: the same instant first, then the same day.
            var open = Set(bad.compactMap(date))
            var dates = olds.filter { $0.at != nil }
            for o in dates where open.remove(o.at!) != nil { dates.removeAll { $0.id == o.id } } // stays
            for o in dates.sorted(by: { $0.at! < $1.at! }) {
                let t = o.at!, day = localDay(t, zone)
                let taken = good.contains { date($0) == t || week($0).map { $0.s == secs(t) && $0.days.contains(day.weekday) } ?? false }
                if !taken, let c = open.filter({ localDay($0, zone) == day }).min() { open.remove(c); continue }
                if !taken, bad.contains(where: { week($0)?.days.contains(day.weekday) ?? false }) { continue }
                remove.insert(o.id)
            }
            let repeats = olds.filter { $0.at == nil }
            func time(_ o: Old) -> Int { o.seconds ?? -1 }
            // Refused repeats at a time no old repeat has: an old one whose own time is gone stands in, one for one.
            var unmatched = bad.filter { p in week(p).map { w in !repeats.contains { time($0) == w.s } } ?? false }
            let exact = firstBad.map { f in repeats.contains { time($0) == secs(f) && $0.days.contains(localDay(f, zone).weekday) } } ?? false
            for o in repeats.sorted(by: { time($0) < time($1) }) {
                let s = time(o)
                var stays = false
                if good.contains(where: { week($0)?.s == s }) { stays = false } // its time is set anew
                else if bad.contains(where: { week($0).map { $0.s == s && !o.days.isDisjoint(with: $0.days) } ?? false }) { stays = true }
                else if let i = unmatched.firstIndex(where: { !o.days.isDisjoint(with: week($0)!.days) }) { unmatched.remove(at: i); stays = true }
                else if let f = firstBad { stays = o.days.contains(localDay(f, zone).weekday) && (!exact || secs(f) == s) }
                if !stays { remove.insert(o.id); continue }
                // What it rings itself must not ring twice.
                for p in good { if let t = date(p), secs(t) == s, o.days.contains(localDay(t, zone).weekday) { undo.insert(p.id) } }
            }
        }
        return (remove, undo)
    }
}
