# Security Policy

## Supported Versions

Only the latest signed release from [GitHub Releases](https://github.com/mesflit/lyra/releases/latest) receives security updates.

## Verifying Releases

Every official APK is built and signed via GitHub Actions with APK Signature Scheme v2 + v3 and verified using `apksigner`. Always compare `SHA256SUMS.txt` before installing:

```bash
sha256sum -c SHA256SUMS.txt
```

## Security Guarantees

- **HTTPS-only**: `android:usesCleartextTraffic="false"` and `MIXED_CONTENT_NEVER_ALLOW`.
- **Zero File/Content URI Exposure**: `allowFileAccess = false` and `allowContentAccess = false`.
- **Auth Isolation**: Google authentication cookies are stored solely in Android's system `CookieManager` and are never read, transmitted, or logged outside `isSignedInToGoogle()` presence checks.
- **Privacy-Preserving SponsorBlock**: Only the first 4 hex characters of `SHA-256(videoId)` are sent to SponsorBlock.

## Reporting a Vulnerability

Please report security issues privately through GitHub Security Advisories on `mesflit/lyra` rather than opening a public issue.
