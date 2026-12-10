import Foundation

var failures = 0
func check(_ ok: Bool, _ what: String) { if !ok { failures += 1; if failures <= 12 { print("FAIL", what) } } }

// 1. The Pixel's own answers.
let cases = try! JSONSerialization.jsonObject(with: Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1]))) as! [[String: Any]]
var kinds: [String: Int] = [:]
var compared = 0
var byZone: [String: Int] = [:]
for (i, c) in cases.enumerated() {
    let text = c["payload"] as! String
    check(Payload.sha256(text) == c["hash"] as! String, "\(i) hash")
    do {
        let a = try Payload.decode(text)
        let rings = (c["rings"] as! [NSNumber]).map(\.intValue), after = (c["after"] as! NSNumber).intValue
        let mine = a.schedule.upcoming(after: after, limit: 12)
        kinds[String("\(a.schedule.rule)".prefix { $0 != "(" }), default: 0] += 1
        compared += rings.count
        if mine != rings { byZone[a.schedule.zoneID, default: 0] += 1 }
        check(mine == rings, "\(i) after \(after) \(text.suffix(400))\n  pixel \(rings)\n  mine  \(mine)")
        check(a.schedule.next(after: after) == rings.first, "\(i) next")
        check(a.currentStep == c["step"] as? String, "\(i) step")
        _ = Words.schedule(a.schedule, today: localDay(after, a.schedule.zone))
        // iOS-held repeats really are the same every week: a weekly copy gives the same rings.
        if let n = Coverage.repeatingSlots(a, now: after, phone: a.schedule.zone) {
            let week = Coverage.weekly(a, now: after, phone: a.schedule.zone)!
            let today = localDay(after, a.schedule.zone)
            check(week.count == n, "\(i) slots \(n) vs \(week.count)")
            var built: [Int] = []
            for k in 0...40 { for t in week.keys.sorted() where week[t]!.contains((today + k).weekday) { let x = instant(today + k, t, a.schedule.zone); if x > after { built.append(x) } } }
            built = Array(Set(built)).sorted() // a clock change can put two times on one instant
            check(Array(built.prefix(12)) == Array(rings.prefix(built.count)).prefix(12).map { $0 }, "\(i) weekly copy differs \(built.prefix(12)) \(rings)")
        }
    } catch { check(false, "\(i) decode \(error) \(text)") }
}
print("differences by zone", byZone)
print("compared \(cases.count) alarms, \(compared) rings", kinds)

// 2. Records.
func record(_ payload: String?, id: String, rev: Int, deleted: Bool = false, hash: String? = nil, drop: String? = nil, extra: Bool = false) -> [String: Any] {
    var f: [String: Any] = ["schemaVersion": ["integerValue": "1"], "recordId": ["stringValue": id], "revision": ["integerValue": "\(rev)"],
        "baseRevision": ["nullValue": NSNull()], "deleted": ["booleanValue": deleted], "payload": payload.map { ["stringValue": $0] } ?? ["nullValue": NSNull()],
        "payloadHash": payload.map { ["stringValue": hash ?? Payload.sha256($0)] } ?? ["nullValue": NSNull()], "commandId": ["stringValue": "c"],
        "deviceId": ["stringValue": "d"], "clientUpdatedAt": ["timestampValue": "2026-11-30T00:00:00Z"], "serverUpdatedAt": ["timestampValue": "2026-11-30T00:00:00Z"]]
    if let drop { f[drop] = nil }
    if extra { f["new"] = ["stringValue": "x"] }
    return ["name": "projects/p/databases/(default)/documents/users/u/alarms/\(id)", "fields": f]
}
func kind(_ r: CloudRecord.Result) -> String { switch r { case .alarm: "alarm"; case .deleted: "deleted"; case .unreadable: "unreadable" } }
let sample = cases[1]["payload"] as! String
let sampleAlarm = try! Payload.decode(sample)
check(kind(CloudRecord.read(record(sample, id: sampleAlarm.id, rev: sampleAlarm.revision))) == "alarm", "good record")
check(kind(CloudRecord.read(record(nil, id: "x", rev: 3, deleted: true))) == "deleted", "deleted record")
check(kind(CloudRecord.read(record(sample, id: "x", rev: 3, deleted: true))) == "unreadable", "deleted with payload")
check(kind(CloudRecord.read(record(sample, id: sampleAlarm.id, rev: sampleAlarm.revision + 1))) == "unreadable", "other revision")
check(kind(CloudRecord.read(record(sample, id: "other", rev: sampleAlarm.revision))) == "unreadable", "other id")
check(kind(CloudRecord.read(record(sample, id: sampleAlarm.id, rev: sampleAlarm.revision, hash: "00"))) == "unreadable", "bad hash")
check(kind(CloudRecord.read(record(sample, id: sampleAlarm.id, rev: sampleAlarm.revision, drop: "deviceId"))) == "unreadable", "missing field")
check(kind(CloudRecord.read(record(sample, id: sampleAlarm.id, rev: sampleAlarm.revision, extra: true))) == "unreadable", "extra field")
let newer = sample.replacingOccurrences(of: "\"schemaVersion\":1", with: "\"schemaVersion\":2")
check(kind(CloudRecord.read(record(newer, id: sampleAlarm.id, rev: sampleAlarm.revision))) == "unreadable", "newer payload")
check(kind(CloudRecord.read(record("{", id: sampleAlarm.id, rev: 1))) == "unreadable", "broken payload")
for (bad, good) in [("\"everyDays\":0", "everyDays"), ("\"everyDays\":true", "everyDays"), ("\"everyDays\":1.5", "everyDays"), ("\"everyDays\":\"1\"", "everyDays")] {
    let t = sample.replacingOccurrences(of: "\"everyDays\":[0-9]+", with: bad, options: .regularExpression)
    check(t != sample, "sample has \(good)")
    check((try? Payload.decode(t)) == nil, "accepts \(bad)")
}
check((try? Payload.decode(sample.replacingOccurrences(of: ",\"wakeConfirmationMode\":\"[A-Z_]+\"", with: "", options: .regularExpression))) != nil, "older payload without the follow-up mode")

