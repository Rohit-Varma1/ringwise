import SwiftUI

struct Row: Identifiable, Sendable {
    var alarm: Alarm
    var next: Int?
    /// The next ring after that one.
    var afterNext: Int?
    /// The first skipped ring still ahead (any time: before or after `next`). Shown in the Skipped
    /// section, never as the tile's time.
    var skipped: Int?
    /// `next` is a moved ring: its normal time.
    var movedFrom: Int?
    /// The skipped ring had been moved to this time (Undo brings it back).
    var skippedMoved: Int?
    var line: String
    /// The skip or move of the next ring has not reached the cloud yet: the other phones don't know it.
    var pending = false
    var id: String { alarm.id }
}
/// One skipped ring still ahead, in the Skipped section: Undo brings back exactly this one.
struct SkippedRing: Identifiable, Sendable {
    var alarm: Alarm
    /// Its normal time (the ring's key on every phone).
    var normal: Int
    /// It had been moved to this time; Undo brings that back.
    var moved: Int?
    /// The alarm's next real ring.
    var next: Int?
    var pending = false
    /// When it would have rung.
    var at: Int { moved ?? normal }
    var id: String { "\(alarm.id)-\(normal)" }
}
struct Recent: Identifiable, Sendable { var alarm: Alarm; var at: Int; var id: String { "\(alarm.id)-\(at)" } }

@MainActor
final class Model: ObservableObject {
    @Published var email: String?
    @Published var rows: [Row] = []
    @Published var off: [Row] = []
    @Published var over: [Row] = []
    /// On, with no ring ahead other than skipped ones (a skipped one-off): only in the Skipped section.
    @Published var parked: [Row] = []
    /// Every skipped ring still ahead, soonest first.
    @Published var skippedRings: [SkippedRing] = []
    @Published var recent: [Recent] = []
    @Published var coverage: Coverage?
    @Published var readAt: Date?
    @Published var unreadable = 0
    @Published var busy = false
    @Published var signingIn = false
    @Published var problem: String?
    @Published var needsSignIn = false
    @Published var onlyInMemory = false
    @Published var notice: String?
    /// What the Pixel is ringing or has snoozed now (shown only; snoozes stay on the Pixel).
    @Published var onPixel: [PixelRing] = []
    @Published var pixelName = "Pixel"
    private var pixelRings: [PixelRing] = []
    /// When the "On your Pixel now" rows change by themselves (a snooze ends).
    private(set) var pixelChangesAt: Int?
    /// A second look at the Pixel's state shortly after a snooze ended (it reports a new ring a moment later).
    private(set) var pixelRecheckAt: Int?
    func pixelChanged() async {
        await show(); await refresh()
        pixelRecheckAt = Int(Date().timeIntervalSince1970) + 20
    }
    func pixelRecheck() async { pixelRecheckAt = nil; await refresh() }
    let auth = Auth()
    let ringer = Ringer()
    private var list: Reader.List?
    private var reading: Task<Bool, Never>?
    private var readNumber = 0
    /// Counts versions of the list, so a slower working-out of an older one is dropped.
    private var stamp = 0

    private static let file: URL = {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("last-list.json")
    }()
    private static let bookFile: URL = file.deletingLastPathComponent().appendingPathComponent("ring-changes.json")
    /// The last alarm list read together with its skips and moves. While a newer list waits for its
    /// changes (`listAheadOfChanges`), iOS is handed this one, so a tap here (Skip, Move) still
    /// reaches iOS at once.
    private static let completeFile: URL = file.deletingLastPathComponent().appendingPathComponent("complete-list.json")
    private var completeList: Reader.List?
    /// Counts freshly read lists: a changes read that began before the latest one doesn't complete it.
    private var listNumber = 0
    /// Skips and moves from every phone, and this iPhone's own still on their way.
    private var book = ChangeBook()
    private var changeSyncing = false
    private var changeAgain = false
    /// Each ask to sync the changes is numbered; `changesReadFor` is the last ask a successful read of
    /// the cloud's changes began after, so a caller knows whether its own ask was answered.
    private var changeAsks = 0
    private var changesReadFor = 0
    /// The saved list was read after the last successful read of the skips and moves: it is drawn,
    /// but iOS isn't handed it until they are read too (it could hold a ring another phone skipped).
    /// Kept across restarts.
    private var listAheadOfChanges: Bool {
        get { UserDefaults.standard.bool(forKey: "listAheadOfChanges") }
        set { UserDefaults.standard.set(newValue, forKey: "listAheadOfChanges") }
    }

