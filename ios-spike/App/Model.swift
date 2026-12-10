import ActivityKit
import AlarmKit
import AppIntents
import SwiftUI

struct TestMeta: AlarmMetadata { var test: String = "" }

/// What each test sets. Each answers one line of "iPhone test alarm in LiveContainer" in CASES.md.
enum Kind: String, CaseIterable, Codable, Identifiable {
    case basic, snooze, ownSnooze, open, backup, sound
    var id: String { rawValue }

    var title: String {
        switch self {
        case .basic: "Plain alarm"
        case .snooze: "Apple's Snooze"
        case .ownSnooze: "Ringwise's own Snooze"
        case .open: "Open button"
        case .backup: "Backup alarm"
        case .sound: "Ringwise's own sound"
        }
    }

    var what: String {
        switch self {
        case .basic: "Rings once. Press Stop."
        case .snooze: "Press Snooze. It should ring again 1 minute later. Then press Stop."
        case .ownSnooze: "Press Snooze. This one needs Ringwise's code, so it may not work here. Press Stop if it keeps ringing."
        case .open: "Press Open. It should stop ringing and open this app."
        case .backup: "Press Stop. A second alarm, set in advance, should ring 2 minutes after the first."
        case .sound: "You should hear a rising two-tone siren, not Apple's alarm sound."
        }
    }

    var results: [String] {
        switch self {
        case .basic: ["Rang, loud", "Rang, quiet", "Only a banner", "Did not ring"]
        case .snooze: ["Rang again", "Stopped, never rang again", "Snooze did nothing", "Did not ring at all"]
        case .ownSnooze: ["Rang again", "Kept ringing", "Stopped, never rang again", "Did not ring at all"]
        case .open: ["Opened this app", "Stopped, did not open", "Button did nothing", "Did not ring at all"]
        case .backup: ["Both rang", "Only the first rang", "Only the second rang", "Neither rang"]
        case .sound: ["Siren", "Apple's sound", "Silent", "Did not ring at all"]
        }
    }
}

struct Entry: Codable, Identifiable {
    var id: UUID
    var kind: Kind?
    var due: Date
    var label: String
    var result: String?
    var run: UUID
}

/// Everything that happens, in a text file the Mac can read.
enum Log {
    static let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("ringwise-test-log.txt")
    private static let queue = DispatchQueue(label: "log")
    static func write(_ text: String) {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        let line = formatter.string(from: Date()) + "  " + text + "\n"
        queue.sync {
            if let handle = try? FileHandle(forWritingTo: url) {
                handle.seekToEndOfFile(); handle.write(Data(line.utf8)); try? handle.close()
            } else { try? Data(line.utf8).write(to: url) }
        }
    }
}

// The two intents the ringing screen would call. In LiveContainer iOS does not know this app, so
// whether perform() is ever reached is one of the questions.
struct OwnSnoozeIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Snooze"
    @Parameter(title: "Alarm") var alarmID: String
    init() {}
    init(alarmID: String) { self.alarmID = alarmID }
    func perform() async throws -> some IntentResult {
        Log.write("INTENT own snooze ran for \(alarmID)")
        if let id = UUID(uuidString: alarmID) { try AlarmManager.shared.countdown(id: id) }
        return .result()
    }
}

struct OpenIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Open"
    static let openAppWhenRun = true
    @Parameter(title: "Alarm") var alarmID: String
    init() {}
    init(alarmID: String) { self.alarmID = alarmID }
    func perform() async throws -> some IntentResult {
        Log.write("INTENT open ran for \(alarmID)")
        if let id = UUID(uuidString: alarmID) { try? AlarmManager.shared.stop(id: id) }
        return .result()
    }
}

struct StopIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Stop"
    @Parameter(title: "Alarm") var alarmID: String
    init() {}
    init(alarmID: String) { self.alarmID = alarmID }
    func perform() async throws -> some IntentResult {
        Log.write("INTENT stop ran for \(alarmID)")
        if let id = UUID(uuidString: alarmID) { try? AlarmManager.shared.stop(id: id) }
        return .result()
    }
}

