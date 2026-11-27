---
status: accepted
---

# Mobile Material Design 3 and WhatsApp Ergonomics Alignment

The `:mobile` Android phone client targets Material Design 3 (M3) Dynamic Color on Android 12+ while drawing messaging ergonomics from WhatsApp on Android. Because unrecorded compromises caused prior slices to oscillate between stock M3 widgets and custom WhatsApp styling, we standardize on M3 color roles and navigation chrome everywhere, with three deliberate messaging overrides:

1. **Docked M3 `NavigationBar` (M3 + Android WhatsApp agree):** Use a full-width docked M3 `NavigationBar` on `surfaceContainer` with a `secondaryContainer` / `onSecondaryContainer` active indicator pill, hosted in a `BottomCenter` overlay with `AnimatedVisibility` so leaving a chat never resizes the viewport or flickers. Do not use a floating pill bar.
2. **Borderless stadium filter pills without checkmarks (WhatsApp ergonomics + M3 color roles):** Filter pills (`All`, `Needs you`, `Working`, `Done`, and the machine selector) use `RoundedCornerShape(50)` with no outline border and no leading checkmark (`✓`), preventing horizontal chip jitter on selection while coloring inactive pills with `surfaceContainerHigh` and active pills with `secondaryContainer` / `onSecondaryContainer`.
3. **Brand-seeded fixed palette and harmonized `Dev Doodles` wallpaper:** When Dynamic Color is disabled, `:mobile` uses an M3 tonal palette seeded from Agent Watch's sky-blue brand (`#8AB4F8` / `#0B57D0`) rather than WhatsApp green, so both Dynamic and Fixed themes consume the exact same `MaterialTheme.colorScheme` surface-container roles (`surfaceContainerLowest` vs `surfaceContainerHigh` in dark; `surfaceContainer` vs `surfaceContainerLowest` in light; `primaryContainer` for outgoing user bubbles; neutral `onSurface` for `BigTitle` under Dynamic Color). Conversations draw an evenly tiled `Canvas` `Dev Doodles` wallpaper tinted with `onSurfaceVariant` (`0.11f` dark / `0.09f` light) so the texture stays clearly perceptible across Dynamic Color and Fixed themes without breaking bubble contrast, while nested table/code cards inside agent bubbles step to `surfaceContainerLow` with a subtle `outlineVariant` hairline.

## Consequences

- Future UI changes must use `MaterialTheme.colorScheme` semantic roles rather than hardcoded hex colors inside screens.
- Do not reintroduce a floating bottom bar or stock checkmark `FilterChip` in `:mobile` without superseding this ADR.
