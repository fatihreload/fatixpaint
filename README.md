# Fati-X Paint 1.4.0

Digital drawing, 2D frame-by-frame animation, 3D modelling, 3D character animation and hybrid 2D+3D production for Android — by Fatih.
Package `com.fatih.fatixpaint` · Android 8.0+ (API 26) · Kotlin · Jetpack Compose · MVVM · Room · DataStore · OpenGL ES 2.0.

> Honest status: the code is built and tested through GitHub Actions only. Phases 1–5 were run on a real phone by the author; Phase 6 (this release) adds the polish features listed below and should be verified on your device. See *Known limitations*.

## Install
1. Open the repository's **Actions** tab → latest successful run → download the `FatiXPaint-debug-apk` artifact (or `FatiXPaint-release-apk` when signing secrets are configured).
2. Unzip, copy the `.apk` to the phone, allow "install unknown apps", install.

## Build
Pushing to `main`/`master` runs `.github/workflows/android.yml`: JDK 17 → Android SDK 34 → Gradle 8.9 → validate → compile Kotlin → unit tests → lint (non-blocking report) → debug APK → signed release APK (only if secrets exist) → artifacts; failure logs are uploaded.
Pinned versions: AGP 8.5.2, Kotlin 1.9.24, Compose compiler 1.5.14, KSP 1.9.24-1.0.20, Compose BOM 2024.06.00, Room 2.6.1.
Local build: `gradle :app:assembleDebug` (or run `gradle wrapper --gradle-version 8.9` once to create `gradlew`).
Release signing secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` (never stored in code).

## Features
**Drawing** – Pencil, Pen, Brush, Airbrush, Marker, Eraser, Fill, Colour picker; size/opacity/hardness/stabilisation; stylus pressure; stylus eraser end or barrel button = temporary eraser; HSV/HEX colour + recent colours; pan/zoom; undo/redo; layers (add, delete, rename, duplicate, reorder, merge, hide, lock, opacity); PNG export.
**2D animation** – frame timeline (add, duplicate, delete, reorder, hold, zoom), onion skin (previous red / next green), FPS 12–60, loop playback, tracks (layers) shared by all frames, MP4 / GIF / PNG-sequence export with resolution and quality, progress and cancel, import image sequences as frames.
**3D** – OpenGL viewport, perspective/orthographic camera and view presets, primitives (cube, sphere, cylinder, cone, plane, torus), picking, move/rotate/scale, materials (colour, roughness, metallic, emission, opacity, texture image), directional + ambient light.
**3D character animation** – bones and hierarchy, rigid skinning (objects bound to bones), pose editing, numeric IK (2 bones), keyframed clips with timeline/loop/FPS, playback, auto-key; one-tap humanoid with 20 bones and 11 clips (Stand, Walk, Run, Jump, Turn, Hand wave, Head look, Blink, Talk, Smile, Surprise; eyes and mouth are bones).
**3D modelling (1.1)** – Edit mesh: any object can be converted to an editable triangle mesh; vertex / edge / face selection (tap, multi-select), move selection by dragging, extrude faces, delete faces, subdivide, scale selection, smooth/flat shading, undo (10 steps). OBJ import (geometry only, fitted to a unit box, up to 21,000 triangles). Ground shadows (planar projected, stencil-blended, strength adjustable; also baked into hybrid frames). Smooth skinning: Auto-skin computes per-vertex weights (4 bones per vertex, inverse-distance to bone segments) for a chosen bone subtree; meshes bend smoothly with the rig (CPU skinning each frame).
**Drawing tools (1.3)** – layer blend modes (Normal, Multiply, Screen, Overlay, Darken, Lighten, Add), layer masks (paint with brush = reveal, eraser = hide; invert, apply, delete; drawing projects only), clipping to the layer below, alpha lock; symmetry drawing (horizontal, vertical, both, with guides) for brushes, shapes and mask painting; shape tools (line, rectangle, ellipse, outline or filled, uses brush size/hardness/opacity, live preview); text tool (rasterised, multi-line); selection (rectangle, ellipse, lasso, invert, deselect) that limits brush/eraser/fill/text and can be cleared or filled; move/scale/rotate/flip of a selection or the whole layer (cut or copy, then Apply or Cancel); imported frame artwork is placed on its own layer and can be repositioned/resized again after Apply via Select → Transform active layer.
**Animation extras (1.2)** – frame thumbnails in the timeline (re-rendered when a frame changes, zoomable); audio track: import any audio the phone can play (≤25 MB, stored inside the project), volume, start frame, synchronized preview while playing (follows holds and loop); MP4 export muxes **AAC/M4A** audio (copied without re-encoding; other formats preview but are not added to the MP4 and the app tells you); hybrid camera keyframes (set from the 3D camera at any frame, linear interpolation, used by Bake and the live preview, override the turntable); live 3D preview inside the 2D canvas (half-resolution off-screen render of the current frame, refreshed on frame/scene/camera change).
**Hybrid** – 2D animation project with an embedded 3D scene; "Bake 3D → frames" renders the scene off-screen (transparent) once per 2D frame into the "3D render" track using the shared timeline; draw characters/effects above it; optional turntable camera.
**Projects & safety** – native `.fatixpaint` (versioned ZIP), atomic writes, autosave (2/5/15 s or off) plus save on exit/background (only when something changed), recovery of project files missing from the database, crash report offered at next launch, low-memory handling (undo history dropped under memory pressure), interrupted-export notice, backup of all projects to one zip and restore (always adds new projects, never overwrites), import/export of single projects, storage usage.
**Device awareness** – memory tier (Low/Standard/High) limits canvas size and undo depth; MP4 resolutions (up to 4K) are offered only if the phone's H.264 encoder supports them.
**Help** – in-app help & tips (ⓘ on the dashboard).

## Architecture
```
core/   model & pure logic: Model (layers), Anim (frames/hybrid math), Scene3D (+Cam3D), MeshFactory, Rig (+CharacterFactory), PixelOps, Platform (crash/memory/export guard/device tiers)
data/   Room (ProjectEntity/Dao), ProjectRepository, ProjectFormat (.fatixpaint v1–v4), DataStore settings, AnimExport (GIF + MP4 encoders)
ui/     Compose screens; EditorViewModel (brush engine, layers, animation, hybrid bake), Scene3DViewModel (3D, rig, clips), DashboardViewModel,
        SceneRenderer (GLES20) + OffscreenGl (EGL pbuffer render for bake)
