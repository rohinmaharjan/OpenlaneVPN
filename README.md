# Quietroute VPN

A VPN client for Android and iOS, written natively for each:

- **Android** (`androidApp`): Kotlin, Jetpack Compose and Material 3 (dynamic colour, a navigation bar on phones and a rail on tablets).
- **iOS** (`iosApp`): Swift and SwiftUI (tab bar on iPhone, sidebar on iPad, Liquid Glass on iOS 26). The app logic is a Swift package, `iosApp/QuietrouteKit`, and the screens and tunnel code live in the app target.

The two apps share no code. They follow the same rules (server list, latency, fallback, DNS, speed test), and each has tests for them.

Market research, server locations and the store listing are in [RESEARCH.md](RESEARCH.md).

## Screenshots

iPhone (iOS), from the App Store set:

<p><img src="fastlane/screenshots/en-US/iPhone69-1-connected.png" width="160" alt="Connected"> <img src="fastlane/screenshots/en-US/iPhone69-2-locations.png" width="160" alt="Locations"> <img src="fastlane/screenshots/en-US/iPhone69-3-dns-only.png" width="160" alt="DNS only"> <img src="fastlane/screenshots/en-US/iPhone69-4-settings.png" width="160" alt="Settings"> <img src="fastlane/screenshots/en-US/iPhone69-5-welcome.png" width="160" alt="Welcome"> <img src="fastlane/screenshots/en-US/iPhone69-6-connected-dark.png" width="160" alt="Connected, dark mode"></p>

The App Store sets (6.9-inch iPhone and 13-inch iPad) are in `fastlane/screenshots/en-US/`; `fastlane/take-ios-screenshots.sh` takes them again. Older shots, including the speed test and Android, are in `screenshots/`.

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
  - It uses Cloudflare's public speed endpoints (`speed.cloudflare.com/__down` and `/__up`). These are not an official API: Cloudflare refuses some request sizes with HTTP 429, so the test uses round sizes, retries, and still reports a result if one stream gives up. A run uses about 100–200 MB on a fast line. To use your own server, implement `SpeedServer` (`speed/SpeedTest.kt` on Android, `SpeedTest.swift` in QuietrouteKit on iOS).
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

**Android, Full VPN is real.** `OpenVpnEngine` (`androidApp/src/main/kotlin/com/quietroute/vpn/vpn/OpenVpnEngine.kt`) runs OpenVPN 2 from [ics-openvpn](https://github.com/schwabe/ics-openvpn) as a `VpnService`, using each VPN Gate server's own OpenVPN config and the DNS chosen in Settings.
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
- A Packet Tunnel extension (`iosApp/QuietrouteTunnel`) runs both modes. Full VPN uses TunnelKit's OpenVPN (the eduVPN fork, in `third_party/tunnelkit`), with the same VPN Gate configs as Android. All IPv4 goes through the tunnel; IPv6 is routed in and dropped, because VPN Gate has no IPv6.
- DNS only works like Android's: a tunnel that carries only DNS, answered over DNS-over-HTTPS for all five providers (iOS's HTTP client speaks HTTP/2, so Quad9 needs no fallback). A custom IP uses plain DNS.
- `TunnelVpnEngine.swift` (in the app) saves the configuration, starts or stops the tunnel, and turns its status into the app's states. Traffic and lookup counts are shared through the app group `group.com.quietroute.vpn`.
- Kill switch: uses iOS's own "include all networks" setting plus an on-demand rule, so iOS blocks everything outside the tunnel and restarts it if it drops. iOS backs off restarting a tunnel that keeps dying, so when the tunnel drops while the app is running, the app shows "Internet blocked" and starts it again itself (after 1, 2, 4… up to 30 s) until it's back or you tap the power button. iOS has no public link to its VPN settings, so the "Always-on VPN" row is Android-only.
- When a connection finally fails, the app switches the on-demand rule off. Before, the rule stayed on, and with the kill switch on the phone stayed offline while the screen said "Couldn't connect". Changes to the VPN configuration also run one at a time, in order: a stop could otherwise land after the next fallback server's start and switch it off, and two saves at once failed with "configuration is stale".
- Tested on an iPhone 13: Full VPN connected to a Japan server and the traffic left from Japan; DNS only loaded websites with lookups going to the chosen provider. Kill switch, tested by killing the tunnel process: nothing went out while it was down, and the next request (a Safari page) made iOS restart the tunnel and go through it. iOS restarts it when traffic needs it, not on a timer. Turning the VPN off in the app turns it fully off: it stays off and the internet works normally.
- The first connect shows iOS's "Add VPN Configurations" prompt.

