# Openlane VPN

A VPN client for Android and iOS, written natively for each:

- **Android** (`androidApp`): Kotlin, Jetpack Compose and Material 3 (dynamic colour, a navigation bar on phones and a rail on tablets).
- **iOS** (`iosApp`): Swift and SwiftUI (tab bar on iPhone, sidebar on iPad, Liquid Glass on iOS 26). The app logic is a Swift package, `iosApp/OpenlaneKit`, and the screens and tunnel code live in the app target.

The two apps share no code. They follow the same rules (server list, latency, fallback, DNS, speed test), and each has tests for them.

Market research, server locations and the store listing are in [RESEARCH.md](RESEARCH.md). App screenshots are in `screenshots/`.

## What works now
- **Onboarding:** three screens, with Skip.
- **Connect screen:**
  - A **Full VPN / DNS only** switch.
  - A one-tap power button with a live status (Not protected, then Connecting with each step, then Protected or Secure DNS on, with a timer).
  - Traffic counters, and the server or DNS in use.
  - When the fastest VPN server is 150 ms or more away, a hint suggests switching to DNS only.
- **Locations:** real public servers from VPN Gate, grouped by country, with flags, search, favourites, and a "Fastest server" choice.
  - Latency is measured from the phone with a TCP connect. The latency the list itself reports is ignored, because it's measured from VPN Gate's side.
  - The last list is cached, so the app opens instantly; the VPN Gate download itself takes about 12 seconds.
- **Speed test** (its own tab): ping and jitter, then download (4 streams, 8 s) and upload (3 streams, 6 s), on a live gauge.
  - Shows what is being tested (VPN and country, DNS only, or no VPN), a verdict (Great, Good, Okay, Slow), the data used, and the last 5 results.
  - When the result is slow in VPN mode, it offers "Other server" and "Use DNS only".
  - It uses Cloudflare's public speed endpoints (`speed.cloudflare.com/__down` and `/__up`). These are not an official API: Cloudflare refuses some request sizes with HTTP 429, so the test uses round sizes, retries, and still reports a result if one stream gives up. A run uses about 100–200 MB on a fast line. To use your own server, implement `SpeedServer` (`speed/SpeedTest.kt` on Android, `SpeedTest.swift` in OpenlaneKit on iOS).
- **Settings:**
  - Auto-connect and kill switch.
  - **Protocol:** Automatic, OpenVPN UDP or OpenVPN TCP. Each VPN Gate server offers one protocol, so choosing UDP or TCP limits Locations, Fastest server and the fallbacks to servers that offer it, and each option shows how many there are. UDP servers can't be timed with a TCP connect, so they have no latency and are tried in list order. WireGuard will return here once there are WireGuard servers.
  - **Split tunneling (Android):** every app uses Full VPN, or exclude chosen apps, or send only chosen apps through it. Changes apply when the sheet closes, reconnecting once. It doesn't affect DNS only. With no apps chosen, every app uses the VPN. The kill switch holds back only apps that use the VPN. Android's own "Block connections without VPN" setting still blocks apps kept off the VPN.
  - **DNS:** Automatic (the fastest one right now), Cloudflare, Google, Quad9, AdGuard, OpenDNS, or a custom IPv4 address. Each shows its live latency.
  - **Protection:** Off, Malware (Cloudflare 1.1.1.2), Malware, ads and trackers (AdGuard 94.140.14.14), or Adult sites too (AdGuard Family 94.140.14.15). A level replaces the DNS choice and works in Full VPN and DNS only. Apps with their own secure DNS can get around it.
  - **Your blocked domains:** up to 500, each covering its subdomains. The DNS only tunnel answers them itself, so they don't apply in Full VPN.
  - **Local network:** keeps printers and casting devices reachable on Full VPN. On by default.
  - **Profiles:** save the mode, server, protocol, DNS and protection under a name, and switch with one tap.
  - **Auto-connect rules:** connect on Wi-Fi or mobile data, except on trusted Wi-Fi. Trusted Wi-Fi isn't used while the kill switch is on. iOS runs the rules itself, even with the app closed, once you have connected once. Android checks them only while the app is on screen, and needs location access to read the Wi-Fi name.
  - Theme (System, Light, Dark), refresh servers, and a button to show the welcome screens again.
