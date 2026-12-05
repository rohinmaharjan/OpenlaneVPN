import XCTest

/// Taps through the app on a real iPhone or the simulator.
///
/// The VPN tests need a device: the simulator has only a stand-in tunnel, so they skip there.
/// The first connect on a phone shows iOS's "Add VPN Configurations" prompt; the tests tap Allow,
/// but iOS then asks for the passcode once, which a person has to enter.
///
/// The speed test uses 100–200 MB, so it runs only when `QUIETROUTE_SPEED=1` is set
/// (`TEST_RUNNER_QUIETROUTE_SPEED=1 xcodebuild test …`).
@MainActor
final class QuietrouteUITests: XCTestCase {
    private var app: XCUIApplication!
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launch()
        skipOnboardingIfShown()
    }

    /// Every test ends with the VPN off, passed or failed: with the kill switch on, a tunnel left
    /// running to a dead server keeps the phone offline, and then the next tests can't even launch.
    /// Set by a test that must leave the VPN on (the first half of the reboot test).
    private var leaveConnected = false

    override func tearDown() async throws {
        guard !leaveConnected, let app else { return }
        if app.state != .runningForeground { app.activate() }
        let tab = tabButton("Connect")
        guard tab.exists else { return }
        tab.tap()
        let power = app.buttons["connect.power"]
        guard power.waitForExistence(timeout: 3) else { return }
        if power.label == "Disconnect" || status() == "Internet blocked" {
            power.tap()
            _ = waitForStatusQuietly("Not protected", timeout: 30)
        }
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
        XCTAssertTrue(tabButton("Connect").waitForExistence(timeout: 5))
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

        let search = openSearch()
        XCTAssertTrue(search.exists)
        search.typeText("Japan")
        let japan = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Japan'")).firstMatch
        XCTAssertTrue(japan.waitForExistence(timeout: 5), "Searching Japan found nothing")
        XCTAssertFalse(fastest.exists, "Fastest server should hide while searching")
        closeSearch()

        var favourites = app.navigationBars["Locations"].descendants(matching: .any)
            .matching(NSPredicate(format: "label == 'Favourites'")).firstMatch
        if !favourites.waitForExistence(timeout: 3) { // iPad keeps the toolbar outside the navigation bar
            favourites = app.descendants(matching: .any)
                .matching(NSPredicate(format: "label == 'Favourites' AND (elementType == %d OR elementType == %d)",
                                      XCUIElement.ElementType.button.rawValue, XCUIElement.ElementType.toggle.rawValue)).firstMatch
        }
        XCTAssertTrue(favourites.waitForExistence(timeout: 5), "No Favourites button")
        favourites.tap()
        XCTAssertFalse(fastest.waitForExistence(timeout: 2), "Fastest server should hide when showing favourites")
        favourites.tap()
        XCTAssertTrue(fastest.waitForExistence(timeout: 5))
    }

    /// App Store screenshots, on the simulator's stand-in tunnel. Runs only with
    /// `TEST_RUNNER_QUIETROUTE_SHOTS=<folder>`; see `../fastlane/take-ios-screenshots.sh`.
    func testStoreScreenshots() async throws {
        guard let dir = ProcessInfo.processInfo.environment["QUIETROUTE_SHOTS"], !dir.isEmpty else {
            throw XCTSkip("Run with take-ios-screenshots.sh")
        }
        func shot(_ name: String, settle stat: String? = nil) {
            dismissReviewIfShown() // the "Enjoying Quietroute?" prompt can come up after a connect
            sleep(1) // let animations settle
            if let stat {
                // The traffic figures roll to a new value every second: shoot just after one lands.
                let before = self.stat(stat)
                let deadline = Date().addingTimeInterval(3)
                while self.stat(stat) == before && Date() < deadline { usleep(50_000) }
                usleep(700_000)
            }
            print("[shots] \(name)")
            let png = XCUIScreen.main.screenshot().pngRepresentation
            try? png.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
        }
        setTheme("Light")

        // 1. Connected
        openTab("Connect")
        app.buttons["Full VPN"].tap()
        let power = app.buttons["connect.power"]
        XCTAssertTrue(power.waitForExistence(timeout: 5))
        if power.label == "Disconnect" { power.tap(); try waitForStatus("Not protected", timeout: 30) }
        // Wait for the server list so the card shows a real country.
        openTab("Locations")
        let fastest = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Fastest server'")).firstMatch
        XCTAssertTrue(fastest.waitForExistence(timeout: 60), "The server list didn't load")
        openTab("Connect")
        power.tap()
        try waitForStatus("Protected", timeout: 30)
        sleep(2)
        shot("1-connected", settle: "Download")

        // 2. Locations
        openTab("Locations")
        XCTAssertTrue(fastest.waitForExistence(timeout: 10))
        shot("2-locations")

        // 3. DNS only
        openTab("Connect")
        power.tap()
        try waitForStatus("Not protected", timeout: 30)
        app.buttons["DNS only"].tap()
        power.tap()
        try waitForStatus("Secure DNS on", timeout: 30)
        sleep(2)
        shot("3-dns-only", settle: "Lookups")
        power.tap()
        try waitForStatus("Not protected", timeout: 30)
        app.buttons["Full VPN"].tap()

        // 4. Settings
        openTab("Settings")
        XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 5))
        shot("4-settings")

        // 5. Welcome
        let replay = app.buttons["Show welcome screens"]
        scrollTo(replay)
        replay.tap()
        XCTAssertTrue(app.staticTexts["Private by default"].waitForExistence(timeout: 5))
        shot("5-welcome")
        app.buttons["Skip"].tap()

        // 6. Connected, dark
        setTheme("Dark")
        openTab("Connect")
        power.tap()
        try waitForStatus("Protected", timeout: 30)
        sleep(2)
        shot("6-connected-dark", settle: "Download")
        // The shots are taken; turning off is tidy-up, so a missed tap is tapped again, not failed.
        for _ in 0..<3 where !waitForStatusQuietly("Not protected", timeout: 0) {
            dismissReviewIfShown()
            if power.label == "Disconnect" { power.tap() }
            _ = waitForStatusQuietly("Not protected", timeout: 10)
        }
        setTheme("System")
        print("[shots] done")
    }

    private func setTheme(_ theme: String) {
        openTab("Settings")
        let button = app.buttons[theme]
        scrollTo(button)
        button.tap()
        app.swipeDown(velocity: .fast)
        app.swipeDown(velocity: .fast)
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
        print("Quietroute UI test: without VPN loc=\(home.loc), with VPN loc=\(tunnelled.loc)")
        XCTAssertNotEqual(tunnelled.ip, home.ip, "The public address didn't change, so traffic isn't going through the VPN")

        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
        let after = try await trace()
        XCTAssertEqual(after.ip, home.ip, "The internet didn't go back to normal after disconnecting")
    }

    func testDnsOnlyBlocksChosenDomainAndKeepsIp() async throws {
        continueAfterFailure = true // so the settings are put back even when a check fails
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
        print("Quietroute UI test: DNS only with \(domain) blocked, it resolves to \(resolve(domain) ?? "nothing"), IPv6 \(resolve(domain, family: AF_INET6) ?? "nothing")")
        try await expectBlockedInApps(domain)

        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
        app.buttons["Full VPN"].tap()
    }

    func testSpeedTestRuns() throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["QUIETROUTE_SPEED"] == "1",
                          "Set TEST_RUNNER_QUIETROUTE_SPEED=1 to run the speed test (uses 100–200 MB)")
        openTab("Speed")
        let start = app.buttons["speed.start"]
        start.tap()
        XCTAssertTrue(app.buttons["Stop"].waitForExistence(timeout: 5))
        let again = app.buttons.matching(NSPredicate(format: "label == 'Test again'")).firstMatch
        XCTAssertTrue(again.waitForExistence(timeout: 90), "The speed test didn't finish")
        let verdict = app.staticTexts.matching(NSPredicate(
            format: "label IN {'Great connection', 'Good connection', 'Okay for browsing', 'Slow connection'}")).firstMatch
        scrollTo(verdict)
        XCTAssertTrue(verdict.exists, "No verdict after the test")
        let metrics = app.staticTexts.allElementsBoundByIndex.map(\.label).filter { $0.contains("ms") || $0.contains("Mbps") }
        print("Quietroute UI test: speed verdict \"\(verdict.label)\", \(metrics.prefix(6).joined(separator: " | "))")
    }

    // MARK: More VPN checks (device only)

    func testChosenCountryIsWhereTrafficLeaves() async throws {
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        let home = try await trace()
        defer { pickFastestServer() }

        openTab("Locations")
        let fastest = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Fastest server'")).firstMatch
        XCTAssertTrue(fastest.waitForExistence(timeout: 60), "The server list didn't load")
        let fastestCode = countryCode(in: fastest.label)
        // Countries other than the fastest one's, so this really picks something by hand.
        // The list only shows the headers on screen, so scroll down while collecting them.
        var countries: [(code: String, name: String)] = []
        for _ in 0..<6 where countries.count < 3 {
            for label in app.staticTexts.allElementsBoundByIndex.map(\.label) {
                guard let code = countryCode(in: label), code != fastestCode,
                      !countries.contains(where: { $0.code == code }) else { continue }
                let name = label.unicodeScalars.filter { $0.value < 0x1F1E6 }.map(String.init).joined()
                    .trimmingCharacters(in: .whitespaces)
                if !name.isEmpty { countries.append((code, name)) }
            }
            app.swipeUp()
        }
        app.swipeDown(); app.swipeDown()
        XCTAssertFalse(countries.isEmpty, "Only one country is listed")

        var tried: [String] = []
        var elsewhere: [String] = []
        for country in countries.prefix(4) {
            openTab("Locations")
            closeSearch() // clears what the last round typed
            let search = openSearch()
            search.typeText(country.name)
            // A server the phone could time (has a latency) is one that answers.
            let rows = app.buttons.matching(NSPredicate(format: "label CONTAINS ' users · ' AND label ENDSWITH ' ms'"))
            guard rows.firstMatch.waitForExistence(timeout: 5) else { closeSearch(); continue }
            if app.keyboards.count > 0 { search.typeText("\n") } // the first tap can just close the keyboard
            rows.firstMatch.tap() // choosing a server switches to the Connect tab
            tried.append(country.code)
            let card = app.buttons["connect.server"]
            guard card.waitForExistence(timeout: 5) else { XCTFail("The Connect screen didn't open"); return }
            XCTAssertTrue(card.label.contains(country.name), "Picked \(country.name) but the Connect screen shows: \(card.label)")

            app.buttons["connect.power"].tap()
            allowVpnConfigurationIfAsked()
            guard waitForStatusQuietly("Protected", timeout: 60) else {
                try await ensureDisconnected()
                continue
            }
            dismissReviewIfShown()
            XCTAssertTrue(card.label.contains(country.name), "Connected, but not to \(country.name): \(card.label)")
            let tunnelled = try await trace()
            print("Quietroute UI test: picked \(country.code), traffic leaves from \(tunnelled.loc)")
            XCTAssertNotEqual(tunnelled.ip, home.ip)
            app.buttons["connect.power"].tap()
            try waitForStatus("Not protected", timeout: 30)
            // The app connected to the server it was told to. A volunteer server can still send
            // traffic out through another country, so try another one before calling it a failure.
            if tunnelled.loc == country.code { return }
            elsewhere.append("\(country.code)→\(tunnelled.loc)")
        }
        XCTAssertTrue(elsewhere.isEmpty, "Every hand-picked server's traffic left from another country: \(elsewhere.joined(separator: ", "))")
        if elsewhere.isEmpty { XCTFail("No hand-picked server connected (tried \(tried.joined(separator: ", ")))") }
    }

    func testTcpAndUdpProtocolsConnect() async throws {
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        let home = try await trace()
        defer { setProtocol("Automatic") }

        for proto in ["OpenVPN (TCP)", "OpenVPN (UDP)"] {
            guard setProtocol(proto) else {
                print("Quietroute UI test: no servers offer \(proto) right now, skipped it")
                continue
            }
            openTab("Connect")
            app.buttons["connect.power"].tap()
            allowVpnConfigurationIfAsked()
            try waitForStatus("Protected", timeout: 150)
            dismissReviewIfShown()
            let tunnelled = try await trace()
            print("Quietroute UI test: \(proto) connected, traffic leaves from \(tunnelled.loc)")
            XCTAssertNotEqual(tunnelled.ip, home.ip, "\(proto): traffic isn't going through the VPN")
            app.buttons["connect.power"].tap()
            try waitForStatus("Not protected", timeout: 30)
        }
    }

    func testAdBlockingProtectionInDnsOnly() async throws {
        continueAfterFailure = true // so the settings are put back even when a check fails
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()
        let ad = "doubleclick.net"
        print("Quietroute UI test: before, \(ad) resolves to \(resolve(ad) ?? "nothing")")

        setProtection("Malware, ads and trackers")
        defer {
            setProtection("Off")
            openTab("Connect")
            app.buttons["Full VPN"].tap()
        }
        openTab("Connect")
        app.buttons["DNS only"].tap()
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'AdGuard'")).firstMatch
            .waitForExistence(timeout: 5), "The DNS card doesn't show AdGuard")
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        try waitForStatus("Secure DNS on", timeout: 60)
        dismissReviewIfShown()

        let blocked = resolve(ad)
        let normal = resolve("apple.com")
        print("Quietroute UI test: with protection, \(ad) -> \(blocked ?? "nothing"), apple.com -> \(normal ?? "nothing")")
        XCTAssertTrue(blocked == nil || blocked == "0.0.0.0", "\(ad) still resolves to \(blocked ?? "")")
        try await expectBlockedInApps(ad)
        XCTAssertNotNil(normal, "Ordinary sites stopped resolving")
        XCTAssertNotEqual(normal, "0.0.0.0")

        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
    }

    func testAutoConnectOnLaunch() async throws {
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        setSwitch("Auto-connect", on: true)
        defer {
            openTab("Settings")
            setSwitch("Auto-connect", on: false)
        }

        app.terminate()
        app.launch()
        skipOnboardingIfShown()
        openTab("Connect")
        try waitForStatus("Protected", timeout: 150)
        dismissReviewIfShown()
        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
    }

    func testProfileRestoresModeAndProtection() {
        openTab("Connect")
        app.buttons["DNS only"].tap()
        setProtection("Malware")
        let name = "UITest DNS \(Int.random(in: 100...999))"
        openSettingsPage("Profiles", title: "Profiles")
        let field = app.textFields["Name, e.g. Travel"]
        field.tap()
        field.typeText(name)
        app.buttons["Save"].tap()
        goBack()

        // Change both, then let the profile put them back.
        setProtection("Off")
        openTab("Connect")
        app.buttons["Full VPN"].tap()
        openTab("Settings")
        openSettingsPage("Profiles", title: "Profiles")
        let saved = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
        XCTAssertTrue(saved.waitForExistence(timeout: 3))
        saved.tap()
        goBack()
        let protectionRow = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Block threats and ads'")).firstMatch
        scrollTo(protectionRow)
        XCTAssertTrue(protectionRow.label.contains("Malware"), "Protection wasn't restored: \(protectionRow.label)")
        openTab("Connect")
        XCTAssertTrue(app.buttons["DNS only"].isSelected, "The profile didn't switch back to DNS only")

        // Clean up.
        openTab("Settings")
        openSettingsPage("Profiles", title: "Profiles")
        saved.swipeLeft()
        app.buttons["Delete"].tap()
        goBack()
        setProtection("Off")
        openTab("Connect")
        app.buttons["Full VPN"].tap()
    }

    // MARK: Checks that need the Mac's help (run-ui-tests.sh watches for the markers)

    /// The Mac drops `debug-fail-next` into the app, so the fastest server "fails" and the app moves on.
    func testServerFallbackAfterFailure() async throws {
        try requireDevice()
        try requireMacHelper()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        pickFastestServer()
        let home = try await trace()

        print("QUIETROUTE_FAIL_NEXT_NOW")
        try await Task.sleep(for: .seconds(12)) // time for the Mac to copy the file in
        openTab("Connect")
        let start = Date()
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        try waitForStatus("Protected", timeout: 150)
        dismissReviewIfShown()
        let tunnelled = try await trace()
        print("Quietroute UI test: fallback connected after \(Int(Date().timeIntervalSince(start))) s, traffic leaves from \(tunnelled.loc)")
        XCTAssertNotEqual(tunnelled.ip, home.ip)
        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
    }

    // MARK: Outside the app: Control Center, the widget, network changes, reboot, long sessions

    /// Needs the Quietroute control added to Control Center once (Edit → Add a Control → Quietroute).
    func testControlCenterButtonTogglesVpn() async throws {
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()

        for (want, timeout) in [("Protected", 150.0), ("Not protected", 30.0)] {
            XCUIDevice.shared.press(.home)
            openControlCenter()
            let control = springboard.buttons["Quietroute"]
            guard control.waitForExistence(timeout: 5) else {
                XCUIDevice.shared.press(.home)
                app.activate()
                throw XCTSkip("Add the Quietroute control to Control Center first")
            }
            control.tap()
            XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10), "The control didn't open Quietroute")
            openTab("Connect")
            allowVpnConfigurationIfAsked()
            try waitForStatus(want, timeout: timeout)
            dismissReviewIfShown()
            print("Quietroute UI test: Control Center button → \(want)")
        }
    }

    /// Needs the small Quietroute widget on the first Home Screen page.
    func testHomeScreenWidgetTogglesVpn() async throws {
        try requireDevice()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()

        for (button, want, timeout) in [("Connect", "Protected", 150.0), ("Turn off", "Not protected", 30.0)] {
            XCUIDevice.shared.press(.home)
            // The widget reloads when the connection changes, so its button says what will happen.
            let widgetButton = springboard.buttons.matching(NSPredicate(format: "label == %@", button)).firstMatch
            guard widgetButton.waitForExistence(timeout: 10) else {
                let other = springboard.buttons.matching(NSPredicate(format: "label IN {'Connect', 'Turn off'}")).firstMatch
                app.activate()
                if other.exists { XCTFail("The widget shows \"\(other.label)\", expected \"\(button)\""); return }
                throw XCTSkip("Put the Quietroute widget on the first Home Screen page first")
            }
            widgetButton.tap()
            XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10), "The widget didn't open Quietroute")
            openTab("Connect")
            allowVpnConfigurationIfAsked()
            try waitForStatus(want, timeout: timeout)
            dismissReviewIfShown()
            print("Quietroute UI test: widget \"\(button)\" → \(want)")
        }
    }

    /// Rules on Wi-Fi and mobile data with this Wi-Fi trusted (kill switch off): iOS drops the VPN
    /// on the trusted Wi-Fi, connects it by itself on mobile data, and drops it again back on Wi-Fi.
    /// Needs QUIETROUTE_TRUSTED_WIFI (the phone's Wi-Fi name) and the phone on a cable, not Wi-Fi.
    func testAutoConnectRulesFollowTheNetwork() async throws {
        continueAfterFailure = true // always reach the clean-up, which turns Wi-Fi back on
        try requireDevice()
        guard let wifi = ProcessInfo.processInfo.environment["QUIETROUTE_TRUSTED_WIFI"], !wifi.isEmpty else {
            throw XCTSkip("Set QUIETROUTE_TRUSTED_WIFI to the phone's Wi-Fi name")
        }
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        setSwitch("Kill switch", on: false)
        setRules(wifi: true, cellular: true, trusted: wifi)
        defer {
            setWifi(on: true)
            app.activate()
            openTab("Settings")
            setRules(wifi: false, cellular: false, trusted: nil)
            setSwitch("Kill switch", on: true)
        }

        // Connecting once arms the rules; on the trusted Wi-Fi iOS then takes the VPN down.
        openTab("Connect")
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        _ = waitForStatusQuietly("Protected", timeout: 150)
        dismissReviewIfShown()
        XCTAssertTrue(waitForStatusQuietly("Not protected", timeout: 60), "Stayed on: \(status()) on trusted Wi-Fi")
        let home = try await trace()

        setWifi(on: false) // mobile data now
        app.activate()
        openTab("Connect")
        XCTAssertTrue(waitForStatusQuietly("Protected", timeout: 150), "iOS didn't connect on mobile data: \(status())")
        let onCellular = try await trace()
        print("Quietroute UI test: mobile data, iOS connected the VPN, traffic leaves from \(onCellular.loc)")
        XCTAssertNotEqual(onCellular.ip, home.ip)

        setWifi(on: true)
        app.activate()
        openTab("Connect")
        XCTAssertTrue(waitForStatusQuietly("Not protected", timeout: 90), "Stayed on: \(status()) back on trusted Wi-Fi")
        print("Quietroute UI test: back on trusted Wi-Fi, iOS turned the VPN off")
    }

    /// First half of the reboot check (run-ui-tests.sh --reboot): connect with the kill switch on and leave it on.
    func testRebootPrepare() async throws {
        try requireDevice()
        try XCTSkipUnless(ProcessInfo.processInfo.environment["QUIETROUTE_REBOOT"] == "1", "Run with run-ui-tests.sh --reboot")
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        setSwitch("Kill switch", on: true)
        openTab("Connect")
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        try waitForStatus("Protected", timeout: 150)
        dismissReviewIfShown()
        leaveConnected = true
    }

    /// Second half, after the phone restarted and was unlocked: the VPN should be back without a tap.
    func testRebootVpnIsBack() async throws {
        try requireDevice()
        try XCTSkipUnless(ProcessInfo.processInfo.environment["QUIETROUTE_REBOOT"] == "1", "Run with run-ui-tests.sh --reboot")
        openTab("Connect")
        try waitForStatus("Protected", timeout: 120)
        let tunnelled = try await trace()
        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
        let home = try await trace()
        print("Quietroute UI test: after the restart the VPN was back, traffic left from \(tunnelled.loc)")
        XCTAssertNotEqual(tunnelled.ip, home.ip, "Protected, but traffic wasn't going through the VPN")
    }

    /// Stays connected for QUIETROUTE_SOAK_MINUTES and checks the connection every 30 s.
    func testLongSessionStaysUp() async throws {
        continueAfterFailure = true
        try requireDevice()
        guard let minutes = ProcessInfo.processInfo.environment["QUIETROUTE_SOAK_MINUTES"].flatMap(Double.init), minutes > 0 else {
            throw XCTSkip("Set QUIETROUTE_SOAK_MINUTES")
        }
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        pickFastestServer()
        let home = try await trace()
        openTab("Connect")
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        try waitForStatus("Protected", timeout: 150)
        dismissReviewIfShown()

        let end = Date().addingTimeInterval(minutes * 60)
        var checks = 0, failed = 0, leaked = 0, notProtected = 0
        var servers: [String] = []
        while Date() < end {
            checks += 1
            if status() != "Protected" { notProtected += 1 }
            if let host = serverHost(), servers.last != host { servers.append(host) }
            if let t = await traceOnce(timeout: 15) {
                if t.ip == home.ip { leaked += 1 }
            } else {
                failed += 1
            }
            if checks % 10 == 0 {
                print("Quietroute UI test: long session, \(checks) checks, \(failed) failed, \(leaked) leaked, \(notProtected) not protected, traffic \(stat("Download")) down")
            }
            try await Task.sleep(for: .seconds(30))
        }
        print("Quietroute UI test: long session of \(Int(minutes)) min: \(checks) checks, \(failed) failed, \(leaked) leaked, \(notProtected) not protected, servers \(servers.joined(separator: " → ")), traffic \(stat("Download")) down / \(stat("Upload")) up")
        XCTAssertEqual(leaked, 0, "Traffic left outside the VPN")
        XCTAssertLessThanOrEqual(failed, max(1, checks / 10), "Too many checks failed")
        XCTAssertEqual(status(), "Protected")
    }

    /// The Mac makes the first server "pass no traffic"; an automatic pick should move to another.
    func testDeadServerIsSwappedForAnother() async throws {
        try requireDevice()
        try requireMacHelper()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        pickFastestServer()
        let home = try await trace()

        print("QUIETROUTE_DEAD_NEXT_NOW")
        try await Task.sleep(for: .seconds(12)) // time for the Mac to copy the file in
        openTab("Connect")
        let card = app.buttons["connect.server"]
        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        // Watch the card from the start: the swap can be done within seconds.
        func connectedHost() -> String? {
            let label = card.label // "🇯🇵, Connected to, Japan, <host>, 120 ms"
            guard label.contains("Connected to") else { return nil }
            let parts = label.components(separatedBy: ", ")
            return parts.count > 3 ? parts[3] : label
        }
        var first: String?
        var second: String?
        let deadline = Date().addingTimeInterval(240)
        while second == nil && Date() < deadline {
            if let host = connectedHost() {
                if first == nil { first = host } else if host != first { second = host }
            }
            try await Task.sleep(for: .milliseconds(300))
        }
        XCTAssertNotNil(first, "Never connected")
        XCTAssertNotNil(second, "Stayed on \(first ?? "?") after it was reported dead")
        try waitForStatus("Protected", timeout: 150)
        dismissReviewIfShown()
        XCTAssertFalse(app.buttons["connect.useFastest"].exists, "An automatic pick shouldn't need the hint")
        let tunnelled = try await trace()
        print("Quietroute UI test: dead server swapped: \(first ?? "?") → \(second ?? "?"), traffic leaves from \(tunnelled.loc)")
        XCTAssertNotEqual(tunnelled.ip, home.ip)
        app.buttons["connect.power"].tap()
        try waitForStatus("Not protected", timeout: 30)
    }

    /// The Mac kills the tunnel process while connected. With the kill switch on, nothing may leave
    /// outside the VPN, and iOS should bring the tunnel back when traffic needs it.
    func testKillSwitchHoldsTrafficWhenTunnelDies() async throws {
        continueAfterFailure = true // always reach the disconnect at the end, or the phone stays offline
        try requireDevice()
        try requireMacHelper()
        openTab("Connect")
        try await ensureDisconnected()
        app.buttons["Full VPN"].tap()
        setSwitch("Kill switch", on: true)
        openTab("Connect")
        let home = try await trace()

        app.buttons["connect.power"].tap()
        allowVpnConfigurationIfAsked()
        try waitForStatus("Protected", timeout: 150)
        dismissReviewIfShown()
        let vpn = try await trace()
        XCTAssertNotEqual(vpn.ip, home.ip)

        // Poll back to back, so even a short gap shows. A request that gets out over the phone's own
        // address is a leak; one that fails is the kill switch holding traffic back.
        print("QUIETROUTE_KILL_TUNNEL_NOW")
        var timeline: [String] = []
        var leaks = 0, blocked = 0, throughVpn = 0
        let start = Date()
        while Date().timeIntervalSince(start) < 40 {
            let sent = Date().timeIntervalSince(start)
            let t = await traceOnce(timeout: 3)
            let at = String(format: "%.1fs", sent)
            switch t {
            case nil: timeline.append("\(at) blocked"); blocked += 1
            case let t? where t.ip == home.ip: timeline.append("\(at) LEAK"); leaks += 1
            case let t?: timeline.append("\(at) vpn(\(t.loc))"); throughVpn += 1
            }
            try await Task.sleep(for: .milliseconds(250))
        }
        print("Quietroute UI test: kill switch, \(throughVpn) through the VPN, \(blocked) held back, \(leaks) leaked: \(timeline.joined(separator: ", "))")
        XCTAssertEqual(leaks, 0, "Traffic left outside the VPN while the tunnel was down")
        XCTAssertTrue(timeline.suffix(3).allSatisfy { $0.contains("vpn") }, "The VPN wasn't working again at the end")
        XCTAssertTrue(app.staticTexts["connect.status"].label == "Protected", "The app says \(app.staticTexts["connect.status"].label)")

        try await ensureDisconnected()
        let after = try await trace()
        XCTAssertEqual(after.ip, home.ip, "The internet didn't go back to normal after disconnecting")
    }

    // MARK: Helpers

    private func skipOnboardingIfShown() {
        let skip = app.buttons["Skip"]
        if skip.waitForExistence(timeout: 3) { skip.tap() }
    }

    /// iPhone: the tab bar at the bottom. iPad: the tabs sit at the top and aren't a tab bar.
    private func tabButton(_ name: String) -> XCUIElement {
        let bar = app.tabBars.buttons[name]
        if bar.exists { return bar }
        // iPad's tab buttons are named after their icon, with the tab name as the label.
        let top = app.buttons.matching(NSPredicate(format: "label == %@ AND NOT (identifier BEGINSWITH 'connect.')", name)).firstMatch
        return top.exists ? top : bar
    }

    private func openTab(_ name: String) {
        var tab = tabButton(name)
        if !tab.waitForExistence(timeout: 5) { tab = tabButton(name) }
        XCTAssertTrue(tab.exists, "No \(name) tab")
        tab.tap()
    }

    private func openSettingsPage(_ row: String, title: String) {
        // Back out of any page still open (e.g. a back tap that only ended a swipe-to-delete).
        for _ in 0..<3 where !app.navigationBars["Settings"].exists {
            let back = app.navigationBars.buttons.element(boundBy: 0)
            guard back.exists else { break }
            back.tap()
        }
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

    // MARK: Helpers for the system screens

    private func openControlCenter() {
        let start = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.005))
        let end = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.6))
        start.press(forDuration: 0.1, thenDragTo: end)
    }

    /// Wi-Fi on or off from Control Center (off means "disconnect from this network" there).
    private func setWifi(on: Bool) {
        XCUIDevice.shared.press(.home)
        openControlCenter()
        let wifi = springboard.buttons["wifi-button"]
        guard wifi.waitForExistence(timeout: 5) else { XCTFail("No Wi-Fi button in Control Center"); return }
        let isOn = (wifi.value as? String) == "1"
        if isOn != on { wifi.tap() }
        print("Quietroute UI test: Wi-Fi turned \(on ? "on" : "off")")
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: on ? 8 : 4) // time to join, or to move to mobile data
    }

    private func setRules(wifi: Bool, cellular: Bool, trusted: String?) {
        openTab("Settings")
        openSettingsPage("Auto-connect rules", title: "Auto-connect rules")
        for (name, want) in [("Connect on Wi-Fi", wifi), ("Connect on mobile data", cellular)] {
            let toggle = app.switches[name]
            XCTAssertTrue(toggle.waitForExistence(timeout: 3), "No \(name) switch")
            if (toggle.value as? String == "1") != want { flip(toggle) }
        }
        if let trusted {
            let field = app.textFields["Wi-Fi name, exactly as shown"]
            if !app.staticTexts[trusted].exists {
                field.tap()
                field.typeText(trusted)
                app.buttons["Add"].tap()
            }
        } else {
            for row in app.staticTexts.allElementsBoundByIndex where row.label.contains(ProcessInfo.processInfo.environment["QUIETROUTE_TRUSTED_WIFI"] ?? "\u{0}") {
                row.swipeLeft()
                app.buttons["Delete"].tap()
            }
        }
        goBack()
    }

    private func serverHost() -> String? {
        let parts = app.buttons["connect.server"].label.components(separatedBy: ", ")
        return parts.count > 3 ? parts[3] : nil
    }

    private func stat(_ title: String) -> String {
        let el = app.staticTexts["stat.\(title)"]
        return el.exists ? el.label : "?"
    }

    private func status() -> String { app.staticTexts["connect.status"].label }

    private func waitForStatusQuietly(_ text: String, timeout: TimeInterval) -> Bool {
        let done = expectation(for: NSPredicate(format: "label == %@", text), evaluatedWith: app.staticTexts["connect.status"])
        return XCTWaiter.wait(for: [done], timeout: timeout) == .completed
    }

    private func requireMacHelper() throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["QUIETROUTE_MAC_HELPER"] == "1",
                          "Needs run-ui-tests.sh on the Mac, which answers the test's markers")
    }

    /// "🇯🇵 Japan" -> "JP"
    private func countryCode(in text: String) -> String? {
        let letters = text.unicodeScalars.filter { (0x1F1E6...0x1F1FF).contains($0.value) }
            .compactMap { UnicodeScalar($0.value - 0x1F1E6 + 65).map(String.init) }
        return letters.count >= 2 ? letters.prefix(2).joined() : nil
    }

    /// iPhone: the search field under the title (pulled into view if hidden). iPad: a Search button that opens it.
    @discardableResult private func openSearch() -> XCUIElement {
        let search = app.searchFields.firstMatch
        if !search.exists {
            let button = app.buttons.matching(NSPredicate(format: "label == 'Search'")).firstMatch
            if button.exists { button.tap() } else { app.swipeDown() }
        }
        if search.waitForExistence(timeout: 5) { search.tap() }
        return search
    }

    /// iPhone: Close (iOS 26) or Cancel. iPad has neither: clear the text and hide the keyboard,
    /// and the field folds back into its Search button.
    private func closeSearch() {
        let close = app.buttons.matching(NSPredicate(format: "label IN {'Close', 'Cancel'}")).firstMatch
        if close.exists { close.tap(); return }
        let clear = app.searchFields.buttons["Clear text"]
        if clear.exists { clear.tap() }
        let hide = app.buttons["Hide keyboard"]
        if hide.exists { hide.tap() }
    }

    private func pickFastestServer() {
        openTab("Locations")
        closeSearch()
        let fastest = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Fastest server'")).firstMatch
        if fastest.waitForExistence(timeout: 30) { fastest.tap() }
        openTab("Connect")
    }

    /// Returns false when that protocol has no servers (its row is disabled).
    @discardableResult
    private func setProtocol(_ label: String) -> Bool {
        openTab("Settings")
        openSettingsPage("Protocol", title: "Protocol")
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch
        guard row.waitForExistence(timeout: 3), row.isEnabled else { goBack(); return false }
        row.tap() // picking one closes the page
        return true
    }

    private func setProtection(_ label: String) {
        openTab("Settings")
        openSettingsPage("Block threats and ads", title: "Protection")
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", label + ",")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 3), "No \(label) protection row")
        row.tap()
        goBack()
    }

    private func setSwitch(_ name: String, on: Bool) {
        openTab("Settings")
        let toggle = app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
        scrollTo(toggle)
        if (toggle.value as? String == "1") != on { flip(toggle) }
        XCTAssertEqual(toggle.value as? String, on ? "1" : "0", "\(name) didn't turn \(on ? "on" : "off")")
    }

    /// The address a name resolves to, using the phone's DNS as any app would.
    private func resolve(_ host: String, family: Int32 = AF_INET) -> String? {
        var hints = addrinfo(ai_flags: 0, ai_family: family, ai_socktype: SOCK_STREAM, ai_protocol: 0,
                             ai_addrlen: 0, ai_canonname: nil, ai_addr: nil, ai_next: nil)
        var result: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, nil, &hints, &result) == 0, let first = result else { return nil }
        defer { freeaddrinfo(result) }
        if family == AF_INET6 {
            var buffer6 = [CChar](repeating: 0, count: Int(INET6_ADDRSTRLEN))
            var a6 = first.pointee.ai_addr.withMemoryRebound(to: sockaddr_in6.self, capacity: 1) { $0.pointee.sin6_addr }
            inet_ntop(AF_INET6, &a6, &buffer6, socklen_t(INET6_ADDRSTRLEN))
            return String(cString: buffer6)
        }
        var buffer = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
        let addr = first.pointee.ai_addr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee.sin_addr }
        var a = addr
        inet_ntop(AF_INET, &a, &buffer, socklen_t(INET_ADDRSTRLEN))
        return String(cString: buffer)
    }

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
        // "Internet blocked" (kill switch holding traffic) also turns off with the power button.
        if power.label == "Disconnect" || status() == "Internet blocked" {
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
            print("Quietroute UI test: enter the iPhone passcode to add the VPN configuration")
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

    /// One try, or nil if it didn't get through.
    private func traceOnce(timeout: TimeInterval) async -> Trace? {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = timeout
        config.timeoutIntervalForResource = timeout
        config.waitsForConnectivity = false
        guard let (data, _) = try? await URLSession(configuration: config)
            .data(from: URL(string: "https://www.cloudflare.com/cdn-cgi/trace")!) else { return nil }
        let text = String(decoding: data, as: UTF8.self)
        func field(_ k: String) -> String {
            text.split(separator: "\n").first { $0.hasPrefix(k + "=") }.map { String($0.dropFirst(k.count + 1)) } ?? ""
        }
        return Trace(ip: field("ip"), loc: field("loc"))
    }

    /// Prints how a load went: status, the address it reached and whether a proxy or cached connection was used.
    private func describeLoad(_ url: String, cellular: Bool = true) async {
        final class Collector: NSObject, URLSessionTaskDelegate {
            var notes: [String] = []
            func urlSession(_ s: URLSession, task: URLSessionTask, didFinishCollecting m: URLSessionTaskMetrics) {
                for t in m.transactionMetrics {
                    notes.append("remote=\(t.remoteAddress ?? "?") reused=\(t.isReusedConnection) proxy=\(t.isProxyConnection) proto=\(t.networkProtocolName ?? "?") cellular=\(t.isCellular) fetch=\(t.resourceFetchType.rawValue) domainLookup=\(t.domainLookupStartDate != nil)")
                }
            }
        }
        let c = Collector()
        let config = URLSessionConfiguration.ephemeral
        config.allowsCellularAccess = cellular
        config.timeoutIntervalForRequest = 10
        let session = URLSession(configuration: config, delegate: c, delegateQueue: nil)
        do {
            let (_, r) = try await session.data(from: URL(string: url)!)
            print("Quietroute UI test: \(url)\(cellular ? "" : " (no cellular)") loaded, status \((r as? HTTPURLResponse)?.statusCode ?? 0), \(c.notes.joined(separator: "; "))")
        } catch {
            print("Quietroute UI test: \(url) failed: \(error.localizedDescription), \(c.notes.joined(separator: "; "))")
        }
    }

    /// What an app sees: URLSession does its own lookup. On Wi-Fi the name must fail. When the
    /// blocked answer makes iOS retry over mobile data, it asks the mobile network's own DNS,
    /// outside the tunnel, and the site loads; that is a known gap, so it's an expected failure,
    /// and this flags it if it ever starts being blocked.
    private func expectBlockedInApps(_ domain: String) async throws {
        let url = "https://\(domain)/"
        await describeLoad(url, cellular: false)
        let onWifi = await reachable(url, cellular: false)
        XCTAssertFalse(onWifi, "\(domain) loads in an app over Wi-Fi, but DNS only should block it")

        await describeLoad(url)
        let withMobileData = await reachable(url)
        print("Quietroute UI test: \(domain) with mobile data allowed \(withMobileData ? "loads (known gap)" : "is blocked")")
        // Not strict: a phone without mobile data, or with Wi-Fi Assist off, never retries.
        XCTExpectFailure("iOS retries a blocked name over mobile data with the mobile network's DNS, outside the tunnel",
                         strict: false) {
            XCTAssertFalse(withMobileData, "\(domain) loads when iOS may use mobile data")
        }
    }

    private func reachable(_ url: String, cellular: Bool = true) async -> Bool {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.allowsCellularAccess = cellular
        do {
            _ = try await URLSession(configuration: config).data(from: URL(string: url)!)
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
