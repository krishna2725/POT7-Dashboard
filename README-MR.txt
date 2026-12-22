POT 7 Native Volume & Brightness Gesture Update

Replace these TWO files in the root of your existing GitHub repository:
1. index.html
2. pot7-android-source-MYPOT-corrected.zip

Do not change V1.html to V7.html. They are not part of this Player Viewer gesture change.
Do not change the existing .github/workflows/pot7-android-apk.yml workflow; it already builds the APK from these two root files.

After replacing both files, commit/push the changes. The existing GitHub Actions workflow should run and produce the POT7-Android-APK artifact.

What changed:
- Existing Player Viewer gesture design and detection are retained.
- Right-side vertical swipe in video playback controls Android media-stream volume through AudioManager.
- Left-side vertical swipe controls this POT 7 Activity window's brightness through Window attributes.
- Brightness returns to its previous window setting when the viewer closes or the app goes to background.
- If the HTML is opened outside the Android APK, the existing CSS/video-element fallback remains.
- Android MODIFY_AUDIO_SETTINGS permission was added for native media volume control.

Note:
The APK itself has not been built or device-tested in this environment. GitHub Actions must build it, then test on the Android device.