// 3. Coverage.
let ny = TimeZone(identifier: "America/New_York")!
let now = instant(Day(2026, 11, 30), 17 * 3600, ny)
func alarm(_ id: String, _ rule: Rule, start: Day = Day(2026, 1, 1), end: Day? = nil, max: Int? = nil, excluded: Set<Day> = [], steps: [Step] = [], zone z: TimeZone = ny, on: Bool = true) -> Alarm {
    Alarm(id: id, label: id, enabled: on, schedule: Schedule(zoneID: z.identifier, zone: z, start: start, end: end, max: max, excluded: excluded, rule: rule), steps: steps, position: 0, revision: 1, updatedAt: now)
}
let daily = Rule.daily(8 * 3600, every: 1), saturday = Rule.monthly(9 * 3600, .nthWeekday(2, 6, 0), every: 1)
func cover(_ a: [Alarm], _ slots: Int) -> Coverage { Coverage.estimate(a, now: now, phone: ny, slots: slots) }
var c = cover([alarm("d", daily), alarm("w", .weekly(0, days: [1], every: 1))], 10)
check(c.repeatingSlots == 2 && c.datedSlots == 0 && c.firstLeftOut == nil, "plain repeats")
c = cover([alarm("d", daily), alarm("s", saturday)], 5)
check(c.repeatingSlots == 1 && c.datedSlots == 4 && c.firstLeftOut?.at == instant(Day(2027, 4, 10), 9 * 3600, ny), "2nd Saturday: Dec 12, Jan 9, Feb 13, Mar 13 fit, Apr 10 not")
c = cover([alarm("o", .once(Day(2026, 12, 5), 0)), alarm("x", .dates(0, [Day(2026, 12, 6), Day(2026, 11, 1)]))], 2)
check(c.datedSlots == 2 && c.firstLeftOut == nil, "all finite dates fit")
c = cover([alarm("b", .once(Day(2026, 12, 5), 0)), alarm("a", .once(Day(2026, 12, 5), 0))], 1)
check(c.datedSlots == 1 && c.firstLeftOut?.label == "b" && c.firstLeftOut?.at == instant(Day(2026, 12, 5), 0, ny), "same instant at the edge")
for (what, a) in [("end date", alarm("a", daily, end: Day(2027, 1, 1))), ("count", alarm("a", daily, max: 500)), ("left-out date ahead", alarm("a", daily, excluded: [Day(2026, 12, 25)])),
                  ("rotating", alarm("a", daily, steps: [Step(title: "1", repeats: 1), Step(title: "2", repeats: 1)])), ("starts later", alarm("a", daily, start: Day(2026, 12, 2))),
                  ("other zone", alarm("a", daily, zone: TimeZone(identifier: "Asia/Kolkata")!)), ("every 2 days", alarm("a", .daily(0, every: 2))), ("every 2 weeks", alarm("a", .weekly(0, days: [1], every: 2)))] {
    c = cover([a], 3); check(c.repeatingSlots == 0 && c.datedSlots == 3 && c.firstLeftOut != nil, what)
}
check(cover([alarm("a", daily, excluded: [Day(2026, 11, 1)])], 3).repeatingSlots == 1, "left-out date already past")
check(cover([alarm("a", daily, zone: TimeZone(identifier: "America/Toronto")!)], 3).repeatingSlots == 1, "same clock, other name")
check(cover([alarm("a", daily, on: false), alarm("b", saturday, on: false)], 3).firstLeftOut == nil, "off alarms take nothing")
check(cover([alarm("a", .hourly(from: 8 * 3600, to: 20 * 3600, every: 4, days: [1, 2, 3]))], 10).repeatingSlots == 4, "hourly window")
check(cover([alarm("a", .interval(from: 0, minutes: 15))], 10).repeatingSlots == 0, "every 15 min is date by date")
c = cover([alarm("a", daily), alarm("b", daily)], 1)
check(c.tooManyRepeating, "more repeats than slots")
check(cover([], 3).firstLeftOut == nil, "no alarms")
// An alarm without an end is never called finished because the search stops after a century.
let yearly = Rule.yearly(9 * 3600, month: 2, days: [13], every: 1, .clamp)
c = cover([alarm("y", yearly)], 149)
check(c.datedSlots == 149 && c.firstLeftOut?.at == instant(Day(2176, 2, 13), 9 * 3600, ny), "149 years, then the 150th is left out")
check(cover([alarm("y", yearly, end: Day(2030, 1, 1))], 149).firstLeftOut == nil, "a yearly alarm with an end fits")
check(cover([alarm("never", .monthly(0, .dayOfMonth(31, .skip), every: 12), start: Day(2026, 2, 1))], 149).firstLeftOut == nil, "a rule that never rings")
// The spring clock change: 2 AM and 3 AM are one instant, one ring, one slot.
let spring = alarm("h", .hourly(from: 0, to: 6 * 3600, every: 1, days: [7]), end: Day(2027, 3, 14)).schedule.upcoming(after: instant(Day(2027, 3, 13), 43_200, ny), limit: 20)
check(spring.count == 6 && Set(spring).count == 6, "spring hourly \(spring)")


// 4. Dates.
check(Day(2026, 11, 30).weekday == 1 && Day(1970, 1, 1).n == 0 && Day(2000, 2, 29).ymd == (2000, 2, 29) && Day(1900, 3, 1).n - Day(1900, 2, 28).n == 1, "calendar")
for bad in ["2026-02-30", "2026-13-01", "26-1-1", ""] { check((try? Day(iso: bad)) == nil, "date \(bad)") }
for bad in ["24:00", "8:00", "08:60", "08:00:00.5", ""] { check((try? clock(iso: bad)) == nil, "time \(bad)") }
check((try? zone(id: "Mars/Base")) == nil, "zone")

// 5. What iOS is given.
func plan(_ a: [Alarm], slots: Int = 149, skips: Set<Skip> = [], extras: [Extra] = [], at: Int = now, snooze: Int = 10, phone: TimeZone = ny) -> Coverage {
    Coverage.estimate(a, now: at, phone: phone, slots: slots, skips: skips, extras: extras, install: "i", snooze: snooze)
}
let friday = alarm("f", .weekly(9 * 3600, days: [5], every: 1)) // Dec 4, 11, 18
let d4 = instant(Day(2026, 12, 4), 9 * 3600, ny), d11 = instant(Day(2026, 12, 11), 9 * 3600, ny)
func rings(_ c: Coverage, from: Int, to: Int) -> [Int] {
    var out: [Int] = []
    for p in c.planned { switch p.when {
        case .at(let t): if t > from && t <= to { out.append(t) }
        case .weekly(let s, let days): var d = localDay(from, ny); while instant(d, 0, ny) <= to { let t = instant(d, s, ny); if days.contains(d.weekday), t > from, t <= to { out.append(t) }; d = d + 1 }
    } }
    return out.sorted()
}
let week3 = now + 21 * 86_400
check(rings(plan([friday]), from: now, to: week3).prefix(3) == [d4, d11, d11 + 7 * 86_400], "friday")
let skipD4: Set<Skip> = [Skip(alarmID: "f", revision: 1, at: d4)]
check(rings(plan([friday], skips: skipD4), from: now, to: week3) == [d11, d11 + 7 * 86_400], "skip one Friday, the next rings without opening")
check(plan([friday], skips: skipD4).planned.count == 149, "the skipped one is set date by date, far ahead")
check(plan([friday]).planned == plan([friday], skips: skipD4, at: d4 + 60).planned, "after the skipped Friday it repeats by itself again")
check(plan([friday], skips: [Skip(alarmID: "f", revision: 2, at: d4)]).planned == plan([friday]).planned, "a skip of another version does nothing")
check(plan([friday], skips: [Skip(alarmID: "f", revision: 1, at: d4 + 5)]).planned.contains { $0.when == .at(d4) }, "a skip at another time hides no ring")
check(plan([friday]).planned == plan([friday], at: now + 3600).planned, "unchanged: the same ids an hour later")
check(Set(plan([friday]).planned.map(\.id)).isDisjoint(with: plan([friday], snooze: 5).planned.map(\.id)), "another snooze length: new ids")
var renamed = friday; renamed.label = "g"; check(plan([renamed]).planned != plan([friday]).planned, "a rename is set anew")
var later = friday; later.revision = 9; check(plan([later]).planned == plan([friday]).planned, "a change that changes nothing here sets nothing anew")
let both = plan([alarm("a", .once(Day(2026, 12, 5), 0)), alarm("b", .once(Day(2026, 12, 5), 0))])
check(both.planned.count == 2 && Set(both.planned.map(\.id)).count == 2, "two alarms at one instant")
let extra = Extra(key: "x1", alarmID: "f", title: "Friday", at: now + 900)
check(plan([friday], extras: [extra]).planned.first?.when == .at(now + 900) && plan([friday], extras: [extra], at: now + 901).planned.count == 1, "ring again, then gone")
check(plan([friday], slots: 1, extras: [extra]).tooManyRepeating && plan([friday], slots: 1, extras: [extra]).firstLeftOut?.at == d4, "no room left: says which ring")
check(plan([alarm("s30", .daily(8 * 3600 + 30, every: 1))], slots: 3).repeatingSlots == 0, "a time with seconds is set date by date")
check(plan([alarm("k", daily)], phone: TimeZone(identifier: "Europe/London")!).repeatingSlots == 0, "after travelling: by the alarm's own zone")
let big = plan((0..<60).map { alarm("m\($0)", saturday) } + [alarm("d", daily)])
check(big.planned.count == 149 && Set(big.planned.map(\.id)).count == 149 && big.firstLeftOut != nil, "never more than the slots, no id twice")
for p in big.planned { if case .at(let t) = p.when, t >= big.firstLeftOut!.at { if t > big.firstLeftOut!.at { check(false, "set after the first left out") } } }
var rota = alarm("r", daily, steps: [Step(title: "A", repeats: 1), Step(title: "B", repeats: 2)])
let r1 = plan([rota], slots: 5).planned.map(\.title)
check(r1 == ["r: A", "r: B", "r: B", "r: A", "r: B"], "rotating names \(r1)")
check(plan([rota], slots: 5, at: now + 86_400).planned.map(\.title) == ["r: B", "r: B", "r: A", "r: B", "r: B"], "and a day later, still from the same place")
// The tile's step is the step of the ring it shows: after skipping the first, the second's (as iOS names it).
let rr = rota.schedule.upcoming(after: now, limit: 2, without: [])
check(rr.count == 2 && rota.step(at: rr[0]) == "A" && rota.step(at: rr[1]) == "B" && rota.title(at: rr[1]) == "r: B", "step of the next ring after a skip: B, not A")
rota.advance = .manual; check(Set(plan([rota], slots: 5).planned.map(\.title)) == ["r: A"], "moved by hand: the same step")

