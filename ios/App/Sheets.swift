import SwiftUI

/// One alarm: skip, ring again, on/off, edit, delete.
struct Detail: View {
    @EnvironmentObject var model: Model
    @EnvironmentObject var ringer: Ringer
    @Environment(\.dismiss) private var dismiss
    let id: String
    /// The skipped ring it was opened from (the Skipped section); otherwise the alarm's first skip.
    var skipped: Int? = nil
    /// The skipped ring this sheet is about once one was chosen or skipped here: only its Undo is
    /// offered, and it goes once that ring is back (never switching to another skipped ring).
    @State private var focus: Int?
    @State private var focused = false
    @State private var working = false
    @State private var failed: String?
    @State private var editing = false
    @State private var askDelete = false
    /// A move or Normal time on its way (the next tap counts from its result).
    @State private var moving = false
    /// A change whose answer got lost, to be sent again exactly as it was.
    @State private var pending: (what: String, sub: Model.Submission)?

    /// The skipped ring whose Undo this sheet offers.
    private var skip: SkippedRing? {
        let mine = model.skippedRings.filter { $0.alarm.id == id }
        if focused || skipped != nil { return mine.first { $0.normal == (focused ? focus : skipped) } }
        return mine.first
    }
    private var row: Row? { (model.rows + model.parked + model.off + model.over).first { $0.id == id } }

