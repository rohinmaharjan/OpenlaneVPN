# Play Console answers for Quietroute VPN

What to enter in each Play Console form for `com.quietroute.vpn`, version 2.0 (versionCode 2).
Checked against Google's help pages in December 2026 (links at the end). Keep the answers in step
with the app: if it starts sending anything to a server of ours, or adds ads, analytics or an
account, the Data safety, Ads and VPN answers change.

Facts the answers rest on (from the release manifest and code):

- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `ACCESS_COARSE_LOCATION`,
  `ACCESS_FINE_LOCATION` (foreground only, no background location), `POST_NOTIFICATIONS`,
  `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `RECEIVE_BOOT_COMPLETED`. No advertising ID.
- Three VpnServices, each a `specialUse` foreground service with subtype `vpn`: the OpenVPN engine
  (Full VPN), `DnsVpnService` (DNS only) and `KillSwitchService` (kill switch).
- No accounts, ads, analytics, crash reporting or in-app purchases. Nothing is sent to the developer.
- The VPN disclosure (`ui/VpnDisclosure.kt`) comes after the welcome screens and before anything can
  connect. "Agree and continue" saves consent; "Not now" closes the app and it asks again next launch.

---

## 0. Developer account: must be an organization

Play only accepts apps that use `VpnService` from an **organization** developer account (Play
Console Requirements: new accounts since 31 August 2024 must be organizations for financial,
health, government and VPN apps). The first submission, from the personal TKOX account, was
rejected for this on 5 December 2026 ("Violation of Play Console Requirements", area: Developer
Account). An appeal won't help, and a personal account can't be turned into an organization one.

Plan: a new organization account, then transfer the app to it.

1. **Register the business.** In Nepal, a sole proprietorship or private limited company (Office
   of the Company Registrar or the local ward/municipality). Keep the certificate for verification.
2. **Get a D-U-N-S number** from Dun & Bradstreet (free; use the link in Google's Play Console
   sign-up help). It can take up to 30 days. Its legal name and address must match the
   registration documents exactly.
3. **Create a Google payments profile of type Organization** with the same legal name and address.
   Don't reuse the personal profile.
4. **Sign up at play.google.com/console/signup as "An organization"**: D-U-N-S number, website,
   contact phone and email (both verified), US$25 fee, then organization verification with the
   documents. Use a Google account you'll keep long-term.
5. **Transfer the app** from TKOX (Help Center: "Transfer apps to a different developer
   account"). It needs the registration transaction IDs of both accounts (payments history). The
   package name, uploaded bundles and the app signing key move with the app.
6. **Re-submit from the new account.** Check the declarations came across, set trader status (a
   trader, with the business details), turn managed publishing on, and send for review.
   Organization accounts don't need the 12-tester, 14-day closed test, so production can be
   applied for straight away.

## 1. Create the app

| Field | Answer |
|---|---|
| App name | `Quietroute: Fast VPN & Proxy` |
| Default language | English (United States) – en-US |
| App or game | App |
| Free or paid | Free (this can't be changed to paid later) |
| Declarations | Tick Developer Program Policies and US export laws |

## 2. Store listing

Copy from `fastlane/metadata/android/en-US/`: `title.txt`, `short_description.txt`,
`full_description.txt`, `images/icon.png` (512×512), `images/featureGraphic.png` (1024×500),
`images/phoneScreenshots/01…06`.

| Field | Answer |
|---|---|
| App category | Tools |
| Tags | Virtual private network (VPN), Privacy & security, Network connectivity, Wi-fi |
| AI asset declaration | Don't label assets |
| Email | coderohin@gmail.com (already public in the privacy policy) |
| Website | https://rohinmaharjan.com.np/quietroute/ |
| Privacy policy | https://rohinmaharjan.com.np/quietroute/privacy.html |

## 3. App content

### Privacy policy
`https://rohinmaharjan.com.np/quietroute/privacy.html` (also linked in the app: Settings → Privacy policy, and on the VPN notice).

### App access
**All functionality in my app is available without any access restrictions.** (No sign-in.)

### Ads
**No, my app does not contain ads.**

### Content rating (IARC questionnaire)
- Email: coderohin@gmail.com
- Category: **All Other App Types** (utility / tools)
- Answer **No** to every question:
  violence, fear, sexuality, language, controlled substances, crude humour, gambling or simulated gambling;
  "users can interact or exchange content" (No: there is no chat or sharing);
  "shares the user's current physical location with other users" (No);
  "allows users to purchase digital goods" (No);
  web browser or search engine (No: it is a VPN client, not a browser).
