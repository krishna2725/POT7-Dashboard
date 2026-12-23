# POT 7 Android APK — Native Bridge + Latest Dashboard HTML

This repository package combines both required parts in one APK build:

1. Android Native Bridge / Native File Picker implementation in `MainActivity.kt`.
2. The supplied updated POT 7 dashboard HTML at
   `android-app/app/src/main/assets/POT7-Dashboard/index.html`.

## Important loading fix

The Android WebView now intercepts the dashboard URL through `WebViewAssetLoader`
for the bundled `POT7-Dashboard` assets. This means the APK loads the HTML that was
packaged by this GitHub Actions build, rather than silently loading a different
newer/older copy from GitHub Pages at runtime.

The existing URL path is retained for the app's WebView origin compatibility.
Only the matching bundled asset path is served locally; other web resources can
continue to load normally.

## Future HTML updates

Replace only:
`android-app/app/src/main/assets/POT7-Dashboard/index.html`

Then commit/push to `main` or `master`. The `Build POT 7 Android APK` workflow
runs on push and packages the updated HTML together with the existing native code.
You can also start it manually from Actions → Build POT 7 Android APK → Run workflow.

The Native Bridge and native file picker remain in the Android source. Ordinary HTML
updates do not require rewriting native Kotlin code, provided the HTML keeps the
expected WebView file input / bridge integration.

## Build output

GitHub Actions uploads the debug APK as the `POT7-debug-apk` artifact.
This is a source/workflow package; it is not a prebuilt APK and has not been
verified on a physical Android device in this environment.