    init() {
        email = auth.session?.email
        // Signed out by Rohit: ringing was switched off with it. A sign-in iOS lost: what was set keeps ringing.
        let owner = auth.session?.uid ?? (ringer.saved.on ? ringer.saved.uid : nil)
        if let owner, let d = try? Data(contentsOf: Model.file), let l = try? JSONDecoder().decode(Reader.List.self, from: d), l.uid == owner { list = l }
        else { try? FileManager.default.removeItem(at: Model.file); listAheadOfChanges = false }
        if let owner, let d = try? Data(contentsOf: Model.completeFile), let l = try? JSONDecoder().decode(Reader.List.self, from: d), l.uid == owner { completeList = l }
        else { try? FileManager.default.removeItem(at: Model.completeFile) }
        if let owner, let d = try? Data(contentsOf: Model.bookFile), let b = try? JSONDecoder().decode(ChangeBook.self, from: d), b.uid == owner { book = b }
        else { try? FileManager.default.removeItem(at: Model.bookFile) }
        if let uid = auth.session?.uid, ringer.saved.on, uid != ringer.saved.uid { Task { await ringer.turnOff() } } // another account's alarms never ring
        ringer.settled = { [weak self] in Task { await self?.show() } }
        // The saved list is drawn at once, but iOS is only handed rings after a read (refresh).
        Task { await show(reconcile: false) }
    }

    // ---------- sign-in ----------
    func signIn() async {
        guard !signingIn else { return }
        signingIn = true; problem = nil
        defer { signingIn = false }
        do {
            try await auth.signIn()
            if ringer.saved.on, auth.session?.uid != ringer.saved.uid { await ringer.turnOff() }
            if list?.uid != auth.session?.uid { forget() }
            needsSignIn = false; email = auth.session?.email; onlyInMemory = auth.keptOnlyInMemory
            await refresh()
        } catch CloudError.cancelled {} catch { problem = (error as? CloudError)?.words ?? "\(error)" }
    }

    func signOut() async {
        readNumber += 1
        reading?.cancel(); reading = nil; busy = false
        let silent = await ringer.turnOff()
        if ringer.saved.tellOff { try? await tellOff() } // while still signed in
        ringer.told()
        let removed = auth.signOut()
        forget()
        email = nil; needsSignIn = false; onlyInMemory = false
        problem = !silent ? ringer.problem : removed ? nil : "Signed out here, but iOS would not remove the saved sign-in."
    }

    private func forget() {
        list = nil; stamp += 1; rows = []; off = []; over = []; parked = []; skippedRings = []; recent = []; coverage = nil; readAt = nil; unreadable = 0
        listAheadOfChanges = false
        try? FileManager.default.removeItem(at: Model.file)
        book = ChangeBook(); try? FileManager.default.removeItem(at: Model.bookFile)
        pixelRings = []; onPixel = []
        completeList = nil; try? FileManager.default.removeItem(at: Model.completeFile)
    }