// 5b. Old rings and their replacements.
func pl(_ a: String, _ w: Planned.When, _ t: String = "new") -> Planned { Planned(install: "i", alarmID: a, title: t, when: w, snooze: 10) }
let dd = [d4, d11, d11 + 7 * 86_400]
let oldDates = dd.map { Old(id: pl("m", .at($0), "old").id, alarmID: "m", at: $0, seconds: nil) }, newDates = dd.map { pl("m", .at($0)) }
func decide(_ o: [Old], _ n: [Planned], _ f: [Int]) -> (remove: Set<UUID>, undo: Set<UUID>) { Retire.decide(old: o, new: n, failed: Set(f.map { n[$0].id }), zone: ny) }
check(decide(oldDates, newDates, []).remove == Set(oldDates.map(\.id)), "all taken: every old one goes")
check(decide(oldDates, newDates, [1]).remove == [oldDates[0].id, oldDates[2].id], "the second refused: only its old one stays")
check(decide(oldDates, newDates, [0, 1, 2]).remove.isEmpty, "all refused: all old stay")
let later9 = dd.map { pl("m", .at($0 + 3600)) }
check(decide(oldDates, later9, [1]).remove == [oldDates[0].id, oldDates[2].id], "a new time, the second refused: that day keeps its old time")
let oldWeek = [Old(id: pl("m", .weekly(seconds: 32_400, days: [5]), "old").id, alarmID: "m", at: nil, seconds: 32_400, days: [5])]
check(decide(oldWeek, newDates, [2]).remove == [oldWeek[0].id] && decide(oldWeek, newDates, [2]).undo.isEmpty, "a repeat becomes dates, a far one refused: the repeat goes")
check(decide(oldWeek, newDates, [0]).remove.isEmpty && decide(oldWeek, newDates, [0]).undo == [newDates[1].id, newDates[2].id], "the next one refused: the repeat stays and rings the others itself")
let sundays = [Old(id: UUID(), alarmID: "m", at: nil, seconds: 32_400, days: [7])]
check(decide(sundays, newDates, [0]).remove == [sundays[0].id] && decide(sundays, newDates, [0]).undo.isEmpty, "a Sunday repeat is no stand-in for a Friday, and no taken date is given up")
let fridayEight = [Old(id: UUID(), alarmID: "m", at: nil, seconds: 28_800, days: [5])]
check(decide(fridayEight, newDates, [0]).remove.isEmpty && decide(fridayEight, newDates, [0]).undo.isEmpty, "another time that day: stays, and the taken dates stay too")
let newWeek = [pl("m", .weekly(seconds: 32_400, days: [5]))]
check(decide(oldDates, newWeek, []).remove.count == 3 && decide(oldDates, newWeek, [0]).remove.isEmpty, "dates become a repeat")
check(decide(oldWeek, newWeek, [0]).remove.isEmpty && decide(oldWeek, newWeek, []).remove == [oldWeek[0].id], "a repeat for a repeat")
let hours = [8, 9].map { pl("m", .weekly(seconds: $0 * 3600, days: [1])) }, oldHours = [8, 9].map { Old(id: pl("m", .weekly(seconds: $0 * 3600, days: [1]), "old").id, alarmID: "m", at: nil, seconds: $0 * 3600, days: [1]) }
check(decide(oldHours, hours, [1]).remove == [oldHours[0].id], "two times a day, one refused")
// Every day at 8 and 9 becomes weekdays; 9 refused: each weekday 8 rings once, and 9 keeps its old repeat.
let dailyTwo = [8, 9].map { Old(id: pl("m", .weekly(seconds: $0 * 3600, days: [1, 2, 3, 4, 5, 6, 7]), "old").id, alarmID: "m", at: nil, seconds: $0 * 3600, days: [1, 2, 3, 4, 5, 6, 7]) }
let weekdayTwo = [8, 9].map { pl("m", .weekly(seconds: $0 * 3600, days: [1, 2, 3, 4, 5])) }
check(decide(dailyTwo, weekdayTwo, [1]).remove == [dailyTwo[0].id] && decide(dailyTwo, weekdayTwo, [1]).undo.isEmpty, "8 is set anew, only 9 keeps its old one")
check(decide(dailyTwo, weekdayTwo, [0]).remove == [dailyTwo[1].id] && decide(dailyTwo, weekdayTwo, [0, 1]).remove.isEmpty, "and the other way round, and both refused")
// Every small case by brute force: a weekday ring iOS took is set exactly once at its time.
for oldTimes in [[8], [9], [8, 9], [8, 10]] { for newTimes in [[8], [9], [8, 9], [9, 10]] { for days in [[1, 2, 3, 4, 5], [6, 7], [1, 2, 3, 4, 5, 6, 7]] { for mask in 0..<(1 << newTimes.count) {
    let o = oldTimes.map { Old(id: UUID(), alarmID: "m", at: nil, seconds: $0 * 3600, days: [1, 2, 3, 4, 5, 6, 7]) }
    let n = newTimes.map { pl("m", .weekly(seconds: $0 * 3600, days: days)) }
    let bad = n.indices.filter { mask >> $0 & 1 == 1 }, v = decide(o, n, bad)
    for (i, t) in newTimes.enumerated() where !bad.contains(i) { check(!o.contains { $0.seconds == t * 3600 && !v.remove.contains($0.id) } && !v.undo.contains(n[i].id), "twice \(oldTimes) \(newTimes) \(bad)") }
    for (i, t) in newTimes.enumerated() where bad.contains(i) && oldTimes.contains(t) { check(o.contains { $0.seconds == t * 3600 && !v.remove.contains($0.id) }, "lost \(oldTimes) \(newTimes) \(bad) \(i)") }
    if bad.isEmpty { check(v.remove.count == o.count, "all taken") }
} } } }
check(decide(oldDates + [Old(id: UUID(), alarmID: "n", at: d4, seconds: nil)], newDates, [1]).remove.count == 3, "another alarm is not held up")

