# MYPOT PLAYER — Standalone Android APK

Standalone Android project and GitHub Actions workflow for the MYPOT PLAYER app.

- App display name: **MYPOT PLAYER**
- Launcher icon: supplied MYPOT PLAYER neon logo
- Android project: `mypot-player-android/`
- Workflow: `.github/workflows/mypot-player-android.yml`

Keep this project in its own folder. Do not overwrite the Dashboard app's root `MainActivity.kt` or Dashboard workflow.

## Native Android integrations
- Android native Storage Access Framework picker is connected to HTML file inputs.
- Native volume and screen-brightness bridge is registered as `POT7NativeGesture`; the existing Player keeps its single-finger 18% / 64% / 18% edge-zone layout.
- WebView popup windows are handed to the installed browser, which avoids attempting Google OAuth inside an embedded WebView.
- Google Drive OAuth itself still requires a valid Google OAuth Web Client ID and a completed OAuth/token callback implementation in the HTML/backend; popup routing alone does not enable Drive backup or restore.


## Native gesture bridge
The player HTML loads `POT7NativeGestureBridge.js` from Android assets. That bridge connects the in-player single-finger gesture handlers to the native Android `POT7NativeGestureNative` interface for system music volume and app-window brightness.


### In-app native back gesture
A single-finger swipe from the left screen edge toward the right (minimum 96 dp) invokes the same in-app back handling as Android Back. It closes the current viewer/device browser first and exits only when no in-app page is open. Player volume/brightness gestures remain handled separately by the native gesture bridge.