@MainActor
final class Model: ObservableObject {
    @Published var permission = AlarmManager.shared.authorizationState
    @Published var live: [Alarm] = []
    @Published var entries: [Entry] = []
    @Published var message: String?
    @Published var failed = false
    @Published var busy = false
    private let manager = AlarmManager.shared
    private let key = "entries"
    /// iOS alarm ids this app ever made; only these are removed by Remove all.
    var known: Set<UUID> { Set(entries.map(\.id)) }
    var mine: [Alarm] { live.filter { known.contains($0.id) } }
    var foreign: [Alarm] { live.filter { !known.contains($0.id) } }

    init() {
        if let data = UserDefaults.standard.data(forKey: key), let saved = try? JSONDecoder().decode([Entry].self, from: data) { entries = saved }
        Log.write("START home=\(NSHomeDirectory().suffix(60)) bundle=\(Bundle.main.bundleIdentifier ?? "?") iOS=\(UIDevice.current.systemVersion) container=\(Model.inContainer) permission=\(permission)")
        refresh(reason: "start")
        Task { for await list in manager.alarmUpdates { self.take(list, reason: "update") } }
        Task { for await state in manager.authorizationUpdates { self.permission = state; Log.write("PERMISSION \(state)") } }
    }

    nonisolated static var hostHome: String? { ProcessInfo.processInfo.environment["LC_HOME_PATH"] }
    nonisolated static var inContainer: Bool { hostHome != nil }

    func refresh(reason: String) {
        permission = manager.authorizationState
        do { take(try manager.alarms, reason: reason) } catch { Log.write("LIST failed (\(reason)): \(error)") }
    }

    private func take(_ list: [Alarm], reason: String) {
        let before = Dictionary(uniqueKeysWithValues: live.map { ($0.id, $0.state) })
        let now = Dictionary(uniqueKeysWithValues: list.map { ($0.id, $0.state) })
        if max(list.count, before.count) < 20 {
            for alarm in list.prefix(20) where before[alarm.id] != alarm.state { Log.write("STATE \(name(alarm.id)) \(alarm.state) (\(reason))") }
            for id in before.keys where now[id] == nil { Log.write("GONE \(name(id)) (\(reason))") }
        }
        if reason != "update" { Log.write("LIST \(list.count) alarms (\(reason))") }
        live = list
    }

    private func name(_ id: UUID) -> String { (entries.first { $0.id == id }?.label ?? "unknown") + " " + id.uuidString.prefix(4) }

    func ask() async {
        do { permission = try await manager.requestAuthorization(); Log.write("ASKED -> \(permission)"); say(permission == .authorized ? "Alarms are allowed." : "iOS answered: not allowed.", bad: permission != .authorized) }
        catch { Log.write("ASK failed: \(error)"); say("Asking failed: \(error)", bad: true) }
    }

    func start(_ kind: Kind, minutes: Int, condition: String) async {
        guard !busy else { return }
        guard permission == .authorized else { say("Alarms are not allowed, so nothing was set.", bad: true); return }
        busy = true; defer { busy = false }
        let run = UUID()
        // On the minute mark of now + N, to the second: the ring time shown is exactly what iOS was given.
        let due = Date().addingTimeInterval(Double(minutes) * 60)
        do {
            let label = condition.isEmpty ? kind.title : "\(kind.title), \(condition)"
            try await set(kind: kind, label: label, due: due, run: run)
            if kind == .backup {
                do { try await set(kind: .backup, label: "\(label) (second)", due: due.addingTimeInterval(120), run: run) }
                catch { for e in entries where e.run == run { try? manager.cancel(id: e.id) }; entries.removeAll { $0.run == run }; save(); throw error }
            }
            say("Set for \(Model.clock(due)). \(kind.what)", bad: false)
        } catch { Log.write("SET failed \(kind.rawValue): \(error)"); say("iOS refused the alarm: \(error)", bad: true) }
        refresh(reason: "after set")
    }

