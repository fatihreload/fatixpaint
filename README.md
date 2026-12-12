# Fati-X Paint (Phase 4 – 3D Rigging & Character Animation)

Android drawing studio by Fatih. Package `com.fatih.fatixpaint`, minSdk 26, Kotlin + Jetpack Compose, MVVM, Room, DataStore.
App icon: `branding/fatix_icon_original.png` (adaptive launcher icon generated from it).

## Implemented in Phase 1
- Dashboard: new drawing (size presets / custom, white or transparent), recent projects with thumbnail, type, resolution, date, status; rename, duplicate, delete, import/export `.fatixpaint`, dark/light mode, recovery of project files missing from the database.
- Drawing: Pencil, Pen, Brush, Airbrush, Marker, Eraser, Fill bucket, Color picker; size, opacity, hardness, stabilization, stylus pressure; HSV + HEX color, recent colors; two-finger pan/zoom; undo/redo (stroke level, memory-limited).
- Layers: add, delete, rename, duplicate, reorder, merge down, hide, lock, opacity.
- Project format `.fatixpaint` (ZIP: manifest.json v1 + one PNG per layer + thumbnail), atomic writes, autosave (2.5 s after edits, and when the app goes to background), PNG export.
- GitHub Actions: `.github/workflows/android.yml`.

## Added in Phase 2
- New 2D Animation project (canvas presets up to 1280×720, FPS presets 12/15/24/30/60, project format v2 with per-frame cels).
- Frame timeline: add, duplicate, delete, reorder, select, hold (1–24 ticks), timeline zoom; layers act as animation tracks shared by all frames.
- Onion skin: previous (red) / next (green) frames, 0–3 each, adjustable opacity.
- Playback with loop and live FPS; autosave of all frames.
- Export: MP4 (H.264 via MediaCodec) and animated GIF, with resolution/quality choice, progress and cancel.

### Phase 2 limits
No audio track, camera track, keyframe markers, frame interpolation or exposure-sheet view yet; per-frame undo only (history is cleared when you switch frames); layer duplicate/merge are disabled in animation projects; GIF timing is rounded to 1/100 s; timeline cells show numbers, not thumbnails; no transparent MP4; interrupted-export recovery is not implemented (an interrupted export just leaves no file).

## Added in Phase 3
- New 3D project (OpenGL ES 2.0 via GLSurfaceView): perspective/orthographic camera, Front/Right/Top presets, orbit (1 finger), pan + zoom (2 fingers), 3D grid with coloured axes.
- Primitives: Cube, Sphere, Cylinder, Cone, Plane, Torus. Tap to select (ray picking), selection outline.
- Transform: Move / Rotate / Scale by dragging in the viewport plus numeric sliders for position, rotation, scale. Duplicate, rename, hide, delete.
- Materials: base colour, roughness, metallic, emission, opacity (sorted transparency), base-colour texture from any image (stored inside the project).
- Lighting: directional light (yaw, height, power) + ambient.
- Save/load/autosave in `.fatixpaint` format v3 (scene JSON + textures); import/export/duplicate work like other projects.

### Phase 3 limits
No mesh editing (vertex/edge/face selection), extrusion, imported models, shadows or PBR environment lighting; one texture per material (base colour only); no undo in 3D yet; no thumbnails for 3D projects; move/rotate/scale use viewport drags instead of on-screen gizmo handles.

## Added in Phase 4
- Skeleton: bone hierarchy (add child/root bone, rename, delete subtree), bones drawn over the viewport (tap to select).
- Rigging: rigid skinning – bind any scene object to a bone; objects follow the bone's animated transform (position, rotation, scale).
- Pose editing: per-bone sliders, drag-to-rotate, and IK (drag a limb end; 2-bone numeric Jacobian solver).
- Keyframe animation: multiple clips per scene (length, FPS, loop), timeline with key markers, Key / Key all / delete key, auto-key while editing in Animate mode, linear interpolation with loop wrap, playback (Play/Pause).
- "Add humanoid character": 20 bones, 17 skinned body parts and 11 real keyframed clips: Stand, Walk, Run, Jump, Turn, Hand wave, Head look, Blink, Talk, Smile, Surprise (eyes, blinking and mouth are bones, so facial animation uses the same system).
- Rigs, clips and keyframes are saved in the .fatixpaint 3D scene.

### Phase 4 limits
Skinning is rigid (each object follows one bone) – there are no per-vertex weights or smooth deformation, and no mesh weight painting. Interpolation is linear on Euler angles (no curves/easing, possible odd paths for large rotations). IK has no joint limits and works on a 2-bone chain. No undo, no clip blending/retargeting, no root-motion travel (Walk/Run play in place), no export of 3D animation to video yet (planned with the hybrid phase).

## Not implemented yet (honest list)
3D (3–4), hybrid (5), MP4/GIF export, blend modes, masks, clipping, alpha lock, text/vector/group layers, shapes/curves/selection/transform/gradient/smudge/blur/watercolor/oil/crayon tools, symmetry, grid, canvas rotation, tilt sensitivity, templates, tutorials. Layer add/delete/reorder are not undoable. **This code has not been compiled or run on a device yet** – the first GitHub Actions run is the first real build; fix any compile errors it reports before continuing.

## Build
Push to GitHub; the workflow installs JDK 17, Android SDK 34 and Gradle 8.9 (AGP 8.5.2, Kotlin 1.9.24, Compose compiler 1.5.14, KSP 1.9.24-1.0.20), compiles, runs unit tests and builds the debug APK (artifact `FatiXPaint-debug-apk`).
Locally: `gradle :app:assembleDebug` (or run `gradle wrapper --gradle-version 8.9` once to create `gradlew`).

Release signing: add repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`; the release APK is then built and uploaded as `FatiXPaint-release-apk`.

## Architecture
`core` (model, brush-independent pixel ops) · `data` (Room, repository, `.fatixpaint` format, DataStore) · `ui` (Compose screens, `EditorViewModel` with brush engine, `DashboardViewModel`).
Brush engine: stamp-based; strokes are drawn into a separate stroke bitmap and composited at the chosen opacity on release (no overlap build-up); eraser works directly on the layer.
