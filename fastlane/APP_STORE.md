# App Store steps for Quietroute VPN (iOS)

What has to happen before the iOS app can go on the App Store, and what to enter in App Store
Connect. Written in December 2026; check Apple's current pages before each step. The Google Play
side is in [PLAY_CONSOLE.md](PLAY_CONSOLE.md); the listing text is in `metadata/en-US/` (see
[README.md](README.md)).

Facts the answers rest on (from the project):

- Three targets: the app `com.quietroute.vpn`, the Packet Tunnel extension
  `com.quietroute.vpn.tunnel` and the widget `com.quietroute.vpn.widget`, sharing the app group
  `group.com.quietroute.vpn`.
- The app and the tunnel have the Network Extensions entitlement `packet-tunnel-provider`; the
  tunnel runs OpenVPN through TunnelKit (GPL v3 with an App Store permission, see `../NOTICE.md`).
- iPhone and iPad (`TARGETED_DEVICE_FAMILY = 1,2`), iOS 18 and later, version 2.0 (build 2).
- No accounts, ads, analytics or crash reporting; nothing is sent to the developer.
- App icon: `iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon.png`, one 1024 × 1024 image
  with no transparency, drawn from `../androidApp/icon-source.svg` (same shield, same blue).

## Status (December 2026)

**Done in the project:** bundle IDs and app group under `com.quietroute.vpn`, privacy manifests
(section 3), `ITSAppUsesNonExemptEncryption` (section 9), the app icon, the iPad Connect layout
(portrait and landscape), and the 6.9-inch iPhone and 13-inch iPad screenshots (section 5). A
Release build for a device succeeds (unsigned).

**Left, in order:**

- [ ] 1. Register the company through CAMIS, then its PAN, ward registration and bank account
  ([PLAY_CONSOLE.md](PLAY_CONSOLE.md) section 0).
- [ ] 2. D-U-N-S number for the company (the same number serves Apple and Google Play).
- [ ] 3. A company website on the company's own domain (Apple's organization enrollment asks
  for one).
- [ ] 4. Privacy policy names the company, not "Rohin Maharjan", ideally on that domain. If its
  address changes, update `metadata/en-US/*_url.txt` and section 5.
- [ ] 5. Apple Developer Program as an organization, US$99 a year; Apple phones to verify
  (section 1).
- [ ] 6. In Xcode, pick the company team for iosApp, QuietrouteTunnel and QuietrouteWidget
  (section 2).
- [ ] 7. Test on a real iPhone: `iosApp/run-ui-tests.sh` (real connection, IP change, kill switch,
  auto-connect, reboot). Not run since the rename; needs the team from step 6.
- [ ] 8. App Store Connect: app record, listing, App Privacy "Data Not Collected", age rating,
  countries (sections 4–8).
- [ ] 9. Archive, upload, answer export compliance; add `ITSEncryptionExportComplianceCode` once
  Apple gives it (sections 9–10).
- [ ] 10. Review notes, "Manually release this version", submit (section 10).

Steps 1–4 also unblock converting the TKOX Play account to an organization, so one round of company paperwork
serves both stores.

---

## 1. Apple Developer Program as an organization

App Review Guideline 5.4: apps offering VPN services must use the `NEVPNManager` API and "may
only be offered by developers enrolled as an organization". A personal (individual) membership is
rejected, as Google Play rejected the personal TKOX account.

If you don't have an Apple Developer membership yet, enroll the company directly; that is quicker
than asking Apple to convert an individual membership (possible, founder or co-founder only, but
reported to take a month or more). Enroll the Quietroute company (see [PLAY_CONSOLE.md](PLAY_CONSOLE.md) section 0 for registering
it and getting its D-U-N-S number; the same number serves both stores):

1. An Apple Account with two-factor authentication, ideally a company address you'll keep.
2. developer.apple.com/programs/enroll → "Company / Organization": legal entity name exactly as
   registered, the D-U-N-S number, a company website on the company's domain, and a work phone.
   You must be the owner or have authority to sign for the company.
3. Apple calls to verify, then you pay US$99 a year.

## 2. Signing in Xcode

The project names no signing team on purpose: the old one belonged to another organization.

1. Xcode → Settings → Accounts: add the company Apple Account.
2. For each target (iosApp, QuietrouteTunnel, QuietrouteWidget) → Signing & Capabilities: pick the
   company team, keep "Automatically manage signing". Xcode registers the three bundle IDs, the
   app group and the Network Extensions capability in that team.
3. Never pick another team, or the IDs get registered there and are hard to get back.

## 3. Privacy manifest (done)

App Store Connect refuses an upload whose code uses a "required reason" API without declaring it.
Each target has its own `PrivacyInfo.xcprivacy`, bundled as a resource:

| File | Declares |
|---|---|
| `iosApp/iosApp/PrivacyInfo.xcprivacy` | `UserDefaults`: `CA92.1`, `1C8F.1`; file timestamp: `C617.1` |
| `iosApp/QuietrouteTunnel/PrivacyInfo.xcprivacy` | `UserDefaults`: `CA92.1`, `1C8F.1`; file timestamp: `C617.1` |
| `iosApp/QuietrouteWidget/PrivacyInfo.xcprivacy` | `UserDefaults`: `CA92.1`, `1C8F.1` |

All three: `NSPrivacyTracking` false, no tracking domains, no collected data types.