    var body: some View {
        NavigationStack {
            ScrollView {
                if let row {
                    VStack(alignment: .leading, spacing: 14) {
                        AlarmCard(row: row)
                        if let f = failed { Text(f).foregroundStyle(.orange).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("failed") }
                        // Shared: a skip here is a skip on every phone.
                        if row.alarm.enabled, row.skipped != nil || row.next != nil {
                            box("Next ring, on all your phones") {
                                // Not while a move is on its way: the row it would act on is about to change.
                                // The skipped ring keeps its own Undo; Skip and Move act on the next real ring.
                                if let s = skip {
                                    Button("Undo skip of \(Home.moment(s.at))", systemImage: "arrow.uturn.backward") { Task { await model.unskip(s) } }.disabled(moving).accessibilityIdentifier("unskip")
                                    if s.pending {
                                        Text("This skip is not on your other phones yet: they may still ring at \(Clock.time(Date(timeIntervalSince1970: TimeInterval(s.at)))) until there is a connection.").font(.footnote).foregroundStyle(Color(red: 1, green: 0.85, blue: 0.55))
                                            .fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("skipNotShared")
                                    }
                                    if row.next != nil { Divider() }
                                }
                                if let n = row.next {
                                    // The move of this next ring is not sent yet.
                                    if row.pending {
                                        Text("Not on your other phones yet: it is sent when there is a connection.").font(.footnote).foregroundStyle(.secondary)
                                            .fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("notshared")
                                    }
                                    Button("Skip \(Home.moment(n))", systemImage: "forward.end") { Task { if let s = await model.skip(row) { focus = s.normal; focused = true } } }.disabled(moving).accessibilityIdentifier("skip")
                                    if let a = row.afterNext { Text("Then it rings \(Home.moment(a)).").font(.subheadline).foregroundStyle(.secondary) } else { Text("That is its last ring.").font(.subheadline).foregroundStyle(.secondary) }
                                    Divider()
                                    Text("Move").font(.subheadline).foregroundStyle(.secondary)
                                    HStack(spacing: 8) {
                                        ForEach([-20, -10, 10, 20], id: \.self) { m in
                                            Button { move(row, m) } label: { Text(m < 0 ? "−\(-m)" : "+\(m)").monospacedDigit().frame(maxWidth: .infinity) }
                                                .buttonStyle(.bordered).accessibilityIdentifier(m < 0 ? "move\(m)" : "move+\(m)")
                                                .accessibilityLabel(m < 0 ? "\(-m) minutes earlier" : "\(m) minutes later")
                                        }
                                    }.disabled(moving)
                                    if row.movedFrom != nil {
                                        Button("Normal time", systemImage: "arrow.uturn.backward") { restore(row) }.disabled(moving).accessibilityIdentifier("restore")
                                    }
                                }
                            }
                        }
                        if ringer.saved.on, row.alarm.enabled {
                            box("On this iPhone") {
                                Text("Ring again in").font(.subheadline).foregroundStyle(.secondary)
                                AgainButtons(alarm: row.alarm) { dismiss() }
                            }
                        }
                        box("On all your phones") {
                            Toggle("On", isOn: Binding(get: { row.alarm.enabled }, set: { on in toggle(on) })).disabled(working || (row.next == nil && row.skipped == nil && !row.alarm.enabled && finished(row))).accessibilityIdentifier("enabled")
                            Divider()
                            Button("Edit", systemImage: "pencil") { editing = true }.disabled(working).accessibilityIdentifier("edit")
                            Divider()
                            Button("Delete", systemImage: "trash", role: .destructive) { askDelete = true }.disabled(working).accessibilityIdentifier("delete")
                        }
                        if working { ProgressView().frame(maxWidth: .infinity) }
                    }.padding(16).frame(maxWidth: 640).frame(maxWidth: .infinity)
                } else {
                    Text("This alarm is no longer there.").foregroundStyle(.secondary).padding(40)
                }
            }
            .background(Sky().ignoresSafeArea())
            .navigationTitle("Alarm").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() }.accessibilityIdentifier("done") } }
            .sheet(isPresented: $editing) { if let r = model.record(id) { Editor(base: r) } }
            .alert("Delete “\(row?.alarm.label ?? "")”?", isPresented: $askDelete) {
                Button("Delete", role: .destructive) { remove() }
                Button("Cancel", role: .cancel) {}
            } message: { Text("Removes the alarm and every repeat from all your phones.") }
        }
    }
    private func finished(_ r: Row) -> Bool { r.alarm.schedule.next(after: Int(Date().timeIntervalSince1970)) == nil }
    private func box<V: View>(_ title: String, @ViewBuilder _ content: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 12) { Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.white.opacity(0.7)); content() }
            .frame(maxWidth: .infinity, alignment: .leading).padding(16).glassEffect(.regular, in: .rect(cornerRadius: 22))
    }
    private func move(_ r: Row, _ minutes: Int) {
        guard !moving else { return }
        moving = true; failed = nil
        Task { failed = await model.move(r, minutes: minutes); moving = false }
    }
    private func restore(_ r: Row) {
        guard !moving else { return }
        moving = true; failed = nil
        Task { failed = await model.restore(r); moving = false }
    }
    private func toggle(_ on: Bool) {
        guard !working, let base = model.record(id), row?.alarm.enabled != on else { return }
        run("\(on) \(base.revision)") { try model.change(base, enabled: on) }
    }
    private func remove() {
        guard !working, let base = model.record(id) else { return }
        run("delete \(base.revision)", close: true) { model.deletion(base) }
    }
    private func run(_ what: String, close: Bool = false, _ make: () throws -> Model.Submission) {
        let sub: Model.Submission
        if let p = pending, p.what == what { sub = p.sub } else {
            do { sub = try make() } catch { failed = "This alarm could not be changed here: \(error)"; return }
        }
        working = true; failed = nil
        Task {
            let e = await model.send(sub)
            working = false
            failed = e?.words
            pending = e == .notKnown ? (what, sub) : nil
            if e == nil, close { dismiss() }
        }
    }
}

/// New alarm, or every part of one the iPhone can change.
struct Editor: View {
    @EnvironmentObject var model: Model
    @Environment(\.dismiss) private var dismiss
    let base: Rec?
    @State private var draft: Draft
    @State private var original: Draft
    @State private var working = false
    @State private var failed: String?
    @State private var stale = false
    @State private var askClose = false
    private let alarm: Alarm?
    private let zone: TimeZone
    // One id per form, so pressing Save again after a lost answer can't make a second alarm. A save
    // whose answer got lost is sent again exactly as it was, or not at all if the form has changed.
    @State private var newID = UUID().uuidString.lowercased()
    @State private var pending: (draft: Draft, sub: Model.Submission)?
    /// Content whose time passed before it was saved: it has to be changed first.
    @State private var refused: Draft?