    private func set(kind: Kind, label: String, due: Date, run: UUID) async throws {
        let id = UUID()
        let stop = AlarmButton(text: "Stop", textColor: .white, systemImageName: "stop.fill")
        let snooze = AlarmButton(text: "Snooze 1 min", textColor: .white, systemImageName: "zzz")
        let open = AlarmButton(text: "Open", textColor: .white, systemImageName: "arrow.up.right")
        let heading: LocalizedStringResource = "Ringwise test: \(label)"
        var countdown: Alarm.CountdownDuration?
        var presentation = AlarmPresentation(alert: .init(title: heading, stopButton: stop))
        var secondary: (any LiveActivityIntent)?
        switch kind {
        case .snooze, .ownSnooze:
            countdown = .init(preAlert: nil, postAlert: 60)
            presentation = AlarmPresentation(
                alert: .init(title: heading, stopButton: stop, secondaryButton: snooze, secondaryButtonBehavior: kind == .snooze ? .countdown : .custom),
                countdown: .init(title: "Snoozed"))
            if kind == .ownSnooze { secondary = OwnSnoozeIntent(alarmID: id.uuidString) }
        case .open:
            presentation = AlarmPresentation(alert: .init(title: heading, stopButton: stop, secondaryButton: open, secondaryButtonBehavior: .custom))
            secondary = OpenIntent(alarmID: id.uuidString)
        case .basic, .backup, .sound: break
        }
        let attributes = AlarmAttributes(presentation: presentation, metadata: TestMeta(test: kind.rawValue), tintColor: Color.orange)
        let configuration = AlarmManager.AlarmConfiguration(
            countdownDuration: countdown, schedule: .fixed(due), attributes: attributes,
            // Only here: on every other alarm Stop must be iOS's own, needing none of this app's code.
            stopIntent: kind == .ownSnooze ? StopIntent(alarmID: id.uuidString) : nil, secondaryIntent: secondary,
            sound: kind == .sound ? .named(try Siren.install()) : .default)
        // Remembered before iOS is asked, so an alarm can never exist that Remove all does not know.
        entries.insert(Entry(id: id, kind: kind, due: due, label: label, run: run), at: 0); save()
        do {
            let alarm = try await manager.schedule(id: id, configuration: configuration)
            Log.write("SET \(label) \(id.uuidString.prefix(4)) due \(Model.clock(due)) state \(alarm.state)")
        } catch { entries.removeAll { $0.id == id }; save(); throw error }
    }

    /// How many alarms iOS takes: one a day, starting 300 days from now, then all removed again at once.
    func capacity() async {
        guard !busy else { return }
        guard permission == .authorized else { say("Alarms are not allowed, so nothing was set.", bad: true); return }
        busy = true; defer { busy = false }
        var made: [UUID] = []
        var reason = "stopped at 150 by choice"
        for day in 0..<150 {
            let id = UUID()
            let due = Date().addingTimeInterval(Double(300 + day) * 86_400)
            entries.append(Entry(id: id, kind: nil, due: due, label: "Count", run: id)); made.append(id)
            save() // before iOS is asked, so Remove all knows it even if this app dies here
            let presentation = AlarmPresentation(alert: .init(title: "Ringwise test: count", stopButton: AlarmButton(text: "Stop", textColor: .white, systemImageName: "stop.fill")))
            let configuration = AlarmManager.AlarmConfiguration(schedule: .fixed(due), attributes: AlarmAttributes(presentation: presentation, metadata: TestMeta(test: "count"), tintColor: Color.orange))
            do { _ = try await manager.schedule(id: id, configuration: configuration) }
            catch { made.removeLast(); reason = "\(error)"; break }
        }
        save()
        Log.write("COUNT iOS took \(made.count) alarms (\(reason))")
        // Counting alarms of an earlier run that was cut short go too. An id is forgotten only once
        // iOS's own list, really read, no longer has it (review 2026-11-30).
        for entry in entries where entry.kind == nil {
            do { try manager.cancel(id: entry.id) } catch { Log.write("COUNT remove \(entry.id.uuidString.prefix(4)): \(error)") }
        }
        do {
            let there = Set(try manager.alarms.map(\.id))
            entries.removeAll { $0.kind == nil && !there.contains($0.id) }; save()
            let still = entries.filter { $0.kind == nil }.count
            Log.write("COUNT left behind after removing: \(still)")
            say("iOS took \(made.count) alarms (\(reason)). \(still == 0 ? "All of them are removed again." : "\(still) are still set: press Remove all.")", bad: still > 0)
        } catch {
            Log.write("COUNT could not read iOS's list: \(error)")
            say("iOS took \(made.count) alarms, but whether they are all removed could not be read: press Remove all.", bad: true)
        }
        refresh(reason: "after count")
    }

