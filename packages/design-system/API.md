# API Reference (`TraVerseDesignSystem` / `com.traverse.designsystem`)

## SwiftUI (`TraVerseDesignSystem`, `iOS 16.4+` / `macOS 13+`)

### Theme, Tokens & Surface Primitives

| Symbol | Role |
| --- | --- |
| `TvThemeMode` | Theme enum: `.atlasLight`, `.atlasDark`, `.sunlightHud` (`requiresOpaqueSurfaces`). |
| `TvVisualPreset` | Visual theme preset enum: `.cube`, `.horizon`, `.vice` (`CUBE`, `HORIZON`, `VICE`). |
| `TvTheme` | Immutable 8-byte boxed theme bundle (`preset`, `mode`, `isDarkAppearance`, `colors`, `rawColors`, `metrics`, `typography`, `elevation`, `mapFog`) with `TvTheme.resolve(_:)` and `TvTheme.resolve(preset:mode:)`. |
| `@Environment(\.tvTheme)` / `.tvTheme(_:)` | SwiftUI environment injection for active theme. |
| `TvTextStyleToken` / `.tvTextStyle(_:)` | Dynamic Type typography including Typography 2.0 Sentence-case styles (`buttonLabel`, `sectionTitle`, `captionMetric`, `hudSpeedHero` 64pt, `hudManeuverDistance` 30pt) with `monospacedDigit()` and exact numeric `hudDynamicTypeMaxScale` clamping. |
| `TvGlassSurfaceRecipe` / `.tvSurfaceGlass(...)` | Resolves `iOS 26` `.glassEffect`, `iOS 16.4–25` `.ultraThinMaterial`, or strictly opaque backing when `SunlightHUD` or `Reduce Transparency` is active. |
| `TvMapFogTokens` | Typed map overlay colors (`fog`, `privacyZone`, `routeHighlight`, `plannedRoute`, `routeCasing`, `building`, `pinFill`, `pinInk`, `pinBorder`, `routeWidth`, `routeCasingWidth`, `routeSolid`) matching `generated/map-tokens.json`. |
| `TvIcon` / `TvIconView` | 46 native domain-neutral symbols backed by SF Symbols (iOS) and Material Symbols Rounded Vector Drawables (Android). |
| `TvMotion` / `TvHaptics` | 12 canonical Operate Mode spring/timing constants, haptic cues, and Reduce Motion `150ms` crossfade resolver. |
| `TvHoldActionButton` | Tactile `1.5 s` press-and-hold confirmation button with linear fill sweep, progressive haptic ticks, opaque `SunlightHUD` mode, and Reduce Motion / accessibility fallback. |
| `TvMapDetentSheet` | Interactive 3-detent (`Peek / Half / Full`) bottom sheet with vertical drag gesture, velocity-aware snapping, and synchronous map bottom-padding metrics. |

### Tier A Domain-Neutral Components (23 `Tv*` Components — 1:1 SwiftUI & Compose Parity)

