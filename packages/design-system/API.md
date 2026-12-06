# API Reference (`TraVerseDesignSystem` / `com.traverse.designsystem`)

## SwiftUI (`TraVerseDesignSystem`, `iOS 16.4+` / `macOS 13+`)

| Symbol | Role |
| --- | --- |
| `TvThemeMode` | Theme enum: `.atlasLight`, `.atlasDark`, `.sunlightHud` (`requiresOpaqueSurfaces`). |
| `TvTheme` | Immutable theme bundle (`colors`, `rawColors`, `metrics`, `typography`, `elevation`, `mapFog`) with static presets and `TvTheme.resolve(_:)`. |
| `@Environment(\.tvTheme)` / `.tvTheme(_:)` | SwiftUI environment injection for active theme. |
| `TvTextStyleToken` / `.tvTextStyle(_:)` | Dynamic Type `Font.custom(_:size:relativeTo:)` with `monospacedDigit()` and exact numeric `hudDynamicTypeMaxScale` clamping via `effectiveFontSize(for:)` / `font(for:)` on handlebar HUD styles. |
| `TvGlassSurfaceRecipe` / `.tvSurfaceGlass(...)` | Resolves `iOS 26` `.glassEffect`, `iOS 16.4–25` `.ultraThinMaterial`, or strictly opaque backing when `SunlightHUD` or `Reduce Transparency` is active. |
| `TvMapFogTokens` | Typed map overlay colors (`fog`, `privacyZone`, `routeHighlight`, `corridorStroke`) matching `generated/map-tokens.json`. |

## Jetpack Compose (`com.traverse.designsystem`, `API 28+`)

| Symbol | Role |
| --- | --- |
| `TvThemeMode` | Theme enum: `AtlasLight`, `AtlasDark`, `SunlightHud`. |
| `TvTheme` (`@Immutable`) | Theme data holder (`colors`, `metrics`, `typography`, `elevation`, `mapFog`) with `TvTheme.resolve(mode)`. |
| `LocalTvTheme` | `staticCompositionLocalOf { TvTheme.AtlasLight }` for zero-allocation Compose reads. |
| `TvThemeProvider(mode, fontFamilies) { ... }` | Provides `LocalTvTheme` (with `TvFontFamilies.DeviceDefaults` or host `R.font.*`-backed `TvFontFamilies`) and synchronized Material 3 `ColorScheme`. |
| `TvSurfaceContainer(...)` | Tokenized surface container enforcing strictly opaque backing for `SunlightHud` and `reduceTransparency = true`. |
| `TvTypographyTokens` / `TvFontFamilies` | `sp` styles backed by `DeviceFontFamilyName("Oswald" / "JetBrains Mono" / "Inter")` (or injected `R.font.*` `TvFontFamilies`), `PlatformTextStyle(includeFontPadding = false)`, `LineHeightStyle`, OpenType `"tnum, zero"`, and `resolvedForFontScale(currentFontScale)` numeric HUD cap. |

## Map/Fog JSON Token Bridge (`generated/map-tokens.json`)

Exports per-theme `fog`, `privacyZone`, `routeHighlight`, and `corridorStroke` colors (`hex`, `hexRgb`, `r`, `g`, `b`, `alpha`, `rgbaArray`) for consumption by map rendering engines and offline vector styles.

## CLI Tools (`tools/`)

- `python3 tools/generate_tokens.py [--root <dir>] [--check] [--verbose]` — Validates all `147` tokens, theme parity, alias resolution, `SunlightHUD` opacity, and WCAG 2.1 contrast ratios; emits or verifies generated artifacts.
- `python3 tools/check_zero_hardcode.py [--json] <path...>` — Lexical/AST-level zero-hardcode gate for Swift and Kotlin UI files outside `Generated/`.
