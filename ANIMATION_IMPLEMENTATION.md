# Stealth Liquid Morph implementation notes

## Rendering strategy

The active renderer is `NeckMorphSurface`, a single Compose Canvas using three same-colour opaque fills:

1. A camera-centred circle that grows from zero to the detected punch-hole radius.
2. A rounded droplet body that descends below the camera, hangs briefly, and returns upward.
3. A custom cubic-Bezier neck joining the seed and droplet while they are separated.

As the body returns, the neck closes and the merged silhouette stretches horizontally into the compact capsule. The expanded card is a separate geometry stage whose top edge remains fixed while it grows downward. Icons and text are rendered on a separate sharp Compose layer positioned from the same `NeckFrame` geometry.

This renderer does not depend on GPU blur, AGSL, `RuntimeShader`, or offscreen layers. It works with the project's existing minSdk 26. The old AGSL renderer and its superseded single-pill morph helper have been removed from the active source tree.

## Motion sequence

The 1,200ms entrance timeline is deliberately staged:

- 0-180ms: the seed appears at the camera.
- 100-610ms: the droplet descends and the neck stretches.
- 480-960ms: the droplet returns and is absorbed.
- 620-1,200ms: the fused silhouette stretches into the capsule and settles.
- Text and icons reveal only after the capsule has substantially formed.

Exit fades content first, folds an expanded card back to compact, and runs the same geometry in reverse. The overlay canvas has stable dimensions during entrance/exit. Expansion resizes its window first, waits two frames for layout, and then animates the card geometry.

## Camera anchoring

The overlay service queries `WindowManager.maximumWindowMetrics` and the reported `DisplayCutout`. On API 31+, it prefers the system cutout path; otherwise it uses the top bounding rectangle. The camera centre is anchored to a fixed local Y inside the overlay canvas, not to the overlay's changing vertical centre. `FLAG_LAYOUT_NO_LIMITS` permits the canvas to begin slightly above the screen edge when the physical camera is close to the top edge. The detected cutout width also supplies the circle radius. The existing vertical offset control remains a fine adjustment relative to the detected anchor. Without a reported cutout, a calibrated fallback position and radius are used.

## Live audio-reactive music display

The media card can optionally use Android `Visualizer` output-mix session 0. The permission switch is off by default and requests `RECORD_AUDIO` only when the user enables it. `MODIFY_AUDIO_SETTINGS` is declared for output-mix access. The callback requests both FFT and waveform data at up to 30Hz, capped to the platform's reported maximum rate. FFT energy is grouped into seven logarithmic bands for the compact playback mark; waveform energy is reduced to 36 samples for the expanded progress rail. The analyser uses high gain, a 26ms attack and a 138ms release.

The visualizer starts only when permission is granted, the user setting is enabled, the overlay service is attached, the screen is on, and the active media snapshot reports playback. It is stopped and released on pause, screen-off, service stop, permission loss, or feature disable. No recording file or network path exists. The progress fraction and seek action continue to use media-session position data rather than audio samples. Output-mix support remains OEM-dependent and must be tested on the OPPO device.

## Validation status

- `NeckGeometryTest` exercises seed visibility, the hanging neck, return/absorption, progressive capsule widening, final dimensions, and downward card expansion.
- The integrated Android project has not yet been built or run on the OPPO device in this environment. Run `./gradlew clean testDebugUnitTest assembleDebug` on the development machine.
- The animation has not been measured at 120Hz on hardware. Use `adb shell dumpsys gfxinfo com.stealthisland.app framestats` after repeated preview runs; the display's 120Hz capability alone does not prove the overlay is rendering at 120fps.

## Design provenance

The geometry is based on the separately supplied `NeckMorphSurface.kt` and `NeckGeometryTest.kt` prototype, then integrated with the existing event/media overlay. The source prototype's suggested camera-relative anchoring and pre-resize sequencing are included; the progress curves and tests were adjusted to avoid concentrating most of the capsule width change at the final few frames.
