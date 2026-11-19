import XCTest

/// Taps through the app on a real iPhone or the simulator.
///
/// The VPN tests need a device: the simulator has only a stand-in tunnel, so they skip there.
/// The first connect on a phone shows iOS's "Add VPN Configurations" prompt; the tests tap Allow,
/// but iOS then asks for the passcode once, which a person has to enter.
///
/// The speed test uses 100–200 MB, so it runs only when `OPENLANE_SPEED=1` is set
/// (`TEST_RUNNER_OPENLANE_SPEED=1 xcodebuild test …`).
@MainActor
final class OpenlaneUITests: XCTestCase {
    private var app: XCUIApplication!
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launch()
        skipOnboardingIfShown()
    }

    // MARK: Screens

    func testOnboardingPages() {
        openTab("Settings")
        let replay = app.buttons["Show welcome screens"]
        scrollTo(replay)
        replay.tap()

        XCTAssertTrue(app.staticTexts["Private by default"].waitForExistence(timeout: 5))
        app.buttons["Continue"].tap()
        XCTAssertTrue(app.staticTexts["Servers around the world"].waitForExistence(timeout: 5))
        app.buttons["Continue"].tap()
        XCTAssertTrue(app.staticTexts["One tap and you're on"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Skip"].exists, "Skip should be gone on the last page")
        app.buttons["Get started"].tap()
        XCTAssertTrue(app.tabBars.buttons["Connect"].waitForExistence(timeout: 5))
    }

    func testEveryTabOpens() {
        openTab("Connect")
        XCTAssertTrue(app.buttons["connect.power"].waitForExistence(timeout: 5))
        openTab("Locations")
        XCTAssertTrue(app.navigationBars["Locations"].waitForExistence(timeout: 5))
        openTab("Speed")
        XCTAssertTrue(app.buttons["speed.start"].waitForExistence(timeout: 5))
        openTab("Settings")
        XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 5))
    }

    func testSettingsPagesAndToggles() {
        openTab("Settings")

        // Each toggle flips and flips back, so settings end where they started.
        for name in ["Auto-connect", "Kill switch", "Local network"] {
            let toggle = app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
            scrollTo(toggle)
            let before = toggle.value as? String
            flip(toggle)
            XCTAssertNotEqual(toggle.value as? String, before, "\(name) didn't change")
            flip(toggle)
            XCTAssertEqual(toggle.value as? String, before, "\(name) didn't change back")
        }

        openSettingsPage("Protocol", title: "Protocol")
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Automatic'")).firstMatch.exists)
        goBack()

        openSettingsPage("Auto-connect rules", title: "Auto-connect rules")
        XCTAssertTrue(app.switches["Connect on Wi-Fi"].exists)
        XCTAssertTrue(app.switches["Connect on mobile data"].exists)
        goBack()

        openSettingsPage("Block threats and ads", title: "Protection")
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Off'")).firstMatch.exists)
        goBack()

        for theme in ["Dark", "Light", "System"] {
            let button = app.buttons[theme]
            scrollTo(button)
            button.tap()
            XCTAssertTrue(button.isSelected, "\(theme) theme isn't selected")
        }
    }

    func testCustomDnsRejectsBadAddress() {
        openTab("Settings")
        let field = app.textFields["Custom DNS, e.g. 1.1.1.1"]
        scrollTo(field)
        field.tap()
        field.clearText()
        field.typeText("999.1")
        app.buttons["Use"].tap()
        XCTAssertTrue(app.staticTexts["Enter an IPv4 address like 1.1.1.1"].waitForExistence(timeout: 3))
        field.clearText()
        if app.buttons["Done"].exists { app.buttons["Done"].tap() }
    }

    func testProfileSaveAndDelete() {
        openTab("Settings")
        openSettingsPage("Profiles", title: "Profiles")
        let name = "UITest \(Int.random(in: 100...999))"
        let field = app.textFields["Name, e.g. Travel"]
        field.tap()
        field.typeText(name)
        app.buttons["Save"].tap()

        let saved = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
        XCTAssertTrue(saved.waitForExistence(timeout: 3), "The new profile isn't listed")
        saved.swipeLeft()
        app.buttons["Delete"].tap()
        XCTAssertFalse(saved.waitForExistence(timeout: 2), "The profile wasn't deleted")
        goBack()
    }

    func testLocationsListSearchAndFavourites() {
        openTab("Locations")
        let fastest = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Fastest server'")).firstMatch
        XCTAssertTrue(fastest.waitForExistence(timeout: 60), "The server list didn't load")

        let search = app.searchFields.firstMatch
        if !search.exists { app.swipeDown() }
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText("Japan")
        let japan = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Japan'")).firstMatch
        XCTAssertTrue(japan.waitForExistence(timeout: 5), "Searching Japan found nothing")
        XCTAssertFalse(fastest.exists, "Fastest server should hide while searching")
        // iOS 26 names the button Close, older versions Cancel.
        let close = app.buttons.matching(NSPredicate(format: "label IN {'Close', 'Cancel'}")).firstMatch
        if close.exists { close.tap() } else { search.clearText() }

        let favourites = app.navigationBars["Locations"].descendants(matching: .any)
            .matching(NSPredicate(format: "label == 'Favourites'")).firstMatch
        XCTAssertTrue(favourites.waitForExistence(timeout: 5), "No Favourites button")
        favourites.tap()
        XCTAssertFalse(fastest.waitForExistence(timeout: 2), "Fastest server should hide when showing favourites")
        favourites.tap()
        XCTAssertTrue(fastest.waitForExistence(timeout: 5))
    }

    // MARK: VPN (device only)

    func testFullVpnConnectsAndChangesIp() async throws {
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()

        let home = try await trace()
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        try waitForStatus("Protected", timeout: 120)
        dismissReviewIfShown()

        let tunnelled = try await trace()
        print("Openlane UI test: without VPN loc=\(home.loc), with VPN loc=\(tunnelled.loc)")
        XCTAssertNotEqual(tunnelled.ip, home.ip, "The public address didn't change, so traffic isn't going through the VPN")

        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
        let after = try await trace()
        XCTAssertEqual(after.ip, home.ip, "The internet didn't go back to normal after disconnecting")
    }

    func testDnsOnlyBlocksChosenDomainAndKeepsIp() async throws {
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()

        let domain = "example.com"
        setBlockedDomain(domain, blocked: true)
        defer { setBlockedDomain(domain, blocked: false) }

        openTab("Connect")
        app.buttons["DNS only"].tap()
        let home = try await trace()
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        try waitForStatus("Secure DNS on", timeout: 60)
        dismissReviewIfShown()

        let withDns = try await trace()
        XCTAssertEqual(withDns.ip, home.ip, "DNS only shouldn't change the public address")
        let blocked = await reachable("https://\(domain)/")
        XCTAssertFalse(blocked, "\(domain) still loads, but it's on the blocked list")

        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
        app.buttons["Full VPN"].tap()
    }

    func testSpeedTestRuns() throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["OPENLANE_SPEED"] == "1",
                          "Set TEST_RUNNER_OPENLANE_SPEED=1 to run the speed test (uses 100–200 MB)")
        openTab("Speed")
        let start = app.buttons["speed.start"]
        start.tap()
        XCTAssertTrue(app.buttons["Stop"].waitForExistence(timeout: 5))
        let again = app.buttons.matching(NSPredicate(format: "label == 'Test again'")).firstMatch
        XCTAssertTrue(again.waitForExistence(timeout: 90), "The speed test didn't finish")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label IN {'Great', 'Good', 'Okay', 'Slow'}")).firstMatch.exists)
    }

    // MARK: Helpers

    private func skipOnboardingIfShown() {
        let skip = app.buttons["Skip"]
        if skip.waitForExistence(timeout: 3) { skip.tap() }
    }

    private func openTab(_ name: String) {
        let tab = app.tabBars.buttons[name]
        XCTAssertTrue(tab.waitForExistence(timeout: 5), "No \(name) tab")
        tab.tap()
    }

    private func openSettingsPage(_ row: String, title: String) {
        let link = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", row)).firstMatch
        scrollTo(link)
        link.tap()
        XCTAssertTrue(app.navigationBars[title].waitForExistence(timeout: 5), "\(title) didn't open")
    }

    /// Taps the switch itself: tapping a SwiftUI toggle's label does nothing.
    private func flip(_ toggle: XCUIElement) {
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
    }

    private func goBack() {
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }

    private func scrollTo(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        var tries = 0
        while !(element.exists && element.isHittable) && tries < 8 {
            app.swipeUp(velocity: .slow)
            tries += 1
        }
        while !(element.exists && element.isHittable) && tries < 16 {
            app.swipeDown(velocity: .slow)
            tries += 1
        }
        XCTAssertTrue(element.exists, "Couldn't find \(element)", file: file, line: line)
    }

    private func status() -> String { app.staticTexts["connect.status"].label }

    private func waitForStatus(_ text: String, timeout: TimeInterval, file: StaticString = #filePath, line: UInt = #line) throws {
        let label = app.staticTexts["connect.status"]
        let done = expectation(for: NSPredicate(format: "label == %@", text), evaluatedWith: label)
        let result = XCTWaiter.wait(for: [done], timeout: timeout)
        if result != .completed {
            let detail = app.staticTexts["connect.detail"].exists ? app.staticTexts["connect.detail"].label : ""
            XCTFail("Waited \(Int(timeout)) s for \"\(text)\", but it says \"\(label.label)\" (\(detail))", file: file, line: line)
            throw XCTSkip("Stopping this test")
        }
    }

    private func ensureDisconnected() async throws {
        let power = app.buttons["connect.power"]
        XCTAssertTrue(power.waitForExistence(timeout: 5))
        if power.label == "Disconnect" {
            power.tap()
            try waitForStatus("Not protected", timeout: 30)
        }
    }

    private func requireDevice() throws {
        #if targetEnvironment(simulator)
        throw XCTSkip("The simulator can't run VPNs")
        #endif
    }

    /// iOS's "Add VPN Configurations" prompt. iOS then asks for the passcode, which a person enters.
    private func allowVpnConfigurationIfAsked() {
        let allow = springboard.buttons["Allow"]
        if allow.waitForExistence(timeout: 4) {
            allow.tap()
            print("Openlane UI test: enter the iPhone passcode to add the VPN configuration")
        }
    }

    private func dismissReviewIfShown() {
        for source in [app!, springboard] {
            let notNow = source.buttons["Not Now"]
            if notNow.waitForExistence(timeout: 3) { notNow.tap(); return }
        }
    }

    private func setBlockedDomain(_ domain: String, blocked: Bool) {
        openTab("Settings")
        openSettingsPage("Block threats and ads", title: "Protection")
        let row = app.staticTexts[domain]
        if blocked && !row.exists {
            let field = app.textFields["example.com"]
            scrollTo(field)
            field.tap()
            field.typeText(domain)
            app.buttons["Block"].tap()
            XCTAssertTrue(row.waitForExistence(timeout: 3), "\(domain) wasn't added")
        } else if !blocked && row.exists {
            scrollTo(row)
            row.swipeLeft()
            app.buttons["Delete"].tap()
            XCTAssertFalse(row.waitForExistence(timeout: 2), "\(domain) wasn't removed")
        }
        goBack()
    }

    // MARK: Network checks, made by the test runner (its traffic follows the VPN like any app's)

    private struct Trace { let ip: String; let loc: String }

    private func session() -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.requestCachePolicy = .reloadIgnoringLocalAndRemoteCacheData
        return URLSession(configuration: config)
    }

    /// Cloudflare's trace page: the address and country traffic leaves from.
    private func trace() async throws -> Trace {
        var lastError: Error?
        for _ in 0..<3 {
            do {
                let (data, _) = try await session().data(from: URL(string: "https://www.cloudflare.com/cdn-cgi/trace")!)
                let fields = Dictionary(uniqueKeysWithValues: String(decoding: data, as: UTF8.self)
                    .split(separator: "\n")
                    .compactMap { line -> (String, String)? in
                        let parts = line.split(separator: "=", maxSplits: 1).map(String.init)
                        return parts.count == 2 ? (parts[0], parts[1]) : nil
                    })
                return Trace(ip: fields["ip"] ?? "", loc: fields["loc"] ?? "")
            } catch {
                lastError = error
                try await Task.sleep(for: .seconds(2))
            }
        }
        throw lastError ?? URLError(.unknown)
    }

    private func reachable(_ url: String) async -> Bool {
        do {
            _ = try await session().data(from: URL(string: url)!)
            return true
        } catch {
            return false
        }
    }
}

private extension XCUIElement {
    func clearText() {
        guard let text = value as? String, !text.isEmpty, text != placeholderValue else { return }
        tap()
        typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: text.count))
    }
}
