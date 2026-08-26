# BOOTH Signal Android release operations

Follow this checklist for every Android release. The installed client compares
its `BuildConfig.VERSION_CODE` with the public feed's optional `appUpdate`
object; changing only `versionName` does not trigger an update notice.

## Release checklist

1. Increase both `versionCode` and `versionName` in `android/app/build.gradle.kts`.
2. Run `:app:testDebugUnitTest`, `:app:assembleDebug`, and `:app:lintDebug` with JDK 17 or newer.
3. Commit and push the complete release source to the public GitHub repository.
4. Create the matching GitHub Release tag and upload the APK with a versioned
   asset name such as `booth-signal-1.0.5.apk`.
5. Confirm the GitHub Release asset URL returns HTTP 200 before advertising it.
6. Update the `checkin-dashboard.service` environment values:
   - `BOOTH_SIGNAL_APP_LATEST_VERSION_CODE`
   - `BOOTH_SIGNAL_APP_LATEST_VERSION_NAME`
   - `BOOTH_SIGNAL_APP_MINIMUM_VERSION_CODE`
   - `BOOTH_SIGNAL_APP_UPDATE_URL`
7. Restart the dashboard service and confirm it is active.
8. Fetch `/api/booth-signal/v1/events?limit=1` externally and confirm its
   `appUpdate` values exactly match the released APK.
9. Keep the previous GitHub Release available until the new version has been tested on a
   real phone. Roll back the four environment values if the release is bad.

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

SHA or hash-based integrity verification is intentionally outside this project
workflow by user direction. Release verification uses build/test results,
version metadata, HTTPS status, file availability, and real-device behavior.
