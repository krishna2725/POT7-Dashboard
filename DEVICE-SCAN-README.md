POT 7 / MYPOT PLAYER — Device Scan Auto Home patch

- Player Home now scans through the Android Native bridge on load and refreshes every 60 seconds.
- Native bridge lookup uses the parent Dashboard WebView because Player is embedded in an iframe.
- Device files appear in a separate PHONE FILES list without importing them into IndexedDB.
- RESCAN and DEVICE icon both refresh the list.
- OPEN temporarily reads files up to 40 MB into the Player Viewer; larger files are listed but cannot be opened through this base64 bridge.
- All-files access must be enabled in Android Settings. Android/data, Android/obb, and protected app/system folders remain restricted.
- This is source code, not a built/tested APK. Test on the target phone before relying on it.