- `UserDefaults`: `CA92.1` for the app's own defaults (`Store` uses `.standard`), `1C8F.1` for the
  app group defaults shared by the app, tunnel and widget (`TunnelVpnEngine`, `Features`,
  `DnsTunnel`, TunnelKit's provider configuration).
- File timestamp `C617.1`: `DnsTunnel` reads the size of its debug log in the app group container,
  and SwiftyBeaver (linked through TunnelKit) reads its log file's attributes. The widget links
  neither.
- OpenSSL (`openssl.framework`) ships its own manifest.

When you add code that uses another required-reason API (file timestamps, system boot time, disk
space, active keyboards), add it to the manifest of every target that links that code.

## 4. App Store Connect: create the app

| Field | Answer |
|---|---|
| Platforms | iOS |
| Name | `Quietroute: Fast VPN & Proxy` (`metadata/en-US/name.txt`, 30 max) |
| Primary language | English (U.S.) |
| Bundle ID | `com.quietroute.vpn` |
| SKU | `quietroute-ios` (any unique text) |
| User access | Full access |

## 5. App information and listing

| Field | Answer |
|---|---|
| Subtitle | `metadata/en-US/subtitle.txt` |
| Category | Primary Utilities, secondary Productivity (`metadata/*_category.txt`) |
| Description / keywords / promotional text | `metadata/en-US/` |
| Privacy policy URL | https://rohinmaharjan.com.np/quietroute/privacy.html |
| Support and marketing URL | https://rohinmaharjan.com.np/quietroute/ |
| Copyright | `2026 Quietroute Technologies Private Limited` (the registered name) |
| Price | Free |

Guideline 5.4 also wants the listing and privacy policy to say clearly what user data is collected
and how it's used, and the app must never sell or share it. Quietroute collects none: say so in
both. Don't market it as a way around government blocks or regional restrictions.

**Screenshots.** In `screenshots/en-US/`: six from a 6.9-inch iPhone (1320 × 2868, `iPhone69-*`)
and six from a 13-inch iPad (2064 × 2752, `iPad13-*`), the sizes App Store Connect asks for; it
makes the smaller sizes from these. Upload each set in order: connected, locations, DNS only,
settings, welcome, connected in dark mode. To take them again (after a design change), run
`fastlane/take-ios-screenshots.sh`: it makes both simulators, runs `testStoreScreenshots` on the
simulator's stand-in tunnel (the server list is real) and writes the files there. The README shows the iPhone set;
the older 1206 × 2622 shots in `../screenshots/` also cover the speed test and Android.

## 6. App Privacy

| Question | Answer |
|---|---|
| Do you or your third-party partners collect data from this app? | No |

That gives "Data Not Collected" on the listing. Revisit it if ads, analytics or crash reporting
are ever added.

## 7. Age rating

Answer the questionnaire honestly: no violence, sexual content, gambling, medical content,
user-generated content or unrestricted web access (the app has no browser). It should come out
at the lowest rating.

## 8. Countries

All, except mainland China: VPN apps there need a government licence and Apple removes them.
Apple may also take a VPN app down in a country at that country's request (it has done so in
Russia); nothing to do in advance.

## 9. Encryption (export compliance)

The app uses encryption beyond Apple's own (OpenVPN with TLS through OpenSSL), so
`iosApp/Info.plist` has `ITSAppUsesNonExemptEncryption` = `true`. App Store Connect then asks the
export compliance questions for the build instead of skipping them: standard algorithms only, not
proprietary. A mass-market VPN app may need a yearly self-classification report to the US Bureau
of Industry and Security, and distributing in France needs a French encryption declaration
uploaded to App Store Connect. Once Apple approves the documents it gives a compliance code: add
it to `iosApp/Info.plist` as `ITSEncryptionExportComplianceCode` so later builds don't ask again.

## 10. Build, upload, review

1. Raise the build number (`CFBundleVersion` in each target's `Info.plist`) for every upload.
2. Xcode → Product → Archive (device, Release) → Distribute App → App Store Connect.
3. Optional: TestFlight first, on your own devices.
4. Review notes: "Quietroute is a free VPN client with no account or sign-in. It connects to
   public VPN Gate servers (an academic project of the University of Tsukuba), which Quietroute
   does not run. Tap the power button on the Connect screen to connect; iOS asks once to add the
   VPN configuration. DNS-only mode sends only DNS lookups through the tunnel. No data is
   collected."
5. Release option: "Manually release this version", so you choose the day it goes live (the App
   Store equivalent of Play's managed publishing).
6. Submit for review.

If App Review answers under 5.4 that the app must use `NEVPNManager`: Quietroute uses
`NETunnelProviderManager` with a Packet Tunnel extension, which is a subclass of `NEVPNManager`
and the API Apple documents for custom VPN protocols; reply saying so in Resolution Center.

## Sources

- [App Review Guidelines (5.4 VPN Apps)](https://developer.apple.com/app-store/review/guidelines/#vpn-apps)
- [Apple Developer Program enrollment](https://developer.apple.com/programs/enroll/)
- [Privacy manifest files](https://developer.apple.com/documentation/bundleresources/privacy-manifest-files)
- [Screenshot specifications](https://developer.apple.com/help/app-store-connect/reference/screenshot-specifications)
- [Complying with encryption export regulations](https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations)