    init(base: Rec?) {
        self.base = base
        let a = base.flatMap { try? Payload.decode($0.text) }
        alarm = a
        zone = a?.schedule.zone ?? .current
        var d = a.map(Draft.init) ?? Draft(now: Int(Date().timeIntervalSince1970), zone: .current)
        #if DEBUG
        if a == nil, let m = ProcessInfo.processInfo.environment["RINGWISE_DRAFT_MIN"].flatMap({ Int($0) }) { // test: a form a minute ahead
            let t = Int(Date().timeIntervalSince1970) + m * 60 + TimeZone.current.secondsFromGMT(); d.start = Day(t / 86_400); d.time = t % 86_400 / 60 * 60
        }
        #endif
        _draft = State(initialValue: d); _original = State(initialValue: d)
    }

    private var now: Int { Int(Date().timeIntervalSince1970) }
    private var zoneID: String { alarm?.schedule.zoneID ?? TimeZone.current.identifier }
    private var excluded: Set<Day> { alarm?.schedule.excluded ?? [] }
    private var onlyName: Bool { var d = draft; d.label = original.label; return d == original && base != nil }
    private var problem: String? { onlyName ? nil : draft.problem(zone: zone, zoneID: zoneID, now: now, excluded: excluded) }
    private var next: [Int] { (try? Payload.schedule(O(draft.schedule(now: now, zone: zone, zoneID: zoneID, excluded: excluded))))?.upcoming(after: now, limit: 3) ?? [] }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Name", text: $draft.label, axis: .vertical).accessibilityIdentifier("name")
                    DatePicker(draft.kind == .hourly || draft.kind == .interval ? "First time" : "Time", selection: time($draft.time), displayedComponents: .hourAndMinute).environment(\.timeZone, utc).environment(\.locale, Clock.locale).accessibilityIdentifier("time")
                }
                Section("Repeats") {
                    Picker("Repeat", selection: $draft.kind) { ForEach(Draft.Kind.allCases) { Text($0.title).tag($0) } }.accessibilityIdentifier("kind")
                    rule
                }
                if draft.kind != .once {
                    Section("From and until") {
                        DatePicker("Starts", selection: day($draft.start), displayedComponents: .date).environment(\.timeZone, utc)
                        Picker("Ends", selection: $draft.end) { Text("Never").tag(Draft.End.never); Text("On a date").tag(Draft.End.onDate); Text("After a number of rings").tag(Draft.End.count) }.accessibilityIdentifier("end")
                        if draft.end == .onDate { DatePicker("Last day", selection: day($draft.endDate), displayedComponents: .date).environment(\.timeZone, utc) }
                        if draft.end == .count { number("Rings", $draft.count, 1...9999) }
                    }
                }
                Section {
                    if let p = problem { Text(p).foregroundStyle(.orange).accessibilityIdentifier("why") }
                    else { ForEach(Array(next.enumerated()), id: \.offset) { i, t in LabeledContent(i == 0 ? "Next" : "Then", value: Home.moment(t)).accessibilityIdentifier("next\(i)") } }
                    if zone.secondsFromGMT() != TimeZone.current.secondsFromGMT() { Text("Times are in \(zoneID).").font(.footnote).foregroundStyle(.secondary) }
                    if let a = alarm, !a.steps.isEmpty { Text("Its \(a.steps.count) rotating steps stay as they are; change them on the Pixel.").font(.footnote).foregroundStyle(.secondary) }
                    if !excluded.isEmpty { Text("\(excluded.count) left-out dates stay left out.").font(.footnote).foregroundStyle(.secondary) }
                }
                if let f = failed { Section { Text(f).foregroundStyle(.orange).accessibilityIdentifier("failed") } }
            }
            .disabled(working)
            .scrollDismissesKeyboard(.immediately)
            .scrollContentBackground(.hidden).background(Sky().ignoresSafeArea())
            .navigationTitle(base == nil ? "New alarm" : "Edit alarm").toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Cancel") { if draft != original { askClose = true } else { dismiss() } }.disabled(working) }
                ToolbarItem(placement: .topBarTrailing) {
                    if working { ProgressView() } else { Button("Save") { save() }.disabled(problem != nil || stale || refused.map { $0.sameSchedule(draft) } ?? false || (base != nil && draft == original)).accessibilityIdentifier("save") }
                }
            }
            .interactiveDismissDisabled(working || draft != original)
            .confirmationDialog("Throw away your changes?", isPresented: $askClose, titleVisibility: .visible) { Button("Throw away", role: .destructive) { dismiss() }; Button("Keep editing", role: .cancel) {} }
        }
    }

    @ViewBuilder private var rule: some View {
        switch draft.kind {
        case .once:
            DatePicker("Date", selection: day($draft.start), displayedComponents: .date).environment(\.timeZone, utc)
        case .daily: number(draft.every == 1 ? "Every day" : "Every \(draft.every) days", $draft.every, 1...365)
        case .weekly:
            Days(days: $draft.days)
            number(draft.every == 1 ? "Every week" : "Every \(draft.every) weeks", $draft.every, 1...52)
        case .monthly:
            Picker("On", selection: $draft.byWeekday) { Text("Days of the month").tag(false); Text("A weekday").tag(true) }.pickerStyle(.segmented)
            if draft.byWeekday {
                Picker("Which", selection: $draft.ordinal) { ForEach([1, 2, 3, 4, 5, -1], id: \.self) { Text($0 == -1 ? "Last" : Words.ordinals[$0].capitalized).tag($0) } }
                Picker("Weekday", selection: $draft.weekday) { ForEach(1...7, id: \.self) { Text(Words.longDays[$0 - 1]).tag($0) } }
                Stepper(value: $draft.shift, in: -6...6) { Text(draft.shift == 0 ? "That day" : "\(abs(draft.shift)) day\(abs(draft.shift) == 1 ? "" : "s") \(draft.shift > 0 ? "after" : "before")") }
            } else { MonthDays(days: $draft.monthDays); short }
            number(draft.every == 1 ? "Every month" : "Every \(draft.every) months", $draft.every, 1...60)
        case .yearly:
            Picker("Month", selection: $draft.month) { ForEach(1...12, id: \.self) { Text(Words.months[$0 - 1]).tag($0) } }
            MonthDays(days: $draft.monthDays); short
            number(draft.every == 1 ? "Every year" : "Every \(draft.every) years", $draft.every, 1...50)
        case .dates:
            ForEach(draft.dates.sorted(), id: \.self) { d in
                HStack { Text(Words.date(d)); Spacer(); Button("Remove", systemImage: "minus.circle.fill") { draft.dates.remove(d) }.labelStyle(.iconOnly).foregroundStyle(.red) }.buttonStyle(.borderless)
            }
            AddDate(dates: $draft.dates)
        case .hourly:
            DatePicker("Last time", selection: time($draft.until), displayedComponents: .hourAndMinute).environment(\.timeZone, utc).environment(\.locale, Clock.locale)
            number(draft.every == 1 ? "Every hour" : "Every \(draft.every) hours", $draft.every, 1...24)
            Days(days: $draft.days)
        case .interval: number("Every \(draft.minutes) minutes", $draft.minutes, 1...10_080)
        case .onOff:
            number(draft.on == 1 ? "1 day on" : "\(draft.on) days on", $draft.on, 1...365)
            number(draft.off == 1 ? "1 day off" : "\(draft.off) days off", $draft.off, 1...365)
        }
    }
    @ViewBuilder private var short: some View {
        if draft.monthDays.contains(where: { $0 > 28 }) {
            Picker("In shorter months", selection: $draft.overflow) { Text("Last day").tag(Overflow.clamp); Text("Leave out").tag(Overflow.skip) }
        }
    }
    private func number(_ title: String, _ value: Binding<Int>, _ range: ClosedRange<Int>) -> some View {
        Stepper(value: value, in: range) {
            HStack {
                Text(title); Spacer()
                TextField("", value: Binding(get: { value.wrappedValue }, set: { value.wrappedValue = min(max($0, range.lowerBound), range.upperBound) }), format: .number.grouping(.never)).keyboardType(.numberPad).multilineTextAlignment(.trailing).frame(width: 64)
            }
        }
    }
    // Dates and times are shown as plain wall clock, so the pickers work in UTC.
    private var utc: TimeZone { TimeZone(secondsFromGMT: 0)! }
    private func time(_ b: Binding<Int>) -> Binding<Date> { Binding(get: { Date(timeIntervalSince1970: TimeInterval(b.wrappedValue)) }, set: { b.wrappedValue = ((Int($0.timeIntervalSince1970) % 86_400) + 86_400) % 86_400 / 60 * 60 }) }
    private func day(_ b: Binding<Day>) -> Binding<Date> { Binding(get: { Date(timeIntervalSince1970: TimeInterval(b.wrappedValue.n * 86_400)) }, set: { b.wrappedValue = localDay(Int($0.timeIntervalSince1970), utc) }) }

    private func save() {
        guard !working else { return }
        working = true; failed = nil
        let d = draft, sub: Model.Submission
        // A save of this very schedule whose answer got lost and whose time has passed since is only
        // looked up, never sent again and never moved to another day unasked, whatever its name is now.
        let look = !onlyName && pending.map { $0.draft.sameSchedule(d) && $0.sub.text.flatMap { try? Payload.decode($0) }?.schedule.next(after: now) == nil } ?? false
        let renamed = look && pending?.draft != d
        if let p = pending, look || p.draft == d { sub = p.sub } else {
            do { sub = try base.map { try model.change($0, draft: d) } ?? model.creation(d, id: newID) } catch { working = false; failed = "This can’t be saved: \(error)"; return }
        }
        Task {
            let e = await model.send(sub, onlyLook: look)
            if e == .timePassed { refused = d }
            if !(look && e == .notKnown) { pending = e == .notKnown ? (d, sub) : nil }
            working = false
            if e == nil, renamed { failed = "Your first save had arrived, under its earlier name. Open the alarm in the list to rename it."; stale = true; return }
            guard let e else { dismiss(); return }
            failed = e.words
            if e == .changedElsewhere { stale = true } // this form is about an older one
        }
    }
}

