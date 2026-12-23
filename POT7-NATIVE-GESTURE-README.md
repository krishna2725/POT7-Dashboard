# POT 7 Full Native Gesture Integration

This source package retains the existing POT 7 dashboard and Android native features, and adds a persistent WebView integration injected after every page load.

## Included
- Native player volume and window-brightness swipe bridge integration (left half = volume, right half = brightness).
- Compatibility styling for the dashboard's existing Module/Section hold-and-drag implementation (500 ms hold/blue ring/order logic remain owned by the dashboard HTML, avoiding a second conflicting reorder engine).
- Existing native file picker and download bridge are preserved.
- Current updated dashboard HTML is included at repository root and in Android offline assets.

## Future HTML updates
Replace the repository-root `index.html` and commit it. The Android `MainActivity.kt` injection runs after every dashboard page load, so native player swipe integration and WebView compatibility styling are applied on each load. Module/Section drag behavior must remain present in the updated HTML; this Android patch does not recreate the dashboard's application-specific reorder/persistence logic.

## Important
Build with the repository's existing GitHub Actions workflow. This source was not compiled or device-tested in this environment.