**Android, the kill switch is real.** With it on:
- Network changes (Wi-Fi off, switching to mobile data) keep the tunnel in place while OpenVPN reconnects, so nothing leaves outside it.
- If the VPN itself drops, `KillSwitchService` routes everything into a dead-end tunnel, and the screen shows "Internet blocked" while the app reconnects. It hands back as soon as the VPN is up again (about 5 seconds in testing).
- The dead-end tunnel holds back exactly the apps the VPN carries, Quietroute included (OpenVPN still reconnects, because it protects its own socket). Android only swaps one VPN for another in place, with no gap, when both list the same apps. Before, Quietroute was left out of the block, and Android tore the VPN down and set it up again, which let traffic out for about a second.
- Android also tells the two apart by interface name. When OpenVPN dies, the block can get its freed name (`tun0`); Android then sees no change and never routes into the block, and traffic goes out for the whole drop. The guard notes the tunnel's interface first and, if the block took its name, sets the block up once more so it gets another one (debug builds log this as `QuietrouteGuard`).
- Android takes a VPN down as soon as its interface disappears, which a killed OpenVPN caused before the block could go up; on a Redmi 13 (Android 16) traffic then leaked for up to 1.4 seconds. With the kill switch on, OpenVPN's process now hands `:guard` a copy of the tunnel's file descriptor (`TunnelHold`, `TunnelSender`, `HeldTunnel`). The interface outlives OpenVPN, traffic stays in it going nowhere, and the block replaces it in place. `:guard` lets go 2 seconds after the block is up, and at once on disconnect. ics-openvpn stays unmodified: `patchEngine` in `openvpn/build.gradle.kts` adds two calls to a copy of `OpenVPNService.java` at build time, and the build fails if that code changes. Turning the kill switch on while connected takes effect for this from the next connect.
- The first retry goes to the same server and gives up after 10 seconds. After that, an automatic pick moves to the next fastest server (the dropped one is skipped for the session), because some VPN Gate servers don't answer for a minute or two after an abrupt drop. Each fallback gets 15 seconds, and a server that refuses the login is left at once instead of waiting out the time. A server picked by hand is retried the same way, on that server only.
- Turning the VPN off while blocked removes the block and stays off.
- Limit: Android moves its routes from one VPN to the next in a few milliseconds, and an app can't close that gap. In testing on the Redmi 13, 1 of about 160 requests after the kill went out, in one drop out of seventeen (fourteen debug, three release); a later drop, after two hours with the screen off, also let one out. For a leak-proof setup, use the "Always-on VPN" row in Settings, which opens Android's VPN page. Turn on "Always-on VPN" and "Block connections without VPN" for Quietroute there.
- With the kill switch off, a dropped VPN goes straight out over the normal connection while it reconnects.