struct Days: View {
    @Binding var days: Set<Int>
    var body: some View {
        HStack(spacing: 4) {
            ForEach(1...7, id: \.self) { d in
                Button { if days.contains(d) { days.remove(d) } else { days.insert(d) } } label: {
                    Text(Words.shortDays[d - 1]).font(.footnote.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.6).frame(maxWidth: .infinity, minHeight: 38)
                        .background(days.contains(d) ? Color.orange : .white.opacity(0.1), in: .rect(cornerRadius: 10))
                }.buttonStyle(.plain).accessibilityLabel(Words.longDays[d - 1]).accessibilityAddTraits(days.contains(d) ? .isSelected : [])
            }
        }
    }
}
struct MonthDays: View {
    @Binding var days: Set<Int>
    var body: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 7), spacing: 4) {
            ForEach(1...31, id: \.self) { d in
                Button { if days.contains(d) { days.remove(d) } else { days.insert(d) } } label: {
                    Text("\(d)").font(.callout.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 36).background(days.contains(d) ? Color.orange : .white.opacity(0.1), in: .rect(cornerRadius: 9))
                }.buttonStyle(.plain).accessibilityAddTraits(days.contains(d) ? .isSelected : [])
            }
        }
    }
}
struct AddDate: View {
    @Binding var dates: Set<Day>
    @State private var pick = Date()
    var body: some View {
        HStack {
            DatePicker("Date", selection: $pick, displayedComponents: .date).labelsHidden()
            Spacer()
            Button("Add") { dates.insert(localDay(Int(pick.timeIntervalSince1970), .current)) }.buttonStyle(.borderedProminent).tint(.orange)
        }.buttonStyle(.borderless)
    }
}

