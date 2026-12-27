# Contributing to Lyra

Thank you for your interest in contributing to **Lyra** (`com.mesflit.lyra`).

## Core Engineering Principles

1. **Zero Third-Party Dependencies**: Do not add AndroidX, Material, Compose, OkHttp, ExoPlayer, or Play Services dependencies. Keep the signed release APK ultra-small using pure Kotlin + Android Platform SDK.
2. **Fault Isolation**: Upstream APIs (SponsorBlock, Return YouTube Dislike) and DOM selectors can change at any time. Every hook and network request must fail gracefully without crashing playback or blocking Google Sign-In.
3. **Privacy by Default**: Never add analytics, crash reporters, or telemetry. Preserve SHA-256 hash-prefix privacy for SponsorBlock lookups and never log cookie contents.
4. **No Android Studio Required**: All builds must remain reproducible from command-line Gradle (`gradle assembleRelease`) and GitHub Actions.

## Pull Request Checklist

- Keep changes focused and well-scoped.
- Verify `gradle assembleDebug assembleRelease` succeeds cleanly.
- Update localized `strings.xml` files when adding user-facing strings.
- Do not commit keystores (`*.p12`, `*.jks`) or credentials.
