# POT 7 Native Player APK integration

- Bundled dashboard: `android-app/app/src/main/assets/POT7-Dashboard/index.html` (copied from the supplied current `index.html`).
- Native WebView bridge: `POT7NativeDevice` in `MainActivity.kt`.
- Native in-app media renderer: `Pot7NativeMediaDialog.kt`.
- VLC engine dependency: `org.videolan.android:libvlc-all:3.6.0`.
- FileProvider authority: `${applicationId}.pot7.files`; paths configured in `res/xml/pot7_file_paths.xml`.
- Full-device file access uses Android's MANAGE_EXTERNAL_STORAGE special access flow; user approval is required in Android Settings.

The project ZIP supplied did not contain a GitHub Actions workflow or Gradle wrapper. This package therefore contains the integrated Android source, but does not claim an APK build or workflow run. Add/restore the repository's existing workflow and Gradle wrapper before building.
