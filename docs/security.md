# Security & Privacy

**Threat model**
- **SSRF / Open Redirect**: The client will validate that any URL to be opened uses `https` scheme and its parsed hostname exactly equals `booth.pm`. No suffix matching, no userinfo, no fragment, default port 443 only.

**Privacy invariants**
- No BOOTH credentials, cookies, tokens, account IDs, or device‑local settings leave the device.
- Login cookies are stored by WebView and in a Keystore-backed encrypted
  preference only on the device. The encrypted value is decrypted in memory
  only to add a Cookie header to a validated BOOTH download request; it is
  never logged or attached to the feed backend.
- The client only receives event metadata (public BOOTH data) from the backend; it does not scrape or download files.
- URL validation occurs before any external action, ensuring the hostname is exactly `booth.pm`.
- Opening a URL delegates to the user‑chosen browser; the app does not inspect or modify the navigation.

The app defaults notifications and automatic downloads off and requests Android
notification permission only when the user enables notifications in Settings.
The WebView is an explicit login screen that permits the external identity
providers shown by pixiv; no Accessibility component is declared. Background download resolution fails
closed when BOOTH requires JavaScript or returns no allowed direct link. Direct
download links are restricted to `booth.pm`, `downloads.booth.pm`, numbered
`sN` and `cdn-sN` hosts under `booth.pm`, and exact BOOTH subdomains in
`downloadHosts`. Each redirect target is validated before the next request.
The resolver sends no session cookie on redirects or to additional CDN hosts.
Failure records keep a reason, timestamp and optional BOOTH hostname.