- **Quick controls:** Android has a Quick Settings tile and a home screen widget. iOS has a home screen widget, a Control Center button and a Shortcuts action. Turning on opens the app; the Android tile turns off without opening it.
- Settings are saved: SharedPreferences on Android, UserDefaults on iOS.

**Android, Full VPN is real.** `OpenVpnEngine` (`androidApp/src/main/kotlin/com/openlane/vpn/vpn/OpenVpnEngine.kt`) runs OpenVPN 2 from [ics-openvpn](https://github.com/schwabe/ics-openvpn) as a `VpnService`, using each VPN Gate server's own OpenVPN config and the DNS chosen in Settings.
- The first connect shows Android's "Connection request" dialog, and the key icon appears while connected.
- Traffic counters are real, and a server that doesn't answer gives up after 30 seconds.
- The tunnel keeps running if the app's screen is closed; reopening the app picks it up again.
- Tested on an Honor phone: connected in about 4 seconds to a Japan server, and the speed test through the tunnel measured 280 ms and about 5 Mbps (against about 95 Mbps without the VPN).

**Android, DNS only is real.** `DnsVpnService` is a small VPN that carries nothing but DNS: Android sends every app's lookups to a made-up address inside it (`10.111.222.2`), and the service answers by asking the chosen resolver. All other traffic goes straight out, so speed is unchanged.
- The five providers are asked over encrypted DNS at their IP address, so the resolver needs no lookup of its own. Cloudflare, Google, AdGuard and OpenDNS use DNS-over-HTTPS (`https://1.1.1.1/dns-query`). Quad9 only offers that over HTTP/2, which Android's built-in HTTP client lacks, so it uses DNS-over-TLS on port 853 instead. Both check the server's certificate.
- A custom IP uses plain DNS, and the Connect screen says "Encryption: Off".
- Changing provider while DNS only is on switches without dropping the connection.
- The Connect screen counts real lookups. Tested on the Honor: websites load, lookups go only to the chosen provider (nothing to the ISP's DNS), and switching to Full VPN and back works.
- If Android's own Private DNS setting is on with a specific provider, Android uses that provider instead.

**iOS, Full VPN and DNS only are real** (on a device; the simulator can't run VPNs and uses a stand-in tunnel).
- A Packet Tunnel extension (`iosApp/OpenlaneTunnel`) runs both modes. Full VPN uses TunnelKit's OpenVPN (the eduVPN fork, in `third_party/tunnelkit`), with the same VPN Gate configs as Android. All IPv4 goes through the tunnel; IPv6 is routed in and dropped, because VPN Gate has no IPv6.
- DNS only works like Android's: a tunnel that carries only DNS, answered over DNS-over-HTTPS for all five providers (iOS's HTTP client speaks HTTP/2, so Quad9 needs no fallback). A custom IP uses plain DNS.
- `TunnelVpnEngine.swift` (in the app) saves the configuration, starts or stops the tunnel, and turns its status into the app's states. Traffic and lookup counts are shared through the app group `group.com.eynoratech.openlanevpn`.
- Kill switch: uses iOS's own "include all networks" setting plus an on-demand rule, so iOS blocks everything outside the tunnel and restarts it if it drops. iOS has no public link to its VPN settings, so the "Always-on VPN" row is Android-only.
- Tested on an iPhone 13: Full VPN connected to a Japan server and the traffic left from Japan; DNS only loaded websites with lookups going to the chosen provider. Kill switch, tested by killing the tunnel process: nothing went out while it was down, and the next request (a Safari page) made iOS restart the tunnel and go through it. iOS restarts it when traffic needs it, not on a timer. Turning the VPN off in the app turns it fully off: it stays off and the internet works normally.
- The first connect shows iOS's "Add VPN Configurations" prompt.

**Android, the kill switch is real.** With it on:
- Network changes (Wi-Fi off, switching to mobile data) keep the tunnel in place while OpenVPN reconnects, so nothing leaves outside it.
- If the VPN itself drops, `KillSwitchService` routes everything into a dead-end tunnel, and the screen shows "Internet blocked" while the app keeps retrying the server. It hands back as soon as the VPN is up again (about 5 seconds in testing).
- Turning the VPN off while blocked removes the block and stays off.
- Limit: an app can't hold two VPN tunnels at once, so a fraction of a second of traffic can slip out at the moment OpenVPN crashes and again at the hand-back. For a leak-proof setup, use the "Always-on VPN" row in Settings, which opens Android's VPN page. Turn on "Always-on VPN" and "Block connections without VPN" for Openlane there.
- With the kill switch off, a dropped VPN goes straight out over the normal connection while it reconnects.

**Android, running in the background.** Full VPN, DNS only and the kill switch each run as a foreground VPN service with a notification, so swiping the app away or pressing Back leaves them running.
- Xiaomi phones refuse service restarts unless Autostart is on, so Settings shows "Background use" (battery page) and, on Xiaomi, Redmi and POCO, an "Autostart" row.
- Tested on a Xiaomi with Autostart on, killing processes by force: Full VPN came back by itself within about 10 seconds, even with the app and the tunnel both killed.
- DNS only and the kill switch run in their own `:guard` process. On the same phone, DNS only kept working after the app was killed, and the reopened app showed it as on.
- While Full VPN is up with the kill switch on, `:guard` runs in the foreground with its own "Kill switch on" notification and watches OpenVPN, so it needs no help from the app. It blocked traffic within about 50 ms of the OpenVPN process being killed, with the app open, closed with Back, or killed at the same moment.
- If only OpenVPN's native program dies, the VPN does not come back by itself. The block stays up until the user taps Connect in the app. The same happened once when the OpenVPN process was killed just after the app was reopened.
- Disconnect, in the app or on the notification, ends the watch and leaves the internet working. Both were tapped by hand on the phone, and killing OpenVPN afterwards raised no block. OpenVPN can report the stop to the app before the guard does, so the notification's Disconnect also tells the app directly (`UserStop`). Without that, the app once took it for a drop, blocked and reconnected.
- Known gap: Android did not restart `:guard` when it was killed with the app closed. DNS only then stays off, and the kill switch doesn't protect again until the app is opened. Killing `:guard` and then the tunnel left the internet open for about 5 seconds until Full VPN returned.
- Android's Always-on VPN with "Block connections without VPN" closes that gap. Tested on the same phone: with `:guard` and the tunnel killed and the app closed, there was no internet until Full VPN came back about 5 seconds later.
- With those two settings on, Android starts Openlane but doesn't connect it: the phone stays offline until the user connects in the app. Disconnecting also leaves it offline, and DNS only gives no internet at all, because only DNS goes through Openlane and Android blocks the rest. The app then shows "No internet with DNS only" on the Connect screen, with a button to Android's VPN settings (tested on the phone; Android 10 and newer).
- Other checks on the Xiaomi, kill switch on:
  - **Switching server while connected:** blocked for about 5 seconds, then the new server connected and the block lifted.
  - **Split tunneling:** during a block, an excluded app stayed online and everything else was blocked.
  - **Pause from the notification:** no internet while paused, no false "Internet blocked", and Resume reconnected.
  - **Wi-Fi off and on with the app closed:** no traffic left outside the tunnel. There was no internet for about 4 seconds after Wi-Fi returned, then the VPN reconnected.
  - **Release build:** killing OpenVPN raised the block in 40 ms, and the VPN was back in about 5 seconds. Disconnect on the notification left the internet working with no block.
  - **Reboot:** the VPN does not come back after a restart without Always-on, and the internet is open, with no leftover block. The kill switch setting is kept, and Connect works as usual. To be protected from boot, use Always-on VPN.
  - **Wi-Fi to mobile data:** with Wi-Fi turned off, the VPN moved to mobile data in about 7 seconds on the same session, and in about 8 seconds back to Wi-Fi. Nothing went around the tunnel, and there was no false block.
  - **Screen off for 30 minutes,** unplugged and in forced Doze: the VPN stayed connected and working at every check (every 30 seconds).
  - **Home-screen widget and Quick Settings tile:** both connect (through the app, which may need to ask for VPN permission) and disconnect, and their labels follow the VPN. The widget works after a force-stop too, though slower (about 18 seconds) because the app starts cold. The tile used to stay "on" after turning the VPN off from it until Control Centre was reopened; it now redraws while showing, and trusts the app's state over Android's, which still lists the VPN for a moment after it stops.
  - **Split tunneling "Only", protocols UDP and TCP, auto-connect on open, and "Connect on Wi-Fi"** all worked.
- Twice the app stayed on "Connecting" with no OpenVPN process running, and tapping again connected. It didn't happen again in 38 connect and disconnect cycles. One likely cause is fixed: a stop message arriving just after Connect made the app skip starting OpenVPN and its 30-second timeout.
- A VPN Gate server can connect and still pass no traffic (one Russia UDP server did). The app shows "Protected" then, because it doesn't check that traffic flows.
- Not yet tested on a second Android phone.

**Automatic server fallback.** When the fastest server is picked automatically and it refuses the connection (some VPN Gate servers do), the app tries the next two fastest and skips the failed one for the rest of the session. The server card shows the server actually in use ("Connected to Japan"). Tested on the Honor: the fastest server was forced to fail (30-second timeout), the next one refused the login on its own, and the third connected. Reconnecting then went straight to the working one. `FallbackTest` covers the same rules.
- Tested on the iPhone 13 the same way: the forced failure ended after about 5 seconds (TunnelKit gives up on an unreachable address sooner than the app's 30-second limit), and the next-fastest server connected.
- To try it yourself on a debug build, make the next connection go to an address that never answers. Release builds ignore the file.
  - Android: `adb shell run-as com.openlane.vpn touch files/debug-fail-next`
  - iPhone: copy an empty file named `debug-fail-next` into the app's Documents folder: `xcrun devicectl device copy to --device <udid> --domain-type appDataContainer --domain-identifier com.eynoratech.openlanevpn --source debug-fail-next --destination Documents/debug-fail-next`

In the iOS simulator, `DemoVpnEngine` (OpenlaneKit) checks the server or resolver answers and goes through the steps, but doesn't change traffic or DNS.

**Licence: ics-openvpn is GPL v2 and TunnelKit is GPL v3.** Shipping the app with them means publishing its source code under the GPL. For a closed-source store app, switch to WireGuard (`com.wireguard.android:tunnel`, Apache 2.0) on your own servers.

## Making it real
1. **Servers:** run your own WireGuard servers (see RESEARCH.md for which cities). Implement `ServerSource` to load your list: `data/ServerSource.kt` on Android (passed in `OpenlaneViewModel.kt`), `ServerSource.swift` in OpenlaneKit on iOS (passed in `OpenlaneApp.swift`).
2. **Android:**
   - Full VPN: done with OpenVPN (above). For WireGuard servers, add a second engine with `com.wireguard.android:tunnel`.
   - DNS only: done (above).
   - Ask for permission with `VpnService.prepare()`, and show the disclosure screen Google Play requires.
3. **iOS:**
   - Full VPN and DNS only: done (above). For WireGuard servers, add WireGuardKit to the tunnel extension.
   - The App Store only accepts VPN apps from an **organization** developer account (guideline 5.4).

## Build
Clone with the submodules, which bring in the OpenVPN engine and its own submodules:

```bash
git clone --recursive git@github.com:rohinmaharjan/OpenlaneVPN.git
# or, in a copy cloned without them:
git submodule update --init --recursive
```

The Android build compiles OpenVPN from source, which needs Android NDK 30.0.14904198, CMake 3.22.1 and SWIG (`brew install swig`). The engine source is `third_party/ics-openvpn`, a submodule of `https://github.com/schwabe/ics-openvpn`. The `openvpn` module builds it as a library and leaves out the parts Openlane doesn't use: the engine's own screens, its API for other apps, and the OpenVPN 3 core.

The iOS build uses `third_party/tunnelkit` as a local Swift package: `https://github.com/eduvpn/tunnelkit` at `bbf6d7d`, kept in this repo rather than as a submodule because of Openlane's changes. Openlane changed three things in it: it pins OpenSSL 3.5.606 (the pinned 3.5.601 download is gone), drops the WireGuard parts, and routes IPv6 into the tunnel when the server has none (`OpenVPNAdapter.swift`, marked "Openlane"). That OpenSSL build has no Intel simulator slice, so build for an Apple-silicon simulator or a device, not "Any iOS Simulator".

The debug APK is about 45 MB. Release builds are shrunk with R8 (`androidApp/proguard-rules.pro`). The app depends on Fragment 1.8.9 directly, because Play review brings in Fragment 1.1.0, which the release lint check rejects.

The iOS app needs Xcode 26 or later and runs on iOS 18 and later.

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :androidApp:assembleDebug            # Android APK
./gradlew :androidApp:testDebugUnitTest         # Android tests
(cd iosApp/OpenlaneKit && swift test)           # iOS logic tests
open iosApp/iosApp.xcodeproj                    # iOS: run the iosApp scheme
```

### iOS UI tests on an iPhone

`iosApp/OpenlaneUITests` taps through the app on a real iPhone. The test runner checks the network itself: its traffic and DNS follow the VPN like any app's, and it reads Cloudflare's trace page to see which address and country traffic leaves from.
- **Screens:** onboarding, every tab, the Settings pages and toggles, custom DNS checks, saving, applying and deleting profiles, Locations search and favourites.
- **Full VPN:** connects, checks the public address changed, disconnects and checks it's back.
- **Chosen country:** picks a server by hand in another country than the fastest one and checks traffic leaves from that country.
- **Protocols:** connects with OpenVPN (TCP) and then OpenVPN (UDP).
- **DNS only:** blocks `example.com` and checks it no longer loads while the address stays the same. With "Malware, ads and trackers" protection, checks `doubleclick.net` resolves to 0.0.0.0 and doesn't load in an app, and that ordinary sites still resolve.
- **Auto-connect:** turns it on, relaunches the app and waits for Protected.
- **Server fallback:** the Mac copies `debug-fail-next` into the app, so the fastest server fails, and the test waits for the next one to connect.
- **Kill switch:** the Mac kills the Packet Tunnel process while connected. The test sends requests back to back and fails on any that leaves over the phone's own address, then checks the VPN works again.
- **Speed test:** only with `OPENLANE_SPEED=1`, because it uses 100–200 MB.

```bash
iosApp/run-ui-tests.sh                                   # all of them, on the first connected iPhone
iosApp/run-ui-tests.sh testFullVpnConnectsAndChangesIp   # one test (or several)
OPENLANE_SPEED=1 iosApp/run-ui-tests.sh                  # include the speed test
```

The script answers the fallback and kill switch markers the tests print, using `devicectl`, so run those two through it (on their own in Xcode they skip). It saves the full log and an `.xcresult` in `iosApp/build/ui-tests/`.

The iPhone needs to be plugged in (or paired over Wi-Fi), unlocked, trusting this Mac, with Developer Mode on (Settings → Privacy & Security). Set Auto-Lock to Never while the tests run. If the phone has no Openlane VPN configuration yet, the first connect shows iOS's "Add VPN Configurations" prompt: the test taps Allow, but iOS then asks for the passcode, which you enter. In the simulator the VPN tests skip.

Results on the iPhone 13 (Wi-Fi in Nepal):
- Full VPN, TCP, UDP and fallback connected through Japan; a hand-picked Chile server left from Chile. Fallback connected 18 s after the forced failure.
- Kill switch: no request leaked. In one run, requests were held back from about 1 s after the kill until iOS restarted the tunnel 31 s later; in another, iOS restarted it so fast that no request failed. iOS starts a new tunnel process on demand, not right away.
- **DNS only doesn't cover lookups made through Apple's networking APIs** (`testDnsOnlyBlocksChosenDomainAndKeepsIp` and `testAdBlockingProtectionInDnsOnly` fail on this). A plain `getaddrinfo` lookup goes through the tunnel and is blocked (`doubleclick.net` → 0.0.0.0 with AdGuard), but URLSession then still loads `doubleclick.net` and a blocked `example.com` from their real addresses. Most apps, Safari included, use those APIs. The likely cause: the DNS only tunnel routes only its own DNS address, and iOS resolves a connection's name with the DNS of the network the connection uses (Wi-Fi). The usual iOS way to change DNS for every app is `NEDNSSettingsManager` with DNS-over-HTTPS. Full VPN is not affected: there every connection uses the tunnel.
- Once, all three servers the app tried over TCP didn't answer ("Couldn't connect"); the same test passed when run again. VPN Gate servers come and go.