**Android, running in the background.** Full VPN, DNS only and the kill switch each run as a foreground VPN service with a notification, so swiping the app away or pressing Back leaves them running.
- Xiaomi phones refuse service restarts unless Autostart is on, so Settings shows "Background use" (battery page) and, on Xiaomi, Redmi and POCO, an "Autostart" row.
- Tested on a Xiaomi with Autostart on, killing processes by force: Full VPN came back by itself within about 10 seconds, even with the app and the tunnel both killed.
- DNS only and the kill switch run in their own `:guard` process. On the same phone, DNS only kept working after the app was killed, and the reopened app showed it as on.
- While Full VPN is up with the kill switch on, `:guard` runs in the foreground with its own "Kill switch on" notification and watches OpenVPN, so it needs no help from the app. It blocked traffic within about 50 ms of the OpenVPN process being killed, with the app open, closed with Back, or killed at the same moment.
- If only OpenVPN's native program dies, the VPN does not come back by itself. The block stays up until the user taps Connect in the app. The same happened once when the OpenVPN process was killed just after the app was reopened.
- Disconnect, in the app or on the notification, ends the watch and leaves the internet working. Both were tapped by hand on the phone, and killing OpenVPN afterwards raised no block. OpenVPN can report the stop to the app before the guard does, so the notification's Disconnect also tells the app directly (`UserStop`). Without that, the app once took it for a drop, blocked and reconnected.
- Known gap: Android did not restart `:guard` when it was killed with the app closed. DNS only then stays off, and the kill switch doesn't protect again until the app is opened. Killing `:guard` and then the tunnel left the internet open for about 5 seconds until Full VPN returned.
- What killing `:guard` did on the Redmi 13 (debug build, kill switch on, Wi-Fi, five request loops at once). None of these is fixed yet:
  - **App open, only `:guard` killed:** nothing left outside the tunnel, the VPN kept working, and the new `:guard` held the tunnel again. Killing OpenVPN after that leaked nothing.
  - **App open, `:guard` and OpenVPN killed together:** 45 requests leaked, 0.4 to 7.4 seconds after the kill. The restarted `:guard` set the block up three times within 100 ms, and Android lost the route into it.
  - **App and `:guard` killed, VPN left running:** nothing leaked, but about 3 minutes later Android redelivered an old block request to `:guard`, which cut a healthy VPN for about 16 seconds.
  - **Fresh connect, app and `:guard` killed, then OpenVPN 5 seconds later:** 63 requests leaked over about 6 seconds, until the VPN was back (the known gap above).
- Android's Always-on VPN with "Block connections without VPN" closes that gap. Tested on the same phone: with `:guard` and the tunnel killed and the app closed, there was no internet until Full VPN came back about 5 seconds later.
- With those two settings on, Android starts Quietroute but doesn't connect it: the phone stays offline until the user connects in the app. Disconnecting also leaves it offline, and DNS only gives no internet at all, because only DNS goes through Quietroute and Android blocks the rest. The app then shows "No internet with DNS only" on the Connect screen, with a button to Android's VPN settings (tested on the phone; Android 10 and newer).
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
- Checks on a Redmi 13 with the kill switch off, on Wi-Fi unless noted:
  - **Blocked domains (DNS only):** `example.com` and its subdomains don't resolve; other sites still do.
  - **Protection "Adult sites too":** an adult site gets AdGuard Family's block address (94.140.14.35), ad domains get 127.0.0.1, and `www.google.com` resolves to `forcesafesearch.google.com`.
  - **Protection "Malware":** Cloudflare's test names (`malware.testcategory.com`, `phishing.testcategory.com`) are blocked, while adult and ad domains resolve normally. Changing the level while connected kept the connection up. Android caches answers, so a name looked up just before the change keeps its old answer until it expires.
  - **Protection in Full VPN:** the malware test names are blocked through the tunnel. Blocked domains don't apply there, as intended.
  - **Local network:** when on, the home network (10.10.10.0/24) skips the tunnel and the router answers. When off, it goes into the tunnel, and the app reconnects by itself to apply the change.
  - **Profiles:** saved "Full VPN · Malware" and "DNS only · Cloudflare · no protection", and switching between them while connected changed the mode, DNS and protection each time.
  - **"Connect on mobile data":** with the app open, turning Wi-Fi off connected within 5 seconds. Browsing over mobile data couldn't be checked: that SIM had no data plan, so Android flagged the connection as a captive portal and ordinary HTTPS failed with the VPN on or off.
