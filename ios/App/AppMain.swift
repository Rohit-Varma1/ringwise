import SwiftUI

@main
struct RingwiseApp: App {
    @StateObject private var model = Model()
    @Environment(\.scenePhase) private var phase
    var body: some Scene {
        WindowGroup {
            Root().environmentObject(model).environmentObject(model.ringer).preferredColorScheme(.dark).tint(Color(red: 1, green: 0.66, blue: 0.3))
                .onChange(of: phase, initial: true) { _, now in if now == .active { Task { model.ringer.look(); await model.show(reconcile: false); await model.refresh() } } }
        }
    }
}

/// Times always in 12-hour form with AM/PM, as on the Pixel, whatever the iPhone's 24-Hour setting.
enum Clock {
    private static func f(_ pattern: String) -> DateFormatter {
        let x = DateFormatter(); x.locale = Locale(identifier: "en_US_POSIX"); x.dateFormat = pattern; return x
    }
    private static let timeF = f("h:mm a"), momentF = f("EEE, MMM d 'at' h:mm a"), farF = f("MMM d, yyyy 'at' h:mm a"), readF = f("MMM d, h:mm a")
    static func time(_ d: Date) -> String { timeF.timeZone = .current; return timeF.string(from: d) }
    static func moment(_ d: Date) -> String {
        let f = Calendar.current.component(.year, from: d) == Calendar.current.component(.year, from: Date()) ? momentF : farF
        f.timeZone = .current; return f.string(from: d)
    }
    static func read(_ d: Date) -> String { Calendar.current.isDateInToday(d) ? time(d) : { readF.timeZone = .current; return readF.string(from: d) }() }
    /// For pickers: a locale that always shows AM/PM.
    static let locale = Locale(identifier: "en_US")
}

struct Root: View {
    @EnvironmentObject var model: Model
    var body: some View {
        ZStack {
            Sky().ignoresSafeArea()
            if model.email == nil { Welcome() } else { Home() }
        }
    }
}

/// A dusk behind everything: deep blue to violet, with a warm edge.
struct Sky: View {
    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.09, green: 0.11, blue: 0.22), Color(red: 0.15, green: 0.11, blue: 0.25), Color(red: 0.10, green: 0.08, blue: 0.15)], startPoint: .top, endPoint: .bottom)
            RadialGradient(colors: [Color(red: 1, green: 0.55, blue: 0.3).opacity(0.32), .clear], center: .init(x: 0.9, y: -0.05), startRadius: 10, endRadius: 420)
            RadialGradient(colors: [Color(red: 0.35, green: 0.45, blue: 1).opacity(0.25), .clear], center: .init(x: 0, y: 0.55), startRadius: 10, endRadius: 460)
        }
    }
}

struct Welcome: View {
    @EnvironmentObject var model: Model
    @EnvironmentObject var ringer: Ringer
    var body: some View {
        ScrollView {
            VStack(spacing: 22) {
                Image(systemName: "alarm.waves.left.and.right.fill").font(.system(size: 64, weight: .semibold))
                    .foregroundStyle(LinearGradient(colors: [.orange, .pink], startPoint: .top, endPoint: .bottom)).padding(.top, 90)
                Text("Ringwise").font(.system(size: 44, weight: .bold, design: .rounded))
                Text("Sign in with the Google account on your Pixel to see and change your alarms. This iPhone rings only if you switch that on.")
                    .multilineTextAlignment(.center).foregroundStyle(.white.opacity(0.8)).fixedSize(horizontal: false, vertical: true)
                Button { Task { await model.signIn() } } label: {
                    HStack { if model.signingIn { ProgressView() }; Text(model.signingIn ? "Signing in…" : "Sign in with Google").font(.headline) }.frame(maxWidth: 320).padding(.vertical, 6)
                }.buttonStyle(.borderedProminent).tint(.orange).buttonBorderShape(.capsule).disabled(model.signingIn).accessibilityIdentifier("signin")
                if let p = model.problem { Text(p).foregroundStyle(.orange).multilineTextAlignment(.center).accessibilityIdentifier("problem") }
                if ringer.saved.on {
                    Text("This iPhone still rings the alarms it last read (\(ringer.setCount) set). Sign in to keep them up to date.").foregroundStyle(.orange).multilineTextAlignment(.center).accessibilityIdentifier("still")
                    Button("Stop ringing on this iPhone", role: .destructive) { Task { await model.stopRinging() } }.buttonStyle(.bordered)
                }
                if let n = model.notice { Text(n).foregroundStyle(.white.opacity(0.8)).multilineTextAlignment(.center) }
            }.padding(28).frame(maxWidth: 520).frame(maxWidth: .infinity)
        }
    }
}

