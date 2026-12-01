# StealthIsland Card Refinement Patch

## Design direction
A balanced, dark graphite media card inspired by the clarity and spacing of Apple's Dynamic Island expanded presentation, with the glanceable timeline treatment common to modern Android media surfaces. Adapted for the OPPO A5 Pro 5G's 720 x 1604 display.

## Changes
- Standardized compact width to 216dp and expanded width to a shared maximum of 324dp across media, notification and mixed activity cards.
- Enforced at least 20dp of content margin on each side on narrow displays; the overlay canvas retains its 6dp drawing bleed.
- Replaced the pure-black media surface with deep graphite (#10151C) and added a restrained 1dp translucent outline.
- Refined expanded media spacing: 48dp artwork, clearer title/artist hierarchy, and balanced horizontal transport controls.
- Replaced the bare progress line with elapsed/total timestamps, a 3dp track and a visible progress thumb. Progress still uses the playback timestamp/speed calculation from the previous patch.
- Preserved Inter, media-session compatibility, auto-collapse, gestures, service and notification logic.

## Files
- `app/src/main/java/com/stealthisland/app/ui/IslandOverlayContent.kt`

Apply this patch over the project that already contains the Inter, Media/Call Compatibility and Playback UX patches.
