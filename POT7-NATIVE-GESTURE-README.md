# POT 7 — APK-wide Native Volume & Brightness Gestures

## Added in this build
- Native Activity-level gesture handling runs across Dashboard, Settings, and all modules while POT 7 is unlocked.
- Swipe vertically in the **left outer 22%** of the screen to adjust Android media volume.
- Swipe vertically in the **right outer 22%** of the screen to adjust POT 7 window brightness.
- A native on-screen value indicator appears during adjustment.
- A gesture is recognized only after a vertical movement threshold; ordinary taps and most in-page controls remain available.
- Brightness is scoped to the POT 7 Activity window and is restored when the Activity pauses/stops. It does not change the device's global brightness setting.
- The existing Player JavaScript bridge remains installed and its player-specific gestures are retained.

## Build
Open `android-app` in Android Studio or use the repository's Gradle build workflow. The project requires Android SDK 35 and Java 17.

## Important validation note
This source archive contains the native implementation, but it has not been built or tested on a physical Android device in this environment. Test the left/right edge swipes on the target phone and confirm player controls, scrolling, and touch targets remain usable before distributing the APK.

System brightness controls now use the registered `POT7NativeGesture` WebView bridge.
The app declares `WRITE_SETTINGS`; on first system-brightness change Android opens
its special Modify system settings screen. Grant POT 7 permission and return to
POT 7, then move the system brightness slider again. App-window brightness and
existing Player / APK-wide native gesture controls remain available.
