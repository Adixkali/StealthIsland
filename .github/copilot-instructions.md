# Stealth Island coding rules

- Keep the app local-first. Do not add the INTERNET permission or network calls.
- Keep Android notification text on-device; do not log notification contents.
- Do not add broad permissions unless a concrete feature needs them.
- `IslandEventBus` is the process-local source of truth for transient events and media state.
- Keep event priority decisions in `IslandEventCoordinator`; add unit tests for policy changes.
- `IslandNotificationListenerService` is the source for notifications and active media sessions.
- `IslandOverlayService` owns the `TYPE_APPLICATION_OVERLAY` window and foreground-service lifecycle.
- Keep the overlay window `WRAP_CONTENT`, non-focusable and non-touch-modal so blank screen areas remain usable.
- Use short, interruptible animations. Do not run infinite animations when the island is hidden or media is paused.
- Avoid polling. Prefer notification callbacks, media-session callbacks and broadcasts.
- Test on the OPPO A5 Pro 5G (Android 16 / ColorOS) before assuming cutout coordinates or OEM background behavior.
- Status-bar manipulation and Shizuku support are experimental only; never make them required for core operation.