    // ---------- reading ----------
    /// The newest read wins; an older one still running is dropped. Always ends by handing iOS the
    /// rings: freshly read ones, or the saved ones when the cloud can't be read (an offline iPhone keeps
    /// ringing what it had). True: both the alarms and the skips and moves were read from the cloud now.
    @discardableResult func refresh() async -> Bool {
        guard auth.session != nil else { await show(); return false }
        // One read at a time: a read already running finishes first (two overlapping reads could hand
        // iOS an older alarm list with newer skips and moves, then the newer one).
        while let running = reading { _ = await running.value; if reading == running { reading = nil } }
        guard auth.session != nil else { await show(); return false }
        readNumber += 1
        let mine = readNumber
        busy = true
        let task = Task { () -> Bool in
            var read = false
            do {
                var l = try await Reader.read(auth)
                guard mine == readNumber else { return false }
                // A record that can't be read now keeps its last good copy, so its rings stay.
                for r in list?.records ?? [] where l.unreadable.contains(r.id) { l.records.append(r) }
                problem = nil; needsSignIn = false
                // Written down before the list is kept: until its skips and moves are read too, iOS
                // isn't handed it (even after a restart).
                listAheadOfChanges = true
                listNumber += 1
                keep(l)
                // Skips and moves first, so iOS is never handed a ring another phone skipped.
                read = await syncChanges()
                // The Pixel's snoozes and rings, to show; a failed read keeps the last one.
                // A read that finds no state clears it; a failed read keeps the last one.
                do {
                    let p = try await Store.pixelNow(auth)
                    if mine == readNumber { if let p { pixelName = p.device; pixelRings = p.rings } else { pixelRings = [] } }
                } catch {}
                // A newer read begun meanwhile clears it after its own changes read.
                if read, mine == readNumber { listAheadOfChanges = false; keepComplete() }
                await show()
                if ringer.saved.tellOff { try? await tellOff() }
            } catch {
                guard mine == readNumber else { return false }
                let e = error as? CloudError ?? .said("\(error)")
                if e == .signInAgain { needsSignIn = true }
                if e != .cancelled { problem = e.words }
                await show()
            }
            if mine == readNumber { busy = false }
            return read
        }
        reading = task
        let read = await task.value
        if reading == task { reading = nil }
        return read
    }

