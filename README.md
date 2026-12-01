# Stealth Island

A personal, local-first Dynamic Island overlay for the OPPO A5 Pro 5G. This is the first functional development build, not a claim of production-level device validation.

## What is included

- A native Kotlin + Jetpack Compose settings app.
- A `TYPE_APPLICATION_OVERLAY` window designed to sit around a centered punch-hole camera.
- Camera-originating droplet, Bézier-neck, and capsule entrance/exit, with animated content replacement.
- The overlay is invisible while there is no event or active media session.
- Tap to expand or collapse; use the **Open** action when a notification exposes a content intent, and swipe horizontally through recent active notifications.
- Notification previews through `NotificationListenerService`, including source icons, a subtle sampled accent, a count, and local browsing.
- Media metadata and play/pause/previous/next through active media sessions, with tap-to-seek progress when the session supports it.
- High-priority call-category notifications and low-battery warnings without replacing the system call UI.
- Ongoing call/alarm-category notification previews remain until their source notification is removed.
- One shared capsule for notification and media states; media controls remain inside the expanded notification presentation when both are active.
- Media progress indication when the session publishes track duration and position.
- Adaptive music-card accents and subtle ambient tint derived from album artwork.
- Optional live audio reactivity using Android `Visualizer` output-mix session 0: seven logarithmic FFT bands drive the compact music bars, while a 36-point time-domain envelope animates behind the expanded progress rail.
- Audio analysis is opt-in, processed in memory, and released when playback pauses, the display turns off, or the island service stops. The accurate playback-position rail and seek target remain independent.
- Charging-connected / disconnected and low-battery events.
- A foreground service with an ongoing notification and a stop action.
- A dedicated lifecycle owner for the Compose overlay window.
- A vertical position calibration slider.
- No `INTERNET` permission and no notification-content upload.

## Target environment

- Device target: OPPO A5 Pro 5G, Android 16 / ColorOS.
- `minSdk`: 26.
- `compileSdk` / `targetSdk`: 36.
- JDK: 17 or newer.
- Android SDK Platform 36 and Build Tools installed.
- Android Gradle Plugin 8.13.2 with Gradle 8.13.
- Kotlin 2.3.21 and Compose BOM 2025.11.01.

## Build on EndeavourOS

1. Install Android Studio and Android SDK Platform 36 and Build Tools 35.0.0 (the AGP 8.13 default) through SDK Manager.
2. Make sure `JAVA_HOME` points to JDK 17 or newer.
3. Run the build from the project folder:

   ```bash
   ./gradlew assembleDebug
   ```

   On first use, the included bootstrap script uses an installed Gradle 8.13 command or downloads the official Gradle 8.13 distribution (internet required), generates the standard wrapper JAR, and runs the build. Install `curl` and `unzip` if they are missing. Later builds use the generated wrapper normally.
4. The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Install and first-run setup

1. Install the debug APK on the OPPO A5 Pro 5G.
2. Open Stealth Island.
3. Grant **Display over other apps**.
4. Grant **Notification access** to enable notification previews and media-session controls. Notification access is optional for the overlay itself, but required for those two features.
5. Optionally allow the app's notification permission so Android can display the ongoing foreground-service notification. Denying it does not block overlay activation.
6. Tap **Activate Island**.
7. To enable the beat-reactive music display, turn on **Live Audio Reactivity** in the app and grant Android's `RECORD_AUDIO` permission. Android requires this permission for `Visualizer`, even when it is attached to output-mix session 0. The feature remains off until enabled.
8. The overlay remains invisible until a notification, media session, charging transition, low-battery warning, or preview event needs presentation. Tap **Play Animation Preview** to test entrance, expansion, and exit without notification access or media playback.
9. Use **Position Calibration** to align the island with the camera cutout. The OPPO display cutout and ColorOS overlay insets must be confirmed on the physical device.

## OPPO / ColorOS reliability checklist

