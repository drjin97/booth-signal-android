# Device-local BOOTH login and download extension

This is an opt-in extension of the signal-only MVP. The server continues to
publish only public event metadata; it never receives BOOTH cookies, download
URLs, account IDs, or device IDs.

## Login boundary

The user signs in inside an app-owned WebView. Android WebView's private cookie
store remains on the phone. The app provides an explicit “clear BOOTH session”
action that calls `CookieManager.removeAllCookies` and clears WebView browsing
data. No cookie value is written to logs, Room, the event API, analytics, or
crash reports.

The app must display a clear warning that the user is granting the app access to
their BOOTH session and provide a stop/clear control before enabling automatic
downloads.

## Download boundary

Only BOOTH HTTPS URLs with the default port or 443 and no userinfo or fragment
may be opened or queued. File transfers also accept numbered BOOTH CDN hosts
and exact BOOTH subdomains in `downloadHosts`. The resolver checks each
redirect and sends no session to a CDN. AirDrop URLs, arbitrary redirect hosts, and server-provided
download tokens are rejected. A resolved file URL is used only in memory to
create a local download request; it is never sent to the server.

The server owns signal eligibility: it publishes an item only after the shared
AssetCatalog price rule and AirDrop downloadable-link discovery both pass. The
client fetches that server-approved product page with the device-local session
only to resolve the currently usable file links. It does not parse price,
apply a local free/paid rule, assign signal expiration, or turn a file 404/410
into signal expiration. If the page no longer exposes a usable link, the
download is recorded as a normal failure and the next server snapshot decides
whether the event remains eligible. `not_free` is retained only as a legacy
state for databases created by older clients; new code never creates it.

Events include a public `sourcePageId` (the server's source post identifier).
Completed downloads with the same `sourcePageId` are grouped into a local ZIP
on the phone. Candidate completion is tracked separately, so retries do not
redownload files already saved and the ZIP contains every successfully
downloaded candidate. It is never uploaded to the signal server.

The user chooses a local destination through Android's Storage Access Framework.
The app records only a local tree URI and event/file state. It never requests
broad storage access.

## Background limitations

WorkManager is best effort and Android may defer or stop work. A hidden WebView
used to resolve a product page is inherently fragile across Android/WebView
updates; if the page requires an interactive challenge, changed markup, or a
fresh login, the event fails closed and asks the user to retry in the visible
login screen. Active transfers use a foreground notification where required.

Automatic download is disabled by default. Wi-Fi-only and charging-only
constraints are opt-in. Each event has an idempotent local state transition and
an explicit stop-all action.

## Required tests

- Cookies and download URLs never occur in outbound HTTP requests to the signal
  server.
- Host, scheme, port, userinfo, fragment, and redirect allowlists fail closed.
- A repeated event cannot overwrite `opened`, `downloading`, or `completed`.
- Work cancellation leaves a resumable `stopped`/`failed` local state.
- No BOOTH credentials or cookie values appear in logs or persistent event rows.