    /// Works out next rings away from the screen, then (`reconcile`) makes iOS hold them. Without
    /// `reconcile` only the list is drawn: at launch and on opening, before a fresh read.
    func show(reconcile: Bool = true) async {
        guard let current = list else { return }
        // While a newer list waits for its skips and moves, the card and iOS both go by the last
        // complete list (with every change known now, a tap here included), so they never disagree.
        let pairing = listAheadOfChanges && completeList?.uid == current.uid
        let l = pairing ? completeList! : current
        ringer.noteRungNow()
        let now = Int(Date().timeIntervalSince1970), skips = ringer.saved.skips, ringsHere = ringer.saved.on, since = ringer.saved.since ?? 0, mine = stamp, b = book
        let rang = Set(ringer.saved.rang.keys)
        let made = await Task.detached { () -> (rows: [Row], off: [Row], over: [Row], parked: [Row], skipped: [SkippedRing], recent: [Recent], all: [Alarm], bad: Int, coverage: Coverage, view: ChangeView) in
            var on: [Row] = [], off: [Row] = [], over: [Row] = [], parked: [Row] = [], skippedRings: [SkippedRing] = [], recent: [Recent] = [], all: [Alarm] = [], bad = Set(l.unreadable).count
            for r in l.records { do { all.append(try Payload.decode(r.text)) } catch { bad += 1 } }
            if pairing {
                // A change made on a newer version whose rings are the same (a rename, a rotation's
                // next step) still applies to the older list. One whose schedule changed waits for it:
                // its "back to normal" belongs to the new times, and the older move still counts.
                all = ChangeBook.paired(all, newer: current.records.compactMap { try? Payload.decode($0.text) }, now: now)
            }
            let view = b.view(all)
            let rung = Rung.normals(rang)
            for a in all {
                let quiet = Set(skips.filter { $0.alarmID == a.id && $0.revision == a.revision }.map(\.at))
                // A ring this iPhone already rang early isn't offered again as a fallback; another
                // phone's moved time still ahead stays visible.
                let ahead = a.enabled ? view.rings(a, after: now, limit: 2, without: quiet, noFallback: rung[a.id] ?? []) : []
                // Every skip still to come: shared ones by when they would have rung (8:00 moved to 9:30
                // and skipped is still undoable at 8:15), and one made here before skips were shared.
                let plain = quiet.isEmpty || !a.enabled ? nil : a.schedule.next(after: now).flatMap { quiet.contains($0) ? $0 : nil }
                var skips = a.enabled ? view.skips(a.id, after: now) : []
                if let p = plain, !skips.contains(where: { $0.normal == p }) { skips.append((normal: p, moved: nil)) }
                skips.sort { ($0.moved ?? $0.normal, $0.normal) < ($1.moved ?? $1.normal, $1.normal) }
                let first = ahead.first
                let skipped = skips.first
                // The tile shows the next real ring only; Skip, Move and the pending note are about it.
                let row = Row(alarm: a, next: first?.at, afterNext: ahead.count > 1 ? ahead[1].at : nil, skipped: skipped?.normal,
                              movedFrom: first.flatMap { $0.at != $0.normal ? $0.normal : nil }, skippedMoved: skipped?.moved,
                              line: Words.schedule(a.schedule, today: localDay(now, a.schedule.zone)),
                              pending: first.flatMap { b.entries[RingChange.key(a.id, $0.normal)]?.pending } ?? false)
                for s in skips {
                    skippedRings.append(SkippedRing(alarm: a, normal: s.normal, moved: s.moved, next: first?.at, pending: b.entries[RingChange.key(a.id, s.normal)]?.pending ?? false))
                }
                if !a.enabled { off.append(row) } else if row.next != nil { on.append(row) } else if row.skipped != nil { parked.append(row) } else { over.append(row) }
                if ringsHere, a.enabled {
                    let from = max(now - 7200, a.updatedAt, since), q = quiet.union(view.quiet(a.id))
                    for at in a.schedule.rings(after: from, through: now) where !q.contains(at) { recent.append(Recent(alarm: a, at: at)) }
                    for m in (view.moved[a.id] ?? [:]).values where m > from && m <= now { recent.append(Recent(alarm: a, at: m)) }
                }
            }
            on.sort { ($0.next ?? 0, $0.id) < ($1.next ?? 0, $1.id) }
            // A skipped moved ring counts at its moved time (when it would have rung).
            skippedRings.sort { ($0.at, $0.alarm.id) < ($1.at, $1.alarm.id) }
            off.sort { $0.alarm.label.localizedCaseInsensitiveCompare($1.alarm.label) == .orderedAscending }
            over.sort { $0.alarm.label.localizedCaseInsensitiveCompare($1.alarm.label) == .orderedAscending }
            recent.sort { $0.at > $1.at }
            return (on, off, over, parked, skippedRings, recent, all, bad, Coverage.estimate(all, now: now, phone: .current, slots: Ringer.slots, skips: skips, changes: view, rang: rang), view)
        }.value
        guard mine == stamp, list?.uid == l.uid else { return }
        // Skips made here before they were shared become shared ones, once. Their tap time is unknown,
        // so any decision another phone made about the same ring wins over them.
        let old = ringer.oldSkips
        if !old.isEmpty {
            let nowMs = Int(Date().timeIntervalSince1970 * 1000)
            for k in old where k.at > now && book.entries[RingChange.key(k.alarmID, k.at)] == nil {
                if let a = made.all.first(where: { $0.id == k.alarmID && $0.revision == k.revision }) { book.record(a, at: k.at, kind: .skip, moved: nil, device: Ringer.deviceID, nowMs: nowMs, madeAt: 1) }
            }
            if keepBook() { ringer.clearOldSkips() }
            await show(reconcile: reconcile); Task { await syncChanges() }; return
        }
        (rows, off, over, parked, skippedRings, recent, unreadable) = (made.rows, made.off, made.over, made.parked, made.skipped, made.recent, made.bad)
        let labels = Dictionary(made.all.map { ($0.id, $0.label) }, uniquingKeysWith: { a, _ in a })
        // The Pixel's own title (a rotation's step that rang); the alarm's name only if it sent none.
        onPixel = PixelNow.current(pixelRings, now: now).map { r in var x = r; if r.title.isEmpty || r.title == "Alarm", let t = labels[r.alarmID] { x.title = t }; return x }
        pixelChangesAt = PixelNow.nextChange(pixelRings, now: now)
        coverage = l.unreadable.isEmpty && made.bad == 0 ? made.coverage : nil
        readAt = l.readAt
        // A list read without the skips and moves that go with it is drawn, but never handed to iOS:
        // iOS keeps what it got from the last complete pair.
        guard reconcile else { return }
        // A newer list without its changes and no complete one yet: iOS keeps what it holds.
        if listAheadOfChanges && !pairing { return }
        ringer.changes = made.view
        await ringer.reconcile(made.all)
    }
    /// When the list next changes by itself: a ring or a skipped ring passes.
    var passesAt: Int? { (rows.compactMap(\.next) + skippedRings.map(\.at)).min() }
    var total: Int { rows.count + off.count + over.count + parked.count + (list.map { l in Set(l.unreadable).subtracting(l.records.map(\.id)).count } ?? 0) }