- Expected result: Everyone / PEGI 3 / USK 0.

### Target audience and content
- Target age group: **18 and over** only. The app isn't made for children; choosing only 18+ keeps
  it out of the Families policy and the "Teacher approved" review.
- "Could your store listing unintentionally appeal to children?" **No.**

### Data safety

My recommendation is **no data collected and no data shared**, because:

- Google's definition: "Collect" means sending data off the device. Data the app only uses on the
  phone doesn't need to be declared. The app reads the Wi-Fi name (with location access) and the
  installed-app list (for split tunneling) only on the phone, and stores settings only on the
  phone. None of it is sent anywhere.
- The developer has no server and receives nothing.
- The user's own traffic goes, encrypted, to the VPN Gate server the user picks, and DNS lookups go
  to the DNS provider the user picks. That is the service the user asked for: the app is a pipe, and
  it doesn't read, keep or send that traffic anywhere else.

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| (Then the form ends; the store shows "No data collected" and "No data shared".) | |

**The one judgement call.** Google's pages don't say outright whether the traffic a VPN carries for
the user counts as "collection". If review pushes back, the
alternative is to declare: **Collected and shared: Web browsing → Web browsing history**, purpose
"App functionality", required, encrypted in transit (Yes), deletion request (No: nothing is kept
by the developer), with the note that it goes to VPN Gate servers the user chooses. Answer the VPN
declaration's data question (below) the same way as here.

### Government apps / Financial features / Health / News
- Government app: **No**
- Financial features: **My app doesn't provide any financial features**
- Health: **My app does not have any health features**
- News app: **No**

### Advertising ID
**No**: the app doesn't use an advertising ID (the release manifest has no `AD_ID` permission).

### VPN service declaration (VpnService)

| Question | Answer |
|---|---|
| Is providing a VPN the core functionality of your application? | **Yes** |
| Video: app opened and the VPN being used (≤ 90 s, YouTube unlisted link) | Video A below |
| What data does your VPN service collect or share? | **None** (same answer as Data safety) |
| Video: the prominent disclosure, consent and non-consent (≤ 90 s) | Video B below |
| Does your application redirect or manipulate user traffic from other apps on a device for monetization purposes? | **No** |

Encryption (the policy requires traffic to be encrypted from the phone to the VPN endpoint): Full VPN
uses OpenVPN: a TLS handshake, then the data is encrypted with AES-GCM or ChaCha20 where the server supports it (many VPN Gate servers still use AES-128-CBC, which is also encryption). DNS only sends just DNS lookups, inside a VpnService, to the
chosen resolver.

### Foreground service types: `FOREGROUND_SERVICE_SPECIAL_USE`

| Field | Answer |
|---|---|
| Use case | Choose **VPN** if it is in the list; otherwise "Other" and write `VPN` |
| Description | `Quietroute is a VPN app. Its three VpnServices run as foreground services while the user is connected: the OpenVPN tunnel (Full VPN), a DNS-only VPN that sends just DNS lookups to the DNS provider the user picks, and the kill switch, which holds traffic back while the VPN reconnects so it doesn't leak outside the VPN. Each one starts only when the user connects (or turns on Always-on VPN in Android settings) and stops when they disconnect. The notification shows the connection and has a Disconnect button.` |
| Impact if deferred or interrupted | `The VPN connection would drop. The user's apps would then send their traffic unencrypted outside the VPN, revealing their IP address on public Wi-Fi, and with the kill switch on they would lose internet access until the VPN service is running again. The user started the connection and expects it to stay up until they disconnect.` |
| Video | Video A (it shows connecting, the notification, and disconnecting) |

### Location (`ACCESS_FINE_LOCATION`)
Play asks for this form once a bundle with `ACCESS_FINE_LOCATION` is on a track (foreground only,
no `ACCESS_BACKGROUND_LOCATION`). Submitted on 2026-12-05:

| Field | Answer |
|---|---|
| User-facing features | **Other** |
| Other features | `Trusted Wi-Fi: the user can add their current Wi-Fi network as trusted so the VPN stays off on it. Android only reveals the Wi-Fi name (SSID) to apps with location access. The permission is asked only when the user taps to add the current network; location itself is never read, stored or sent.` |
| Precise location reason | `Android's WifiManager returns the connected Wi-Fi name (SSID) only when the app holds ACCESS_FINE_LOCATION; with ACCESS_COARSE_LOCATION it returns <unknown ssid>, so the trusted Wi-Fi feature can't work. The app never requests or uses the device's location; it only needs the Wi-Fi name, on the device, while the user is in the app. No background location is requested.` |