After the first successful run, check ColorOS settings for the app and allow auto-launch / background activity where available. Set battery use to unrestricted / don't optimize if ColorOS offers that option. Names and locations vary by ColorOS release.

Test these cases on the phone:

- Leave the app and open other applications.
- Receive a notification while music is playing.
- Pause and resume music using the expanded island.
- Connect and disconnect the charger.
- Lock and unlock the phone.
- Enable Battery Saver and observe whether ColorOS suspends the service.
- Reboot and reopen the app. This first version deliberately avoids a boot receiver; reopening after reboot is the predictable recovery path while we validate the OEM restrictions.

## Important platform limits

- A third-party app cannot globally replace Android's status bar. The overlay may be layered differently by ColorOS; validate camera alignment and status-bar overlap on the actual device.
- Android's notification listener only receives notifications that the source app actually posts. Some apps suppress previews or expose no useful text.
- Media controls depend on the media app publishing an active, controllable media session.
- The optional live visualizer uses `Visualizer(0)` to observe the device output mix. Android documents this as a visualization interface that supplies partial, low-quality waveform/FFT data, not a recording interface. Some OEM audio-effect implementations may reject output-mix capture or return no useful signal; confirm on the OPPO. If unsupported, the player keeps its normal controls and progress bar.
- Notification history is intentionally transient and local: only active preview events can be browsed, and ordinary previews expire after a short display interval. Ongoing timer/alarm notifications are shown only when another app posts a category-alarm notification; this app does not create timers or calculate countdowns. Inline replies, hotspot/recording state integrations, and a full visual settings editor are not implemented in this iteration.
- The overlay service uses Android's `specialUse` foreground-service type. Android and OEM policy can still restrict background execution; the user must explicitly enable the island from the app while it is visible.
- Shizuku / ADB status-bar commands are not part of the core build. They remain a later experiment, with a restore path, after the basic island is stable.

## Architecture

```text
MainActivity
  ├── independent permission status and setup UI
  ├── notification preview blacklist
  ├── demo event trigger
  └── position calibration

IslandOverlayService
  ├── foreground-service notification
  ├── STARTING / RUNNING / OVERLAY_ATTACHED / FAILED state
  ├── TYPE_APPLICATION_OVERLAY window
  └── charging receiver

IslandNotificationListenerService
  ├── notification events
  └── active media-session callbacks

IslandEventBus
  ├── prioritized, expiring transient event stack
  ├── browseable recent notification previews
  ├── media snapshot and album palette
  ├── audio-reactive frame and service/display state
  └── process-local Compose state

AudioReactiveEngine
  ├── optional permission + preference gate
  ├── Visualizer output-mix session 0 lifecycle
  ├── FFT frequency bands + waveform envelope
  └── attack/release smoothing and native resource cleanup

IslandOverlayContent
  ├── stealth glass surface
  ├── droplet / capsule entrance and exit
  ├── invisible idle state
  ├── expansion / contraction
  └── notification / media presentation
```

## Scope discipline

The first iteration intentionally excludes incoming-call controls, navigation integrations, a full theme editor, boot auto-start, status-bar replacement and Shizuku control. Add those only after this build is installed and validated on the target phone.

## Stealth Liquid Morph animation

The current animation pass uses one camera-origin progress value and a separate card-expansion value:

- The overlay remains visually absent while idle.
- A black seed grows over the detected camera cutout.
- A droplet descends beneath the camera while a custom cubic-Bezier neck connects it to the seed.
- The droplet rises and is absorbed; the merged silhouette then stretches symmetrically into the compact capsule.
- Text and icons appear only after the capsule has substantially formed.
- Expansion morphs the capsule into a rounded card whose top edge remains fixed as it grows downward.
- Exit fades content first, folds an expanded card back to compact, then reverses the camera-to-droplet geometry.

The animation is built from custom Canvas geometry and Compose animation primitives, not a looping visual effect or GPU blur. It targets fluid high-refresh-rate motion, but actual frame pacing and camera alignment must be measured and verified on the OPPO device.
