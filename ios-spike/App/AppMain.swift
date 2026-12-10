import AlarmKit
import SwiftUI

@main
struct RingwiseTestApp: App {
    @StateObject private var model = Model()
    @Environment(\.scenePhase) private var phase
    var body: some Scene {
        WindowGroup {
            ContentView().environmentObject(model).preferredColorScheme(.dark)
                .onChange(of: phase) { _, now in
                    Log.write("APP \(now)")
                    if now == .active { model.refresh(reason: "opened") }
                }
        }
    }
}

private let ground = Color(red: 0.07, green: 0.08, blue: 0.12)
private let panel = Color(red: 0.12, green: 0.14, blue: 0.19)

struct ContentView: View {
    @EnvironmentObject var model: Model
    @Environment(\.openURL) private var openURL
    @State private var minutes = 2
    @State private var condition = ""
    private let conditions = ["", "app closed", "silent + Focus", "airplane mode", "other apps running", "after restart", "left alone"]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("Ringwise Test").font(.largeTitle.bold())
                permissionCard
                liveCard
                setCard
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 300), spacing: 14, alignment: .top)], spacing: 14) {
                    ForEach(Kind.allCases) { testCard($0) }
                }
                resultsCard
                bottomCard
            }.padding(16).frame(maxWidth: 1000).frame(maxWidth: .infinity)
        }.background(ground.ignoresSafeArea())
        .safeAreaInset(edge: .bottom) { // always in sight, whichever card was tapped
            if let message = model.message {
                HStack(alignment: .top) {
                    Text(message).font(.body.weight(.semibold)).frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("message")
                    Button { model.message = nil } label: { Image(systemName: "xmark").padding(6) }.tint(.white).accessibilityLabel("Close")
                }.padding(14)
                .background(model.failed ? Color(red: 0.35, green: 0.1, blue: 0.12) : Color(red: 0.08, green: 0.3, blue: 0.17), in: .rect(cornerRadius: 16)).padding(.horizontal, 16)
            }
        }
    }

    private func card<V: View>(@ViewBuilder _ content: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 10, content: content).frame(maxWidth: .infinity, alignment: .leading).padding(16).background(panel, in: .rect(cornerRadius: 20))
    }

    private var permissionCard: some View {
        card {
            HStack {
                Image(systemName: model.permission == .authorized ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                    .foregroundStyle(model.permission == .authorized ? .green : .orange)
                Text(model.permission == .authorized ? "Alarms are allowed" : model.permission == .denied ? "Alarms are not allowed" : "Alarms: not asked yet")
                    .font(.headline).accessibilityIdentifier("permission")
            }
            if model.permission == .notDetermined { Button("Allow alarms") { Task { await model.ask() } }.buttonStyle(.borderedProminent).tint(.orange).accessibilityIdentifier("allow") }
            if model.permission == .denied {
                Text("Turn Alarms on in Settings for this app (inside LiveContainer: for LiveContainer), then come back.")
                Button("Open Settings") { if let u = URL(string: UIApplication.openSettingsURLString) { openURL(u) } }.buttonStyle(.bordered)
            }
        }
    }

    private var liveCard: some View {
        card {
            Text(model.mine.isEmpty ? "No test alarm is set" : "Set now").font(.headline).accessibilityIdentifier("setnow")
            ForEach(model.mine.prefix(6), id: \.id) { alarm in
                let entry = model.entries.first { $0.id == alarm.id }
                HStack {
                    Text(entry?.label ?? "Test")
                    Spacer()
                    Text(alarm.state == .alerting ? "ringing" : alarm.state == .countdown ? "snoozed" : entry.map { Model.clock($0.due) } ?? "").monospacedDigit().foregroundStyle(.orange)
                }
            }
            if model.mine.count > 6 { Text("and \(model.mine.count - 6) more") }
            if !model.foreign.isEmpty { Text("\(model.foreign.count) alarms of another app in this LiveContainer; left alone.").foregroundStyle(.secondary) }
            if !model.mine.isEmpty { Button("Remove all test alarms", role: .destructive) { model.removeAll() }.buttonStyle(.bordered).accessibilityIdentifier("removeall") }
        }
    }

    private var setCard: some View {
        card {
            Text("Ring in").font(.headline)
            Picker("Ring in", selection: $minutes) { ForEach([1, 2, 3, 5, 10], id: \.self) { Text("\($0) min").tag($0) } }.pickerStyle(.segmented)
            HStack {
                Text("How I'm testing it")
                Spacer()
                Picker("How", selection: $condition) { ForEach(conditions, id: \.self) { Text($0.isEmpty ? "just the test" : $0).tag($0) } }.tint(.orange)
            }
        }
    }

    private func testCard(_ kind: Kind) -> some View {
        card {
            Text(kind.title).font(.headline)
            Text(kind.what).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            Button("Set it") { Task { await model.start(kind, minutes: minutes, condition: condition) } }
                .buttonStyle(.borderedProminent).tint(.orange).disabled(model.busy).accessibilityIdentifier("set-\(kind.rawValue)")
        }
    }

    /// One row per run (a backup run is two alarms), newest first.
    private var runs: [Entry] {
        var seen = Set<UUID>()
        return model.entries.filter { $0.kind != nil }.sorted { $0.due < $1.due }.filter { seen.insert($0.run).inserted }.reversed()
    }

    @ViewBuilder private var resultsCard: some View {
        if !runs.isEmpty {
            card {
                Text("What happened?").font(.headline)
                ForEach(runs.prefix(20)) { entry in
                    VStack(alignment: .leading, spacing: 6) {
                        Text("\(entry.label), \(Model.clock(entry.due))")
                        if let result = entry.result { Text(result).foregroundStyle(.green) }
                        else {
                            LazyVGrid(columns: [GridItem(.adaptive(minimum: 140), alignment: .leading)], alignment: .leading, spacing: 8) {
                                ForEach(entry.kind?.results ?? [], id: \.self) { text in
                                    Button { model.answer(entry, text) } label: { Text(text).font(.callout).frame(maxWidth: .infinity) }.buttonStyle(.bordered).accessibilityIdentifier("answer")
                                }
                            }
                        }
                    }.padding(.vertical, 4)
                }
            }
        }
    }

    private var bottomCard: some View {
        card {
            Text("How many alarms fit").font(.headline)
            Text("Sets up to 150 alarms almost a year ahead, counts them, and removes them all again.").foregroundStyle(.secondary)
            Button("Count") { Task { await model.capacity() } }.buttonStyle(.bordered).disabled(model.busy).accessibilityIdentifier("count")
            ShareLink("Share the log", item: Log.url)
        }
    }
}
