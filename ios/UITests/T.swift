import XCTest
final class T: XCTestCase {
    let app = XCUIApplication()
    override func setUp() { continueAfterFailure = true; mode("ok") }
    func shot(_ n: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = n; a.lifetime = .keepAlways; add(a) }
    @discardableResult func call(_ p: String) -> String {
        let e = expectation(description: p); var out = ""
        URLSession.shared.dataTask(with: URL(string: "http://127.0.0.1:9137" + p)!) { d, _, _ in out = String(data: d ?? Data(), encoding: .utf8) ?? ""; e.fulfill() }.resume()
        wait(for: [e], timeout: 15); return out
    }
    func mode(_ m: String) { call("/mode/" + m) }
    func open(_ env: [String: String] = [:], args: [String] = []) { app.launchEnvironment = ["RINGWISE_FAKE": "http://127.0.0.1:9137"].merging(env) { $1 }; app.launchArguments = args; app.launch() }
    func confirmSignOut() {
        app.buttons["Sign out"].firstMatch.tap()
        if !app.alerts.buttons["Sign out"].waitForExistence(timeout: 6) { print("NOTE the sign-out question did not come up"); app.buttons["account"].firstMatch.tap(); app.buttons["Sign out"].firstMatch.tap(); _ = app.alerts.buttons["Sign out"].waitForExistence(timeout: 6) }
        app.alerts.buttons["Sign out"].tap()
    }
    func text(_ id: String) -> String { let e = app.staticTexts[id].firstMatch; return e.waitForExistence(timeout: 20) ? e.label : "" }
    func signedOut() {
        open(); if app.buttons["signin"].waitForExistence(timeout: 2) { return }
        app.buttons["account"].firstMatch.tap(); confirmSignOut()
        XCTAssertTrue(app.buttons["signin"].waitForExistence(timeout: 5))
    }
    func signIn() { signedOut(); app.buttons["signin"].tap(); XCTAssertTrue(wait("50 alarms · 48 upcoming")) }
    func wait(_ s: String, _ t: TimeInterval = 10) -> Bool { app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", s)).firstMatch.waitForExistence(timeout: t) }
    func has(_ s: String) -> Bool { app.descendants(matching: .any).containing(NSPredicate(format: "label CONTAINS %@", s)).firstMatch.exists }

    func test1SignInListAndReopen() {
        signedOut(); shot("welcome"); app.buttons["signin"].tap()
        XCTAssertTrue(wait("50 alarms · 48 upcoming")); shot("list")
        app.buttons["ringline"].tap(); XCTAssertTrue(text("coverage").hasPrefix("Open Ringwise before")); print("COVER", text("coverage"), "|", text("coverage-detail")); shot("ringing-off"); app.buttons["done"].tap()
        for i in 0..<14 { app.swipeUp(); if i % 3 == 0 { shot("list-\(i)") } }
        let off = app.buttons["folded-Off"].firstMatch.exists ? app.buttons["folded-Off"].firstMatch : app.buttons["Off (1)"].firstMatch
        XCTAssertTrue(off.exists); off.tap(); sleep(1); app.swipeUp(); shot("off")
        app.terminate(); mode("down"); open()
        XCTAssertTrue(wait("50 alarms · 48 upcoming")); XCTAssertTrue(wait("Showing the last list")); shot("reopen-down")
        print("LOG", call("/log").count)
    }
    func test2Stranger() { signedOut(); mode("stranger"); app.buttons["signin"].tap(); XCTAssertTrue(wait("has no Ringwise")); shot("stranger"); XCTAssertTrue(app.buttons["signin"].exists) }
    func test3WrongState() { signedOut(); open(["RINGWISE_FAKE_STATE": "wrong"]); app.buttons["signin"].tap(); XCTAssertTrue(wait("did not match")); XCTAssertTrue(app.buttons["signin"].exists) }
    func test4HalfwayKeepsFullList() { signIn(); mode("halfway"); app.buttons["account"].tap(); app.buttons["Read again"].tap(); XCTAssertTrue(wait("unavailable")); XCTAssertTrue(wait("50 alarms · 48 upcoming")); shot("halfway") }
    func test5ExpiredRenewsItself() { signIn(); mode("expired"); app.buttons["account"].tap(); app.buttons["Read again"].tap(); sleep(3); XCTAssertFalse(has("Sign in again")); XCTAssertTrue(wait("50 alarms · 48 upcoming")); XCTAssertTrue(call("/log").contains("Bearer t2")) }
    func test6Revoked() { signIn(); app.terminate(); mode("revoked"); open(); XCTAssertTrue(app.buttons["again"].waitForExistence(timeout: 8)); XCTAssertTrue(wait("50 alarms · 48 upcoming")); shot("revoked"); mode("ok"); app.buttons["again"].tap(); sleep(4); XCTAssertFalse(app.buttons["again"].exists) }
    func test7Unreadable() { signIn(); mode("bad"); app.buttons["account"].tap(); app.buttons["Read again"].tap(); XCTAssertTrue(wait("1 alarm could not be read")); app.buttons["ringline"].tap(); XCTAssertTrue(text("coverage").hasPrefix("Not worked out")); app.buttons["done"].tap(); shot("unreadable") }
    func test8Empty() { signedOut(); mode("empty"); app.buttons["signin"].tap(); XCTAssertTrue(wait("No alarms in tester@example.com")); shot("empty") }
    func test9SignOutDropsLateAnswer() {
        signIn(); mode("slow"); app.buttons["account"].tap(); app.buttons["Read again"].tap(); usleep(300_000)
        app.buttons["account"].firstMatch.tap(); confirmSignOut(); sleep(8)
        XCTAssertTrue(app.buttons["signin"].exists); app.terminate(); mode("down"); open(); XCTAssertTrue(app.buttons["signin"].waitForExistence(timeout: 5))
    }
    func testA_NewestReadWins() {
        signIn(); mode("slow"); app.buttons["account"].tap(); app.buttons["Read again"].tap(); usleep(300_000); mode("edited")
        app.buttons["account"].tap(); app.buttons["Read again"].tap(); XCTAssertTrue(wait(" 1 upcoming")); sleep(8); XCTAssertTrue(wait(" 1 upcoming")); XCTAssertTrue(has("Morning walk moved"))
    }
    func testB_EditShowsOnReopen() { signIn(); mode("edited"); XCUIDevice.shared.press(.home); sleep(1); app.activate(); XCTAssertTrue(wait(" 1 upcoming")); XCTAssertTrue(has("Morning walk moved")) }
    func testC_Search() {
        signIn(); let f = app.searchFields.firstMatch; if !f.waitForExistence(timeout: 3) { app.swipeDown() }
        f.tap(); f.typeText("filter"); sleep(1); shot("search"); XCTAssertTrue(has("water filter")); XCTAssertFalse(has("Morning walk")); f.typeText("zzz"); XCTAssertTrue(wait("No alarm matches"))
    }
    func testD_LargeText() { signedOut(); open(args: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"]); app.buttons["signin"].tap(); XCTAssertTrue(wait("50 alarms · 48 upcoming")); shot("large"); app.swipeUp(); shot("large2") }
    func testE_Landscape() { signIn(); XCUIDevice.shared.orientation = .landscapeLeft; sleep(2); shot("landscape"); XCUIDevice.shared.orientation = .portrait }
    /// The real Google page, up to its first screen; needs the network.
    func testF_RealGooglePage() {
        signedOut(); app.launchEnvironment = [:]; app.launch(); app.buttons["signin"].tap()
        let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let go = board.buttons["Continue"]; XCTAssertTrue(go.waitForExistence(timeout: 10)); shot("ask"); go.tap(); sleep(9); shot("google")
        let cancel = app.buttons["Cancel"].firstMatch; print("CANCEL", cancel.exists); if cancel.exists { cancel.tap() }; sleep(2); shot("cancelled"); XCTAssertTrue(app.buttons["signin"].exists)
    }
    func testG_TimePassesWhileOpen() {
        signedOut(); mode("soon"); app.buttons["signin"].tap(); XCTAssertTrue(wait("2 alarms · 2 upcoming")); shot("before"); sleep(95); shot("after")
        XCTAssertTrue(wait(" 1 upcoming")); XCTAssertTrue(has("Finished (1)")); XCTAssertTrue(wait("Tomorrow"))
    }

    // ---------- ringing and editing ----------
    let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    func id(_ s: String) -> XCUIElement { app.descendants(matching: .any).matching(identifier: s).firstMatch }
    func start(_ m: String, _ expect: String) { mode(m); signedOut(); app.buttons["signin"].tap(); XCTAssertTrue(wait(expect)) }
    func setCount() -> String {
        app.buttons["ringline"].tap(); let e = id("setcount"); let v = e.waitForExistence(timeout: 6) ? e.label + " " + ((e.value as? String) ?? "") : "none"
        app.buttons["done"].tap(); return v.components(separatedBy: CharacterSet.decimalDigits.inverted).joined()
    }
    func again() { app.buttons["account"].firstMatch.tap(); app.buttons["Read again"].tap(); sleep(3) }
    func allowAlarms() {
        let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences"); settings.terminate(); settings.launch(); sleep(3)
        func go(_ n: String) { let c = settings.buttons[n].firstMatch; for _ in 0..<14 where !(c.exists && c.isHittable) { settings.swipeUp(velocity: .slow) }; if c.exists { c.tap() }; sleep(3) }
        go("Apps"); go("Ringwise")
        let t = settings.switches["Alarms"].firstMatch
        if t.waitForExistence(timeout: 5), t.value as? String != "1" { t.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap(); sleep(1) }
        app.activate(); sleep(2)
    }
    func turnOn(warn: Bool = false) {
        app.buttons["ringline"].tap(); let sw = app.switches["ringswitch"].firstMatch; XCTAssertTrue(sw.waitForExistence(timeout: 5))
        func flip() { sw.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap(); sleep(3); if warn { XCTAssertTrue(app.alerts.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Pixel 11 Pro'")).firstMatch.exists); shot("warn"); app.alerts.buttons["Ring here too"].tap(); sleep(3) } }
        flip()
        let ok = board.buttons["Allow"]; if ok.exists { ok.tap(); sleep(2) }
        if text("failed").contains("not allowed") { shot("not-allowed"); app.buttons["done"].tap(); allowAlarms(); app.buttons["ringline"].tap(); flip() }
        XCTAssertTrue(id("setcount").waitForExistence(timeout: 10)); sleep(4); shot("on"); app.buttons["done"].tap()
    }
    func turnOff() { app.buttons["ringline"].tap(); app.switches["ringswitch"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap(); app.alerts.buttons["Stop ringing"].tap(); sleep(4); XCTAssertFalse(id("setcount").exists); app.buttons["done"].tap() }
    func tapLast(_ i: String) { let all = app.buttons.matching(identifier: i).allElementsBoundByIndex.filter(\.isHittable); XCTAssertFalse(all.isEmpty); all.last?.tap() }
    func card(_ name: String) -> XCUIElement { let e = app.buttons.matching(NSPredicate(format: "identifier == %@ AND label CONTAINS %@", "alarm", name)).firstMatch; for _ in 0..<6 where !(e.exists && e.isHittable) { app.swipeUp(velocity: .slow) }; return e }

    func testK1_RingSwitch() {
        start("few", "4 alarms · 3 upcoming"); call("/ringingpixel")
        turnOn(warn: true)
        let n = setCount(); print("NOTE set", n); XCTAssertEqual(n, "150") // 2 daily repeats, 147 second Saturdays, the reminder
        XCTAssertTrue(text("ringdetail").hasPrefix("Open Ringwise before")); print("NOTE", text("ringdetail")); shot("home-on")
        let d = call("/read/devices"); XCTAssertTrue(d.contains("iPhone (Ringwise)")); XCTAssertEqual(d.components(separatedBy: "\"booleanValue\": true").count - 1, 4, d)
        again(); XCTAssertEqual(setCount(), "150")
        app.terminate(); open(); XCTAssertTrue(wait("4 alarms")); sleep(4); XCTAssertEqual(setCount(), "150")
        turnOff(); let e = call("/read/devices"); XCTAssertEqual(e.components(separatedBy: "\"booleanValue\": true").count - 1, 3, e); XCTAssertFalse(id("others").exists); shot("home-off")
    }
    func testK2_FollowsOtherPhones() {
        start("few", "4 alarms · 3 upcoming"); turnOn(); XCTAssertEqual(setCount(), "150")
        call("/pixel/f2/delete"); again(); XCTAssertEqual(setCount(), "2")
        call("/pixel/f1/Renamed"); again(); XCTAssertEqual(setCount(), "2"); XCTAssertTrue(has("Renamed"))
        call("/pixel/f3/break"); again(); XCTAssertTrue(wait("1 alarm could not be read")); XCTAssertEqual(setCount(), "2"); shot("broken-keeps")
        mode("down"); again(); XCTAssertEqual(setCount(), "2")
        mode("empty"); again(); XCTAssertEqual(setCount(), "0"); turnOff()
    }
    func testK3_KilledHalfway() {
        start("few", "4 alarms · 3 upcoming"); turnOn(); turnOff()
        app.buttons["ringline"].tap(); app.switches["ringswitch"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        usleep(700_000); app.terminate(); open(); XCTAssertTrue(wait("4 alarms")); sleep(5)
        app.buttons["ringline"].tap(); XCTAssertFalse(id("others").exists); let on = app.switches["ringswitch"].firstMatch.value as? String == "1"; print("NOTE on after kill", on); app.buttons["done"].tap()
        if on { XCTAssertEqual(setCount(), "150"); turnOff() }
    }
    func testK4_SkipUndoAgain() {
        start("few", "4 alarms · 3 upcoming"); call("/pixel/f2/delete"); again(); turnOn(); XCTAssertEqual(setCount(), "2")
        card("Dinner").tap(); XCTAssertTrue(app.buttons["skip"].waitForExistence(timeout: 5)); shot("detail"); app.buttons["skip"].tap(); sleep(4); XCTAssertTrue(app.buttons["unskip"].exists); shot("skipped"); app.buttons["done"].tap()
        XCTAssertEqual(setCount(), "150") // Dinner date by date for now: 1 + 148 + the reminder
        XCTAssertTrue(has("Skipped"))
        app.terminate(); open(); XCTAssertTrue(wait("alarms")); sleep(4); XCTAssertTrue(has("Skipped"))
        card("Dinner").tap(); app.buttons["unskip"].tap(); sleep(5); app.buttons["done"].tap(); XCTAssertEqual(setCount(), "2")
        card("Dinner").tap(); tapLast("again-30"); sleep(4); XCTAssertTrue(has("rings again at")); shot("again"); XCTAssertEqual(setCount(), "3")
        again(); XCTAssertEqual(setCount(), "3"); app.buttons["Remove"].firstMatch.tap(); sleep(3); XCTAssertEqual(setCount(), "2"); turnOff()
    }
    /// The Pixel's skip, normal time and move of Dinner (7 PM) reach this iPhone's list and what iOS holds.
    func testR1_PixelSkipAndMove() {
        start("few", "4 alarms · 3 upcoming"); call("/pixel/f2/delete"); again(); turnOn(); XCTAssertEqual(setCount(), "2")
        XCTAssertTrue(call("/ringchange/f3/19:00/skip").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(has("Skipped")); shot("pixel-skip"); XCTAssertEqual(setCount(), "150") // Dinner date by date
        XCTAssertTrue(call("/ringchange/f3/19:00/normal").contains("writeResults")); again(); sleep(2)
        XCTAssertFalse(has("Skipped")); XCTAssertEqual(setCount(), "2")
        XCTAssertTrue(call("/ringchange/f3/19:00/move/90").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(has("Moved from 7:00")); XCTAssertTrue(has("8:30")); shot("pixel-move"); XCTAssertEqual(setCount(), "150")
        app.terminate(); mode("down"); open(); XCTAssertTrue(wait("3 alarms")); sleep(3); XCTAssertTrue(has("Moved from 7:00")) // kept offline
        mode("ok"); turnOff()
    }
    /// This iPhone's skip and undo reach the cloud as the Pixel reads them, through the real rules.
    func testR2_IphoneSkipReachesCloud() {
        start("few", "4 alarms · 3 upcoming")
        card("Dinner").tap(); XCTAssertTrue(app.buttons["skip"].waitForExistence(timeout: 5)); app.buttons["skip"].tap(); sleep(5); app.buttons["done"].tap()
        var cloud = call("/read/ringChanges")
        print("NOTE cloud after skip", cloud.prefix(700))
        XCTAssertTrue(cloud.contains("\"skip\"") && cloud.contains("iphone-") && cloud.contains("f3_"))
        card("Dinner").tap(); app.buttons["unskip"].tap(); sleep(5); app.buttons["done"].tap()
        cloud = call("/read/ringChanges")
        XCTAssertTrue(cloud.contains("\"normal\"") && !cloud.contains("\"skip\"")); XCTAssertTrue(cloud.contains("\"integerValue\": \"2\""))
        // A later move on the Pixel, on top of the iPhone's version, wins here.
        XCTAssertTrue(call("/ringchange/f3/19:00/move/30").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(has("Moved from 7:00")); XCTAssertTrue(has("7:30"))
        // Skip the moved ring here, then undo: the 7:30 comes back.
        card("Dinner").tap(); app.buttons["skip"].tap(); sleep(4); app.buttons["done"].tap(); XCTAssertTrue(has("Skipped"))
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"skip\""))
        card("Dinner").tap(); app.buttons["unskip"].tap(); sleep(4); app.buttons["done"].tap()
        XCTAssertTrue(has("Moved from 7:00")); cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"move\""))
        shot("iphone-skip-undo")
    }
    /// The Pixel's snooze shows on the iPhone (only shown, never set here); Skip and Undo on the tile
    /// itself reach the cloud like the sheet's.
    func testR4_PixelSnoozeAndTileSkip() {
        start("few", "4 alarms · 3 upcoming")
        XCTAssertTrue(call("/pixelsnooze/f3/19:00/25").contains("remote/state"))
        again()
        XCTAssertTrue(app.staticTexts["On your Pixel 11 Pro now"].waitForExistence(timeout: 10))
        let row = app.descendants(matching: .any)["pixelnow"]
        XCTAssertTrue(row.exists && row.label.contains("Dinner") && row.label.contains("Snoozed until") && (row.label.contains("AM") || row.label.contains("PM")), row.label)
        shot("pixel-snooze")
        // Skip from the tile (the first tile's own button): the tile moves on, a short Undo comes up.
        let skip = app.buttons["tileSkip"].firstMatch
        XCTAssertTrue(skip.waitForExistence(timeout: 5)); skip.tap(); sleep(3)
        XCTAssertTrue(app.buttons["bannerUndo"].firstMatch.exists); XCTAssertTrue(has("Skipped (1)"))
        var cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"skip\"") && cloud.contains("iphone-"), String(cloud.prefix(400)))
        shot("tile-skipped")
        app.buttons["bannerUndo"].firstMatch.tap(); sleep(4)
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"normal\"") && !cloud.contains("\"skip\""))
        XCTAssertFalse(app.buttons["bannerUndo"].firstMatch.exists); XCTAssertFalse(has("Skipped ("))
        // Skip again and let the short Undo go: Undo then waits in the folded Skipped section.
        app.buttons["tileSkip"].firstMatch.tap(); sleep(11)
        XCTAssertFalse(app.buttons["bannerUndo"].firstMatch.exists)
        unfold("Skipped"); tapLast("tileUndo"); sleep(4)
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"normal\"") && !cloud.contains("\"skip\"")); XCTAssertFalse(has("Skipped ("))
        // The tile still opens its details.
        card("Dinner").tap(); XCTAssertTrue(app.buttons["skip"].waitForExistence(timeout: 5)); app.buttons["done"].tap()
    }

    /// A folded section's header, scrolled to the bottom first (the floating search bar covers the last lines).
    func folder(_ t: String) -> XCUIElement {
        for _ in 0..<3 { app.swipeUp() }
        return app.buttons["folded-\(t)"].firstMatch.exists ? app.buttons["folded-\(t)"].firstMatch : app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "\(t) (")).firstMatch
    }
    /// Opens a folded section and scrolls its contents into view (they are drawn lazily).
    func unfold(_ t: String) { folder(t).tap(); sleep(1); for _ in 0..<3 { app.swipeUp() }; sleep(1) }
    func moment(_ t: Int) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .current; f.dateFormat = "EEE, MMM d 'at' h:mm a"
        return f.string(from: Date(timeIntervalSince1970: TimeInterval(t)))
    }
    /// Rohit 2026-12-03: a ring skipped on the Pixel still sat among the upcoming ones, at its skipped
    /// time, under the next day's heading. Now the tile shows the next real ring; the skip, with its
    /// own Undo, is in the folded Skipped section, one entry per skipped ring.
    func testR5_SkippedLeaveUpcoming() {
        start("few", "4 alarms · 3 upcoming")
        let at = (try? JSONSerialization.jsonObject(with: Data(call("/nextat?19:00").utf8)) as? [String: Int])?["at"] ?? 0
        XCTAssertGreaterThan(at, 0)
        XCTAssertTrue(call("/ringchange/f3/19:00/skip").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(wait("4 alarms · 3 upcoming")) // Dinner still rings, the day after
        let c = card("Dinner"); XCTAssertTrue(c.exists); XCTAssertFalse(c.label.contains("Skipped"), c.label)
        shot("skip-upcoming")
        // The tile's heading is the day of its own time.
        let dayAfter = Date(timeIntervalSince1970: TimeInterval(at + 86_400))
        let head = Calendar.current.isDateInTomorrow(dayAfter) ? "Tomorrow" : dayAfter.formatted(.dateTime.weekday(.wide).month(.abbreviated).day())
        let h = app.staticTexts[head].firstMatch; XCTAssertTrue(h.exists, head)
        if h.exists, c.exists { XCTAssertLessThan(h.frame.minY, c.frame.minY, "Dinner sits under \(head)") }
        // Its details: Undo of the skipped ring, Skip of the next real one.
        c.tap(); XCTAssertTrue(app.buttons["unskip"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["unskip"].label.contains(moment(at)), app.buttons["unskip"].label)
        XCTAssertTrue(app.buttons["skip"].label.contains(moment(at + 86_400)), app.buttons["skip"].label); XCTAssertTrue(app.buttons["move+10"].exists)
        shot("skip-detail"); app.buttons["done"].tap(); sleep(1)
        // The Skipped section: folded, one entry, with the skipped time and the next ring.
        unfold("Skipped")
        let s = app.buttons.matching(identifier: "skippedRing").firstMatch
        XCTAssertTrue(s.exists && s.label.contains("Dinner") && s.label.contains(moment(at)) && s.label.contains("Rings next \(moment(at + 86_400))"), s.label)
        shot("skipped-section")
        // A second skip on the Pixel (the day after): two entries; Undo of one brings back only that one.
        XCTAssertTrue(call("/ringchange/f3/19:00/skip/0/tomorrow").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(has("Skipped (2)"))
        for _ in 0..<3 { app.swipeUp() }; if !app.buttons.matching(identifier: "skippedRing").firstMatch.exists { unfold("Skipped") }
        XCTAssertEqual(app.buttons.matching(identifier: "skippedRing").count, 2)
        shot("skipped-two")
        // Undo from the details of the second skipped ring undoes that one, not the first.
        let second = app.buttons.matching(NSPredicate(format: "identifier == 'skippedRing' AND label CONTAINS %@", moment(at + 86_400))).firstMatch
        XCTAssertTrue(second.exists); second.tap(); XCTAssertTrue(app.buttons["unskip"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["unskip"].label.contains(moment(at + 86_400)), app.buttons["unskip"].label); shot("second-detail")
        app.buttons["unskip"].tap(); sleep(4); XCTAssertFalse(app.buttons["unskip"].exists, "Undo must not switch to the first skip"); app.buttons["done"].tap(); sleep(1)
        XCTAssertTrue(has("Skipped (1)"))
        let left = app.buttons.matching(identifier: "skippedRing").firstMatch; XCTAssertTrue(left.label.contains(moment(at)), left.label)
        card("Dinner").tap(); XCTAssertTrue(app.buttons["skip"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["skip"].label.contains(moment(at + 86_400)), app.buttons["skip"].label); app.buttons["done"].tap()
        // The first skip's own Undo (on its entry) still works.
        for _ in 0..<3 { app.swipeUp() }; if !app.buttons.matching(identifier: "tileUndo").firstMatch.exists { unfold("Skipped") }
        let first = app.buttons.matching(NSPredicate(format: "identifier == 'tileUndo' AND label CONTAINS %@", moment(at))).firstMatch
        XCTAssertTrue(first.exists); first.tap(); sleep(4); XCTAssertFalse(has("Skipped ("))
        let cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"normal\"") && !cloud.contains("\"skip\""), String(cloud.prefix(600)))
    }
    /// A skip made here with no connection says so beside its Undo (bar and details) until it is sent.
    func testR7_UnsentSkipSaysSo() {
        start("few", "4 alarms · 3 upcoming")
        mode("down")
        card("Dinner"); let skip = app.buttons.matching(NSPredicate(format: "identifier == 'tileSkip' AND label CONTAINS 'Dinner'")).firstMatch
        XCTAssertTrue(skip.exists); skip.tap(); sleep(3)
        XCTAssertTrue(id("bannerPending").exists); shot("banner-pending")
        card("Dinner").tap(); XCTAssertTrue(app.buttons["unskip"].waitForExistence(timeout: 5)); XCTAssertTrue(id("skipNotShared").exists); shot("detail-pending"); app.buttons["done"].tap()
        // Back online without reseeding the stand-in (mode "ok" would reload its 50 alarms).
        mode("up"); again(); sleep(3)
        XCTAssertTrue(call("/read/ringChanges").contains("\"skip\""))
        card("Dinner").tap(); XCTAssertTrue(app.buttons["unskip"].waitForExistence(timeout: 5)); XCTAssertFalse(id("skipNotShared").exists)
        // A second skip from the sheet while offline: its own Undo and warning, not the synced first one's.
        mode("down"); let next = app.buttons["skip"].label; app.buttons["skip"].tap(); sleep(3)
        XCTAssertTrue(id("skipNotShared").exists); XCTAssertTrue(app.buttons["unskip"].label.contains(next.replacingOccurrences(of: "Skip ", with: "")), "\(next) / \(app.buttons["unskip"].label)"); shot("second-offline")
        // Its Undo brings back only that ring and the button goes; it never turns into the first one's Undo.
        app.buttons["unskip"].tap(); sleep(3); XCTAssertFalse(app.buttons["unskip"].exists); app.buttons["done"].tap()
        mode("up"); again(); sleep(3); XCTAssertTrue(has("Skipped (1)"))
        card("Dinner").tap(); XCTAssertTrue(app.buttons["unskip"].waitForExistence(timeout: 5)); app.buttons["unskip"].tap(); sleep(4); app.buttons["done"].tap()
        XCTAssertTrue(call("/read/ringChanges").contains("\"normal\"")); XCTAssertFalse(has("Skipped ("))
    }
    /// A skipped one-off has no ring ahead: it is neither upcoming nor Finished, only in Skipped, and
    /// its Undo brings it back.
    func testR6_SkippedOneOff() {
        start("skipone", "3 alarms · 3 upcoming")
        // A rotating alarm skipped: its tile shows the next ring's step, not the skipped one's.
        let before = card("Pills").label; let blue = before.contains("Blue tablet"); XCTAssertTrue(blue || before.contains("Green tablet"), before)
        XCTAssertTrue(call("/ringchange/p1/21:00/skip").contains("writeResults")); again(); sleep(2)
        let after = card("Pills").label; XCTAssertTrue(after.contains(blue ? "Green tablet" : "Blue tablet"), "before: \(before) after: \(after)"); shot("rotation-skip")
        XCTAssertTrue(call("/ringchange/p1/21:00/normal").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(call("/ringchange/o1/12:00/skip").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(wait("3 alarms · 2 upcoming")); XCTAssertFalse(has("Finished")); XCTAssertFalse(has("Vet visit") && card("Vet visit").exists)
        unfold("Skipped")
        let s = app.buttons.matching(identifier: "skippedRing").firstMatch
        XCTAssertTrue(s.label.contains("Vet visit") && s.label.contains("No ring after it"), s.label); shot("skipped-oneoff")
        s.tap(); XCTAssertTrue(app.buttons["unskip"].waitForExistence(timeout: 5)); XCTAssertFalse(app.buttons["skip"].exists); shot("oneoff-detail")
        app.buttons["unskip"].tap(); sleep(4); app.buttons["done"].tap(); sleep(1)
        XCTAssertTrue(wait("3 alarms · 3 upcoming")); XCTAssertFalse(has("Skipped ("))
    }

    /// This iPhone's move of Dinner (7 PM) reaches the cloud as the Pixel reads it; back to normal by
    /// moving and by Normal time; the Pixel's two refusals.
    func testR3_IphoneMoveReachesCloud() {
        start("few", "4 alarms · 3 upcoming")
        let at = (try? JSONSerialization.jsonObject(with: Data(call("/nextat?19:00").utf8)) as? [String: Int])?["at"] ?? 0
        XCTAssertGreaterThan(at, 0)
        card("Dinner").tap(); XCTAssertTrue(app.buttons["move+10"].waitForExistence(timeout: 5)); shot("move-buttons")
        XCTAssertFalse(app.buttons["restore"].exists)
        app.buttons["move+10"].tap(); sleep(5)
        XCTAssertTrue(has("Moved from 7:00")); XCTAssertTrue(has("7:10")); XCTAssertTrue(app.buttons["restore"].exists); shot("moved-7-10")
        var cloud = call("/read/ringChanges")
        print("NOTE cloud after move", cloud.prefix(700))
        XCTAssertTrue(cloud.contains("\"move\"") && cloud.contains("iphone-") && cloud.contains("f3_\(at * 1000)"), cloud)
        XCTAssertTrue(cloud.contains("effectiveAt") && cloud.contains("\"\((at + 600) * 1000)\""), cloud)
        // A second +10 counts from 7:10; −20 lands back on 7:00, which is Normal time.
        app.buttons["move+10"].tap(); sleep(4); XCTAssertTrue(has("7:20"))
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"\((at + 1200) * 1000)\""), cloud)
        app.buttons["move-20"].tap(); sleep(5)
        XCTAssertFalse(has("Moved from")); XCTAssertFalse(app.buttons["restore"].exists)
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"normal\"") && !cloud.contains("\"move\""), cloud)
        // Normal time.
        app.buttons["move-10"].tap(); sleep(4); XCTAssertTrue(has("Moved from 7:00")); XCTAssertTrue(has("6:50"))
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"move\"") && cloud.contains("\"\((at - 600) * 1000)\""), cloud)
        app.buttons["restore"].tap(); sleep(5)
        XCTAssertFalse(has("Moved from")); cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"normal\"") && !cloud.contains("\"move\""), cloud)
        shot("restored"); app.buttons["done"].tap()
        // Crossing: the Pixel moved 7 PM to 6:50 PM the next day; +10 or +20 would reach the next 7 PM.
        XCTAssertTrue(call("/ringchange/f3/19:00/move/1430").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(has("Moved from 7:00")); XCTAssertTrue(has("6:50"))
        card("Dinner").tap(); XCTAssertTrue(app.buttons["move+20"].waitForExistence(timeout: 5))
        app.buttons["move+20"].tap(); sleep(2); XCTAssertTrue(text("failed").contains("cross this alarm's next occurrence"), text("failed")); shot("refused-cross")
        app.buttons["move+10"].tap(); sleep(2); XCTAssertTrue(text("failed").contains("cross this alarm's next occurrence"))
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"\((at + 1430 * 60) * 1000)\"") && cloud.contains("\"pixel\""), cloud) // nothing sent
        app.buttons["restore"].tap(); sleep(5); XCTAssertFalse(has("Moved from")); app.buttons["done"].tap()
        // Too close: the Pixel moved it to about 15 minutes from now; −20 would be in the past.
        let m = (Int(Date().timeIntervalSince1970) + 900 - at) / 60
        XCTAssertTrue(call("/ringchange/f3/19:00/move/\(m)").contains("writeResults")); again(); sleep(2)
        XCTAssertTrue(has("Moved from 7:00"))
        card("Dinner").tap(); XCTAssertTrue(app.buttons["move-20"].waitForExistence(timeout: 5))
        app.buttons["move-20"].tap(); sleep(2); XCTAssertTrue(text("failed").contains("too close to now"), text("failed")); shot("refused-close")
        cloud = call("/read/ringChanges"); XCTAssertTrue(cloud.contains("\"\((at + m * 60) * 1000)\""), cloud) // nothing sent
        app.buttons["restore"].tap(); sleep(5); XCTAssertFalse(has("Moved from")); app.buttons["done"].tap()
    }
    func testK5_SignOutSilences() {
        start("few", "4 alarms · 3 upcoming"); turnOn()
        app.buttons["account"].firstMatch.tap(); confirmSignOut(); XCTAssertTrue(app.buttons["signin"].waitForExistence(timeout: 12)); sleep(2)
        XCTAssertFalse(call("/read/devices").contains("\"ringEnabled\": {\"booleanValue\": true}"))
        app.buttons["signin"].tap(); XCTAssertTrue(wait("4 alarms")); app.buttons["ringline"].tap(); XCTAssertTrue(app.switches["ringswitch"].waitForExistence(timeout: 4)); XCTAssertFalse(id("others").exists); XCTAssertEqual(app.switches["ringswitch"].firstMatch.value as? String, "0")
    }
    func testK6_RevokedKeepsRinging() {
        start("few", "4 alarms · 3 upcoming"); turnOn(); mode("revoked"); app.terminate(); open(); XCTAssertTrue(app.buttons["again"].waitForExistence(timeout: 10)); XCTAssertEqual(setCount(), "150"); mode("few"); app.buttons["again"].tap(); sleep(5); XCTAssertEqual(setCount(), "150"); turnOff()
    }
    func testK7_RealRing() {
        start("soonish", "2 alarms · 2 upcoming"); turnOn(); app.terminate()
        var rang = false
        for _ in 0..<26 { sleep(8); if board.staticTexts.containing(NSPredicate(format: "label == 'Soon' OR label == 'Gone after'")).firstMatch.exists { rang = true; break } }
        shot("rings"); XCTAssertTrue(rang); XCTAssertTrue(board.buttons["Snooze 10 min"].firstMatch.exists)
        for _ in 0..<4 { let s = board.buttons["Stop"].firstMatch; if s.exists { s.tap() }; sleep(3) }
        shot("stopped"); XCTAssertFalse(board.buttons["Stop"].exists)
        open(); XCTAssertTrue(wait("2 alarms · 1 upcoming")); XCTAssertTrue(has("rang ")); XCTAssertTrue(app.buttons["again-15"].firstMatch.waitForExistence(timeout: 5)); shot("recent"); XCTAssertEqual(setCount(), "1"); turnOff()
    }
    func testL1_Create() {
        start("few", "4 alarms · 3 upcoming"); app.buttons["new"].tap(); let f = app.textFields["name"].firstMatch.exists ? app.textFields["name"].firstMatch : app.textViews["name"].firstMatch
        f.tap(); f.typeText("Water 💧 / \"two\""); shot("new"); id("kind").tap(); app.buttons["Monthly"].tap(); sleep(1); shot("monthly"); app.buttons["A weekday"].tap(); sleep(1); app.swipeUp(); shot("weekday")
        app.buttons["save"].tap(); XCTAssertTrue(wait("5 alarms · 4 upcoming")); XCTAssertTrue(card("Water").exists); shot("made")
        let all = call("/read/alarms"); XCTAssertTrue(all.contains("nthWeekday")); XCTAssertTrue(call("/log").contains("200"))
    }
    func testL2_EditToggleDelete() {
        start("few", "4 alarms · 3 upcoming"); card("Dinner").tap(); app.buttons["edit"].tap()
        let f = app.textFields["name"].firstMatch.exists ? app.textFields["name"].firstMatch : app.textViews["name"].firstMatch; XCTAssertTrue(f.waitForExistence(timeout: 5)); XCTAssertFalse(app.buttons["save"].isEnabled)
        f.tap(); f.typeText("Late "); app.buttons["save"].tap(); sleep(4); XCTAssertTrue(has("Late Dinner")); shot("edited")
        var d = call("/read/alarms/f3"); XCTAssertTrue(d.contains("Late ")); XCTAssertTrue(d.contains("\"revision\": {\"integerValue\": \"4\"}")); XCTAssertTrue(d.contains("\"baseRevision\": {\"integerValue\": \"3\"}"), d)
        app.switches["enabled"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap(); sleep(5); d = call("/read/alarms/f3"); XCTAssertTrue(d.contains("\\\"enabled\\\":false"), d)
        app.buttons["delete"].tap(); shot("askdelete"); app.alerts.buttons["Delete"].tap(); sleep(4); XCTAssertTrue(wait("3 alarms · 2 upcoming")); d = call("/read/alarms/f3"); XCTAssertTrue(d.contains("\"deleted\": {\"booleanValue\": true}")); XCTAssertTrue(d.contains("\"integerValue\": \"6\""))
    }
    func testL3_ChangedElsewhere() {
        start("few", "4 alarms · 3 upcoming"); card("Dinner").tap(); app.buttons["edit"].tap(); sleep(1); call("/pixel/f3/Supper")
        let f = app.textFields["name"].firstMatch.exists ? app.textFields["name"].firstMatch : app.textViews["name"].firstMatch; f.tap(); f.typeText("!"); app.buttons["save"].tap(); XCTAssertTrue(text("failed").contains("changed on another phone")); shot("changed")
        XCTAssertTrue(call("/read/alarms/f3").contains("Supper")); XCTAssertFalse(app.buttons["save"].isEnabled)
    }
    func testL4_LostAnswerSavesOnce() {
        start("few", "4 alarms · 3 upcoming"); app.buttons["new"].tap(); mode("lost"); app.buttons["save"].tap(); XCTAssertTrue(wait("5 alarms · 4 upcoming")); XCTAssertFalse(app.buttons["save"].exists)
    }
    func testL5_NothingSaved() {
        start("few", "4 alarms · 3 upcoming"); app.buttons["new"].tap(); mode("drop"); app.buttons["save"].tap(); XCTAssertTrue(text("failed").contains("Nothing was saved")); shot("nothing-saved")
        mode("down"); app.buttons["save"].tap(); sleep(3); XCTAssertTrue(text("failed").contains("unavailable"))
        mode("plain"); app.buttons["save"].tap(); XCTAssertTrue(wait("5 alarms · 4 upcoming"))
    }
    func testL6_ExpiredSignInSaves() { start("few", "4 alarms · 3 upcoming"); app.buttons["new"].tap(); mode("expired"); app.buttons["save"].tap(); XCTAssertTrue(wait("5 alarms · 4 upcoming")) }
    func testL7_EditorKinds() {
        start("few", "4 alarms · 3 upcoming"); app.buttons["new"].tap()
        for k in ["Daily", "Weekly", "Monthly", "Yearly", "Chosen dates", "Every few hours", "Every few minutes", "Days on, days off"] { id("kind").tap(); app.buttons[k].firstMatch.tap(); sleep(1); shot("kind-\(k.prefix(9))"); XCTAssertTrue(app.buttons["save"].isEnabled, k) }
        app.buttons["Cancel"].firstMatch.tap(); app.buttons["Throw away"].firstMatch.tap(); XCTAssertTrue(wait("4 alarms")); XCTAssertFalse(call("/log").contains("commit"))
    }

    func testM1_SavedDeleteIsSilentWithoutAnotherRead() {
        start("few", "4 alarms · 3 upcoming"); call("/pixel/f2/delete"); again(); turnOn(); XCTAssertEqual(setCount(), "2")
        card("Dinner").tap(); mode("writeonly"); app.buttons["delete"].tap(); app.alerts.buttons["Delete"].tap(); sleep(5)
        XCTAssertTrue(wait("2 alarms · 1 upcoming")); XCTAssertEqual(setCount(), "1"); shot("deleted-offline"); mode("plain"); turnOff()
    }
    func testM2_ChangedAfterLostAnswerIsNotTakenForSaved() {
        start("few", "4 alarms · 3 upcoming"); app.buttons["new"].tap(); mode("lostblind"); app.buttons["save"].tap(); XCTAssertTrue(text("failed").contains("not known")); shot("notknown")
        mode("plain"); let f = app.textFields["name"].firstMatch.exists ? app.textFields["name"].firstMatch : app.textViews["name"].firstMatch; f.tap(); f.typeText("Zebra"); app.buttons["save"].tap()
        XCTAssertTrue(text("failed").contains("changed on another phone")); XCTAssertFalse(call("/read/alarms").contains("Zebra"))
    }
    func testM3_ExtraGoesWithItsAlarm() {
        start("few", "4 alarms · 3 upcoming"); call("/pixel/f2/delete"); again(); turnOn()
        card("Dinner").tap(); tapLast("again-30"); sleep(4); XCTAssertEqual(setCount(), "3")
        card("Dinner").tap(); app.switches["enabled"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap(); sleep(5); app.buttons["done"].tap(); XCTAssertEqual(setCount(), "1"); turnOff()
    }
    func testM4_OffWhileSetting() {
        start("few", "4 alarms · 3 upcoming"); turnOn(); turnOff()
        for wait in [100_000, 400_000, 900_000] as [UInt32] {
            app.buttons["ringline"].tap(); let sw = app.switches["ringswitch"].firstMatch; sw.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap(); usleep(wait)
            app.buttons["done"].tap(); if app.buttons["account"].firstMatch.waitForExistence(timeout: 3) { app.buttons["account"].firstMatch.tap(); confirmSignOut() }
            XCTAssertTrue(app.buttons["signin"].waitForExistence(timeout: 15)); app.terminate(); open(); sleep(2); app.buttons["signin"].tap(); XCTAssertTrue(self.wait("4 alarms")); sleep(2)
            app.buttons["ringline"].tap(); sleep(1); XCTAssertFalse(id("others").exists); XCTAssertFalse(id("strangers").exists, "left behind after \(wait)"); XCTAssertEqual(app.switches["ringswitch"].firstMatch.value as? String, "0"); app.buttons["done"].tap()
        }
    }
    func testM5_OrphansOfADeletedCopy() {
        let dir = ["RINGWISE_SHARED": "/tmp/ringwise-shared-test"]
        mode("few"); open(dir); if !app.buttons["signin"].waitForExistence(timeout: 2) { app.buttons["account"].firstMatch.tap(); confirmSignOut(); sleep(3) }
        app.buttons["signin"].tap(); XCTAssertTrue(wait("4 alarms")); turnOn(); XCTAssertEqual(setCount(), "150"); app.terminate()
        open(dir.merging(["RINGWISE_FORGET": "1"]) { $1 }); XCTAssertTrue(wait("4 alarms")); sleep(2)
        app.buttons["ringline"].tap(); sleep(1); for _ in 0..<3 where !id("others").exists { app.swipeUp() }
        XCTAssertTrue(id("others").exists); shot("orphans"); id("clean").tap(); app.alerts.buttons["Remove"].tap(); // 150 removals take a few seconds, and iOS's list of alarms can arrive once more from before
        // them: wait until the row has stayed gone for 4 s (at most 40 s).
        var waited = 0, goneFor = 0; while goneFor < 4 && waited < 40 { sleep(2); waited += 2; goneFor = id("others").exists ? 0 : goneFor + 2 }
        XCTAssertFalse(id("others").exists); XCTAssertFalse(id("strangers").exists)
    }
    func testM6_RenamedWhileSnoozed() {
        let env = ["RINGWISE_SNOOZE": "70"]
        mode("soonish"); signedOut(); open(env); app.buttons["signin"].tap(); XCTAssertTrue(wait("2 alarms · 2 upcoming")); call("/pixel/o/delete"); again(); turnOn(); app.terminate()
        var rang = false
        for _ in 0..<100 { sleep(2); if board.buttons["Snooze 10 min"].firstMatch.exists { rang = true; break } }
        XCTAssertTrue(rang); board.buttons["Snooze 10 min"].firstMatch.tap(); let tapped = Date(); sleep(25)
        call("/pixel/s/Later"); open(env); XCTAssertTrue(wait("Later")); sleep(3); shot("renamed-snoozed"); XCTAssertTrue(has("ringing or snoozed was changed")); XCTAssertFalse(id("extra").exists); XCTAssertEqual(setCount(), "2") // the snoozed one, and a reminder to open Ringwise for the change
        app.terminate(); XCTAssertTrue(board.buttons["Stop"].firstMatch.waitForExistence(timeout: 90)); let after = Date().timeIntervalSince(tapped); print("NOTE second ring after", after); shot("second-ring")
        XCTAssertTrue(after > 64 && after < 78, "\(after)")
        board.buttons["Stop"].firstMatch.tap(); sleep(3); open(env); XCTAssertTrue(wait("1 upcoming")); sleep(4); shot("after"); print("NOTE problem", text("ringproblem"), "stop on screen", board.buttons["Stop"].exists); XCTAssertEqual(setCount(), "1"); shot("after2"); XCTAssertFalse(has("ringing or snoozed was changed")); turnOff()
    }
    func testM7_DeletedWhileSnoozed() {
        let env = ["RINGWISE_SNOOZE": "60"]
        mode("soonish"); signedOut(); open(env); app.buttons["signin"].tap(); XCTAssertTrue(wait("2 alarms · 2 upcoming")); call("/pixel/o/delete"); again(); turnOn(); app.terminate()
        var rang = false
        for _ in 0..<100 { sleep(2); if board.buttons["Snooze 10 min"].firstMatch.exists { rang = true; break } }
        XCTAssertTrue(rang); board.buttons["Snooze 10 min"].firstMatch.tap(); sleep(10)
        call("/pixel/s/delete"); open(env); XCTAssertTrue(wait("0 alarms")); sleep(3); XCTAssertEqual(setCount(), "0"); app.terminate(); sleep(65); XCTAssertFalse(board.buttons["Stop"].exists); open(env); turnOff()
    }
    func testN1_OneRefusedDate() {
        start("three", "1 alarm · 1 upcoming"); turnOn(); XCTAssertEqual(setCount(), "3"); app.terminate()
        call("/pixel/t/Renamed"); open(["RINGWISE_REFUSE": "2-2"]); XCTAssertTrue(wait("Renamed")); sleep(5); shot("refused"); XCTAssertEqual(setCount(), "4"); XCTAssertTrue(has("iOS refused 1 alarms")) // three rings, each once, and a reminder for the one that could not be renamed
        app.terminate(); open(); XCTAssertTrue(wait("Renamed")); sleep(5); XCTAssertEqual(setCount(), "3"); XCTAssertFalse(has("iOS refused")); turnOff()
    }
    func testN2_AllRefusedKeepsOld() {
        start("three", "1 alarm · 1 upcoming"); turnOn(); app.terminate()
        call("/pixel/t/Renamed"); open(["RINGWISE_REFUSE": "1-99"]); XCTAssertTrue(wait("Renamed")); sleep(5); XCTAssertEqual(setCount(), "3"); XCTAssertTrue(has("iOS refused")); app.terminate(); open(); sleep(5); XCTAssertEqual(setCount(), "3"); turnOff()
    }
    func testN3_ReminderRefused() {
        // Moves later, refused: the old one still comes in time and stays.
        start("few", "4 alarms · 3 upcoming"); turnOn(); XCTAssertEqual(setCount(), "150"); app.terminate()
        call("/pixel/f1/delete"); open(["RINGWISE_REFUSE": "2-2"]); XCTAssertTrue(wait("3 alarms · 2 upcoming")); sleep(6); XCTAssertEqual(setCount(), "150"); app.terminate(); open(); sleep(6); XCTAssertEqual(setCount(), "150"); turnOff()
        // Moves sooner, refused: the old one would be too late, so it gives up its slot.
        start("few", "4 alarms · 3 upcoming"); turnOn(); app.terminate()
        call("/pixel/f4/on"); open(["RINGWISE_REFUSE": "2-2"]); XCTAssertTrue(wait("4 upcoming")); sleep(6); XCTAssertEqual(setCount(), "150"); XCTAssertFalse(has("iOS refused")); turnOff()
        // Refused every time: says so, and the next opening puts it right.
        start("few", "4 alarms · 3 upcoming"); turnOn(); app.terminate()
        call("/pixel/f4/on"); open(["RINGWISE_REFUSE": "2-99"]); XCTAssertTrue(wait("4 upcoming")); sleep(6); shot("no-reminder"); XCTAssertTrue(has("iOS did not take")); app.terminate(); open(); sleep(6); XCTAssertEqual(setCount(), "150"); XCTAssertFalse(has("iOS did not take")); turnOff()
    }
    func testN4_SameFormAgainAfterLostAnswer() {
        start("few", "4 alarms · 3 upcoming"); app.buttons["new"].tap(); mode("lostblind"); app.buttons["save"].tap(); XCTAssertTrue(text("failed").contains("not known"))
        mode("plain"); app.buttons["save"].tap(); XCTAssertTrue(wait("5 alarms · 4 upcoming")); XCTAssertFalse(app.buttons["save"].exists)
    }
    func testN5_NearRingRefusedIsTheDeadline() {
        start("few", "4 alarms · 3 upcoming"); turnOn(); app.terminate()
        call("/pixel/f4/on"); open(["RINGWISE_REFUSE": "1-99"]); XCTAssertTrue(wait("4 upcoming")); sleep(6); shot("near"); XCTAssertTrue(text("ringdetail").contains("Not used") && text("ringdetail").contains("5:00"), text("ringdetail")); XCTAssertTrue(has("iOS refused"))
        app.terminate(); open(); sleep(6); XCTAssertEqual(setCount(), "150"); turnOff()
    }
    func testN6_TimePassedBeforeItWasSaved() {
        mode("few"); signedOut(); open(["RINGWISE_DRAFT_MIN": "2"]); app.buttons["signin"].tap(); XCTAssertTrue(wait("4 alarms")); app.buttons["new"].tap(); mode("blackhole"); app.buttons["save"].tap(); XCTAssertTrue(text("failed").contains("not known"))
        sleep(125); mode("plain"); call("/clearlog"); app.buttons["save"].tap(); sleep(4); XCTAssertTrue(text("failed").contains("time has passed")); shot("passed"); XCTAssertFalse(app.buttons["save"].isEnabled); XCTAssertFalse(call("/log").contains("commit"))
        // A new name alone is not a new time.
        let f = app.textFields["name"].firstMatch.exists ? app.textFields["name"].firstMatch : app.textViews["name"].firstMatch
        f.tap(); f.typeText("Renamed"); XCTAssertFalse(app.buttons["save"].isEnabled); id("kind").tap(); app.buttons["Daily"].firstMatch.tap(); sleep(1); XCTAssertTrue(app.buttons["save"].isEnabled)
        // The first one did arrive after all: found, not made again.
        mode("few"); signedOut(); open(["RINGWISE_DRAFT_MIN": "2"]); app.buttons["signin"].tap(); XCTAssertTrue(wait("4 alarms")); app.buttons["new"].tap(); mode("lostblind"); app.buttons["save"].tap(); XCTAssertTrue(text("failed").contains("not known"))
        sleep(125); mode("plain"); app.buttons["save"].tap(); XCTAssertTrue(wait("5 alarms · 3 upcoming")); XCTAssertFalse(app.buttons["save"].exists)
    }
    func testN7_RenamedBeforeTheLateRetry() {
        for (m, arrived) in [("blackhole", false), ("lostblind", true)] {
            mode("few"); signedOut(); open(["RINGWISE_DRAFT_MIN": "2"]); app.buttons["signin"].tap(); XCTAssertTrue(wait("4 alarms")); app.buttons["new"].tap(); mode(m); app.buttons["save"].tap(); XCTAssertTrue(text("failed").contains("not known"))
            sleep(125); mode("plain"); let f = app.textFields["name"].firstMatch.exists ? app.textFields["name"].firstMatch : app.textViews["name"].firstMatch; f.tap(); f.typeText("Zebra"); call("/clearlog"); app.buttons["save"].tap(); sleep(4)
            XCTAssertTrue(text("failed").contains(arrived ? "had arrived" : "time has passed"), m); XCTAssertFalse(app.buttons["save"].isEnabled); XCTAssertFalse(call("/log").contains("commit")); XCTAssertFalse(call("/read/alarms").contains("Zebra"))
        }
    }
}
