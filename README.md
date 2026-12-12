# Fati-X Paint (Phase 1 – Foundation)

Android drawing studio by Fatih. Package `com.fatih.fatixpaint`, minSdk 26, Kotlin + Jetpack Compose, MVVM, Room, DataStore.
App icon: `branding/fatix_icon_original.png` (adaptive launcher icon generated from it).

## Implemented in Phase 1
- Dashboard: new drawing (size presets / custom, white or transparent), recent projects with thumbnail, type, resolution, date, status; rename, duplicate, delete, import/export `.fatixpaint`, dark/light mode, recovery of project files missing from the database.
- Drawing: Pencil, Pen, Brush, Airbrush, Marker, Eraser, Fill bucket, Color picker; size, opacity, hardness, stabilization, stylus pressure; HSV + HEX color, recent colors; two-finger pan/zoom; undo/redo (stroke level, memory-limited).
- Layers: add, delete, rename, duplicate, reorder, merge down, hide, lock, opacity.
- Project format `.fatixpaint` (ZIP: manifest.json v1 + one PNG per layer + thumbnail), atomic writes, autosave (2.5 s after edits, and when the app goes to background), PNG export.
- GitHub Actions: `.github/workflows/android.yml`.

## Not implemented yet (honest list)
Animation (Phase 2), 3D (3–4), hybrid (5), MP4/GIF export, blend modes, masks, clipping, alpha lock, text/vector/group layers, shapes/curves/selection/transform/gradient/smudge/blur/watercolor/oil/crayon tools, symmetry, grid, canvas rotation, tilt sensitivity, templates, tutorials. Layer add/delete/reorder are not undoable. **This code has not been compiled or run on a device yet** – the first GitHub Actions run is the first real build; fix any compile errors it reports before continuing.

## Build
Push to GitHub; the workflow installs JDK 17, Android SDK 34 and Gradle 8.9 (AGP 8.5.2, Kotlin 1.9.24, Compose compiler 1.5.14, KSP 1.9.24-1.0.20), compiles, runs unit tests and builds the debug APK (artifact `FatiXPaint-debug-apk`).
Locally: `gradle :app:assembleDebug` (or run `gradle wrapper --gradle-version 8.9` once to create `gradlew`).

Release signing: add repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`; the release APK is then built and uploaded as `FatiXPaint-release-apk`.

## Architecture
`core` (model, brush-independent pixel ops) · `data` (Room, repository, `.fatixpaint` format, DataStore) · `ui` (Compose screens, `EditorViewModel` with brush engine, `DashboardViewModel`).
Brush engine: stamp-based; strokes are drawn into a separate stroke bitmap and composited at the chosen opacity on release (no overlap build-up); eraser works directly on the layer.
