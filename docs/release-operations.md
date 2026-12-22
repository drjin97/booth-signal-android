# BOOTH Signal Android release operations

Follow this checklist for every Android release. The installed client compares
its `BuildConfig.VERSION_CODE` with the public feed's optional `appUpdate`
object; changing only `versionName` does not trigger an update notice.

Use [`release-checklist.md`](release-checklist.md) for the complete executable
list and [`release-prevention-guidelines.md`](release-prevention-guidelines.md)
for the non-negotiable migration and release rules. This file contains the
server-specific deployment and rollback runbook.

## Server deployment runbook

1. Confirm that the GitHub Release APK URL returns HTTP 200. Never advertise a
   URL before the asset is uploaded.
2. Update the tracked source file
   `/path/to/container_ubuntu/checkin_dashboard/checkin-dashboard-app-update.conf`
   and its test/example values to the same four release values.
3. Copy only that systemd drop-in to the exact server target
   `/etc/systemd/system/checkin-dashboard.service.d/app-update.conf`, keeping a
   timestamped backup of the previous file.
4. Run:

   ```bash
   sudo systemctl daemon-reload
   sudo systemctl restart checkin-dashboard.service
   sudo systemctl is-active checkin-dashboard.service
   ```

5. Verify both `http://127.0.0.1:8090/api/booth-signal/v1/events?limit=1`
   and the public HTTPS endpoint. Their `appUpdate` object must exactly match
   the released APK.
6. Keep the previous GitHub Release and the timestamped server config backup
   until the new version has passed real-device verification.

### Rollback

If the new APK or update notice is bad, restore the previous four environment
values (or the timestamped drop-in backup), then run `daemon-reload` and restart
the service again. Do not delete the new GitHub Release while investigating.

### File host changes since 1.1.3

The dashboard returns `downloadHosts` independently of `appUpdate`. Add exact
BOOTH file hostnames to `BOOTH_SIGNAL_DOWNLOAD_HOSTS` in the same drop-in
(comma separated, up to 32). Reload systemd, restart the service and verify
both feeds. The client also recognizes `sN.booth.pm` and `cdn-sN.booth.pm`.
Only failures matching a newly allowed host in the active feed are retried.
For an upgrade from older clients, unresolved failures with no recorded
reason and no file manifest also qualify for one attempt.

Check an older installed client before replacing it. Version 1.1.2 displays
an in-app banner on refresh. From 1.1.3, clients with notifications enabled
also post one Android update notification per newer version on sync.

## Database migration gate

- Every released Room schema version needs a forward migration in the app. Do
  not edit the behavior of a migration after it has shipped without testing the
  already-upgraded database as well as the older database.
- Before release, cover the oldest supported schema, the immediately previous
  release schema, a failed/partial migration state, and a fresh database. A
  failed Room upgrade is expected to leave the old `user_version` in place, so
  retrying the corrected migration must be tested explicitly.
- Version 1.1.0 keeps Room schema version 4 and repairs the 1.0.5 v3-to-v4
  migration in place. This avoids creating a new forward-only schema that the
  1.0.5 rollback binary could not open.
- Version 1.1.1 uses Room schema version 5 to remove legacy client-side
  `EXPIRED`/`NOT_FREE` rows. The server now owns free-item eligibility and the
  Android client consumes a complete server snapshot without a local signal
  lifetime.
- If a future release changes the Room schema, treat rollback compatibility as a
  separate release decision; Android Room does not provide automatic downgrades.

## Version policy

- `latestVersionCode` is the newest available build.
- `minimumVersionCode` is the oldest build allowed without a mandatory-update
  warning. Set it to the previous stable code for an optional update, or to the
  new code only when older builds have a serious correctness or security issue.
- APK binaries belong only in GitHub Releases. Do not publish or retain APK
  files in the Ubuntu server's public web root.
- Use the versioned GitHub Release asset HTTPS URL. Do not publish a
  placeholder, HTTP URL, URL with credentials, fragment, or nonstandard port.
- The feed must remain public metadata only. Never add BOOTH cookies, direct
  authenticated download links, device identifiers, or local file paths.
- A BOOTH product may contain multiple downloadable candidates. Do not restore
  any one-event/one-file assumption in resolver, persistence, retry, ZIP, or UI
  code.
- Notifications remain grouped by `sourcePageId` so one DCInside post produces
  one expandable notification.
- BOOTH Signal availability is server-owned. The server must publish only
  individually archived items that pass the shared `price_min == 0` check and
  AirDrop downloadable-link discovery. The Android client must not apply a
  fixed signal lifetime or translate DownloadManager 404/410 into signal
  expiration; see the server-side
  `booth-signal-availability-guidelines.md` runbook.

SHA or hash-based integrity verification is intentionally outside this project
workflow by user direction. Release verification uses build/test results,
version metadata, HTTPS status, file availability, and real-device behavior.