// 6. What the iPhone writes, for the Pixel's own code to judge (IosWrittenRecordsTest).
var written: [[String: Any]] = []
let stampNow = Date(timeIntervalSince1970: TimeInterval(now) + 0.25)
func plainRecord(_ t: String?, _ id: String, _ rev: Int, _ base: Int?) -> [String: Any] {
    let c = Writer.commit(document: "d/\(id)", recordID: id, text: t, revision: rev, base: base.map { ($0, "u") }, commandID: "cmd", deviceID: "iphone-x", now: stampNow)
    let f = ((c["writes"] as! [[String: Any]])[0]["update"] as! [String: Any])["fields"] as! [String: [String: Any]]
    return f.mapValues { $0["stringValue"] ?? $0["booleanValue"] ?? ($0["integerValue"] as? String).flatMap { Int($0) } ?? $0["timestampValue"] ?? NSNull() }
}
func out(_ what: String, _ old: String?, _ t: String?, _ id: String, _ rev: Int, _ base: Int?, rings: [Int], label: String? = nil, enabled: Bool? = nil, sameSchedule: Bool = false) {
    written.append(["what": what, "old": old ?? NSNull(), "record": plainRecord(t, id, rev, base), "rings": rings, "label": label ?? NSNull(), "enabled": enabled ?? NSNull(), "sameSchedule": sameSchedule])
}
var made = 0
for (i, c) in cases.enumerated() where i % 2 == 0 {
    let old = c["payload"] as! String, a = try! Payload.decode(old)
    do {
        // Only the name: nothing else may change.
        var d = Draft(a); d.label = "  Näme \"\(i)\" / 💊 \\ "
        let t = try Writer.edit(old, now: stampNow, draft: d)
        out("rename", old, t, a.id, a.revision + 1, a.revision, rings: a.schedule.upcoming(after: now, limit: 8), label: d.label.trimmingCharacters(in: .whitespaces), sameSchedule: true)
        out("toggle", old, try Writer.edit(old, now: stampNow, enabled: !a.enabled), a.id, a.revision + 1, a.revision, rings: a.schedule.upcoming(after: now, limit: 8), enabled: !a.enabled, sameSchedule: true)
        if i % 20 == 0 { out("delete", old, nil, a.id, a.revision + 1, a.revision, rings: []) }
        // The whole schedule of another case, saved as an edit and as a new alarm.
        let other = try! Payload.decode(cases[(i * 7 + 3) % cases.count]["payload"] as! String)
        var e = Draft(other); e.label = "Made \(i)"
        for (zoned, isNew) in [(a.schedule.zone, false), (ny, true)] {
            guard e.problem(zone: zoned, zoneID: zoned.identifier, now: now, excluded: isNew ? [] : a.schedule.excluded) == nil else { continue }
            let t = isNew ? try Writer.new(e, id: "new-\(i)", now: stampNow, zone: zoned) : try Writer.edit(old, now: stampNow, draft: e)
            let back = try Payload.decode(t)
            check(Draft(back).rule(now: now, zone: zoned).description.count > 0 && back.schedule.next(after: now) != nil, "made \(i)")
            var again = Draft(back); again.label = e.label
            check((try Writer.edit(t, now: stampNow, draft: again)).contains("\"revision\":\(back.revision + 1)"), "again")
            out(isNew ? "new" : "edit", isNew ? nil : old, t, isNew ? "new-\(i)" : a.id, back.revision, isNew ? nil : a.revision, rings: back.schedule.upcoming(after: now, limit: 8), label: "Made \(i)")
            made += 1
        }
    } catch { check(false, "write \(i) \(error)") }
}
check(made > 2000, "made \(made)")
let unknown = sample.replacingOccurrences(of: "\"rotationPosition\"", with: "\"future\":{\"a\":[1,true,null,2.5]},\"rotationPosition\"")
let keptText = try! Writer.edit(unknown, now: stampNow, enabled: false)
check(keptText.contains("\"future\":{\"a\":[1,true,null,2.5]}"), "unknown fields stay \(keptText)")
check((try! Payload.decode(Writer.new(Draft(now: now, zone: ny), id: "q", now: stampNow, zone: ny))).label == "Alarm", "blank name")
check((try! Payload.decode(Writer.edit(sample, now: Date(timeIntervalSince1970: 1000), enabled: true))).updatedAt >= 1_790_000_000, "clock behind: never before its creation")
// The editor's own answers.
func draft(_ f: (inout Draft) -> Void) -> String? { var d = Draft(now: now, zone: ny); f(&d); return d.problem(zone: ny, zoneID: "America/New_York", now: now) }
check(draft { _ in } == nil, "fresh form can be saved")
check(draft { $0.kind = .weekly; $0.days = [] } != nil && draft { $0.kind = .monthly; $0.monthDays = [] } != nil && draft { $0.kind = .dates; $0.dates = [] } != nil, "empty choices")
check(draft { $0.kind = .dates; $0.dates = [Day(2026, 1, 1)] } == "It would never ring.", "only past dates")
check(draft { $0.kind = .hourly; $0.time = 9 * 3600; $0.until = 8 * 3600 } != nil, "window backwards")
check(draft { $0.kind = .daily; $0.end = .onDate; $0.endDate = Day(2026, 11, 1) } == "It ends before it starts.", "ends before start")
check(draft { $0.kind = .daily; $0.every = 0 } != nil, "every 0")
check(draft { $0.kind = .monthly; $0.monthDays = [31]; $0.overflow = .skip; $0.month = 2; $0.kind = .yearly; $0.monthDays = [30] } == "It would never ring.", "30 February")
var bothLimits = alarm("bl", daily, end: Day(2027, 1, 5), max: 400)
let blText = try! Writer.new({ var d = Draft(bothLimits); d.end = .onDate; d.endDate = Day(2027, 1, 5); return d }(), id: "bl", now: stampNow, zone: ny).replacingOccurrences(of: "\"maxOccurrences\":null", with: "\"maxOccurrences\":400")
bothLimits = try! Payload.decode(blText)
var moved = Draft(bothLimits); moved.time = 9 * 3600
let movedAlarm = try! Payload.decode(Writer.edit(blText, now: stampNow, draft: moved))
check(movedAlarm.schedule.end == Day(2027, 1, 5) && movedAlarm.schedule.max == 400, "a new time keeps the last date and the number of rings")
moved.end = .never; let freed = try! Payload.decode(Writer.edit(blText, now: stampNow, draft: moved))
check(freed.schedule.end == nil && freed.schedule.max == nil, "chosen: never ends")
var past = Draft(now: now, zone: ny); past.time = 8 * 3600; past.start = Day(2026, 11, 30)
check(past.onceDate(now: now, zone: ny) == Day(2026, 12, 1), "a time that has passed today means tomorrow")
var seven = Draft(now: instant(Day(2026, 11, 30), 18 * 3600, ny), zone: ny); seven.time = 19 * 3600; seven.start = Day(2026, 11, 30)
check(seven.onceDate(now: instant(Day(2026, 11, 30), 68_280, ny), zone: ny) != seven.onceDate(now: instant(Day(2026, 11, 30), 68_460, ny), zone: ny), "same form, another day after its time")
let late = Draft(now: instant(Day(2026, 11, 30), 23 * 3600 + 600, ny), zone: ny)
check(late.time == 0 && late.start == Day(2026, 12, 1), "late evening")
for t in ["2026-11-30T17:00:00Z", "2026-11-30T17:00:00.5Z", "2026-11-30T17:00:00.123456789Z"] { check((try? Stamp.parse(t)) != nil, t) }
for t in ["2026-11-30", "2026-11-30T17:00:00", "2026-11-30T25:00:00Z", "2026-11-30T17:00:00.Z", "x"] { check((try? Stamp.parse(t)) == nil, t) }
check(Stamp.write(Date(timeIntervalSince1970: 1_796_000_000.25)) == "2026-11-30T00:53:20.250Z", Stamp.write(Date(timeIntervalSince1970: 1_796_000_000.25)))
// ---------- skips and moves from the other phones (ChangeBook) ----------
do {
    let d = alarm("d", daily)                                   // 8:00 every day, revision 1
    let dec1 = instant(Day(2026, 12, 1), 8 * 3600, ny), dec2 = instant(Day(2026, 12, 2), 8 * 3600, ny)
    let half9 = dec1 + 5400
    func change(_ kind: RingChange.Kind, _ at: Int, moved: Int? = nil, rev: Int = 1, version: Int = 1, changed: Int = 1) -> RingChange {
        RingChange(alarmID: "d", at: at, kind: kind, moved: moved, alarmRevision: rev, version: version, deviceID: "pixel", changedAt: changed)
    }
    func book(_ cs: RingChange...) -> ChangeBook { var b = ChangeBook(uid: "u"); for c in cs { b.merge(c, updateTime: "t") }; return b }
    func plan(_ b: ChangeBook, at t: Int = now) -> [Planned.When] { Coverage.estimate([d], now: t, phone: ny, slots: 5, changes: b.view([d])).planned.map(\.when) }

    var v = book(change(.skip, dec1)).view([d])
    check(v.rings(d, after: now, limit: 2).map(\.at) == [dec2, dec2 + 86_400], "Pixel's skip of tomorrow 8:00: next is the day after")
    check(!plan(book(change(.skip, dec1))).contains(.at(dec1)) && plan(book(change(.skip, dec1))).contains(.at(dec2)), "skip: iOS never gets tomorrow 8:00")
    check(plan(book()).contains { if case .weekly = $0 { true } else { false } }, "no changes: one weekly repeat as before")

    v = book(change(.move, dec1, moved: half9)).view([d])
    check(v.rings(d, after: now, limit: 1).first.map { [$0.at, $0.normal] } == [half9, dec1], "move 8:00 to 9:30 shows 9:30, from 8:00")
    check(plan(book(change(.move, dec1, moved: half9))).contains(.at(half9)) && !plan(book(change(.move, dec1, moved: half9))).contains(.at(dec1)), "move: iOS rings 9:30, not 8:00")
    // Opened at 8:15, after the normal time: the 9:30 ring still shows and rings.
    let eight15 = dec1 + 900
    check(v.rings(d, after: eight15, limit: 1).first?.at == half9, "opened at 8:15: 9:30 still next")
    check(plan(book(change(.move, dec1, moved: half9)), at: eight15).contains(.at(half9)), "opened at 8:15: 9:30 still set")
    check(book(change(.move, dec1, moved: dec2 + 60)).view([d]).moved.isEmpty, "a move past the next ring is ignored")
    check(book(change(.skip, dec1, rev: 2)).view([d]).skipped.isEmpty, "made on a newer version of the alarm: waits")
    check(!book(change(.skip, dec1, rev: 1)).view([{ var x = d; x.revision = 3; return x }()]).skipped.isEmpty, "a later version (a rename) keeps it")
    check(book(change(.skip, dec1)).view([alarm("d", .daily(9 * 3600, every: 1))]).skipped.isEmpty, "its ring left the schedule: nothing")
    check(book(change(.normal, dec1)).view([d]) == ChangeView(), "normal: nothing")
    check(book(change(.skip, dec1)).view([]) == ChangeView(), "alarm not here (yet): nothing")
    // A skipped moved ring keeps its moved time for Undo.
    check(book(change(.skip, dec1, moved: half9)).view([d]).skipped["d"]?[dec1] == .some(half9), "skip of a moved ring remembers 9:30")

    var b = book(change(.skip, dec1, version: 2, changed: 10))
    b.merge(change(.move, dec1, moved: half9, version: 1, changed: 99), updateTime: "old")
    check(b.entries.values.first?.change.kind == .skip, "an older version is ignored")
    b.merge(change(.move, dec1, moved: half9, version: 3, changed: 20), updateTime: "t3")
    check(b.entries.values.first?.change.kind == .move && b.entries.values.first?.pending == false, "a newer version replaces")
    b.record(d, at: dec1, kind: .skip, moved: nil, device: "iphone", nowMs: 50)
    b.merge(change(.normal, dec1, version: 4, changed: 30), updateTime: "t4")
    check(b.entries.values.first?.change.kind == .skip && b.entries.values.first?.pending == true && b.entries.values.first?.change.version == 4, "this iPhone's later tap wins, on top of version 4")
    b.merge(change(.normal, dec1, version: 5, changed: 60), updateTime: "t5")
    check(b.entries.values.first?.change.kind == .normal && b.entries.values.first?.pending == false, "a later tap elsewhere wins over this one")
    var e = ChangeBook(uid: "u"); e.record(d, at: dec1, kind: .normal, moved: nil, device: "iphone", nowMs: 1)
    check(e.entries.isEmpty, "normal for a ring nobody changed: nothing to send")
    e.record(d, at: dec1, kind: .skip, moved: nil, device: "iphone", nowMs: 1)
    e.retire(alarm("d", .daily(9 * 3600, every: 1)), device: "iphone", nowMs: 2)
    check(e.entries.values.first?.change.kind == .normal && e.entries.values.first?.pending == true, "an edit that removed the ring cancels its skip everywhere")
    check(ChangeBook.longPast(change(.skip, now - 3 * 86_400), now: now) && !ChangeBook.longPast(change(.move, now - 3 * 86_400, moved: now), now: now), "forgotten two days after the ring")

    // ---------- what this iPhone really rang (Rung) decides, never when it heard of a change ----------
    func planR(_ b: ChangeBook, at t: Int, rang: Set<String> = []) -> Coverage { Coverage.estimate([d], now: t, phone: ny, slots: 5, changes: b.view([d]), rang: rang) }
    let seven30 = dec1 - 1800, seven45 = dec1 - 900
    // Repro A: 8:00 moved to 9:30 (Pixel), skipped here, Undo at 8:15 (a move made after 8:00).
    var undo = ChangeBook(uid: "u")
    undo.merge(change(.move, dec1, moved: half9), updateTime: "t")
    undo.record(d, at: dec1, kind: .skip, moved: half9, device: "iphone", nowMs: (dec1 - 3600) * 1000)
    check(!planR(undo, at: dec1 - 3600).planned.contains { $0.when == .at(half9) || $0.when == .at(dec1) }, "A: skipped: neither 8:00 nor 9:30")
    undo.record(d, at: dec1, kind: .move, moved: half9, device: "iphone", nowMs: eight15 * 1000)
    check(planR(undo, at: eight15).planned.contains { $0.when == .at(half9) && $0.normal == dec1 }, "A: Undo at 8:15 brings 9:30 back into the plan")
    check(undo.view([d]).rings(d, after: eight15, limit: 1).first?.at == half9, "A: and the list shows 9:30")
    // Repro B: 8:00 moved to 7:30, rang here at 7:30, restored to normal at 7:45: 8:00 must not ring again.
    let back = ChangeBook(uid: "u").merging([change(.move, dec1, moved: seven30), change(.normal, dec1, version: 2, changed: 2)])
    check(back.entries.values.first?.change.kind == .normal, "B: restored")
    let rangB: Set<String> = [RingChange.key("d", dec1)]
    let pb = planR(back, at: seven45, rang: rangB)
    check(!rings(pb, from: seven45, to: dec1 + 60).contains(dec1) && !pb.planned.contains { $0.normal == dec1 }, "B: rung at 7:30, restored at 7:45: no 8:00 ring")
    check(rings(pb, from: seven45, to: dec2 + 60) == [dec2] && pb.repeatingSlots == 0, "B: the next day still rings (date by date until 8:00 passes)")
    check(planR(back, at: dec1 + 60, rang: rangB).repeatingSlots == 1, "B: after 8:00 back to one weekly repeat")
    // Cancelled early: the same, but the 7:30 ring was taken out before its time (never rung): 8:00 rings.
    check(rings(planR(back, at: seven45), from: seven45, to: dec1 + 60) == [dec1], "cancelled before 7:30: 8:00 is planned")
    // Weekly: only rings rung in the past: still held by iOS as a repeat.
    check(planR(book(), at: dec1 + 3600, rang: [RingChange.key("d", dec1), RingChange.key("d", dec1 - 86_400)]).repeatingSlots == 1, "past rung rings keep the weekly repeat")
    check(planR(book(), at: dec1 + 3600, rang: [RingChange.key("other", dec2)]).repeatingSlots == 1, "another alarm's rung ring changes nothing here")
    // A move heard of only after this iPhone rang the normal time: no moved ring, though the list shows it.
    let lateMove = book(change(.move, dec1, moved: half9))
    let pl5 = planR(lateMove, at: eight15, rang: [RingChange.key("d", dec1)])
    check(!pl5.planned.contains { $0.when == .at(half9) } && rings(pl5, from: eight15, to: dec2 + 60) == [dec2], "move after 8:00 rang here: no 9:30")
    check(lateMove.view([d]).rings(d, after: eight15, limit: 1).first?.at == half9, "the list still shows the shared 9:30")
    check(planR(lateMove, at: eight15).planned.contains { $0.when == .at(half9) }, "the same move with 8:00 not rung here: 9:30 rings")
    // The normal time of a single date never changes its id (held alarms aren't reset).
    let withNormal = Planned(install: "", alarmID: "d", title: "d", when: .at(half9), snooze: 10, normal: dec1)
    let noNormal = Planned(install: "", alarmID: "d", title: "d", when: .at(half9), snooze: 10)
    check(withNormal.id == noNormal.id && withNormal == noNormal && Set([withNormal, noNormal]).count == 1, "normal is not part of the id")
    check(planR(book(change(.move, dec1, moved: half9)), at: now).planned.filter { $0.when == .at(half9) }.map(\.id) == [noNormal.id], "a moved ring's id as before")
    check(planR(book(), at: now).repeatingSlots == 1 && planR(book(), at: now).planned.allSatisfy { $0.normal == nil } && planR(back, at: seven45, rang: rangB).planned.allSatisfy { $0.normal != nil }, "normal only on single dates")

    // Rung.keys: what iOS holds or held, judged.
    let z = ny, all7: Set<Int> = [1, 2, 3, 4, 5, 6, 7]
    check(Rung.keys([HeldRing(alarmID: "d", at: seven30, normal: dec1)], since: nil, now: seven45, zone: z) == [RingChange.key("d", dec1): seven30], "a date that rang counts for its normal time")
    check(Rung.keys([HeldRing(alarmID: "d", at: half9, normal: dec1)], since: nil, now: eight15, zone: z).isEmpty, "a date still to come has not rung")
    check(Rung.keys([HeldRing(alarmID: "d", at: seven30)], since: nil, now: seven45, zone: z) == [RingChange.key("d", seven30): seven30], "an older entry without its normal: by its own time")
    check(Rung.keys([HeldRing(alarmID: "extra-1", at: seven30), HeldRing(alarmID: "ringwise-refill", at: seven30)], since: nil, now: seven45, zone: z, ignoring: ["ringwise-refill"]).isEmpty, "ring again and the reminder are no alarm's ring")
    check(Rung.keys([HeldRing(alarmID: "d", at: dec1 - 3 * 86_400, normal: dec1 - 3 * 86_400)], since: nil, now: seven45, zone: z).isEmpty, "longer ago than two days: not kept")
    check(Rung.keys([HeldRing(alarmID: "d", at: seven30, normal: dec1, accepted: false)], since: nil, now: seven45, zone: z).isEmpty, "a date iOS never took has not rung")
    check(Rung.keys([HeldRing(alarmID: "d", at: seven30, normal: dec1, accepted: true)], since: nil, now: seven45, zone: z) == [RingChange.key("d", dec1): seven30], "a date iOS took has")
    let wk = HeldRing(alarmID: "d", seconds: 8 * 3600, days: all7, heldFrom: dec1 - 5 * 86_400)
    check(Rung.keys([wk], since: nil, now: dec2 + 60, zone: z) == [RingChange.key("d", dec1): dec1, RingChange.key("d", dec2): dec2], "a repeat: each of its instants in the last two days")
    var wkLate = wk; wkLate.heldFrom = dec1 + 60
    check(Rung.keys([wkLate], since: nil, now: dec2 + 60, zone: z) == [RingChange.key("d", dec2): dec2], "a repeat: only since it was handed to iOS")
    var wkOld = wk; wkOld.heldFrom = nil
    check(Rung.keys([wkOld], since: dec2 - 60, now: dec2 + 60, zone: z) == [RingChange.key("d", dec2): dec2], "an older repeat entry: since ringing was switched on")
    var wkTue = wk; wkTue.days = [2] // Dec 1 2026 is a Tuesday, Dec 2 a Wednesday
    check(Rung.keys([wkTue], since: nil, now: dec2 + 60, zone: z) == [RingChange.key("d", dec1): dec1], "a repeat: by iOS's own weekdays")
    var wkNine = wk; wkNine.seconds = 9 * 3600
    // Window from Nov 30 8:01 to Dec 2 8:01: Nov 30 9:00 and Dec 1 9:00.
    check(Rung.keys([wkNine], since: nil, now: dec2 + 60, zone: z) == [RingChange.key("d", dec1 - 82_800): dec1 - 82_800, RingChange.key("d", dec1 + 3600): dec1 + 3600], "a repeat: by iOS's own time, not the alarm's")
    check(Rung.merged(["d_1000": now - 3 * 86_400, "d_2000": now - 60], ["d_3000": now], now: now) == ["d_2000": now - 60, "d_3000": now], "merged: old ones forgotten")
    let parsed = RingChange.parse(RingChange.key("a_b", dec1))
    check(parsed?.alarmID == "a_b" && parsed?.at == dec1 && RingChange.parse("nokey") == nil && RingChange.parse("d_1500") == nil, "key parses back")
    // A late restore or an earlier move after the new time passed: nothing stale rings.
    check(book(change(.normal, dec1)).view([d]).rings(d, after: dec1 + 900, limit: 1).first?.at == dec2, "restore heard of at 8:15: no 9:30")
    // A late earlier move (8:00 moved to 7:50 elsewhere, heard of here at 7:55): 8:00 still rings here,
    // unless this iPhone already rang it (the ledger).
    let early = book(change(.move, dec1, moved: dec1 - 600)), seven55 = dec1 - 300
    check(early.view([d]).rings(d, after: seven55, limit: 2).map { [$0.at, $0.normal] } == [[dec1, dec1], [dec2, dec2]], "late earlier move: 8:00 is the next ring")
    let pe = planR(early, at: seven55)
    check(pe.planned.contains { $0.when == .at(dec1) && $0.normal == dec1 } && rings(pe, from: seven55, to: dec2 + 60) == [dec1, dec2], "late earlier move, empty ledger: iOS gets 8:00")
    let peRung = planR(early, at: seven55, rang: [RingChange.key("d", dec1)])
    check(!peRung.planned.contains { $0.normal == dec1 } && rings(peRung, from: seven55, to: dec2 + 60) == [dec2], "late earlier move, rang here at 7:50: no 8:00")
    let peAhead = planR(early, at: dec1 - 1200)
    check(rings(peAhead, from: dec1 - 1200, to: dec2 + 60) == [dec1 - 600, dec2] && early.view([d]).rings(d, after: dec1 - 1200, limit: 1).first.map { [$0.at, $0.normal] } == [dec1 - 600, dec1], "earlier move still ahead: only 7:50")
    check(early.view([d]).rings(d, after: dec1 + 300, limit: 1).first?.at == dec2, "earlier move, both times passed: the next day")
    check(book(change(.move, dec1, moved: dec1 - 3600)).view([d]).rings(d, after: dec1 - 1800, limit: 1, without: [dec1]).first?.at == dec2, "moved to 7:00, rang here, opened at 7:30: neither 7:00 nor 8:00")
    // Round 3: a late normal time keeps the moved ring still ahead here; one heard in time doesn't.
    let lateNormal = RingChange(alarmID: "d", at: dec1, kind: .normal, moved: nil, alarmRevision: 1, version: 2, deviceID: "p", changedAt: Int.max / 2)
    var kb = book(change(.move, dec1, moved: half9)); kb.merge(lateNormal, updateTime: "t2", now: dec1 + 900, armed: [RingChange.key("d", dec1)])
    var kbSilent = book(change(.move, dec1, moved: half9)); kbSilent.merge(lateNormal, updateTime: "t2", now: dec1 + 900)
    check(kbSilent.view([d]).rings(d, after: dec1 + 900, limit: 1).first?.at == dec2, "silent iPhone (9:30 not armed here), normal heard at 8:15: no 9:30 shown")
    check(kb.view([d]).rings(d, after: dec1 + 900, limit: 1).first?.at == half9, "moved to 9:30, normal time heard at 8:15: 9:30 still rings")
    check(kb.view([d]).rings(d, after: half9 + 60, limit: 1).first?.at == dec2, "kept 9:30 passed: the next day")
    var kbOff = kb; check(kbOff.dropKept() && kbOff.view([d]).rings(d, after: dec1 + 900, limit: 1).first?.at == dec2, "ringing switched off: the kept 9:30 goes, the shared schedule shows")
    var kb2 = book(change(.move, dec1, moved: half9)); kb2.merge(lateNormal, updateTime: "t2", now: dec1 - 1800, armed: [RingChange.key("d", dec1)])
    check(kb2.view([d]).rings(d, after: dec1 - 1800, limit: 1).first?.at == dec1, "normal time heard at 7:30: 8:00 rings, not 9:30")
    var kb3 = book(change(.move, dec1, moved: half9)); kb3.merge(RingChange(alarmID: "d", at: dec1, kind: .skip, moved: half9, alarmRevision: 1, version: 2, deviceID: "p", changedAt: Int.max / 2), updateTime: "t2", now: dec1 + 900, armed: [RingChange.key("d", dec1)])
    check(kb3.view([d]).rings(d, after: dec1 + 900, limit: 1).first?.at == dec2, "a late skip still silences the moved ring")
    // Skipping a late earlier move's fallback (8:00) keeps 8:00 for Undo, not the passed 7:50.
    var fb = early; fb.skip(d, normal: dec1, device: "i", nowMs: seven55 * 1000)
    let fbs = fb.view([d]).nextSkipped("d", after: seven55)
    check(fbs?.normal == dec1 && fbs?.moved == nil, "skip of the 8:00 fallback: Undo offered for 8:00")
    // The rows leave out a ring this iPhone already rang (early move rung at 7:50, seen at 7:52).
    check(early.view([d]).rings(d, after: dec1 - 480, limit: 1, noFallback: [dec1]).first?.at == dec2, "rung at 7:50: 8:00 not shown again")
    // 8:00 rang here, then another phone moved it to 9:30 (still ahead): the list still shows 9:30.
    check(book(change(.move, dec1, moved: half9)).view([d]).rings(d, after: dec1 + 900, limit: 1, noFallback: [dec1]).first?.at == half9, "rang 8:00 here, Pixel's 9:30 still shown")
    // Two rings moved to one instant ring once.
    let two = ChangeBook(uid: "u").merging([change(.move, dec1, moved: dec2 - 600), RingChange(alarmID: "d", at: dec2, kind: .move, moved: dec2 - 600, alarmRevision: 1, version: 1, deviceID: "p", changedAt: 1)])
    check(two.view([d]).rings(d, after: now, limit: 3).map(\.at) == [dec2 - 600, dec2 + 86_400, dec2 + 2 * 86_400], "two moved to one instant: one ring")
    // Undo of a skipped moved ring is still offered at 8:15; a past change no longer forces single dates.
    let sk = book(change(.skip, dec1, moved: half9)).view([d])
    check(sk.nextSkipped("d", after: dec1 + 900).map { [$0.normal, $0.moved ?? 0] } == [dec1, half9], "skipped 8:00 moved to 9:30: undoable at 8:15")
    check(sk.nextSkipped("d", after: half9 + 60) == nil, "after 9:30 nothing to undo")
    // The Skipped section lists every skip still ahead, soonest first; a passed one goes.
    let two2 = ChangeBook(uid: "u").merging([change(.skip, dec2), change(.skip, dec1, moved: half9)]).view([d])
    check(two2.skips("d", after: dec1 - 60).map { [$0.normal, $0.moved ?? 0] } == [[dec1, half9], [dec2, 0]], "two skips listed, the moved one at 9:30 first")
    check(two2.skips("d", after: half9 + 60).map(\.normal) == [dec2], "after 9:30 only the later skip is listed")
    check(two2.skips("x", after: 0).isEmpty, "another alarm: none")
    check(Coverage.estimate([d], now: half9 + 60, phone: ny, slots: 5, changes: sk).repeatingSlots == 1, "a passed change: back to one weekly repeat")
    // An old iPhone skip (tap time unknown) loses to the Pixel's decision about the same ring.
    var mig = ChangeBook(uid: "u"); mig.record(d, at: dec1, kind: .skip, moved: nil, device: "iphone", nowMs: 99_000, madeAt: 1)
    mig.merge(change(.normal, dec1, version: 2, changed: 50), updateTime: "t")
    check(mig.entries.values.first?.change.kind == .normal && mig.entries.values.first?.pending == false, "old skip loses to a newer Pixel decision")

    // The cloud document, and back.
    let c = change(.move, dec1, moved: half9, rev: 4, version: 7, changed: 123)
    var fields = ChangeDoc.fields(c, base: 6)
    fields["serverUpdatedAt"] = ["timestampValue": "2026-11-30T17:00:00Z"]
    let doc: [String: Any] = ["name": "projects/p/databases/(default)/documents/users/u/ringChanges/\(c.key)", "fields": fields, "updateTime": "t"]
    check(ChangeDoc.read(doc)?.0 == c, "document round trip")
    check(ChangeDoc.read(["name": "x/d_1", "fields": fields, "updateTime": "t"]) == nil, "document under another name")
    var bad = fields; bad["kind"] = ["stringValue": "snooze"]
    check(ChangeDoc.read(["name": doc["name"]!, "fields": bad, "updateTime": "t"]) == nil, "unknown kind")
    check(c.key == "d_\(dec1)000", "key is the alarm and the normal time in milliseconds")
    // The Pixel moved 8:00 to 9:30, then edited the alarm to 10:00 (revision 2), which put 8:00 back
    // to normal. Heard here before the edited alarm itself: 9:30 still counts; after it, 10:00 does.
    var ahead = book(change(.move, dec1, moved: half9))
    ahead.merge(RingChange(alarmID: "d", at: dec1, kind: .normal, moved: nil, alarmRevision: 2, version: 2, deviceID: "p", changedAt: Int.max / 2), updateTime: "t2", now: dec1 - 3600)
    check(ahead.view([d]).rings(d, after: dec1 - 3600, limit: 1).first?.at == half9, "normal made on a newer alarm version, that version not read yet: the 9:30 move still counts")
    var d2 = d; d2.revision = 2
    check(ahead.view([d2]).moved["d"] == nil, "the newer version read: the normal counts")

    // While the 10:00 version waits for its changes, the older 8:00 list keeps its own version, so
    // the 9:30 move still counts (straight from 9:30 to 10:00, never back to 8:00).
    var ten = d; ten.revision = 2
    if case .daily(_, let every) = d.schedule.rule { ten.schedule.rule = .daily(10 * 3600, every: every) }
    let pairedTen = ChangeBook.paired([d], newer: [ten], now: dec1 - 3600)
    check(pairedTen.first?.revision == 1 && ahead.view(pairedTen).rings(d, after: dec1 - 3600, limit: 1).first?.at == half9, "older list while the 10:00 version waits: 9:30, not 8:00")
    // An excluded day (today) is a schedule change too, however far ahead the rings look the same.
    var excl = d; excl.revision = 2; excl.schedule.excluded.insert(localDay(dec1, d.schedule.zone))
    check(ChangeBook.paired([d], newer: [excl], now: dec1 - 3600).first?.revision == 1, "a day excluded in the newer version: the older list keeps its own number")
    // A rename (same times) takes the newer number: a skip made on it applies to the older list.
    var renamed = d; renamed.revision = 2
    let pairedRename = ChangeBook.paired([d], newer: [renamed], now: dec1 - 3600)
    let skipOnRename = ChangeBook(uid: "u").merging([RingChange(alarmID: "d", at: dec1, kind: .skip, moved: nil, alarmRevision: 2, version: 1, deviceID: "p", changedAt: 1)])
    check(pairedRename.first?.revision == 2 && skipOnRename.view(pairedRename).rings(d, after: dec1 - 3600, limit: 1).first?.at == dec2, "renamed alarm: its skip applies to the older list")

    // The Pixel's published state: its snoozed and ringing rings (shown, never set here).
    func ringMap(_ id: String, _ at: Int, _ eff: Int, _ state: String?) -> [String: Any] {
        var f: [String: Any] = ["alarmId": ["stringValue": id], "scheduledAt": ["integerValue": "\(at)000"], "effectiveAt": ["integerValue": "\(eff)437"], "title": ["stringValue": "Check the printer"]]
        if let state { f["state"] = ["stringValue": state] }
        return ["mapValue": ["fields": f]]
    }
    func pixelDoc(published: Int) -> [String: Any] {
        let iso = ISO8601DateFormatter(); iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return ["fields": [
            "deviceName": ["stringValue": "Pixel 11 Pro"],
            "alarms": ["arrayValue": ["values": [ringMap("b", dec1, dec1 + 1800, "SNOOZED"), ringMap("d", dec2, dec2, "SCHEDULED")]]],
            "ringing": ["arrayValue": ["values": [ringMap("r", dec1, dec1, nil)]]],
            "publishedAt": ["timestampValue": iso.string(from: Date(timeIntervalSince1970: TimeInterval(published)))],
        ]]
    }
    let pn = PixelNow.read(pixelDoc(published: dec1 + 720))
    check(pn?.device == "Pixel 11 Pro" && pn?.rings.count == 2, "Pixel state: one snoozed and one ringing ring, not the scheduled one")
    check(pn?.rings.first { $0.alarmID == "b" }.map { $0.state == .snoozed && $0.at == dec1 + 1800 && $0.normal == dec1 } == true, "snoozed until its time, to the second")
    let ringR = pn!.rings.first { $0.alarmID == "r" }!
    check(ringR.reported == dec1 + 720, "the Pixel's report time is read")
    check(ringR.fresh(dec1 + 780) && PixelNow.current(pn!.rings, now: dec1 + 780).contains { $0.alarmID == "r" }, "a 15-minute ring the Pixel reported a minute ago: shown as ringing")
    check(!ringR.fresh(dec1 + 1140) && PixelNow.current(pn!.rings, now: dec1 + 1140).contains { $0.alarmID == "r" }, "a report 7 minutes old: still listed, as last reported")
    check(!PixelNow.current(pn!.rings, now: dec1 + 720 + 3601).contains { $0.alarmID == "r" }, "a report over an hour old is not shown")
    check(PixelNow.current(pn!.rings, now: dec1 + 86_400).isEmpty, "yesterday's report is not shown today")
    check(PixelNow.nextChange(pn!.rings, now: dec1 + 780) == dec1 + 1020, "the row turns into last reported 5 minutes after the report")
    check(PixelNow.read(["fields": [:] as [String: Any]])?.rings.isEmpty == true && PixelNow.read([:]) == nil, "empty or unreadable state: nothing shown")

    // The Pixel can write a moved time with milliseconds.
    var msFields = fields; msFields["effectiveAt"] = ["integerValue": "\(half9)437"]
    check(ChangeDoc.read(["name": doc["name"]!, "fields": msFields, "updateTime": "t"])?.0.moved == half9, "a moved time with milliseconds is read (to the second), not dropped")

    // ---------- a move made on this iPhone, by the Pixel's rules (moveTarget) ----------
    func mv(_ a: Alarm, _ normal: Int, _ current: Int, _ m: Int, at t: Int = now) -> Result<Int, MoveRefusal> { ChangeBook.moveTarget(a, normal: normal, current: current, minutes: m, now: t) }
    check(mv(d, dec1, dec1, 10) == .success(dec1 + 600), "move: +10 from 8:00 is 8:10")
    check(mv(d, dec1, dec1, -20) == .success(dec1 - 1200), "move: −20 from 8:00 is 7:40")
    // Too close to now: 17:15 today, opened at 17:00.
    let soon = alarm("s", .daily(17 * 3600 + 900, every: 1)), s15 = now + 900
    check(soon.schedule.next(after: now) == s15, "17:15 is next")
    check(mv(soon, s15, s15, -20) == .failure(.tooClose), "move: −20 from 17:15 at 17:00 lands in the past: too close")
    check(mv(soon, s15, s15, -10) == .success(s15 - 600), "move: −10 from 17:15 at 17:00 is 17:05")
    check(mv(soon, s15, s15, -10, at: s15 - 630) == .failure(.tooClose) && mv(soon, s15, s15, -10, at: s15 - 631) == .success(s15 - 600), "move: exactly 30 s ahead refused, 31 s fine")
    check(MoveRefusal.tooClose.words == "That would move the alarm too close to now." && MoveRefusal.crosses.words == "That would cross this alarm's next occurrence.", "the Pixel's words")
    // Crossing the following ring: a daily 23:50 +20 is fine (next is tomorrow), an hourly +60 crosses.
    let late = alarm("n", .daily(23 * 3600 + 50 * 60, every: 1)), n50 = instant(Day(2026, 11, 30), 23 * 3600 + 50 * 60, ny)
    check(late.schedule.next(after: now) == n50 && mv(late, n50, n50, 20) == .success(n50 + 1200), "move: daily 23:50 +20 is 00:10 the next day")
    let hourly = alarm("h", .hourly(from: 8 * 3600, to: 20 * 3600, every: 1, days: [1, 2, 3, 4, 5, 6, 7])), h9 = dec1 + 3600
    check(hourly.schedule.next(after: h9) == h9 + 3600, "hourly: 10:00 follows 9:00")
    check(mv(hourly, h9, h9, 20) == .success(h9 + 1200), "move: hourly 9:00 +20 is 9:20")
    check(mv(hourly, h9, h9 + 2400, 20) == .failure(.crosses), "move: hourly 9:40 (moved) +20 lands on 10:00: crosses")
    check(mv(hourly, h9, h9 + 1200, 60) == .failure(.crosses) && mv(hourly, h9, h9, 60) == .failure(.crosses), "move: hourly +60 crosses")
    check(mv(d, dec1, dec2 - 600, 20) == .failure(.crosses), "move: daily 8:00 moved to 7:50 the next day, +20: crosses")
    // Counted from the current (moved) time; back to normal is the normal time.
    check(mv(d, dec1, dec1 + 1200, 20) == .success(dec1 + 2400), "move: 8:00 already at 8:20, +20 is 8:40")
    check(mv(d, dec1, dec1 + 600, -10) == .success(dec1), "move: 8:10 −10 is back on 8:00")
    check(mv(d, dec1, half9, -20, at: eight15) == .success(half9 - 1200), "move: 8:00 moved to 9:30, −20 at 8:15 is 9:10")
    check(mv(d, dec1, half9, -90, at: eight15) == .failure(.tooClose), "move: back to 8:00 at 8:15: too close")

    // Recorded as Model.move does: the list and iOS go by the moved time, the cloud gets a move.
    var mb = ChangeBook(uid: "u")
    guard case .success(let t10) = mv(d, dec1, dec1, 10) else { fatalError() }
    mb.record(d, at: dec1, kind: .move, moved: t10, device: "iphone-x", nowMs: 1_000)
    var mvw = mb.view([d])
    check(mvw.rings(d, after: now, limit: 2).map { [$0.at, $0.normal] } == [[dec1 + 600, dec1], [dec2, dec2]], "recorded +10: rings 8:10 (from 8:00), then the next day")
    check(!mvw.rings(d, after: now, limit: 3).contains { $0.at == dec1 }, "recorded +10: never 8:00")
    check(Coverage.estimate([d], now: now, phone: ny, slots: 5, changes: mvw).planned.contains { $0.when == .at(dec1 + 600) && $0.normal == dec1 }, "recorded +10: iOS is handed 8:10")
    let sent = ChangeDoc.fields(mb.entries.values.first!.change, base: nil)
    check((sent["kind"] as? [String: String])?["stringValue"] == "move" && (sent["effectiveAt"] as? [String: String])?["integerValue"] == "\(dec1 + 600)000" && mb.entries.values.first!.pending, "recorded +10: a pending move with effectiveAt 8:10")
    // A second tap counts from 8:10; then −20 lands back on 8:00, which is Normal time.
    guard case .success(let t20) = mv(d, dec1, dec1 + 600, 10) else { fatalError() }
    mb.record(d, at: dec1, kind: .move, moved: t20, device: "iphone-x", nowMs: 2_000)
    check(mb.view([d]).rings(d, after: now, limit: 1).first?.at == dec1 + 1200 && mb.entries.count == 1, "second +10: 8:20, same record")
    guard case .success(let back0) = mv(d, dec1, dec1 + 1200, -20), back0 == dec1 else { fatalError() }
    mb.record(d, at: dec1, kind: .normal, moved: nil, device: "iphone-x", nowMs: 3_000)
    mvw = mb.view([d])
    check(mvw == ChangeView() && mvw.rings(d, after: now, limit: 1).first?.at == dec1, "back on 8:00: no change, 8:00 rings")
    check(mb.entries.values.first?.change.kind == .normal && mb.entries.values.first?.change.moved == nil && mb.entries.values.first?.change.changedAt == 3_000, "back on 8:00: a normal record goes to the other phones")

    // +10 then Skip at once, from a row drawn before the move (next 8:00, not moved): the book's 8:10 is kept.
    var fast = ChangeBook(uid: "u")
    fast.record(d, at: dec1, kind: .move, moved: dec1 + 600, device: "iphone-x", nowMs: 1_000)
    fast.skip(d, normal: dec1, device: "iphone-x", nowMs: 1_100)
    check(fast.view([d]).skipped["d"]?[dec1] == .some(dec1 + 600) && fast.entries.values.first?.change.kind == .skip && fast.entries.values.first?.change.moved == dec1 + 600, "skip right after +10: skip of 8:00 keeping 8:10")
    check(fast.unskip(d, normal: dec1, device: "iphone-x", nowMs: 1_200) && fast.view([d]).moved["d"]?[dec1] == dec1 + 600 && fast.view([d]).skipped.isEmpty, "Undo brings back 8:10, not 8:00")
    check(fast.view([d]).rings(d, after: now, limit: 1).first.map { [$0.at, $0.normal] } == [dec1 + 600, dec1], "and the list shows 8:10")
    var plainSkip = ChangeBook(uid: "u")
    plainSkip.skip(d, normal: dec1, device: "iphone-x", nowMs: 1_000)
    check(plainSkip.view([d]).skipped["d"]?[dec1] == .some(nil), "skip of an unmoved ring: no moved time")
    check(plainSkip.unskip(d, normal: dec1, device: "iphone-x", nowMs: 1_100) && plainSkip.view([d]) == ChangeView() && plainSkip.entries.values.first?.change.kind == .normal, "its Undo: back to normal")
    check(!plainSkip.unskip(d, normal: dec1, device: "iphone-x", nowMs: 1_200), "no skip in the book: nothing to undo")
}

if CommandLine.arguments.count > 2 { try! JSONSerialization.data(withJSONObject: written).write(to: URL(fileURLWithPath: CommandLine.arguments[2])); print("written", written.count) }

print(failures == 0 ? "ALL OK" : "\(failures) FAILED")
exit(failures == 0 ? 0 : 1)