## 4. Videos to record (on the phone, screen recording, then upload to YouTube as Unlisted)

**Video A, the VPN in use (about 60 s):**
1. Open Quietroute from the home screen.
2. Tap the power button in Full VPN; tap OK on Android's "Connection request"; it shows Protected.
3. Pull down the notification shade: show the Quietroute notification and the key icon.
4. Open a browser and load a page (for example an IP-check page showing the VPN server's country).
5. Back in the app, switch to DNS only and connect; show "Secure DNS on".
6. Disconnect with the power button; the notification goes away.

**Video B, the disclosure (about 45 s), starting from a fresh install (clear storage):**
1. Open the app, skip the welcome screens; the "Before you connect" notice appears.
2. Scroll through it slowly so every point can be read.
3. Tap **Not now**: the app closes. Open it again: the notice appears again (re-triggered).
4. Tap **Agree and continue**: the Connect screen opens. Tap connect: Android's VPN prompt appears.

## 5. Release

- Upload `androidApp/build/outputs/bundle/plainRelease/androidApp-plain-release.aab` (version 2.0, code 2,
  signed with the upload key) and let Google create the app signing key (Play App Signing).
- Release name: `2.0`
- Release notes (en-US): `First release: one-tap VPN, kill switch, split tunneling, DNS changer, DNS-only mode and a built-in speed test.`
- Countries: all. Google removes VPN apps itself where a country's law requires it.

**Closed testing first.** A personal developer account made after 13 November 2023 must run a closed
test with at least 12 testers who stay opted in for 14 days in a row before it can apply for
production. Create the Closed testing track, add the testers' Google accounts (an email list or a
Google Group), share the opt-in link, and upload the same bundle there. This only applies to
personal accounts, so it drops away once the app is on the organization account (section 0).

**Managed publishing: off during testing, on for production.** Play has one switch for the whole
app (Publishing overview → Managed publishing), not one per track. It is off now, so the closed
test goes live as soon as Google approves it and the 14 days start right away. Turn it on before
sending the production release for review: approved changes then wait under "Changes ready to
publish" until you click Publish, so you choose the day the app goes live. While it is on, test
releases wait for Publish too; switch it off for a while if you want test updates to go out by
themselves.

## When the ads build ships

Only after ics-openvpn's author has granted a licence for it (see NOTICE.md), and in the same update:

- **Ads:** Yes, my app contains ads.
- **Advertising ID:** Yes, for Advertising or marketing (AdMob). The ads build's manifest has `AD_ID`.
- **Data safety:** declare what the Google Mobile Ads SDK collects, from Google's own guide
  (https://developers.google.com/admob/android/privacy/play-data-disclosure): at least *Device or other
  IDs* (advertising ID), *App activity → App interactions*, *App info and performance* (diagnostics and
  crash logs) and *Approximate location* (from the IP address), collected and shared with Google for
  Advertising or marketing, Analytics and Fraud prevention, encrypted in transit; not optional.
  Check that guide against the SDK version you ship.
- **VPN declaration:** keep "No" to redirecting or manipulating other apps' traffic for money; ads
  are only shown in Quietroute's own screens.
- **Target audience:** stays 18 and over (AdMob's families rules don't apply).
- **Store text and privacy policy:** remove "no ads" from `full_description.txt`, `description.txt`,
  RESEARCH.md and the privacy policy, and add an ads section to the policy (AdMob, the advertising ID,
  consent in the EEA/UK, a link to Google's policy). The in-app VPN notice already changes by build.
- **AdMob account:** create the app in AdMob, put its IDs in `ads.properties`, set up the consent
  message (Privacy & messaging → GDPR), and add an `app-ads.txt` on rohinmaharjan.com.np.

## Sources
- [VpnService policy and declaration](https://support.google.com/googleplay/android-developer/answer/12564964)
- [Foreground service types declaration](https://support.google.com/googleplay/android-developer/answer/13392821)
- [Data safety form](https://support.google.com/googleplay/android-developer/answer/10787469)
- [App content page](https://support.google.com/googleplay/android-developer/answer/9859455)
