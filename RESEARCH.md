# Openlane VPN: research and store listing

Researched November 2026. Sources are listed at the end.

## 1. Where the demand is

Two kinds of data, and they disagree:

| Measure | Leaders |
|---|---|
| Downloads per person (Cybernews 2025 report, top 50 VPN apps, 126 countries) | UAE (downloads equal to 85.5% of the population), Qatar, Oman, other Gulf states, then UK (#7), Netherlands (#8), France (#10) |
| Share of people who use a VPN (GWI-style surveys) | Indonesia 55%, India 43%, UAE, Thailand and Malaysia 38% each |
| Total downloads | United States first (54.1M in 2025, down from 63.4M in 2024), but only #21 per person |

Worldwide downloads were 412.5M in 2025, down from 464M in 2024. Latin America and Africa are not in the top 20.

**Markets to target with the store listing and translations:** United States, United Kingdom, India, Indonesia, the Gulf states (UAE, Saudi Arabia, Qatar), Thailand and Malaysia, Netherlands, France and Germany.

## 2. Which server locations people want

People connect to where the content is (streaming) or to whatever is close and fast (privacy and gaming). Launch order:

| # | Location | Why |
|---|---|---|
| 1 | United States (east and west coast) | The top streaming region in every guide, and the largest user base |
| 2 | United Kingdom | The second streaming region; UK users rank #7 for adoption |
| 3 | Germany (Frankfurt) | Central EU hub with low latency across Europe and to the Gulf |
| 4 | Netherlands (Amsterdam) | A privacy-friendly EU hub; Dutch users rank #8 for adoption |
| 5 | Singapore | A low-latency hub for Indonesia, Malaysia and Thailand (high-adoption markets) |
| 6 | Japan (Tokyo) | Streaming and anime, and an Asian hub |
| 7 | India (Mumbai) | Fast local servers for India, the second-highest adoption by survey |
| 8 | Canada | A streaming location named in most lists |
| 9 | France | Streaming, and French users rank #10 for adoption |
| 10 | Australia | Local streaming services need a local IP |

Next: Switzerland (privacy reputation), South Korea, Brazil (South America is still low today).

## 3. Servers: what the app uses now

The app loads the **VPN Gate** public server list (`https://www.vpngate.net/api/iphone/`). VPN Gate is an academic project at the University of Tsukuba, Japan, run by volunteers; it is free and needs no sign-up. Today it returned about 100 servers, roughly 80 of them in Japan and South Korea, so it doesn't cover the US or UK locations above.

Things to know before shipping it:
- Volunteers run the servers, and some keep connection logs. It is fine for a prototype, but not for a paid "private" VPN.
- Each server comes with an OpenVPN config only (no WireGuard).
- I found no published API terms. Ask the project before using it in a store app.

**Recommended for launch:** your own WireGuard servers at the 10 locations above, on any provider that has those cities (Hetzner, Vultr, DigitalOcean, OVH, AWS Lightsail). The app already reads servers through a `ServerSource` interface, so your own list plugs in beside or instead of VPN Gate.

## 4. Store rules that affect this app

- **Apple 5.4:** a VPN app must use `NEVPNManager` / NetworkExtension, and **only developers enrolled as an organization** can publish one. An individual account is rejected. A real tunnel also needs a Packet Tunnel extension and a paid developer account; it doesn't run in the simulator.
- **Google Play:** fill in the VpnService declaration in Play Console, including a video of 90 seconds or less showing the VPN working. Traffic must be encrypted from the device to the server, the app needs a separate disclosure screen before using VpnService, and it must not tamper with ads. The "Verified VPN" badge needs an organization account, 10k installs and 250 reviews.
- Don't market the app as getting around government firewalls, "100% anonymous", or "unblock any site"; all three get rejected.

## 5. Name

**Openlane VPN** (recommended). A search found no VPN called Openlane, Calmway or Quietroute. Rejected names:
- Skylane: too close to SkyVPN and SkyLink VPN.
- Driftline: DriftVPN exists.
- Harborline and Tidewall: both are existing VPN brands.

Do a trademark search (USPTO, EUIPO, WIPO) and check the domain before committing to the name.

Backups: **Calmway VPN**, **Quietroute VPN**.

## 6. Store listing

**App Store**
- Name (30 characters): `Openlane VPN: Fast & Private`
- Subtitle (30): `Secure Wi-Fi, one-tap connect`
- Keywords (100, no spaces after commas, and no words already in the name or subtitle, which Apple indexes too):
  `proxy,dns,changer,speed,test,hide,ip,security,hotspot,kill,switch,travel,streaming,usa,uk,japan` (95 characters)
  - Apple combines words across the name, subtitle and keyword field, so `speed`+`test` also matches "vpn speed test", `dns`+`changer` matches "dns changer", and `japan` matches "vpn japan".
  - Left out: `vpn`, `fast`, `private` (already in the name), `wifi`, `secure` (in the subtitle), `shield` (Hotspot Shield is a competitor's brand), `wireguard` (the app uses OpenVPN today), and `free` (only once it's true).
- Promotional text: `Private browsing in one tap. Pick from servers worldwide and see each one's latency before you connect.`

**Google Play**
- Title (30): `Openlane VPN - Fast & Private`
- Short description (80): `Fast, private VPN with DNS changer and speed test. One tap secures public Wi-Fi.`
- Google Play has no keyword field: it reads the title, short description and long description, so the long description should naturally repeat "VPN", "proxy", "DNS changer", "speed test", "hide IP" and "kill switch".

**Long description (both stores)**

> Openlane VPN keeps your connection private with one tap.
>
> Connect on café, airport and hotel Wi-Fi without worrying about who else is on the network. Openlane encrypts the traffic between your phone and our servers and hides your IP address from the sites you visit.
>
> WHY OPENLANE
> • One-tap connect, with a clear status that shows when you're protected
> • Servers in multiple countries, with live latency so you can pick the fastest
> • Favourites and search to find a country quickly
> • Kill switch: stops traffic if the VPN drops
> • DNS-only mode: private, faster lookups when you don't need a full VPN
> • Choose your DNS: Cloudflare, Google, Quad9, AdGuard, OpenDNS or your own
> • Built-in speed test: check ping, download and upload through your connection
> • Auto-connect: protected as soon as you open the app
> • OpenVPN over UDP or TCP
> • Clean design with light and dark modes
>
> PRIVACY
> We don't sell your data. See our privacy policy for exactly what we keep and why.

Only add "no-logs", "unlimited" or "free" once they are true and you can stand behind them; reviewers and users check.

**Keyword strategy:** "vpn" on its own is the most searched term by far (roughly 6 million searches a month worldwide by one tool's estimate; "virtual private network" gets about 673,000 a month in the US), followed in practice by "free vpn" and brand names (nordvpn, norton vpn). Those head terms are owned by large brands: about 229 apps compete for "VPN" in the US App Store. Keep "VPN" in the app name for relevance, but aim to rank on mid-volume phrases where a new app can reach the first page.

**Keyword groups to track**, most promising first:
1. Features most VPN apps don't have: vpn speed test, dns changer, private dns.
2. Use cases: vpn proxy, hide ip, wifi security, hotspot vpn, kill switch vpn, vpn for travel, vpn for streaming.
3. Countries matching the server list: vpn japan, vpn usa, vpn uk.
4. Head terms, tracked but not targeted: vpn, fast vpn, secure vpn, free vpn.

Check real volumes with Apple Search Ads keyword popularity, AppTweak or Sensor Tower before finalising, and revisit the keyword field after the first month of ranking data. Public volume figures are thin and mostly from vendor marketing ([RankHero](https://www.rankhero.com/keywords/vpn), [seodata.dev](https://www.seodata.dev/keyword/who-should-use-vpn), [FoxData](https://foxdata.com/en/blogs/productivity-app-aso-playbook-how-vpn-utility-ai-tool-apps-win-organic-downloads-in-2026/)).

## Sources
- [Cybernews: which countries use VPNs the most (2025)](https://cybernews.com/best-vpn/vpn-usage-by-country/)
- [Global VPN downloads fell in 2025 (itnerd)](https://itnerd.blog/2026/03/25/global-vpn-downloads-fell-in-2025-but-adoption-in-some-european-and-gulf-countries-keeps-climbing/)
- [Security.org VPN statistics 2026](https://www.security.org/vpn/statistics/)
- [VPN usage by country 2026 (privacyterms.io)](https://privacyterms.io/vpn-usage-statistics-2026)
- [Comparitech: best VPN locations](https://www.comparitech.com/blog/vpn-privacy/best-vpn-locations/)
- [vpnoverview: choosing VPN server locations](https://vpnoverview.com/vpn-information/which-ip-address-to-use-the-best-vpn-server-locations/)
- [BitLaunch: best VPNs for streaming, tested](https://bitlaunch.io/blog/the-best-vpns-for-streaming-tested/)
- [VPN Gate overview](https://65.75.220.249.sslip.io/en/about_overview.aspx) and [SoftEther forum: VPN Gate API](https://forum.softether.org/viewtopic.php?p=86991)
- [Google Play: VpnService declaration](https://support.google.com/googleplay/android-developer/answer/12564964)
- [Google Play verified VPN badge (Dataconomy)](https://dataconomy.com/2025/01/30/google-play-now-picks-safe-vpns-but-who-gets-left-out/)
- [Apple guideline 5.4 summary](https://conductatlas.com/platform/apple/apple-app-store-review-guidelines/provision/CA-P-019100/vpn-apps-must-use-nevpnmanager-api-and-be-organization-enrolled/) and [Apple forum: organization account required](https://developer.apple.com/forums/thread/834624)
- [ASO for VPN providers (kolpolok)](https://kolpolok.com/aso-for-vpn-providers/), [App Store title playbook (AppFollow)](https://appfollow.io/blog/app-store-optimization-title), [ASOTools "vpn" keyword case](https://asotools.io/app-store-keywords/vpn)
