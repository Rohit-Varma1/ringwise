import XCTest
final class T: XCTestCase {
    let app = XCUIApplication()
    let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    func shot(_ n: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = n; a.lifetime = .keepAlways; add(a) }
    func find(_ id: String) -> XCUIElement {
        let e = app.buttons[id].firstMatch
        for _ in 0..<12 where !(e.exists && e.isHittable) { app.swipeUp(velocity: .slow) }
        return e
    }
    func allow() {
        app.launch()
        let b = app.buttons["allow"]
        if b.waitForExistence(timeout: 3) {
            b.tap()
            sleep(2); shot("prompt")
            let ok = board.buttons["Allow"]
            if ok.waitForExistence(timeout: 5) { ok.tap() }
            sleep(1)
        }
        if app.staticTexts["permission"].label.contains("not allowed") { // the iOS 27 simulator denies without asking
            app.buttons["Open Settings"].tap(); sleep(12)
            let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences"); shot("settings")
            func go(_ n: String) { let c = settings.buttons[n].firstMatch.exists ? settings.buttons[n].firstMatch : settings.staticTexts[n].firstMatch; for _ in 0..<12 where !(c.exists && c.isHittable) { settings.swipeUp(velocity: .slow) }; if c.exists { c.tap() }; sleep(3) }
            if settings.staticTexts["General"].exists { go("Apps"); go("Ringwise Test") }
            shot("settings2")
            print("SWITCHES", settings.switches.allElementsBoundByIndex.map { $0.label })
            let t = settings.switches.firstMatch
            if t.waitForExistence(timeout: 5) { t.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap(); sleep(1); shot("settings3") }
            app.activate(); sleep(2)
        }
        shot("main")
    }
    func test1Permission() { allow(); XCTAssertEqual(app.staticTexts["permission"].label, "Alarms are allowed") }
    func test2Count() { allow(); find("count").tap(); sleep(25); app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast); shot("count"); let said = app.staticTexts["message"].label; print("COUNTMSG", said); XCTAssertTrue(said.contains("iOS took")); XCTAssertEqual(app.staticTexts["setnow"].label, "No test alarm is set") }
    func test3Remove() {
        allow(); find("set-backup").tap(); sleep(2)
        app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast); shot("set"); XCTAssertEqual(app.staticTexts["setnow"].label, "Set now")
        app.terminate(); app.launch(); XCTAssertEqual(app.staticTexts["setnow"].label, "Set now")
        find("removeall").tap(); sleep(1); XCTAssertEqual(app.staticTexts["setnow"].label, "No test alarm is set"); shot("removed")
    }
    func ring(_ kind: String, _ after: (XCUIApplication) -> Void) {
        allow(); app.buttons["1 min"].firstMatch.tap(); find("set-\(kind)").tap(); sleep(2); shot("\(kind)-set"); XCTAssertTrue(app.staticTexts["message"].isHittable && app.staticTexts["message"].label.hasPrefix("Set for")); app.terminate()
        for s in stride(from: 0, to: 80, by: 10) { sleep(10); if s >= 50 { shot("\(kind)-\(s+10)"); if board.buttons["Stop"].exists || board.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Ringwise test'")).count > 0 { break } } }
        print("RINGTREE \(kind)", board.debugDescription.components(separatedBy: "\n").filter { $0.contains("Button") || $0.contains("Ringwise") }.joined(separator: "\n"))
        after(board)
    }
    func test4Basic() { ring("basic") { b in let s = b.buttons["Stop"].firstMatch; if s.exists { s.tap() }; sleep(2); self.shot("basic-stopped") } }
    // A second ring counts only if the first really went away in between.
    func test5Snooze() {
        ring("snooze") { b in
            let z = b.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'snooze'")).firstMatch
            XCTAssertTrue(z.exists); z.tap(); let tapped = Date()
            sleep(20); self.shot("snooze-quiet"); XCTAssertFalse(b.buttons["Stop"].exists, "still ringing 20 s after Snooze")
            XCTAssertTrue(b.buttons["Stop"].waitForExistence(timeout: 70), "never rang again")
            print("SECOND after", Date().timeIntervalSince(tapped)); self.shot("snooze-again")
            b.buttons["Stop"].firstMatch.tap(); sleep(75); self.shot("snooze-ended"); XCTAssertFalse(b.buttons["Stop"].exists, "rang after Stop")
        }
    }
    func test6Backup() { ring("backup") { b in let s = b.buttons["Stop"].firstMatch; if s.exists { s.tap() }; sleep(115); self.shot("backup-second"); print("SECOND", b.buttons["Stop"].exists); if b.buttons["Stop"].exists { b.buttons["Stop"].firstMatch.tap() } } }
    func test7Own() { ring("ownSnooze") { b in let z = b.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'snooze'")).firstMatch; if z.exists { z.tap() }; sleep(20); self.shot("own-20"); sleep(50); self.shot("own-70"); let s = b.buttons["Stop"].firstMatch; if s.exists { s.tap() }; sleep(2) } }
    func test8Open() { ring("open") { b in let o = b.buttons["Open"].firstMatch; print("OPENBTN", o.exists); if o.exists { o.tap() }; sleep(5); self.shot("open-after"); print("OPENED", self.app.state == .runningForeground); if b.buttons["Stop"].exists { b.buttons["Stop"].firstMatch.tap() } } }
    func test9Sound() { ring("sound") { b in if b.buttons["Stop"].exists { b.buttons["Stop"].firstMatch.tap() }; sleep(2) } }
    func top() { for _ in 0..<3 { app.swipeDown(velocity: .fast) } }
    func testA_countCutShort() {
        allow(); let c = find("count"); c.tap(); usleep(400_000); app.terminate(); app.launch()
        shot("cut"); XCTAssertEqual(app.staticTexts["setnow"].label, "Set now", "must be cut while alarms are set")
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'another app'")).firstMatch.exists)
        find("count").tap(); sleep(25); top(); shot("again")
        XCTAssertEqual(app.staticTexts["setnow"].label, "No test alarm is set")
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'another app'")).firstMatch.exists)
    }
    func testB_cutThenRemove() {
        allow(); find("count").tap(); usleep(400_000); app.terminate(); app.launch()
        XCTAssertEqual(app.staticTexts["setnow"].label, "Set now")
        app.buttons["removeall"].tap(); sleep(3); shot("removed"); XCTAssertEqual(app.staticTexts["setnow"].label, "No test alarm is set")
    }
}
