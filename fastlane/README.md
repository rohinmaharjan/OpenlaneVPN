# Store listings

The App Store and Google Play text, in the folder layout fastlane uses
(`deliver` for the App Store, `supply` for Google Play). You can upload it with
fastlane or paste each file into App Store Connect / Play Console by hand.

What to answer in each store's forms, and the account steps before that, are in
[PLAY_CONSOLE.md](PLAY_CONSOLE.md) (Google Play) and [APP_STORE.md](APP_STORE.md) (App Store).
Both stores only take VPN apps from organization accounts; registering the company is in
[COMPANY_NEPAL.md](COMPANY_NEPAL.md).

| Store field | File | Limit |
|---|---|---|
| App Store name | `metadata/en-US/name.txt` | 30 |
| App Store subtitle | `metadata/en-US/subtitle.txt` | 30 |
| App Store keywords | `metadata/en-US/keywords.txt` | 100 |
| App Store promotional text | `metadata/en-US/promotional_text.txt` | 170 |
| App Store description | `metadata/en-US/description.txt` | 4000 |
| Privacy / marketing / support URL | `metadata/en-US/*_url.txt` | |
| Play title | `metadata/android/en-US/title.txt` | 30 |
| Play short description | `metadata/android/en-US/short_description.txt` | 80 |
| Play full description | `metadata/android/en-US/full_description.txt` | 4000 |
| Play feature graphic | `metadata/android/en-US/images/featureGraphic.png` | 1024×500, no alpha |
| Play phone screenshots | `metadata/android/en-US/images/phoneScreenshots/` | 2–8 |

The Play description now has Android-only points (kill switch, split tunneling, tile and widget, the VPN notice), so it no longer matches the App Store one word for word; keep the shared parts in step. Why these words
were chosen is in `../RESEARCH.md`, section 6. Before release, check that every
claim is still true (servers, "no ads", kill switch) and never add "no-logs",
"unlimited" or "free" until they are.

The privacy policy and landing page live on the personal website
(`personal-website/data/privacy/quietroute.toml` and `data/apps/quietroute.toml`).