    // ---------- ringing ----------
    /// The other phones that ring, by name.
    func ringingPhones() async throws -> [String] { try await Store.phones(auth).filter { $0.rings && $0.id != Ringer.deviceID }.map(\.name) }

    /// nil: it rings from now on. Otherwise why not.
    func startRinging() async -> String? {
        guard let uid = auth.session?.uid else { return CloudError.signInAgain.words }
        guard list != nil else { return "Your alarms have not been read yet." }
        guard await ringer.ask() else { return "Alarms are not allowed for this app. Allow them in Settings (inside LiveContainer: for LiveContainer), then try again." }
        // Never armed from a saved copy: the alarms and every phone's skips and moves are read first.
        guard await refresh(), auth.session?.uid == uid, list?.uid == uid else {
            return "Ringing stayed off: your alarms and skips could not be read. Check the connection and try again."
        }
        do { try await Store.setRings(auth, deviceID: Ringer.deviceID, name: "iPhone (Ringwise)", on: true) }
        catch { return "Ringing stayed off: \((error as? CloudError)?.words ?? "\(error)")" }
        guard auth.session?.uid == uid else { return CloudError.signInAgain.words }
        guard ringer.turnOn(uid: uid) else { return ringer.problem }
        await show()
        return nil
    }
    func stopRinging() async {
        await ringer.turnOff()
        // A moved time kept only because this iPhone held it in iOS goes with the ringing: the silent
        // card shows the shared schedule, and switching ringing on again never arms the old time.
        if book.dropKept() { keepBook() }
        await show()
        do { try await tellOff() } catch { notice = "This iPhone is silent. The cloud will be told when there is a connection, so the Pixel may still say it rings." }
    }
    private func tellOff() async throws {
        guard ringer.saved.tellOff, !ringer.saved.on else { return }
        try await Store.setRings(auth, deviceID: Ringer.deviceID, name: "iPhone (Ringwise)", on: false)
        if !ringer.saved.on { ringer.told() }
    }
    func setSnooze(_ m: Int) async { ringer.setSnooze(m); await show() }
    /// Skips the next ring here and on the other phones (a moved one keeps its moved time for Undo,
    /// as the book has it: the row may have been drawn before a move just made).
    /// The skipped ring as the list now shows it (for the tile's Undo), if it is there.
    @discardableResult func skip(_ r: Row) async -> SkippedRing? {
        guard let n = r.next else { return nil }
        let normal = r.movedFrom ?? n
        book.skip(r.alarm, normal: normal, device: Ringer.deviceID, nowMs: Int(Date().timeIntervalSince1970 * 1000))
        keepBook(); await show(); Task { await syncChanges() }
        return skippedRings.first { $0.alarm.id == r.alarm.id && $0.normal == normal }
    }
    /// Undo of the alarm's first skipped ring (the detail sheet's).
    func unskip(_ r: Row) async {
        guard let s = r.skipped else { return }
        await unskip(r.alarm, normal: s)
    }
    /// Undo of exactly this skipped ring, here and on the other phones.
    func unskip(_ s: SkippedRing) async { await unskip(s.alarm, normal: s.normal) }
    private func unskip(_ a: Alarm, normal: Int) async {
        ringer.unskip(a, at: normal)
        if book.unskip(a, normal: normal, device: Ringer.deviceID, nowMs: Int(Date().timeIntervalSince1970 * 1000)) { keepBook() }
        await show(); Task { await syncChanges() }
    }
    /// Moves the next ring by `minutes` from its current time, here and on the other phones, by the
    /// Pixel's rules. nil: moved. Otherwise why not, in the Pixel's words. Back on its normal time is
    /// the same as Normal time. It moves the next real ring; a skipped one keeps its own Undo.
    func move(_ r: Row, minutes: Int) async -> String? {
        guard let current = r.next else { return "This alarm has no ring ahead." }
        let normal = r.movedFrom ?? current
        switch ChangeBook.moveTarget(r.alarm, normal: normal, current: current, minutes: minutes, now: Int(Date().timeIntervalSince1970)) {
        case .failure(let why): return why.words
        case .success(let target):
            book.record(r.alarm, at: normal, kind: target == normal ? .normal : .move, moved: target == normal ? nil : target,
                        device: Ringer.deviceID, nowMs: Int(Date().timeIntervalSince1970 * 1000))
            keepBook(); await show(); Task { await syncChanges() }
            return nil
        }
    }
    /// A moved ring back on its normal time, here and on the other phones. Refused once the normal
    /// time is within 30 s of now: the ring would then not ring anywhere.
    func restore(_ r: Row) async -> String? {
        guard let normal = r.movedFrom else { return nil }
        if normal <= Int(Date().timeIntervalSince1970) + ChangeBook.moveLead { return MoveRefusal.tooClose.words }
        book.record(r.alarm, at: normal, kind: .normal, moved: nil, device: Ringer.deviceID, nowMs: Int(Date().timeIntervalSince1970 * 1000))
        keepBook(); await show(); Task { await syncChanges() }
        return nil
    }

