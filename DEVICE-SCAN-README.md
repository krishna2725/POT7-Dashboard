POT 7 / MYPOT PLAYER — Device Scan notes

Included changes:
- The Dashboard index.html embeds the updated MYPOT PLAYER in Settings > PLAYER.
- The Player DEVICE scan uses POT7NativeDevice.hasAllFilesAccess(), requestAllFilesAccess(), and scanDeviceFiles().
- While the DEVICE scan panel is open, the list refreshes every 60 seconds; returning to the foreground also refreshes if the last scan is older than 15 seconds. A manual RESCAN button is provided.
- Native scan checks primary shared storage and storage volumes exposed by getExternalFilesDirs(). It includes Android/media and hidden folders where readable; Android/data and Android/obb remain OS-protected. Scan output is capped at 30,000 files.

To enable access on Android 11+:
1. Install/build this APK privately.
2. Open POT 7 > Settings > PLAYER > DEVICE.
3. Allow “All files access” for POT 7 in Android Settings.
4. Return to POT 7 and open DEVICE again.

Important:
- This is a native Android source integration, not an APK build. The ZIP has no Gradle wrapper; build it using Android Studio / your configured Gradle environment.
- No real-device test has been performed here.
- Android still blocks protected app-private/system data. Some OEM/secondary-volume restrictions may apply.
- Auto refresh is periodic while the DEVICE scan panel is open, not a guaranteed instantaneous push notification for every filesystem event.
