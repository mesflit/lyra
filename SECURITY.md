# Security Policy

## Supported Versions

Only the latest signed release from [GitHub Releases](https://github.com/mesflit/lyra/releases/latest) receives security updates.

## Verifying Releases

Every official APK is built and signed via GitHub Actions with APK Signature Scheme v2 + v3 and verified using `apksigner`. Always compare `SHA256SUMS.txt` before installing:

```bash
sha256sum -c SHA256SUMS.txt
```

## Security Guarantees

- **Zero WebView Surface**: Lyra contains zero `android.webkit.*` classes — eliminating Chromium WebView DOM, JavaScript bridge, and third-party cookie attack surfaces completely.
- **HTTPS-only**: `android:usesCleartextTraffic="false"` and direct `HttpsURLConnection` networking.
- **Zero Tracking Cookies**: Guest mode sends only the essential non-tracking `SOCS` header. When importing a Google browser session, `GoogleAuthManager` automatically strips every ad/analytics cookie (`_ga`, `IDE`, `NID`, `DSID`, etc.) before persisting only essential auth tokens in app-private storage.
- **Privacy-Preserving SponsorBlock**: Only the first 4 hex characters of `SHA-256(videoId)` are sent to SponsorBlock.

## Reporting a Vulnerability

Please report security issues privately through GitHub Security Advisories on `mesflit/lyra` rather than opening a public issue.