    func removeAll() {
        refresh(reason: "before remove")
        for alarm in mine {
            do {
                if alarm.state == .alerting { try manager.stop(id: alarm.id) } else { try manager.cancel(id: alarm.id) }
                Log.write("REMOVED \(name(alarm.id))")
            } catch { Log.write("REMOVE failed \(name(alarm.id)): \(error)") }
        }
        refresh(reason: "after remove")
        say(mine.isEmpty ? "No test alarms are set." : "\(mine.count) could not be removed.", bad: !mine.isEmpty)
    }

    func answer(_ entry: Entry, _ text: String) {
        for i in entries.indices where entries[i].run == entry.run { entries[i].result = text }
        save(); Log.write("ANSWER \(entry.label): \(text)")
    }

    func say(_ text: String, bad: Bool) { message = text; failed = bad }
    private func save() { if let data = try? JSONEncoder().encode(entries) { UserDefaults.standard.set(data, forKey: key) } }
    static func clock(_ date: Date) -> String {
        let f = DateFormatter(); f.dateStyle = Calendar.current.isDateInToday(date) ? .none : .short; f.timeStyle = .medium; return f.string(from: date)
    }
}

/// A two-tone siren made on the spot, put where iOS looks for an app's alarm sounds.
enum Siren {
    static let name = "ringwise-test-siren.wav"
    static func install() throws -> String {
        let data = wav()
        var homes = [NSHomeDirectory()]
        if let host = Model.hostHome { homes.append(host) } // inside LiveContainer iOS looks in LiveContainer's own folder
        var placed = 0
        for home in homes {
            let folder = URL(fileURLWithPath: home).appendingPathComponent("Library/Sounds")
            do {
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                try data.write(to: folder.appendingPathComponent(name)); placed += 1
                Log.write("SOUND placed in \(folder.path.suffix(50))")
            } catch { Log.write("SOUND not placed in \(folder.path.suffix(50)): \(error)") }
        }
        if placed == 0 { throw CocoaError(.fileWriteUnknown) }
        return name
    }
    private static func wav() -> Data {
        let rate = 22_050, seconds = 25, count = rate * seconds
        var pcm = Data(capacity: count * 2)
        var phase = 0.0
        for i in 0..<count {
            let t = Double(i) / Double(rate)
            let hz = (Int(t * 2) % 2 == 0 ? 660.0 : 990.0) + 20 * (t.truncatingRemainder(dividingBy: 5))
            phase += 2 * .pi * hz / Double(rate)
            let v = Int16((sin(phase) > 0 ? 0.7 : -0.7) * 32_000)
            withUnsafeBytes(of: v.littleEndian) { pcm.append(contentsOf: $0) }
        }
        var d = Data()
        func s(_ x: String) { d.append(contentsOf: x.utf8) }
        func u32(_ x: Int) { withUnsafeBytes(of: UInt32(x).littleEndian) { d.append(contentsOf: $0) } }
        func u16(_ x: Int) { withUnsafeBytes(of: UInt16(x).littleEndian) { d.append(contentsOf: $0) } }
        s("RIFF"); u32(36 + pcm.count); s("WAVE"); s("fmt "); u32(16); u16(1); u16(1); u32(rate); u32(rate * 2); u16(2); u16(16); s("data"); u32(pcm.count)
        d.append(pcm); return d
    }
}