```
`.fatixpaint` format: `manifest.json` (+ version) and PNG entries — v1 drawing layers, v2 animation cels per frame, v3 3D scene, v4 hybrid (animation + scene). Newer versions than the app understands are refused, never silently dropped.

## Testing
`gradle :app:testDebugUnitTest` – flood fill, hex colours, primitive/mesh validity, mesh editing (weld, subdivide, extrude, delete, OBJ parse), auto skin weights, hybrid time mapping, device tiers. Rendering, encoders and gestures need a device; test them manually after each build.

## Known limitations
- Drawing: no smudge/blur/watercolor/oil/crayon tools, curve tool, magic-wand or add/subtract selections, vector/group layers, editable (non-rasterised) text, canvas rotation, tilt sensitivity, blend modes beyond the seven listed (no Difference/Hue/Colour); selection edges are not anti-aliased; masks are not available in animation projects; the stroke preview ignores the layer mask until you lift the finger only for non-mask strokes; layer add/delete/reorder is not undoable; after a transform is applied the selection is cleared.
- Animation: no waveform display, audio editing/trim or multiple audio tracks; audio export is AAC/M4A passthrough only (no MP3/WAV re-encode, volume not applied in the file); camera keys are linear (no curves) and only for the hybrid 3D camera; no frame interpolation; undo is per frame; duplicate/merge layer disabled in animation projects; GIF has no audio and delays are rounded to 1/100 s.
- 3D: OBJ only (no glTF/FBX, no materials/UV import), no edge loops/bevel/inset/knife, mesh undo only inside Edit mesh, shadows only on the ground plane (y = 0) with hard edges, no PBR environment; one base-colour texture per material (box-projected UVs on edited meshes); 21,000-triangle mesh limit; no 3D undo outside Edit mesh.
- Rig: automatic distance-based weights only (no weight painting, no volume-preserving/dual-quaternion skinning, so joints can pinch); topology edits clear a mesh's weights; linear Euler interpolation, no IK limits, no clip blending, no root motion.
- Hybrid: the 3D layer used for playback/export is baked (the live preview is a half-resolution scrub aid, not shown during playback); ~1M-pixel / 240-frame limits.
- Performance: projects are loaded fully into memory (no lazy loading); interrupted exports are reported but not resumable; no release minification.
- Templates are canvas presets; there is no template gallery.

## Roadmap ideas
Blend modes and masks, selection/transform tools, lazy frame loading.

## Update: Professional Graphite + Multi Audio Tracks

- Replaced the purple-heavy dark palette with graphite/slate surfaces, teal primary actions, blue secondary actions, and amber highlights.
- The animation timeline now has a compact `Audio tracks` disclosure and a multi-select `Import audio` action.
- Multiple audio files can be imported in one picker session. Each track stores its own name, volume, and start frame; tracks are saved in the `.fatixpaint` project and loaded back on reopen.
- Animation preview starts the imported tracks together according to each track's start frame.
- Backward compatibility is retained for projects that contain the previous single `audio` entry.
- Current MP4 export pipeline still embeds only the first audio track. Additional tracks are preserved in the project but are not yet mixed into the exported MP4. The app reports this limitation after export rather than silently implying all tracks were included.
