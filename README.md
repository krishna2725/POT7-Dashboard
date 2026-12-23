# POT 7 — Native Gesture Patch for the supplied HTML

This package bundles the exact `index (1).html` uploaded for this request at:

`android-app/app/src/main/assets/POT7-Dashboard/index.html`

The Android WebView exposes `POT7NativeGesture` and injects a compatibility adapter after every page load. The adapter supplies native haptics and touch-selection safeguards. The supplied HTML contains the 500 ms hold and its own module/section drag handlers; the bridge does not replace those handlers.

## Updating the HTML later

Replace only `android-app/app/src/main/assets/POT7-Dashboard/index.html` with the newer POT 7 HTML, commit and push, then run the GitHub Actions APK workflow. The native bridge source can remain unchanged as long as the HTML continues to implement its own hold/drag handlers and does not change the bridge API contract.

A changed bundled HTML requires a new APK build and installation. An already-installed APK does not automatically receive a changed bundled HTML.

## Build

Push this repository to GitHub. `.github/workflows/build-apk.yml` builds a debug APK and uploads it as a workflow artifact.

## Verification

The bundled HTML is copied byte-for-byte from the uploaded `index (1).html`. This is a source/workflow ZIP, not a prebuilt or device-tested APK.
