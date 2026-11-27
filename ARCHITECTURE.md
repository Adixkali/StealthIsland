# Architecture notes

## Service ownership

`IslandOverlayService` owns the application overlay window and user-enabled foreground-service lifecycle. It does not poll; a dynamic receiver observes battery and display lifecycle broadcasts.

`IslandNotificationListenerService` receives posted/removed notifications and active media-session callbacks. Notification and media data stays in-process. Previews use local app icons, are redacted on the lock screen, and can be browsed while their short-lived events remain active.

The service exposes `STOPPED`, `STARTING`, `RUNNING`, `OVERLAY_ATTACHED` and `FAILED`; `OVERLAY_ATTACHED` is reached only after `WindowManager.addView` succeeds. One `WRAP_CONTENT` overlay window remains attached while active. Its Compose root measures to the camera-origin canvas bounds (including the downward droplet path) and reaches `0×0` when idle; event expiration restores the next eligible event or persistent media presentation.

Overlay permission is required to activate the island. Notification access and Android 13+ posting permission are independent optional capabilities. The notification blacklist is stored in app-private preferences.

## Priority and expiry

Priorities are centralized in `IslandEventCoordinator`:

- Calls: 100
- Low-battery/system warnings: 90
- Alarm-category notifications and preview demos: 80
- Ordinary notifications: 60
- Charging transitions: 40

Temporary events remain active until their own expiry or source removal. The highest-priority event is displayed. Removing or expiring it restores the next eligible event or media state. Active notification previews can be browsed horizontally.

## Animation and performance

The overlay uses one progress value for a camera seed, a hanging droplet, a cubic-Bezier neck, and the final compact capsule. The neck renderer and the sharp content layer share the same per-frame geometry. Expanded cards keep their top edge fixed and grow downward. The camera origin is anchored at a fixed local Y in the overlay window, while the window remains stable during the entrance and reverse exit. Expansion resizes the window before animating the card. Event updates do not restart the entrance; content switches between event and media with a short crossfade. A restrained glint is derived from morph progress. The waveform indicator is static, and no animation runs while the island is hidden. Event expiry uses scheduled callbacks rather than UI polling. Notification app labels/icons are resolved off the listener callback thread and cached; identical media artwork is scaled once per bitmap.

## Reliability trade-offs

The app starts the foreground service from a visible activity and leaves Android's status bar untouched. It does not use hidden APIs, root, Shizuku, or a boot receiver. A temporary event can coexist with media controls inside the same expanded capsule. Ongoing category-call and category-alarm notifications stay visible until their source is removed, but the app does not create timers or calculate countdowns. Inline replies, hotspot/recording integrations, and a full visual settings editor are not implemented in this iteration; private inline replies require a dedicated secure input flow.
