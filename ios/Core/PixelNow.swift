import Foundation

/// A ring the Pixel is ringing or has snoozed right now, from the state it publishes for the website
/// (`users/{uid}/remote/state`). Snoozes stay on the phone that rings; the iPhone only shows them.
struct PixelRing: Sendable, Equatable, Identifiable {
    enum State: String, Sendable { case ringing, snoozed }
    var alarmID: String
    /// The ring's own time (seconds).
    var normal: Int
    /// When it rings again (snoozed) or rang (ringing), seconds.
    var at: Int
    var state: State
    var title: String
    /// When the Pixel published this report (seconds); nil if it didn't say.
    var reported: Int? = nil
    var id: String { "\(alarmID)_\(normal)" }
    /// A ringing report published within the last 5 minutes (the Pixel's default ringing time).
    func fresh(_ now: Int) -> Bool { (reported ?? at) > now - PixelNow.freshFor }
}

enum PixelNow {
    /// The Pixel's name and its ringing and snoozed rings, from the Firestore REST document; nil for a
    /// document that can't be read. Rings it no longer holds are simply absent.
    static func read(_ d: [String: Any]) -> (device: String, rings: [PixelRing])? {
        guard let f = d["fields"] as? [String: [String: Any]] else { return nil }
        let device = (f["deviceName"]?["stringValue"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "Pixel"
        func list(_ name: String) -> [[String: [String: Any]]] {
            ((f[name]?["arrayValue"] as? [String: Any])?["values"] as? [[String: Any]] ?? [])
                .compactMap { ($0["mapValue"] as? [String: Any])?["fields"] as? [String: [String: Any]] }
        }
        func int(_ m: [String: [String: Any]], _ k: String) -> Int? {
            (m[k]?["integerValue"] as? String).flatMap(Int.init) ?? (m[k]?["integerValue"] as? Int)
        }
        func ring(_ m: [String: [String: Any]], _ state: PixelRing.State) -> PixelRing? {
            guard let id = m["alarmId"]?["stringValue"] as? String, let s = int(m, "scheduledAt"), let e = int(m, "effectiveAt") else { return nil }
            return PixelRing(alarmID: id, normal: s / 1000, at: e / 1000, state: state, title: m["title"]?["stringValue"] as? String ?? "Alarm")
        }
        let published = (f["publishedAt"]?["timestampValue"] as? String).flatMap(PixelNow.seconds)
        var out = list("ringing").compactMap { ring($0, .ringing) }
        out += list("alarms").filter { $0["state"]?["stringValue"] as? String == "SNOOZED" }.compactMap { ring($0, .snoozed) }
        return (device, out.map { var r = $0; r.reported = published; return r })
    }

    static let freshFor = 300
    static let keptFor = 3600

    /// Seconds from a Firestore timestamp ("2026-12-02T20:50:03.123456Z").
    static func seconds(_ t: String) -> Int? {
        let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f.date(from: t) { return Int(d.timeIntervalSince1970) }
        f.formatOptions = [.withInternetDateTime]
        return f.date(from: t).map { Int($0.timeIntervalSince1970) }
    }

    /// What to show now: snoozes whose time is still ahead, and ringing reports from the last hour
    /// (shown as "Ringing" while fresh, then as "Last reported ringing at …").
    static func current(_ rings: [PixelRing], now: Int) -> [PixelRing] {
        rings.filter { $0.state == .ringing ? ($0.reported ?? $0.at) > now - keptFor : $0.at > now }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }
    }
    /// The next moment what is shown changes by itself (a snooze ends, a ring report ages or expires).
    static func nextChange(_ rings: [PixelRing], now: Int) -> Int? {
        current(rings, now: now).map { r -> Int in
            guard r.state == .ringing else { return r.at }
            let rep = r.reported ?? r.at
            return r.fresh(now) ? rep + freshFor : rep + keptFor
        }.min()
    }
}