| Section | SwiftUI / Compose Symbol | States / Variants |
| --- | --- | --- |
| **Controls (`TvControls`)** | `TvPrimaryButton` | `54pt` tactile CTA with right hardware badge; `Default \| Pressed \| Disabled \| Loading`. |
| ↳ | `TvSecondaryButton` | `48pt` matte outline button; `Default \| Disabled`. |
| ↳ | `TvRoundHudButton` | Glove-friendly circular HUD control; roles `Primary` (`64pt`) and `Secondary` (`52pt`). |
| ↳ | `TvPillSwitcher` | `>= 44pt` two-segment tactile switcher (`Left \| Right`). |
| ↳ | `TvTactileScrubber` | Interactive dotted precision scrubber slider with `>= 44pt` touch hit area and tabular value label. |
| ↳ | `TvInverseHeaderPill` | High-contrast inverse header capsule anchoring docks and telemetry panels. |
| ↳ | `TvLeaderRow` | Flexible hairline key-value row with `Default \| Cobalt \| Amber \| Red` accents and `tabular-nums`. |
| **Navigation & Cards (`TvNavigationAndCards`)** | `TvTopFloatingBar` | Top floating chip + `48pt` action buttons with `20pt` side safe-area margins and opaque `SunlightHUD` enforcement. |
| ↳ | `TvTactileDock` | `24pt` top-radius tactile bottom dock with grab handle, strictly opaque under `SunlightHUD` and Reduce Transparency. |
| ↳ | `TvMediaSummaryCard` | Preview card with generic media slot, optional tag, metadata strip, and `Ready \| Downloading` status accent. |
| ↳ | `TvProfileSummaryCard` | Entity/profile summary card with inverse total badge and `1..N` tokenized metric/progress tiles. |
| ↳ | `TvDownloadRowCard` | Offline package row with `Default \| Downloading \| OfflineError \| Installed` states and progress bar. |
| ↳ | `TvSelectableTierCard` | Selectable plan/tier card (`isSelected`, radio indicator, optional `Highlighted \| Subtle \| Accent` badge). |
| **Map Overlays & HUD (`TvHudAndOverlays`)** | `TvManeuverBanner` | High-contrast (`>12:1`) handlebar maneuver banner with clamped `Display/HUDManeuver` typography. |
| ↳ | `TvMetricCell` | Glanceable `tabular-nums` telemetry cell (`Primary \| Cobalt \| Red`) with clamped HUD Dynamic Type. |
| ↳ | `TvStatusChip` | Floating status pill (`Active \| Paused \| SignalLost`) with status dot and high-contrast border. |
| ↳ | `TvOverlayBadge` | Floating status & attribution strip with opaque `SunlightHUD` / Reduce Transparency enforcement. |
| ↳ | `TvWarningActionCard` | High-contrast warning card with two adaptive equal-width action buttons (`>= 44pt`). |
| **States (`TvStateComponents`)** | `TvStatusBanner` | Calm offline/status banner (`Amber \| Info \| Success`). |
| ↳ | `TvAlertBanner` | High-contrast signal/alert banner with leading icon box and `2pt` border. |
| ↳ | `TvEmptyStateCard` | Empty-state card with eyebrow, title, description, and dual CTA buttons (`>= 44pt`). |
| ↳ | `TvToast` | Multi-line inline notification toast (`Error \| Success \| Info`, `minHeight >= 44pt`). |
| ↳ | `TvLoadingSkeleton` | Matte placeholder skeleton with automatic static fallback under Reduce Motion and `SunlightHUD`. |

## Jetpack Compose (`com.traverse.designsystem`, `API 28+`)

| Symbol | Role |
| --- | --- |
| `TvThemeMode` | Theme enum: `AtlasLight`, `AtlasDark`, `SunlightHud`. |
| `TvTheme` (`@Immutable`) | Theme data holder (`colors`, `metrics`, `typography`, `elevation`, `mapFog`) with `TvTheme.resolve(mode)`. |
| `LocalTvTheme` | `staticCompositionLocalOf { TvTheme.AtlasLight }` for zero-allocation Compose reads. |
| `TvThemeProvider(mode, fontFamilies) { ... }` | Provides `LocalTvTheme` (with `TvFontFamilies.DeviceDefaults` or host `R.font.*`-backed `TvFontFamilies`) and synchronized Material 3 `ColorScheme`. |
| `TvSurfaceContainer(...)` | Tokenized surface container enforcing strictly opaque backing for `SunlightHud` and `reduceTransparency = true`. |
| `TvTypographyTokens` / `TvFontFamilies` | `sp` styles backed by `DeviceFontFamilyName("Oswald" / "JetBrains Mono" / "Inter")` (or injected `R.font.*` `TvFontFamilies`), `PlatformTextStyle(includeFontPadding = false)`, `LineHeightStyle`, OpenType `"tnum, zero"`, and `resolvedForFontScale(currentFontScale)` numeric HUD cap. |
| `com.traverse.designsystem.components.*` | Full 1:1 Compose implementation of all 23 Tier A `Tv*` components listed above. |

## Map/Fog JSON Token Bridge (`generated/map-tokens.json`)

Exports per-theme `fog`, `privacyZone`, `routeHighlight`, and `corridorStroke` colors (`hex`, `hexRgb`, `r`, `g`, `b`, `alpha`, `rgbaArray`) for consumption by map rendering engines and offline vector styles.

## CLI Tools (`tools/`)

- `python3 tools/generate_tokens.py [--root <dir>] [--check] [--verbose]` — Validates all `147` tokens, theme parity, alias resolution, `SunlightHUD` opacity, and WCAG 2.1 contrast ratios; emits or verifies generated artifacts.
- `python3 tools/check_zero_hardcode.py [--json] <path...>` — Lexical/AST-level zero-hardcode gate for Swift and Kotlin UI files outside `Generated/`.
