# Licence

Copyright (C) 2026 Rohin Maharjan

Quietroute VPN is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, either version 2 of
the License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See
the GNU General Public License for more details. Version 3 is in [LICENSE](LICENSE) and
version 2 in [LICENSE-GPL-2.0.txt](LICENSE-GPL-2.0.txt).

The source code is at https://github.com/rohinmaharjan/QuietrouteVPN.

## Which version applies to each app

Quietroute's own code (everything outside `third_party/`) is "GPL version 2 or later", so it can
be combined with both engines:

- **Android** builds in OpenVPN 2 through ics-openvpn. OpenVPN 2 is GPL version 2 only, so the
  Android app as built is distributed under **GPL version 2**.
- **iOS** builds in TunnelKit, which is GPL version 3, so the iOS app as built is distributed
  under **GPL version 3**, with the App Store permission below.

## Additional permission for the Apple App Store

For Quietroute's own code, the same additional permission TunnelKit grants (wording from
libsignal-protocol-c):

> Additional Permissions For Submission to Apple App Store: Provided that you are otherwise in
> compliance with the GPLv3 for each covered work you convey (including without limitation
> making the Corresponding Source available in compliance with Section 6 of the GPLv3), the
> Author also grants you the additional permission to convey through the Apple App Store
> non-source executable versions of the Program as incorporated into each applicable covered
> work as Executable Versions only under the Mozilla Public License version 2.0
> (https://www.mozilla.org/en-US/MPL/2.0/).

## Third-party code

Each keeps its own licence; see the files named.

| Component | Used by | Licence | Where |
|---|---|---|---|
| [ics-openvpn](https://github.com/schwabe/ics-openvpn) (OpenVPN for Android), Arne Schwabe | Android | GPL v2 or later, with exceptions for OpenSSL and Apache 2.0 libraries | `third_party/ics-openvpn` (submodule), `doc/LICENSE.txt` |
| [OpenVPN 2](https://github.com/OpenVPN/openvpn), OpenVPN Inc | Android | GPL v2, with an OpenSSL exception | `.../main/src/main/cpp/openvpn/COPYING` |
| [OpenSSL](https://www.openssl.org) | Android, iOS | Apache 2.0 | `.../cpp/openssl`; iOS: [openssl-apple](https://codeberg.org/eduVPN/openssl-apple) |
| [LZO](http://www.oberhumer.com/opensource/lzo/), Markus F.X.J. Oberhumer | Android, iOS | GPL v2 or later | `.../cpp/lzo/COPYING`; TunnelKit |
| [LZ4](https://github.com/lz4/lz4), Yann Collet | Android | BSD 2-Clause | `.../cpp/lz4/LICENSE` |
| [TunnelKit](https://github.com/passepartoutvpn/tunnelkit), Davide De Rosa | iOS | GPL v3, with the App Store permission above | `third_party/tunnelkit/LICENSE` |
| [SwiftyBeaver](https://github.com/SwiftyBeaver/SwiftyBeaver) | iOS (through TunnelKit) | MIT | Swift package |
| AndroidX, Jetpack Compose, Material components | Android | Apache 2.0 | Google Maven |
| Kotlin standard library, kotlinx.coroutines | Android | Apache 2.0 | Maven Central |

## The ads build

The `ads` build (`androidApp/src/ads`) adds the Google Mobile Ads SDK and Google's User Messaging
Platform, which are closed source. ics-openvpn's licence allows linking it only with OpenSSL and
Apache 2.0 libraries, so the `ads` build is **not** distributed under this licence and must not be
distributed at all until its author grants permission. Everything published so far is the `plain`
build, which contains neither library.

`openvpn/build.gradle.kts` changes ics-openvpn at build time (two calls added to a copy of
`OpenVPNService.java`, see `patchEngine`); the change is part of this source.

"OpenVPN" is a trademark of OpenVPN Inc. Quietroute VPN is not affiliated with OpenVPN Inc,
the ics-openvpn project or VPN Gate.