- **Mobile data on the Honor** (Ncell, with a data plan, kill switch on): with only "Connect on mobile data" on and the app open, turning Wi-Fi off connected Full VPN within a few seconds. Traffic left from India, sites loaded, and a download ran at about 1.9 Mbit/s. DNS only over mobile data also worked with Quad9 (DNS-over-TLS) and Cloudflare (DNS-over-HTTPS): lookups went through the tunnel, and other traffic left from the phone's own mobile address.
- **The rest, on the Honor** (Wi-Fi):
  - **Onboarding:** three screens; "Get started" and Skip both land on Connect, and Settings → Show welcome screens brings them back.
  - **Theme:** System, Light and Dark all apply. In Light with the phone in dark mode, the status bar icons used to stay white on the light background; they now follow the app's theme.
  - **Refresh servers** (Locations and Settings): "Updating…" shows and the list reloads in about 8 seconds.
  - **Locations:** search ("kor" → South Korea), favourites and the Favourites filter work. A favourite disappears when VPN Gate drops that server from the list.
  - **Picking a country by hand:** South Korea connected in about 6 seconds and traffic left from Korea. Picking another server while connected switches to it.
  - **Slow-server hint:** a server 150 ms or more away shows "Servers are far away. DNS only is faster.", and Switch moves to DNS only.
  - **Speed test:** ping, jitter, download, upload, data used, the "Slow connection" verdict and the recent tests all show. "Use DNS only" switches mode, and "Other server" opens Locations. On this 720 px wide screen the "Download" label used to be cut to "Downloa"; the tile labels and values now shrink to fit (checked with 117 and 116 Mbps).
  - **Protection "Malware, ads and trackers":** in Full VPN, ad domains (`doubleclick.net`, `pagead2.googlesyndication.com`) are blocked and sites load, matching AdGuard's own answers.
  - **Custom DNS** (8.8.8.8): DNS only shows "Encryption: Off" and names resolve.
  - **Always-on VPN** opens Android's VPN settings, and **Background use** opens the app's info page (battery is set there on Honor). The Autostart row doesn't appear, as intended on non-Xiaomi phones.
  - **Kill switch, OpenVPN process killed** (twice, requests sent back to back): the block came up about 0.3 seconds after the kill, and in each run one request started in that gap left from the home address (on the Xiaomi the block took about 50 ms). Recovery took about 85 seconds, not 5: the app reconnected right away, but the server it had used (Indonesia) didn't answer the first two attempts, each waiting the full 30 seconds. With the kill switch off, the same reconnect took about 2 minutes, so the delay is that server, not the block. The app now moves on to the next fastest server after one 10-second retry (above). Retested on the Honor: when the same server came straight back, the VPN was back in about 7 seconds; with that retry forced to fail (`debug-fail-next`), the app moved from India to Thailand and traffic flowed again about 19 seconds after the kill. The one request in the first ~0.3 seconds still leaks.
  - **Disconnect with the kill switch on** leaves the internet working, with no tunnel left.
