# MYPOT Player Android APK

This is a standalone Android application for the MYPOT PLAYER HTML. It is independent of the POT 7 Dashboard APK and does not modify or bundle `index.html`.

## Repository placement

Copy the `mypot-player-android/` folder into the root of the existing repository. Copy the workflow file at `mypot-player-android/.github/workflows/mypot-player-android.yml` to the repository root path `.github/workflows/mypot-player-android.yml` (GitHub Actions only discovers workflows under the repository-root `.github/workflows/` directory).

## Build

Push to `main` or `master`, or manually run **Build MYPOT Player Android APK** from the Actions tab. Download the `MYPOT-Player-APK` artifact.

The first launch requires enabling Android **Allow access to manage all files** from the permission prompt. The device browser is read-only and opens selected files in the HTML player's built-in viewer.

## Native integrations
- HTML file inputs open Android's system document picker (Storage Access Framework).
- `POT7NativeGestureBridge.js` is the JavaScript bridge loaded by the player HTML. It calls the Android `POT7NativeGestureNative` interface for native music volume and per-window brightness, with safe browser fallbacks. The existing single-finger 18% left / 64% centre / 18% right layout is retained.
- WebView popup windows are routed to the installed browser for external authentication flows.
- Google Drive backup/restore still needs a valid Google OAuth Web Client ID and a completed OAuth token/callback flow; this Android popup fix does not itself configure Google Cloud credentials.


### In-app native back gesture
A single-finger swipe from the left screen edge toward the right (minimum 96 dp) invokes the same in-app back handling as Android Back. It closes the current viewer/device browser first and exits only when no in-app page is open. Player volume/brightness gestures remain handled separately by the native gesture bridge.
