<p align="center">
  <img src="docs/banner.svg" alt="Lyra Banner" width="100%"/>
</p>

<p align="center">
  <a href="https://github.com/mesflit/lyra/releases/latest">
    <img src="https://img.shields.io/github/v/release/mesflit/lyra?style=flat-square&color=FF2D55&labelColor=0D1117&label=Latest%20Release" alt="Latest Release"/>
  </a>
  <a href="https://github.com/mesflit/lyra/actions/workflows/ci.yml">
    <img src="https://img.shields.io/github/actions/workflow/status/mesflit/lyra/ci.yml?style=flat-square&color=34D399&labelColor=0D1117&label=CI%20Build" alt="CI Build"/>
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-GPLv3-A855F7?style=flat-square&labelColor=0D1117" alt="GPL v3.0"/>
  </a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-60A5FA?style=flat-square&labelColor=0D1117" alt="Android 7.0+"/>
  <img src="https://img.shields.io/badge/Signed%20APK-~132%20KB-34D399?style=flat-square&labelColor=0D1117" alt="Signed APK ~132 KB"/>
  <img src="https://img.shields.io/badge/Dependencies-Zero-34D399?style=flat-square&labelColor=0D1117" alt="Zero Dependencies"/>
</p>

---

## Why Lyra?

Official video and music clients bundle 100+ MB of trackers, interrupt playback with unskippable ads, lock background play behind subscriptions, and spam cookie walls. **Lyra** (`com.mesflit.lyra`) unites **YouTube** and **YouTube Music** inside a single, open-source, **ultra-lightweight signed Android APK** built with **zero third-party dependencies** and **no Android Studio required**.

- **Unified YouTube + YouTube Music Dual Engine**: Switch instantly between `m.youtube.com` and `music.youtube.com` with lazy-loaded tabs, automatic cross-tab pause, home-screen launcher shortcuts, and full `youtube.com` / `youtu.be` / `music.youtube.com` deep-link & Share integration.
- **3-Layer Ad, Cookie Consent & Tracker Shield**:
  1. **Native Network Filter (`AdBlockEngine`)**: Blocks ad networks, telemetry, and YouTube ad endpoints inside `shouldInterceptRequest` while strictly preserving Google OAuth and Watch History.
  2. **InnerTube JSON Pruner + Active Failsafe**: Strips `adPlacements`, `playerAds`, `adSlots`, and promoted shelves from `fetch`/`JSON.parse` responses plus an instant active-ad skip failsafe.
  3. **Cookie Consent & Tracker Blocker (`CookiePrivacyManager`)**: Pre-applies essential-only `SOCS` consent cookies, auto-dismisses cookie walls and "Try Premium" upsells, and lets you purge tracker cookies while keeping your Google Account signed in.
- **Native Google Account Sign-In**: Clean Chromium User-Agent derived dynamically from the device's WebView (without `; wv` / `Version/x.y` markers) + shared persistent `CookieManager` so signing in once authenticates both YouTube and YouTube Music.
- **Full Premium Feature Suite**:
  - **Background & Screen-Off Playback**: Custom `LyraWebView`, Page Visibility API spoofing, Android Foreground Service (`mediaPlayback`), native `MediaSession` + `Notification.MediaStyle` lock-screen/Bluetooth controls, AudioFocus handling, and automatic headphone-disconnect pause.
  - **Picture-in-Picture (PiP)**: Auto-enter PiP with custom Play/Pause, Next, and Previous `RemoteAction` buttons (Android 8.0+).
  - **SponsorBlock**: Privacy-preserving SHA-256 4-character hash-prefix API skipping 6 toggleable categories (Sponsor, Self-Promo, Interaction, Intro, Outro, Non-Music).
  - **Return YouTube Dislike**: Displays community dislike counts via native `HttpsURLConnection` + LRU cache.
  - **Power Controls**: Audio-Only battery saver mode, Playback Speed (`0.5x`–`3.0x`), Loop playback, Sleep Timer (`15m`/`30m`/`45m`/`60m`/End of track), Auto-Landscape Fullscreen, AMOLED `#000000` Pure Black mode, Hide Shorts, Redirect Shorts to full watch player, Hide Comments, and Hide End-Screen Cards.
- **Ultra-Lightweight Pure Platform Architecture**: Zero AndroidX, zero Compose, zero Material, zero OkHttp, zero Play Services. Compiled with Kotlin 2.1 + R8 full mode + resource shrinking.
- **8 Languages**: English, Türkçe, Deutsch, Español, Français, Русский, العربية (RTL), 日本語.

---

## Architecture

<p align="center">
  <img src="docs/architecture.svg" alt="Lyra Architecture Diagram" width="100%"/>
</p>

---

## Download & Verify Signed APK

1. Open the [**Latest Release**](https://github.com/mesflit/lyra/releases/latest) page.
2. Download `lyra-vX.Y.Z-signed.apk` and `SHA256SUMS.txt`.
3. Verify download integrity before installing:
   ```bash
   sha256sum -c SHA256SUMS.txt
   ```
4. All releases are automatically compiled, signed (APK Signature Scheme v1 + v2 + v3), and verified via `apksigner` inside [`.github/workflows/release.yml`](.github/workflows/release.yml).

---

## Building Without Android Studio

### Option 1: GitHub Actions (Automated Signed Releases)
Fork the repository and configure these 4 repository secrets under **Settings → Secrets and variables → Actions**:

| Secret Name | Description |
| :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded PKCS12/JKS keystore |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias (e.g. `lyra`) |
| `ANDROID_KEY_PASSWORD` | Private key password |

Generate a 4096-bit RSA PKCS12 keystore locally using only `openssl` (no Android Studio or JDK required):
```bash
bash scripts/setup-signing.sh ../lyra-keystore
```
Then push a version tag to automatically compile, sign, verify, and publish a GitHub Release:
```bash
git tag -a v1.0.0 -m "Release v1.0.0"
git push origin v1.0.0
```

### Option 2: Command-Line Gradle
With JDK 17+, Gradle 8.11.1, and Android SDK (`ANDROID_HOME`) installed:
```bash
gradle assembleRelease
```

---

## Contributing, Design & Security

- Contributions and translations are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).
- Visual tokens and zero-XML layout principles are documented in [DESIGN.md](DESIGN.md).
- Security guarantees and vulnerability reporting are documented in [SECURITY.md](SECURITY.md).

## License

Licensed under the **GNU General Public License v3.0**. See [LICENSE](LICENSE) for full terms.
