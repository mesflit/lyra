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
  <img src="https://img.shields.io/badge/WebView-Zero-FF2D55?style=flat-square&labelColor=0D1117" alt="Zero WebView"/>
  <img src="https://img.shields.io/badge/Signed%20APK-~155%20KB-34D399?style=flat-square&labelColor=0D1117" alt="Signed APK ~155 KB"/>
  <img src="https://img.shields.io/badge/Dependencies-Zero-34D399?style=flat-square&labelColor=0D1117" alt="Zero Dependencies"/>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-60A5FA?style=flat-square&labelColor=0D1117" alt="Android 7.0+"/>
</p>

---

## Why Lyra?

**Lyra** (`com.mesflit.lyra`) is a **100% native, zero-WebView, zero-dependency** open-source Android client for **YouTube** and **YouTube Music** — built without Android Studio, without Chromium WebView, and without ExoPlayer/AndroidX/Compose bloat.

- **100% Native, Zero WebView**: Every screen — YouTube feeds, YouTube Music Explore & Radio, instant search autocomplete, Library (Favorites, History, Subscriptions), Mini-Player, and the hardware-accelerated `SurfaceView` + `MediaPlayer` video/audio player — is rendered using pure Android Platform Views. Zero `android.webkit.*` classes exist in the APK.
- **Ad-Free & Cookie-Free by Architecture**:
  - Directly queries YouTube (`WEB`) & YouTube Music (`WEB_REMIX`) InnerTube APIs over HTTPS and discards all ad/promoted renderers (`adSlotRenderer`, `promotedSparkles*`, `adPlacements`, `playerAds`) at parse time.
  - Zero browser cookie jar; guest requests send only a minimal non-tracking `SOCS` header.
- **WebView-Free Google Account Sign-In (`AccountActivity`)**:
  - **Sanitized Browser Session (`SAPISIDHASH`)**: Paste your YouTube Cookie header and Lyra automatically strips every ad/analytics cookie (`_ga`, `IDE`, `NID`, `DSID`, etc.), retains only essential auth tokens, signs requests natively with SHA-1 `SAPISIDHASH`, and verifies your live Google profile.
  - **OAuth 2.0 Device Flow**: Pairs via `https://www.google.com/device` in your system browser with zero embedded WebView.
- **Multi-Client Native Stream Resolver (`StreamResolver`)**:
  - Cascades through InnerTube `ANDROID_VR` → `IOS` (native HLS adaptive streams + M4A audio) → `ANDROID_MUSIC` → `TVHTML5`, plus optional configurable Piped/Invidious fallback for strict VPN/datacenter networks.
- **Full Premium Playback Suite**:
  - **Background & Screen-Off Playback**: Pure Platform `MediaPlaybackService` (`foregroundServiceType="mediaPlayback"`) + native `MediaSession` + `Notification.MediaStyle` lock-screen & Bluetooth controls, AudioFocus, and headphone-unplug auto-pause.
  - **Picture-in-Picture (PiP)**: Auto-enter PiP with Play/Pause, Next, and Previous `RemoteAction` buttons (Android 8.0+).
  - **SponsorBlock**: Privacy-preserving SHA-256 4-character hash-prefix API auto-skipping 6 toggleable categories.
  - **Return YouTube Dislike**: Live community like & dislike counts directly inside the native player.
  - **Power Controls**: Live Audio-Only switching (direct M4A/Opus audio streams), Quality picker, Playback Speed (`0.5x`–`3.0x`), Loop, Sleep Timer (`15m`/`30m`/`45m`/`60m`/End of track), double-tap `-10s/+10s` seek, Auto-Landscape Fullscreen, AMOLED Pure Black theme, Hide Shorts, and Endless Music Radio queues.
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
3. Verify integrity before installing:
   ```bash
   sha256sum -c SHA256SUMS.txt
   ```
4. Every release is automatically compiled, signed (APK Signature Scheme v2 + v3), and verified via `apksigner` inside [`.github/workflows/release.yml`](.github/workflows/release.yml).

---

## Building Without Android Studio

### Option 1: GitHub Actions (Automated Signed Releases)
Configure these 4 secrets under **Settings → Secrets and variables → Actions**:
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.

Generate a 4096-bit RSA PKCS12 keystore using only `openssl`:
```bash
bash scripts/setup-signing.sh ../lyra-keystore
```
Push a version tag to automatically compile, sign, verify, and publish to GitHub Releases:
```bash
git tag -a v2.0.0 -m "Release v2.0.0"
git push origin v2.0.0
```

### Option 2: Command-Line Gradle
With JDK 17+, Gradle 8.11.1, and Android SDK (`ANDROID_HOME`):
```bash
gradle assembleRelease
```

---

## License

Licensed under the **GNU General Public License v3.0**. See [LICENSE](LICENSE) for full terms.