/// Whether this iPhone rings, and how it snoozes.
struct RingSettings: View {
    @EnvironmentObject var model: Model
    @EnvironmentObject var ringer: Ringer
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var working = false
    @State private var failed: String?
    @State private var others: [String] = []
    @State private var askOn = false
    @State private var askOff = false
    @State private var askClean = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle(isOn: Binding(get: { ringer.saved.on }, set: { if $0 { start() } else { askOff = true } })) { Text("Ring on this iPhone").font(.headline) }.disabled(working).accessibilityIdentifier("ringswitch")
                    if working { HStack { ProgressView(); Text("One moment…") } }
                    if let f = failed { Text(f).foregroundStyle(.orange).accessibilityIdentifier("failed") }
                    if ringer.saved.on {
                        let w = Home.ringWords(ringer)
                        Text(w.title).foregroundStyle(w.good ? .green : .orange)
                        if let d = w.detail { Text(d).foregroundStyle(.secondary) }
                        LabeledContent("Set in iOS", value: "\(ringer.setCount)").accessibilityIdentifier("setcount")
                        if ringer.permission != .authorized { Button("Open Settings") { if let u = URL(string: UIApplication.openSettingsURLString) { openURL(u) } } }
                    }
                    if let p = ringer.problem { Text(p).foregroundStyle(.orange) }
                } footer: { Text("Rings with Ringwise closed. Other phones keep ringing until you switch them off there.") }
                Section {
                    Picker("Snooze", selection: Binding(get: { ringer.saved.snooze }, set: { m in Task { await model.setSnooze(m) } })) { ForEach([5, 10, 15, 20, 30, 60], id: \.self) { Text("\($0) min").tag($0) } }.accessibilityIdentifier("snooze")
                } footer: { Text("The Snooze button on the ringing screen. For another length, press Stop and choose it here in Ringwise.") }
                if let c = model.coverage, !ringer.saved.on {
                    Section("If this iPhone rang") {
                        Text(Home.coverageHeadline(c)).font(.headline).accessibilityIdentifier("coverage")
                        Text(Home.coverageDetail(c)).foregroundStyle(.secondary).accessibilityIdentifier("coverage-detail")
                    }
                } else if model.coverage == nil, !ringer.saved.on, model.readAt != nil {
                    Section("If this iPhone rang") { Text("Not worked out: not every alarm could be read.").accessibilityIdentifier("coverage") }
                }
                if !ringer.others.isEmpty {
                    Section {
                        Text("\(ringer.others.count) alarms here were set by another copy of Ringwise. They ring too.").foregroundStyle(.orange).accessibilityIdentifier("others")
                        Button("Remove them", role: .destructive) { askClean = true }.accessibilityIdentifier("clean")
                    }
                }
                if ringer.strangers > 0 { Section { Text("\(ringer.strangers) alarms here are another app’s. Ringwise leaves them alone.").foregroundStyle(.secondary).accessibilityIdentifier("strangers") } }
            }
            .scrollContentBackground(.hidden).background(Sky().ignoresSafeArea())
            .navigationTitle("Ringing").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() }.accessibilityIdentifier("done") } }
            .alert("Ring on this iPhone too?", isPresented: $askOn) {
                Button("Ring here too") { go() }
                Button("Cancel", role: .cancel) {}
            } message: { Text("\(others.joined(separator: ", ")) \(others.count == 1 ? "rings" : "ring") as well, so you will hear both until you switch the other off.") }
            .alert("Stop ringing on this iPhone?", isPresented: $askOff) {
                Button("Stop ringing", role: .destructive) { working = true; Task { await model.stopRinging(); working = false } }
                Button("Cancel", role: .cancel) {}
            } message: { Text("Every alarm set here is removed, also “ring again”. Skips and moves stay: they are shared with your other phones.") }
            .alert("Remove \(ringer.others.count) alarms?", isPresented: $askClean) {
                Button("Remove", role: .destructive) { ringer.removeOthers() }
                Button("Cancel", role: .cancel) {}
            } message: { Text("Only do this if you deleted another copy of Ringwise and its alarms still ring.") }
        }
    }
    private func start() {
        guard !working else { return }
        working = true; failed = nil
        Task {
            do {
                others = try await model.ringingPhones()
                if others.isEmpty { failed = await model.startRinging() } else { askOn = true }
            } catch { failed = "Ringing stayed off: \((error as? CloudError)?.words ?? "\(error)")" }
            working = false
        }
    }
    private func go() { working = true; Task { failed = await model.startRinging(); working = false } }
}

extension Home {
    static func coverageHeadline(_ c: Coverage) -> String {
        if c.tooManyRepeating { return "Too many repeating alarms for \(Ringer.slots) slots" }
        if let x = c.firstLeftOut { return "Open Ringwise before \(moment(x.at))" }
        return "Everything fits, no refill needed"
    }
    static func coverageDetail(_ c: Coverage) -> String {
        let used = "\(c.repeatingSlots) repeat by themselves, \(c.datedSlots) single dates."
        if let x = c.firstLeftOut { return "First ring that wouldn’t fit: \(x.label). Every ring before it would be set. \(used)" }
        return used
    }
}