- Kill switch rerun on the Redmi 13 (Wi-Fi, debug build):
  - Same server back: traffic flowed again about 6 seconds after OpenVPN was killed.
  - Same-server retry forced to fail: the app tried a new server about every 16 seconds and connected on the fourth, about 50 seconds after the kill (Thailand → Korea). VPN Gate servers often reset the connection after many reconnects from one address, which is why it took several. Nothing left outside the tunnel during that time except the one request in the first ~0.3 seconds.
  - Server picked by hand (Japan #1), same-server retry forced to fail: the app stayed on Japan #1, the next retry connected, and traffic flowed again about 19 seconds after the kill, from the same address.
  - Turning the VPN off while it was blocked and retrying: the block came down at once, the internet worked over the phone's own address, and no retry started afterwards.
  - Bug found and fixed: when a fallback attempt ran out of time, OpenVPN's "not connected" could arrive before the app had marked itself blocked. The screen then showed "Not protected" while the block stayed up with no internet, and the retries stopped. The app now marks itself blocked before stopping the attempt, and a stopped attempt while blocking stays blocked, so the retries go on.
- Kill switch on the Redmi 13 over mobile data (Ncell 4G, Wi-Fi off), with today's retry code:
  - Same server back: traffic flowed again about 12 seconds after OpenVPN was killed (the retry connected just inside its 10-second limit).
  - Same-server retry forced to fail: the first fallback didn't answer within 15 seconds and the second connected (Vietnam → Korea), about 33 seconds after the kill.
  - As on Wi-Fi, one request leaked over the mobile address at the moment of the kill and one at the hand-back; nothing else got out while blocked.
- Release build (R8) on the Redmi 13: it installs over the debug build and keeps the settings. Full VPN connected (Thailand, after the fastest server didn't answer), the speed test ran (29 Mbps down, 7.9 up), and DNS only answered through Quad9 with the phone's own address for other traffic. Release builds can't be entered with `run-as`, so the kill switch drop wasn't repeated on this phone's release build; the Xiaomi release run above covers it.
- The kill switch results on the Honor, Xiaomi and Redmi 13 above (one request out at the kill and one at the hand-back) were measured before the block used the tunnel's app list.
- Kill switch on the Redmi 13 (Android 16, debug build, five request loops at once, OpenVPN killed):
  - Before `:guard` kept the tunnel: 6 or 7 requests left from the home address in each of five drops on Wi-Fi, and 8 or 9 in three of four drops on mobile data.
  - After: nothing left in ten of eleven drops, and one request in the other. That was four clean out of five on Wi-Fi, four out of four on mobile data, one out of one with the same-server retry forced to fail (the next server connected 18 seconds after the kill), and one out of one with the app in the background. Traffic flowed again 6 to 7 seconds after the kill in the ordinary drops.
  - Killing only OpenVPN's native program: blocked, and the VPN came back by itself within 12 seconds with the app open. Leaks weren't measured in that one.
  - Disconnect with the kill switch on removed the tunnel within half a second and the home connection worked.
  - Turning the VPN off while blocked and retrying: the block came down at once, the home connection worked, and no retry started in the next 15 seconds.
  - Switching to DNS only while connected took over from the held tunnel: names resolved and other traffic left from the home address. Turning it off left no tunnel.
  - Release build (R8), OpenVPN's process crashed with `am crash`: nothing left in two drops; traffic flowed again about 6 seconds after the first (the second wasn't timed).
  - Disconnect in Android's own VPN dialog, with the kill switch on: the tunnel goes within half a second and the VPN stays off, also when the dialog is used during a block while the app is retrying. Before, the app took it for a drop and reconnected about 2 seconds later. Android sends no event for it, so the guard reports it: Android refuses its block only when the VPN is no longer ours (`KEY_REVOKED`). (On this phone, the rows and the switch on Android's VPN settings page only open Quietroute.)
  - Opening Quietroute three times from those settings keeps one screen (`launchMode="singleTask"`), and Disconnect then stays off. Before, each opening added a copy of the screen with its own VPN engine, and one copy reconnected what another had turned off.
  - After those two fixes, three more drops on Wi-Fi leaked nothing and recovered in about 6 seconds.
  - Both notifications, the Quick Settings tile and the home-screen widget keep one screen, and the tile and widget turn the VPN off (it stays off) and on again.
  - Another VPN app connecting while Quietroute is on with the kill switch: Quietroute gives way and doesn't take the VPN back (watched for 24 seconds), and no block is left once the other VPN is off.
  - Wi-Fi off and on, ten switches (app closed, in the background, screen off): nothing left outside the tunnel. There was usually no internet for 2 to 9 seconds per switch; twice the last failed request was at 15 and 28 seconds.
  - Two hours with the screen off (on USB with the battery set as unplugged, deep Doze, forced Doze for 30 minutes, three 5-minute moves to mobile data), one request every 10 seconds: 619 of 643 went through the VPN, none from the home address, 24 got no answer. Five of those were single misses at a network switch. The others were one stretch of about a minute just after a return to Wi-Fi (the tunnel stayed up, cause unknown) and one of about 3 minutes just after Doze was forced, when packets arrived in 30-second bursts and the server kept resetting the connection; it recovered by itself while still in Doze. Open files stayed flat and memory didn't grow. Android removed the app's own process twice as unused; OpenVPN and `:guard` kept their processes the whole time. Not a full overnight run.
  - OpenVPN killed right after those two hours, with the app's process gone: one request left 0.1 seconds after the kill (the limit above), then blocked; the VPN was back about 7 seconds after the kill.
  - Release build (R8) with these fixes: one screen, one crash of OpenVPN's process with no leak (back in about 6 seconds), and Disconnect in Android's dialog stays off.
