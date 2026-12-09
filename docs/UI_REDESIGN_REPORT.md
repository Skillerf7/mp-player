# Secret Player – UI/UX Redesign & Visualization Engine

**Design identity:** Aurora Pulse  
**Date:** 2026-12-09

## Design system

- `ui/theme/SpTheme.kt` – themes: Dark, Light, AMOLED, Dynamic (cover-driven)
- Accents: Aurora, Ember, Forest, Ocean
- Persistent prefs (`SpThemePrefs`)
- Typography scale and surface hierarchy
- `ThemeSettingsScreen` under Einstellungen → Design & Theme

## Visualization engine

- **Data source:** `Spectrum.bands` from DSP FFT (same signal as playback) via `VizEngine`
- **Rendering:** Jetpack Compose `Canvas` (no second audio path, no UI-thread audio work)
- **Lifecycle:** ticks only while composable active; decays when paused; no background render when screen off
- **Types (10):** Spectrum, Waveform, Circular, Radial, Particles, Plasma, Neon, Tunnel, Retro, Cover Pulse
- **Settings:** sensitivity, intensity, speed, color mode (theme/rainbow/mono), quality, auto-cycle
- **Screens:** Gallery (`visualizer`), Fullscreen (`visualizer/fullscreen`)
- Bottom nav **Visuals** opens the gallery

## Player

- Immersive backdrop: live visualization under cover + transport
- Larger rounded cover (24dp)
- Fullscreen visualizer shortcut in the player toolbar
- Mini-player restyled with progress accent and glass surface

## Navigation / settings

- Routes: `settings/theme`, `visualizer`, `visualizer/fullscreen`
- Settings entries: Design & Theme, Visualizations

## Performance notes

- Shared spectrum buffer (32 bands), exponential smoothing
- Particle/plasma quality tiers reduce draw load on weak devices
- Visualizers pause when not composed
- Audio path unchanged (DSP Spectrum tap only)

## Not fully pixel-redesigned in this pass

Library grids, EQ curve chrome, Analysis charts, Assistant chat bubbles remain largely functional Material layouts; they inherit the new `SecretPlayerTheme` color scheme. Further per-screen polish can iterate on the same tokens.

## Files added / changed

**New**

- `ui/theme/SpTheme.kt`
- `ui/theme/ThemeSettingsScreen.kt`
- `ui/viz/VizEngine.kt`
- `ui/viz/VizCanvas.kt`
- `ui/viz/VisualizerScreens.kt`
- `docs/UI_REDESIGN_REPORT.md`

**Updated**

- `MainActivity.kt` (SecretPlayerTheme, prefs load, chrome hide on viz)
- `BottomBar.kt` (styled nav + mini player)
- `NavGraph.kt` (new routes)
- `SettingsScreens.kt` (entries)
- `PlayerScreen.kt` (immersive viz backdrop + fullscreen entry)

## Open points

- Dynamic cover palette extraction (hook `SpDynamicPalette.applyFromRgb` from cover decode)
- System bar immersive flags on fullscreen viz
- Optional OpenGL backend for ultra-high quality plasma
- Full EQ/Analysis/Assistant visual polish pass
- Device QA: CPU/RAM during fullscreen viz