struct Home: View {
    @EnvironmentObject var model: Model
    @EnvironmentObject var ringer: Ringer
    @Environment(\.openURL) private var openURL
    @State private var search = ""
    @State private var askOut = false
    @State private var chosen: Chosen?
    @State private var making = false
    @State private var settings = false
    /// The ring just skipped from a tile: a short Undo where the thumb is.
    @State private var justSkipped: SkippedRing?

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    status
                    now
                    pixelNow
                    ForEach(days, id: \.title) { day in
                        Text(day.title).font(.title3.weight(.semibold)).padding(.top, 10).accessibilityAddTraits(.isHeader)
                        grid(day.rows)
                    }
                    if searching, shownCount == 0 { Text("No alarm matches “\(search)”.").foregroundStyle(.secondary).padding(.vertical, 24) }
                    if !searching, model.readAt != nil, model.total == 0 {
                        Text("No alarms in \(model.email ?? "this account").").foregroundStyle(.secondary).padding(.vertical, 24).accessibilityIdentifier("empty")
                    }
                    skippedSection
                    folded("Off", model.off)
                    folded("Finished", model.over)
                }.padding(.horizontal, 16).padding(.bottom, 40).frame(maxWidth: 1100).frame(maxWidth: .infinity)
            }
            .scrollEdgeEffectStyle(.soft, for: .all)
            .background(Sky().ignoresSafeArea())
            .navigationTitle("Alarms")
            .toolbarTitleDisplayMode(.inlineLarge)
            .searchable(text: $search, prompt: "Search alarms")
            .refreshable { await model.refresh() }
            .task { // a ring passing while the list is open moves on to its next time
                while !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(2))
                    let t = Int(Date().timeIntervalSince1970)
                    // A ring, or a skipped ring (a moved one at its moved time), passes.
                    if let p = model.passesAt, p <= t { await model.show() }
                    // A Pixel snooze that ended goes, and the Pixel's state is read again.
                    else if let c = model.pixelChangesAt, c <= t { await model.pixelChanged() }
                    // Once more shortly after, in case the Pixel hadn't reported its ring again yet.
                    else if let c = model.pixelRecheckAt, c <= t { await model.pixelRecheck() }
                }
            }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { making = true } label: { Image(systemName: "plus") }.accessibilityIdentifier("new").accessibilityLabel("New alarm").disabled(model.readAt == nil)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Text(model.email ?? "")
                        Text("Ringwise \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")")
                        Button("Ringing on this iPhone", systemImage: "bell") { settings = true }
                        Button("Read again", systemImage: "arrow.clockwise") { Task { await model.refresh() } }
                        Button("Sign out", systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) { askOut = true }
                    } label: { Image(systemName: "person.crop.circle") }.accessibilityIdentifier("account").accessibilityLabel("Account")
                }
            }
            .alert("Sign out?", isPresented: $askOut) {
                Button("Sign out", role: .destructive) { Task { await model.signOut() } }
                Button("Cancel", role: .cancel) {}
            } message: { Text(ringer.saved.on ? "This iPhone stops ringing, and its saved sign-in and list are removed. Your alarms stay as they are." : "Removes the saved sign-in and list from this iPhone. Your alarms stay as they are.") }
            .sheet(item: $chosen) { Detail(id: $0.alarmID, skipped: $0.skipped) }
            .sheet(isPresented: $making) { Editor(base: nil) }
            .sheet(isPresented: $settings) { RingSettings() }
        }
        .safeAreaInset(edge: .bottom) {
            if let s = justSkipped {
                HStack(spacing: 12) {
                    Text("Skipped \(s.alarm.title(at: s.normal)) · \(Home.moment(s.at))").font(.subheadline.weight(.medium)).frame(maxWidth: .infinity, alignment: .leading)
                        .fixedSize(horizontal: false, vertical: true)
                    // Live: the note goes once the skip reached the cloud.
                    if model.skippedRings.first(where: { $0.id == s.id })?.pending ?? false {
                        Label("Not sent yet", systemImage: "arrow.triangle.2.circlepath.icloud").font(.caption.weight(.semibold)).foregroundStyle(Color(red: 1, green: 0.85, blue: 0.55)).accessibilityIdentifier("bannerPending")
                    }
                    Button("Undo") { let r = s; justSkipped = nil; Task { await model.unskip(r) } }.font(.subheadline.weight(.bold)).buttonStyle(.bordered).tint(.white).accessibilityIdentifier("bannerUndo")
                }.padding(14).background(Color(red: 0.2, green: 0.16, blue: 0.3), in: .rect(cornerRadius: 18)).padding(.horizontal, 16).padding(.bottom, 4)
                .accessibilityElement(children: .contain).accessibilityIdentifier("skipBanner")
                .task(id: s.id) { try? await Task.sleep(for: .seconds(8)); if justSkipped?.id == s.id { justSkipped = nil } }
            }
            if let n = model.notice {
                HStack(alignment: .top) {
                    Text(n).font(.subheadline.weight(.medium)).frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("notice")
                    Button { model.notice = nil } label: { Image(systemName: "xmark").padding(4) }.tint(.white).accessibilityLabel("Close")
                }.padding(14).background(Color(red: 0.08, green: 0.3, blue: 0.2), in: .rect(cornerRadius: 18)).padding(.horizontal, 16).padding(.bottom, 4)
            }
        }
    }
    /// The alarm whose details are open, and the skipped ring it was opened from (its Undo).
    private struct Chosen: Identifiable { var alarmID: String; var skipped: Int? = nil; var id: String { "\(alarmID)-\(skipped ?? 0)" } }

    private var searching: Bool { !search.trimmingCharacters(in: .whitespaces).isEmpty }
    private func matches(_ r: Row) -> Bool {
        let t = search.trimmingCharacters(in: .whitespaces)
        return t.isEmpty || ([r.alarm.label, r.line] + r.alarm.steps.map(\.title)).contains { $0.localizedCaseInsensitiveContains(t) }
    }
    private var shownCount: Int { (model.rows + model.off + model.over + model.parked).filter(matches).count }

    private struct DayGroup { var title: String; var rows: [Row] }
    private var days: [DayGroup] {
        var out: [DayGroup] = []
        for r in model.rows.filter(matches) {
            // The heading is the day of the time the tile shows: its next real ring.
            let t = Home.dayTitle(Date(timeIntervalSince1970: TimeInterval(r.next ?? 0)))
            if out.last?.title == t { out[out.count - 1].rows.append(r) } else { out.append(DayGroup(title: t, rows: [r])) }
        }
        return out
    }
    static func dayTitle(_ d: Date) -> String {
        let c = Calendar.current
        if c.isDateInToday(d) { return "Today" }
        if c.isDateInTomorrow(d) { return "Tomorrow" }
        let sameYear = c.component(.year, from: d) == c.component(.year, from: Date())
        return d.formatted(sameYear ? .dateTime.weekday(.wide).month(.abbreviated).day() : .dateTime.weekday(.wide).month(.abbreviated).day().year())
    }

    /// The Pixel's snoozed and ringing rings: shown here, never set on this iPhone.
    @ViewBuilder private var pixelNow: some View {
        if !model.onPixel.isEmpty {
            Text("On your \(model.pixelName) now").font(.title3.weight(.semibold)).padding(.top, 10).accessibilityAddTraits(.isHeader)
            ForEach(model.onPixel) { r in
                HStack {
                    Label(r.title, systemImage: r.state == .ringing ? "bell.and.waves.left.and.right" : "zzz").font(.headline)
                    Spacer()
                    Text(pixelWords(r))
                        .foregroundStyle(.white.opacity(0.85)).monospacedDigit()
                }
                .padding(14).background(Color.indigo.opacity(0.28), in: .rect(cornerRadius: 20))
                .accessibilityElement(children: .combine).accessibilityIdentifier("pixelnow")
            }
        }
    }

    private func pixelWords(_ r: PixelRing) -> String {
        func t(_ s: Int) -> String { Clock.time(Date(timeIntervalSince1970: TimeInterval(s))) }
        if r.state == .snoozed { return "Snoozed until \(t(r.at))" }
        return r.fresh(Int(Date().timeIntervalSince1970)) ? "Ringing since \(t(r.at))" : "Last reported ringing at \(t(r.reported ?? r.at))"
    }

    private var status: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                if model.busy { ProgressView().controlSize(.small) }
                Text(model.readAt.map { "\(model.total) alarm\(model.total == 1 ? "" : "s") · \(model.rows.count) upcoming · read \(Clock.read($0))" } ?? (model.busy ? "Reading your alarms…" : "Not read yet"))
                    .foregroundStyle(.white.opacity(0.75)).accessibilityIdentifier("status")
                Spacer()
            }
            Button { settings = true } label: { ringLine }.buttonStyle(.plain).accessibilityIdentifier("ringline")
            if let p = model.problem { note(p + (model.readAt != nil ? " Showing the last list." : ""), "exclamationmark.triangle.fill").accessibilityIdentifier("problem") }
            if let p = ringer.problem { note(p, "bell.badge.slash.fill").accessibilityIdentifier("ringproblem") }
            if model.needsSignIn { Button(model.signingIn ? "Signing in…" : "Sign in again") { Task { await model.signIn() } }.buttonStyle(.borderedProminent).tint(.orange).disabled(model.signingIn).accessibilityIdentifier("again") }
            if model.unreadable > 0 { note(model.unreadable == 1 ? "1 alarm could not be read here. An earlier copy is used if there is one." : "\(model.unreadable) alarms could not be read here. Earlier copies are used where there are any.", "questionmark.circle.fill").accessibilityIdentifier("unreadable") }
            if model.onlyInMemory { note("iOS would not keep the sign-in here: you'll sign in again after closing Ringwise.", "key.slash") }
        }.padding(.top, 4)
    }

    private var ringLine: some View {
        let s = Home.ringWords(ringer)
        return HStack(alignment: .firstTextBaseline, spacing: 10) {
            Image(systemName: s.icon).foregroundStyle(s.good ? .green : .orange)
            VStack(alignment: .leading, spacing: 2) {
                Text(s.title).font(.headline).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("ringing")
                if let d = s.detail { Text(d).font(.subheadline).foregroundStyle(.white.opacity(0.75)).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("ringdetail") }
            }
            Spacer()
            Image(systemName: "chevron.right").foregroundStyle(.white.opacity(0.4))
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).glassEffect(.regular, in: .rect(cornerRadius: 20))
    }
    static func ringWords(_ r: Ringer) -> (title: String, detail: String?, icon: String, good: Bool) {
        if !r.saved.on { return ("This iPhone does not ring", "Tap to change.", "bell.slash", true) }
        if r.permission != .authorized { return ("Nothing rings: alarms are not allowed", "Allow Alarms for this app in Settings (inside LiveContainer: for LiveContainer).", "exclamationmark.triangle.fill", false) }
        if r.working { return ("Setting alarms…", nil, "bell", true) }
        if let d = r.deadline { return ("This iPhone rings", "Open Ringwise before \(moment(d.at)). First ring not set: \(d.label).", "bell.fill", true) }
        return ("This iPhone rings", "Every alarm is set.", "bell.fill", true)
    }
    static func moment(_ t: Int) -> String {
        Clock.moment(Date(timeIntervalSince1970: TimeInterval(t)))
    }

    private func note(_ t: String, _ icon: String) -> some View {
        Label(t, systemImage: icon).font(.subheadline.weight(.medium)).foregroundStyle(Color(red: 1, green: 0.8, blue: 0.5)).fixedSize(horizontal: false, vertical: true)
    }

    /// What rings, what is snoozed, what just rang and what was asked to ring again.
    @ViewBuilder private var now: some View {
        if !searching {
            ForEach(ringer.ringing, id: \.id) { r in
                HStack {
                    Label(r.title, systemImage: r.snoozed ? "zzz" : "bell.and.waves.left.and.right.fill").font(.headline)
                    Spacer()
                    Text(r.snoozed ? "snoozed" : "ringing").foregroundStyle(.white.opacity(0.8))
                    Button("Stop") { ringer.stop(r.id) }.buttonStyle(.borderedProminent).tint(.red)
                }.padding(14).background(Color.red.opacity(0.28), in: .rect(cornerRadius: 20))
            }
            ForEach(ringer.saved.extras.sorted { $0.at < $1.at }, id: \.key) { e in
                HStack {
                    Label(e.title, systemImage: "arrow.clockwise").font(.headline)
                    Spacer()
                    Text(Clock.time(Date(timeIntervalSince1970: TimeInterval(e.at)))).monospacedDigit()
                    Button("Remove") { Task { await model.removeExtra(e) } }.buttonStyle(.bordered)
                }.padding(14).background(Color.orange.opacity(0.22), in: .rect(cornerRadius: 20)).accessibilityIdentifier("extra")
            }
            ForEach(model.recent.prefix(4)) { r in
                VStack(alignment: .leading, spacing: 10) {
                    HStack { Text(r.alarm.title(at: r.at)).font(.headline); Spacer(); Text("rang \(Clock.time(Date(timeIntervalSince1970: TimeInterval(r.at))))").foregroundStyle(.white.opacity(0.75)) }
                    AgainButtons(alarm: r.alarm)
                }.padding(14).background(.white.opacity(0.09), in: .rect(cornerRadius: 20)).accessibilityIdentifier("recent")
            }
        }
    }

    private func grid(_ rows: [Row]) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: 12, alignment: .top)], spacing: 12) {
            ForEach(rows) { r in
                Button { chosen = Chosen(alarmID: r.id) } label: { AlarmCard(row: r, chipRoom: r.alarm.enabled && r.next != nil) }.buttonStyle(.plain).accessibilityIdentifier("alarm")
                    .overlay(alignment: .bottomTrailing) { tileSkip(r) }
            }
        }
    }
    /// Skip on the tile itself, like the Pixel's widget: its own tap, the tile still opens the
    /// details. It skips the ring the tile shows (on every phone); the tile then shows the ring after,
    /// and a short Undo comes up at the bottom (the skip also waits in the Skipped section).
    @ViewBuilder private func tileSkip(_ r: Row) -> some View {
        if r.alarm.enabled, let n = r.next {
            Button { Task { if let s = await model.skip(r) { justSkipped = s } } } label: {
                Label("Skip", systemImage: "forward.end")
                    .font(.subheadline.weight(.semibold)).padding(.horizontal, 12).padding(.vertical, 7)
                    .background(.black.opacity(0.3), in: .capsule)
            }
            .buttonStyle(.plain).foregroundStyle(.white).padding(12)
            .accessibilityLabel("Skip \(r.alarm.label) at \(Home.moment(n))")
            .accessibilityIdentifier("tileSkip")
        }
    }
    /// Skipped rings still ahead, folded like Off and Finished: each with its own Undo. They never
    /// sit among the upcoming rings, where they would look as if they still ring.
    @ViewBuilder private var skippedSection: some View {
        let shown = model.skippedRings.filter { s in model.rows.first { $0.id == s.alarm.id }.map(matches) ?? (model.parked.first { $0.id == s.alarm.id }.map(matches) ?? false) }
        if !shown.isEmpty {
            DisclosureGroup("Skipped (\(shown.count))") {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: 12, alignment: .top)], spacing: 12) {
                    ForEach(shown) { s in
                        Button { chosen = Chosen(alarmID: s.alarm.id, skipped: s.normal) } label: { SkippedCard(ring: s) }.buttonStyle(.plain).accessibilityIdentifier("skippedRing")
                            .overlay(alignment: .bottomTrailing) {
                                Button { if justSkipped?.id == s.id { justSkipped = nil }; Task { await model.unskip(s) } } label: {
                                    Label("Undo", systemImage: "arrow.uturn.backward")
                                        .font(.subheadline.weight(.semibold)).padding(.horizontal, 12).padding(.vertical, 7)
                                        .background(.black.opacity(0.3), in: .capsule)
                                }
                                .buttonStyle(.plain).foregroundStyle(.white).padding(12)
                                .accessibilityLabel("Undo skip of \(s.alarm.label) at \(Home.moment(s.at))").accessibilityIdentifier("tileUndo")
                            }
                    }
                }.padding(.top, 8)
            }.font(.title3.weight(.semibold)).tint(.white).padding(.top, 14).accessibilityIdentifier("folded-Skipped")
        }
    }
    @ViewBuilder private func folded(_ title: String, _ rows: [Row]) -> some View {
        let shown = rows.filter(matches)
        if !shown.isEmpty {
            DisclosureGroup("\(title) (\(shown.count))") { grid(shown).padding(.top, 8) }.font(.title3.weight(.semibold)).tint(.white).padding(.top, 14).accessibilityIdentifier("folded-\(title)")
        }
    }
}