- Redmi Pad (Android 15 tablet, Wi-Fi, debug build): onboarding, the tablet layout (tabs down the side), Full VPN, disconnect, DNS only (lookups through the tunnel, the phone's own address for the rest), picking South Korea while connected (about 5 seconds, traffic left from Korea) and the server fallback (the next server connected 5 seconds after the forced 30-second failure) all worked.
  - Kill switch, before the fix: each time OpenVPN was killed, 5 to 7 requests left from the home address in the first second or so; once the block took OpenVPN's interface name and traffic left for the whole 6-second drop.
  - Kill switch, after the fix (seven drops, four of them right after a fresh connect, when OpenVPN is on `tun0`): nothing left in six; one request left in the other, in the 40 ms between the two block setups. The block took OpenVPN's interface name in three of the four fresh-connect drops. Traffic flowed again 6 to 7 seconds after the kill, or about 25 seconds with the same-server retry forced to fail (another Japan server). Turning the VPN off while blocked brought the home connection back with no tunnel left.

**Automatic server fallback.** When the fastest server is picked automatically and it refuses the connection (some VPN Gate servers do), the app tries the next two fastest and skips the failed one for the rest of the session. The server card shows the server actually in use ("Connected to Japan"). Tested on the Honor: the fastest server was forced to fail (30-second timeout), the next one refused the login on its own, and the third connected. Reconnecting then went straight to the working one. `FallbackTest` covers the same rules.

**Servers that connect but pass nothing.** Some VPN Gate servers accept the connection and then forward no traffic, so the screen said "Protected" while nothing loaded. After each Full VPN connect the iOS app now tries to load a small page (Cloudflare's or Apple's connectivity check) through the tunnel for up to 15 s. If nothing gets through, an automatic pick is marked failing and the next fastest server connects, at most 3 times per connect. A server you picked yourself stays connected and the Connect screen says "This server isn't passing traffic", with a **Use fastest** button. A brief reconnect of the same server doesn't restart the check. `DeadServerTests` covers the rules. Android does the same (`AppModel.checkTraffic`, `vpn/TrafficCheck.kt`): its check is bound to the VPN network, so it tests the tunnel even when split tunneling leaves Quietroute out, and `DeadServerTest` covers it. Debug builds: `adb shell run-as com.quietroute.vpn touch files/debug-dead-next` makes the next check report a dead server after 15 seconds.
- Tested on the iPhone 13 the same way: the forced failure ended after about 5 seconds (TunnelKit gives up on an unreachable address sooner than the app's 30-second limit), and the next-fastest server connected.
- To try it yourself on a debug build, make the next connection go to an address that never answers. Release builds ignore the file.
  - Android: `adb shell run-as com.quietroute.vpn touch files/debug-fail-next`
  - iPhone: copy an empty file named `debug-fail-next` into the app's Documents folder: `xcrun devicectl device copy to --device <udid> --domain-type appDataContainer --domain-identifier com.quietroute.vpn --source debug-fail-next --destination Documents/debug-fail-next`

In the iOS simulator, `DemoVpnEngine` (QuietrouteKit) checks the server or resolver answers and goes through the steps, but doesn't change traffic or DNS.

**Licence:** Quietroute VPN is free software, GPL version 2 or later. The Android app is built with ics-openvpn and OpenVPN 2 (GPL v2) and the iOS app with TunnelKit (GPL v3, with an App Store permission). See [NOTICE.md](NOTICE.md) for which version applies to each app and for every bundled library; the licence texts are [LICENSE](LICENSE) (v3) and [LICENSE-GPL-2.0.txt](LICENSE-GPL-2.0.txt). Because of the GPL, the app uses no closed-source libraries (the Play in-app review prompt was removed for this reason; Settings has a "Rate Quietroute" link instead).

## Making it real
1. **Servers:** run your own WireGuard servers (see RESEARCH.md for which cities). Implement `ServerSource` to load your list: `data/ServerSource.kt` on Android (passed in `QuietrouteViewModel.kt`), `ServerSource.swift` in QuietrouteKit on iOS (passed in `QuietrouteApp.swift`).
2. **Android:**
   - Full VPN: done with OpenVPN (above). For WireGuard servers, add a second engine with `com.wireguard.android:tunnel`.
   - DNS only: done (above).
   - Disclosure: done. After the welcome screens, `VpnDisclosure` explains what the VPN carries, that the servers are VPN Gate's, and links the privacy policy. It can't be skipped, and nothing starts a VPN (button, tile, widget, auto-connect rules) until it is accepted (`AppModel.vpnConsent`). "Not now" closes the app.
3. **iOS:**
   - Full VPN and DNS only: done (above). For WireGuard servers, add WireGuardKit to the tunnel extension.
   - The App Store only accepts VPN apps from an **organization** developer account (guideline 5.4).

## Build
Clone with the submodules, which bring in the OpenVPN engine and its own submodules:

```bash
git clone --recursive git@github.com:rohinmaharjan/QuietrouteVPN.git
# or, in a copy cloned without them:
git submodule update --init --recursive
```

The Android build compiles OpenVPN from source, which needs Android NDK 30.0.14904198, CMake 3.22.1 and SWIG (`brew install swig`). The engine source is `third_party/ics-openvpn`, a submodule of `https://github.com/schwabe/ics-openvpn`. The `openvpn` module builds it as a library and leaves out the parts Quietroute doesn't use: the engine's own screens, its API for other apps, and the OpenVPN 3 core.

The iOS build uses `third_party/tunnelkit` as a local Swift package: `https://github.com/eduvpn/tunnelkit` at `bbf6d7d`, kept in this repo rather than as a submodule because of Quietroute's changes. Quietroute changed three things in it: it pins OpenSSL 3.5.606 (the pinned 3.5.601 download is gone), drops the WireGuard parts, and routes IPv6 into the tunnel when the server has none (`OpenVPNAdapter.swift`, marked "Quietroute"). That OpenSSL build has no Intel simulator slice, so build for an Apple-silicon simulator or a device, not "Any iOS Simulator".

**Release signing.** `keystore.properties` next to `settings.gradle.kts` (git ignores it and `*.jks`) names the Play upload key. The password can come from the macOS Keychain instead of the file:

```
storeFile=~/.android-keys/upload.jks
keyAlias=upload
keychainService=android-upload-key
```

(or `storePassword=…` / `keyPassword=…` in place of `keychainService`). Without that file, `./gradlew :androidApp:bundlePlainRelease` makes an unsigned bundle, which Play won't take. The launcher icon is an adaptive icon (`res/mipmap-anydpi-v26`, source `androidApp/icon-source.svg`); the 512 px store icon is `fastlane/metadata/android/en-US/images/icon.png`.

The debug APK is about 45 MB. Release builds are shrunk with R8 (`androidApp/proguard-rules.pro`).

**Two builds: `plain` and `ads`.** `plain` has no ads and only GPL-compatible libraries; it is the one published today. `ads` adds Google AdMob and Google's consent form (`androidApp/src/ads`), which are closed source, so **it must not be distributed until ics-openvpn's author grants a licence that allows it** (see NOTICE.md). Its ads are kept calm: one native ad card under the server card on the Connect screen, and a full-screen ad only after the user turns the VPN off with the power button, never on their first two disconnects, never after a session under a minute, and at most once every four hours (`ads/AdRules.kt`). Nothing before the VPN notice is accepted, and users in the EEA, UK and Switzerland are asked for consent first (Settings → Privacy choices changes it). The AdMob IDs go in `ads.properties` next to `settings.gradle.kts` (`appId`, `nativeUnit`, `interstitialUnit`); without it, ads builds use Google's test IDs and `bundleAdsRelease` refuses to build. AdMob's library removes `RECEIVE_BOOT_COMPLETED`, which the engine needs (the VPN process crashes on connect without it), so `src/ads/AndroidManifest.xml` puts it back.

The iOS app needs Xcode 26 or later and runs on iOS 18 and later. Its bundle IDs are
`com.quietroute.vpn` (app), `com.quietroute.vpn.tunnel` and `com.quietroute.vpn.widget`, sharing
the app group `group.com.quietroute.vpn`. The project names no signing team: before running on a
device, pick the Quietroute company's Apple Developer team (enrolled as an organization, which
App Review guideline 5.4 requires for VPN apps) under Signing & Capabilities for all three
targets. Don't use any other team, or Xcode registers these IDs there and they're hard to get
back. Simulator builds don't need a team.

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :androidApp:assemblePlainDebug       # Android APK, no ads
./gradlew :androidApp:assembleAdsDebug         # Android APK with test ads
./gradlew :androidApp:testPlainDebugUnitTest    # Android tests
(cd iosApp/QuietrouteKit && swift test)           # iOS logic tests
open iosApp/iosApp.xcodeproj                    # iOS: run the iosApp scheme
```

### iOS UI tests on an iPhone

`iosApp/QuietrouteUITests` taps through the app on a real iPhone. The test runner checks the network itself: its traffic and DNS follow the VPN like any app's, and it reads Cloudflare's trace page to see which address and country traffic leaves from.
- **Screens:** onboarding, every tab, the Settings pages and toggles, custom DNS checks, saving, applying and deleting profiles, Locations search and favourites.
- **Full VPN:** connects, checks the public address changed, disconnects and checks it's back.
- **Chosen country:** picks a server by hand in another country than the fastest one and checks traffic leaves from that country.
- **Protocols:** connects with OpenVPN (TCP) and then OpenVPN (UDP).
- **DNS only:** blocks `example.com` and checks it no longer loads while the address stays the same. With "Malware, ads and trackers" protection, checks `doubleclick.net` resolves to 0.0.0.0 and doesn't load in an app over Wi-Fi, and that ordinary sites still resolve.
- **Auto-connect:** turns it on, relaunches the app and waits for Protected.
- **Server fallback:** the Mac copies `debug-fail-next` into the app, so the fastest server fails, and the test waits for the next one to connect.
- **Dead server:** the Mac copies `debug-dead-next` into the app, so the next traffic check reports no traffic, and the test waits for the app to move to another server.
- **Kill switch:** the Mac kills the Packet Tunnel process while connected. The test sends requests back to back and fails on any that leaves over the phone's own address, then checks the VPN works again.
- **Speed test:** only with `QUIETROUTE_SPEED=1`, because it uses 100–200 MB.

```bash
iosApp/run-ui-tests.sh                                   # all of them, on the first connected iPhone
iosApp/run-ui-tests.sh testFullVpnConnectsAndChangesIp   # one test (or several)
QUIETROUTE_SPEED=1 iosApp/run-ui-tests.sh                  # include the speed test
```

The script answers the fallback and kill switch markers the tests print, using `devicectl`, so run those two through it (on their own in Xcode they skip). It saves the full log and an `.xcresult` in `iosApp/build/ui-tests/`.

The iPhone needs to be plugged in (or paired over Wi-Fi), unlocked, trusting this Mac, with Developer Mode on (Settings → Privacy & Security). Set Auto-Lock to Never while the tests run. If the phone has no Quietroute VPN configuration yet, the first connect shows iOS's "Add VPN Configurations" prompt: the test taps Allow, but iOS then asks for the passcode, which you enter. In the simulator the VPN tests skip.

Results on the iPhone 13 (Wi-Fi in Nepal):
- Full VPN, TCP, UDP and fallback connected through Japan; a hand-picked Chile server left from Chile. Fallback connected 18 s after the forced failure.
- Kill switch: no request leaked in any run. Requests were held back from about 1 s after the kill until the tunnel was back: 2 to 31 s when iOS restarted it, about 10 s when the app did. Once, iOS didn't restart it at all after many kills that day, which is what the app's own restart is for.
- Kill switch, tunnel killed: nothing leaked with the app open, in the background or closed. With the app open or in the background it was back about 5 to 11 seconds after the kill. **With the app closed (two runs), or the app and tunnel killed together, iOS did not restart the tunnel during the minute watched:** there was no internet until the app was opened, which brought it back.
- Wi-Fi off and on, four switches (app in the background, app closed), kill switch on: nothing leaked, about a second without internet each time.
- Screen locked for 75 minutes on Wi-Fi, on USB, kill switch on: 222 of 222 requests (one every 20 seconds) went through the VPN.
- **DNS only: a blocked name can still load over mobile data.** Apps' lookups do go through the tunnel, and a blocked name fails on Wi-Fi (`example.com`, and `doubleclick.net` with AdGuard protection). But when Wi-Fi Assist is on, iOS retries the failed name over mobile data and asks the mobile network's own DNS server, which a DNS-only tunnel can't reach; the site then loads over mobile data. The tests check the Wi-Fi case and mark the mobile-data case as an expected failure. Closing it would mean routing all traffic into the tunnel, or switching DNS only to iOS's system DNS settings (`NEDNSSettingsManager`), which has no custom block list. Turning off Wi-Fi Assist (Settings → Mobile Data) avoids it.
- The DNS only tunnel answers `resolver.arpa` itself. iOS asks it to find an encrypted resolver for the tunnel's DNS address (DDR); passed on, Cloudflare or AdGuard would answer with their own DNS-over-HTTPS address, which iOS could then use directly, skipping the block list. Debug builds also log each lookup to the app group's `Library/Caches/dns-debug.log`, which `xcrun devicectl device copy from --domain-type appGroupDataContainer --domain-identifier group.com.quietroute.vpn --source Library/Caches/dns-debug.log --destination .` copies off the phone.
- Once, all three servers the app tried over TCP didn't answer ("Couldn't connect"); the same test passed when run again. VPN Gate servers come and go.
