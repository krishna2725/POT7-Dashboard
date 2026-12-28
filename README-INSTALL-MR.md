# POT 7 Device Scan workflow integration fix

This patch addresses a build-source mismatch found in the repository workflow:
the workflow reconstructs the Android project from `pot7-source-parts`, then
builds that reconstructed source. Root-level `MainActivity.kt` and
`AndroidManifest.xml` were not being copied into the Android project, so
uploading those files alone did not guarantee they were included in the APK.

## Upload/replace these exact repository paths

1. `.github/workflows/pot7-android-apk.yml` — replace with the workflow file in this ZIP.
2. `MainActivity.kt` — replace with the included root-level file.
3. `AndroidManifest.xml` — replace with the included root-level file.

Keep `index.html` and all 13 files in `pot7-source-parts/` unchanged.
Do not delete or rename any existing files.

The updated workflow explicitly copies the native source files into:
- `android-app/app/src/main/java/com/pot7/dashboard/MainActivity.kt`
- `android-app/app/src/main/AndroidManifest.xml`

It also verifies the device-scan bridge methods before compiling.

## Build

After committing the three replacements, open GitHub Actions and run
“Build POT 7 Android APK” (or let the push trigger it). Download the
`POT7-Android-APK` artifact only after the workflow succeeds.

## Important limitation

This corrects which native Android source is packaged. It does not by itself
prove that the embedded Player can see the bridge at runtime; test the new APK.
If the Player still reports “Android Native Scanner उपलब्ध नाही”, the next
step is to trace how the Player HTML is hosted/embedded in the Dashboard and
forward the native bridge into that exact WebView/frame. Do not treat a
successful APK build as proof that device scanning works.
