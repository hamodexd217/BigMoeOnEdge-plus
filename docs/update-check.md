# Check for updates

**Settings → About & updates → Check for updates.**

> **This feature was taken from the project owner's fork of BigMoeOnEdge, "BigMoeOnEdge snap".** The same statement is in the
> in-app hint and in CHANGELOG.md.

## Behaviour
- One tap = one request: `GET https://api.github.com/repos/hamodexd217/BigMoeOnEdge-plus/releases/latest`, off the main thread,
  8 s timeouts. **No background polling, nothing is installed automatically.**
- Reads `tag_name`, `name`, `html_url` and the first asset whose name ends in `.apk` (`browser_download_url`). Only `https` links
  are accepted.
- Compares `tag_name` with the installed `versionName` (`PackageManager`): numeric, part by part, a leading `v` ignored, missing
  parts count as 0, and with equal numbers a `-suffix` (pre-release) is older than the plain version. Text that is not a
  version is never reported as an update.
- Outcomes shown under the button: up to date; update available (with a **Download** button that opens the APK, or the release
  page when the release has no APK, in the browser); no release published (404); GitHub request limit (403/429); no connection;
  any other failure with a short reason. The app has the `INTERNET` permission already; no new permission was added.

## Files
`update/UpdateChecker.kt` (`Versions`, `UpdateChecker`, `ReleaseInfo`, `UpdateResult`), `ui/settings/UpdateSection.kt`,
`SettingsViewModel.checkForUpdates`, the "About & updates" foldout in `SettingsScreen`. Tests: `update/UpdateCheckerTest.kt`
(version comparison, JSON parsing, every outcome with a fake fetch, no network).

## Not verified
Never compiled or run; the real request against GitHub was not made (the sandbox had no network). The Download button hands the
URL to the browser; installing the APK is up to the person. The release workflow must attach an `.apk` to the GitHub release and
tag it with the app's version (for example `v0.7.2`) for the comparison to work.