/// "Ring again in …" lengths.
struct AgainButtons: View {
    @EnvironmentObject var model: Model
    let alarm: Alarm
    var done: () -> Void = {}
    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 74))], spacing: 8) {
            ForEach([5, 10, 15, 30, 60, 120], id: \.self) { m in
                Button { Task { await model.ringAgain(alarm, m); done() } } label: { Text(m < 60 ? "\(m) min" : "\(m / 60) h").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered).accessibilityIdentifier("again-\(m)")
            }
        }
    }
}

struct AlarmCard: View {
    let row: Row
    /// Room at the bottom right for the tile's Skip button.
    var chipRoom = false
    @Environment(\.dynamicTypeSize) private var size
    /// The next real ring only: a skipped one is never the tile's time.
    private var date: Date? { (row.alarm.enabled ? row.next : nil).map { Date(timeIntervalSince1970: TimeInterval($0)) } }

    /// Colour of the hour: dawn, day, evening, night.
    private var colors: [Color] {
        guard let date else { return [.gray.opacity(0.35), .gray.opacity(0.2)] }
        switch Calendar.current.component(.hour, from: date) {
        case 5..<10: return [Color(red: 1, green: 0.58, blue: 0.3), Color(red: 0.93, green: 0.35, blue: 0.48)]
        case 10..<16: return [Color(red: 0.2, green: 0.62, blue: 0.95), Color(red: 0.2, green: 0.42, blue: 0.85)]
        case 16..<20: return [Color(red: 0.85, green: 0.4, blue: 0.62), Color(red: 0.5, green: 0.3, blue: 0.8)]
        default: return [Color(red: 0.38, green: 0.36, blue: 0.85), Color(red: 0.22, green: 0.24, blue: 0.58)]
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            let layout = size.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
            layout {
                if let date {
                    Text(Clock.time(date)).font(.system(.largeTitle, design: .rounded).weight(.bold)).monospacedDigit()
                    if !size.isAccessibilitySize { Spacer() }
                    Text(date, style: .relative).font(.subheadline.weight(.semibold)).foregroundStyle(.white.opacity(0.85)).monospacedDigit().lineLimit(1).layoutPriority(-1)
                } else { Text(!row.alarm.enabled ? "Off" : row.skipped != nil ? "Skipped" : "Ended").font(.system(.title2, design: .rounded).weight(.bold)).foregroundStyle(.white.opacity(0.7)) }
            }
            Text(row.alarm.label).font(.headline).fixedSize(horizontal: false, vertical: true)
            // The step of the ring the tile shows (after a skip: the next one's, not today's).
            if let step = row.next.map({ row.alarm.step(at: row.movedFrom ?? $0) }) ?? row.alarm.currentStep { Label(step, systemImage: "arrow.triangle.2.circlepath").font(.subheadline).fixedSize(horizontal: false, vertical: true) }
            if row.pending {
                Label("Waiting to sync with your other phones", systemImage: "arrow.triangle.2.circlepath.icloud").font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color(red: 1, green: 0.85, blue: 0.55)).accessibilityIdentifier("tilePending")
            }
            if let from = row.movedFrom {
                Label("Moved from \(Clock.time(Date(timeIntervalSince1970: TimeInterval(from))))", systemImage: "clock.arrow.circlepath")
                    .font(.subheadline.weight(.semibold)).accessibilityIdentifier("moved-\(row.alarm.id)")
            }
            Text(row.line).font(.subheadline).foregroundStyle(.white.opacity(0.8)).fixedSize(horizontal: false, vertical: true)
                .padding(.trailing, chipRoom ? 96 : 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(16)
        .background(LinearGradient(colors: row.alarm.enabled ? colors.map { $0.opacity(0.78) } : [.white.opacity(0.10), .white.opacity(0.06)], startPoint: .topLeading, endPoint: .bottomTrailing), in: .rect(cornerRadius: 22))
        .overlay(RoundedRectangle(cornerRadius: 22).strokeBorder(.white.opacity(0.14)))
        .accessibilityElement(children: .combine)
    }
}

/// A skipped ring in the Skipped section: its time struck through, so it never reads as a ring to come.
struct SkippedCard: View {
    let ring: SkippedRing
    @Environment(\.dynamicTypeSize) private var size
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            let layout = size.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
            layout {
                Text(Clock.time(Date(timeIntervalSince1970: TimeInterval(ring.at)))).font(.system(.title, design: .rounded).weight(.bold)).monospacedDigit()
                    .strikethrough(true, color: .white.opacity(0.6)).foregroundStyle(.white.opacity(0.7))
                if !size.isAccessibilitySize { Spacer() }
                Text("Skipped").font(.subheadline.weight(.bold)).padding(.horizontal, 10).padding(.vertical, 4).background(.black.opacity(0.3), in: .capsule)
            }
            Text(ring.alarm.title(at: ring.normal)).font(.headline).fixedSize(horizontal: false, vertical: true)
            Text(Home.moment(ring.at)).font(.subheadline.weight(.semibold))
            if ring.moved != nil { Text("Moved from \(Clock.time(Date(timeIntervalSince1970: TimeInterval(ring.normal))))").font(.subheadline) }
            if ring.pending {
                Label("Waiting to sync with your other phones", systemImage: "arrow.triangle.2.circlepath.icloud").font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color(red: 1, green: 0.85, blue: 0.55)).fixedSize(horizontal: false, vertical: true)
            }
            Text(ring.next.map { "Rings next \(Home.moment($0))" } ?? "No ring after it").font(.subheadline).foregroundStyle(.white.opacity(0.8))
                .fixedSize(horizontal: false, vertical: true).padding(.trailing, 96)
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(16)
        .background(.white.opacity(0.08), in: .rect(cornerRadius: 22))
        .overlay(RoundedRectangle(cornerRadius: 22).strokeBorder(.white.opacity(0.14)))
        .accessibilityElement(children: .combine)
    }
}