    /// Brings this iPhone's skips and moves and the cloud's together: newer versions from other
    /// phones replace what it knew, its own taps go out on top of the version it saw (the later tap
    /// wins when two phones changed the same ring), and changes two days past their ring are forgotten.
    /// True when the cloud's changes were read (and taken in) after this was asked. A sync already
    /// running is waited for: it reads once more for this ask.
    @discardableResult func syncChanges() async -> Bool {
        guard let uid = auth.session?.uid else { return false }
        changeAsks += 1
        let ask = changeAsks
        if changeSyncing {
            changeAgain = true
            while changeSyncing { try? await Task.sleep(for: .milliseconds(50)) }
            return changesReadFor >= ask
        }
        changeSyncing = true
        await syncChangesNow(uid)
        changeSyncing = false
        return changesReadFor >= ask
    }
    private func syncChangesNow(_ uid: String) async {
        repeat {
            changeAgain = false
            let asks = changeAsks
            let remote: [(RingChange, String)]
            let listSeen = listNumber
            do { remote = try await Store.changes(auth) } catch { return } // tried again at the next refresh or tap
            guard auth.session?.uid == uid, list?.uid == uid else { return }
            if book.uid != uid { book = ChangeBook(uid: uid) }
            let before = book.fingerprint
            let now = Int(Date().timeIntervalSince1970), armed = ringer.armedKeys
            var gone: [(String, String)] = []
            for (c, t) in remote {
                if ChangeBook.longPast(c, now: now) { gone.append((c.key, t)); book.entries[c.key] = nil; continue }
                book.merge(c, updateTime: t, now: now, armed: armed)
            }
            changesReadFor = max(changesReadFor, asks)
            // Read after the saved list: the pair is complete, so the redraw below hands iOS the new
            // list with these changes (never the older list with them).
            if listAheadOfChanges, listSeen == listNumber { listAheadOfChanges = false; keepComplete() }
            // What came in counts at once, whatever happens to what goes out.
            if book.fingerprint != before { keepBook(); await show() }
            for (k, t) in gone { try? await Store.deleteChange(auth, key: k, updateTime: t) }
            var changed = false
            for (k, e) in book.entries where e.pending {
                guard auth.session?.uid == uid, book.uid == uid else { return }
                if ChangeBook.longPast(e.change, now: now) { book.entries[k] = nil; changed = true; continue }
                do {
                    if let t = try await Store.putChange(auth, e.change, updateTime: e.updateTime) {
                        guard auth.session?.uid == uid, var cur = book.entries[k] else { continue }
                        cur.change.version = e.change.version + 1; cur.updateTime = t
                        // A newer tap here while this was on its way still has to go.
                        cur.pending = cur.change.changedAt != e.change.changedAt
                        book.entries[k] = cur; changed = true
                    } else if let (c, t) = try await Store.change(auth, key: k), auth.session?.uid == uid {
                        book.merge(c, updateTime: t)
                        changed = true
                        if book.entries[k]?.pending == true { changeAgain = true } // this tap is the later one: again on top
                    }
                } catch { continue } // the next refresh or tap sends it
            }
            for (k, e) in book.entries where !e.pending && ChangeBook.longPast(e.change, now: now) { book.entries[k] = nil; changed = true }
            if changed { keepBook(); await show() }
        } while changeAgain
    }
    /// Saves the book; a working-out of the list begun before it is dropped. False: not saved.
    @discardableResult private func keepBook() -> Bool {
        if book.uid.isEmpty, let uid = auth.session?.uid { book.uid = uid }
        stamp += 1
        guard let d = try? JSONEncoder().encode(book) else { return false }
        return (try? d.write(to: Model.bookFile, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])) != nil
    }
    func ringAgain(_ a: Alarm, _ m: Int) async { ringer.ringAgain(a, minutes: m); await show(); notice = "“\(a.label)” rings again at \(Clock.time(Date().addingTimeInterval(TimeInterval(m * 60))))." }
    func removeExtra(_ e: Extra) async { ringer.removeExtra(e); await show() }

    // ---------- editing ----------
    func record(_ id: String) -> Rec? { list?.records.first { $0.id == id } }

    /// One exact change, made once: its text and command stay the same however often it is sent.
    struct Submission { var id: String; var text: String?; var revision: Int; var base: Rec?; var command = UUID().uuidString }
    func creation(_ d: Draft, id: String) throws -> Submission { Submission(id: id, text: try Writer.new(d, id: id, now: Date(), zone: .current), revision: 1, base: nil) }
    func change(_ base: Rec, draft: Draft? = nil, enabled: Bool? = nil) throws -> Submission { Submission(id: base.id, text: try Writer.edit(base.text, now: Date(), draft: draft, enabled: enabled), revision: base.revision + 1, base: base) }
    func deletion(_ base: Rec) -> Submission { Submission(id: base.id, text: nil, revision: base.revision + 1, base: base) }

    /// nil: saved. Otherwise why not. `onlyLook`: a change that is out of date is not sent again, only
    /// looked up (`timePassed`: it never arrived).
    func send(_ s: Submission, onlyLook: Bool = false) async -> CloudError? {
        var failed: CloudError?
        let uid = auth.session?.uid
        do {
            let time: String
            if onlyLook {
                do { guard let t = try await Store.landed(auth, id: s.id, commandID: s.command) else { throw CloudError.timePassed }; time = t }
                catch CloudError.noAnswer { throw CloudError.notKnown } catch CloudError.offline { throw CloudError.notKnown }
            } else {
                time = try await Store.write(auth, id: s.id, text: s.text, revision: s.revision, base: s.base, commandID: s.command, deviceID: Ringer.deviceID)
            }
            // The cloud has it: iOS gets it now, whether or not the list can be read again.
            if var l = list, l.uid == uid {
                readNumber += 1 // a read begun before this change is older than it
                reading?.cancel(); busy = false
                l.records.removeAll { $0.id == s.id }
                l.unreadable.removeAll { $0 == s.id }
                if let t = s.text { l.records.append(Rec(id: s.id, text: t, revision: s.revision, updateTime: time)) }
                keep(l)
                // The list iOS is handed while a newer one waits for its changes gets this edit too.
                if listAheadOfChanges, var c = completeList, c.uid == uid {
                    c.records.removeAll { $0.id == s.id }
                    if let t = s.text { c.records.append(Rec(id: s.id, text: t, revision: s.revision, updateTime: time)) }
                    completeList = c
                    if let d = try? JSONEncoder().encode(c) { try? d.write(to: Model.completeFile, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
                } else if !listAheadOfChanges { keepComplete() }
                // A skip or move whose ring this edit took out is cancelled on every phone.
                if let t = s.text, let a = try? Payload.decode(t) {
                    book.retire(a, device: Ringer.deviceID, nowMs: Int(Date().timeIntervalSince1970 * 1000))
                    keepBook(); Task { await syncChanges() }
                }
                await show()
            }
        } catch {
            failed = error as? CloudError ?? .said("This alarm could not be written: \(error)")
            if failed == .offline { failed = .said("No connection. Nothing was saved.") }
            if failed == .signInAgain { needsSignIn = true }
        }
        if failed == nil || failed == .changedElsewhere || failed == .notKnown { await refresh() }
        return failed
    }
    private func keepComplete() {
        guard let l = list else { return }
        completeList = l
        if let d = try? JSONEncoder().encode(l) { try? d.write(to: Model.completeFile, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
    }
    private func keep(_ l: Reader.List) {
        list = l; stamp += 1
        if let d = try? JSONEncoder().encode(l) { try? d.write(to: Model.file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
    }
}
