# TraVerse Design System Catalog Showcase (Phase 1)

Standalone interactive showcase verifying the 147-variable Token SSOT (`rev-004`) across SwiftUI (`iOS 16.4+` / `macOS 13+`) and Jetpack Compose (`API 28+`):

- **Instant Theme Switching**: `AtlasLight` (`Porcelain Light`), `AtlasDark` (`Graphite Dark`), and `SunlightHUD` (strictly opaque high-contrast surfaces).
- **Surface Glass & Accessibility Toggle**: `iOS 26 Glass` (`.glassEffect`), `iOS 16.4 Material` (`.ultraThinMaterial`), and `Reduce Transparency` opaque fallback — automatically forced opaque in `SunlightHUD`.
- **Typography & Localization Stress**: `Oswald Bold`, `JetBrains Mono` (`tabular-nums` + slashed zeros), and `Inter` with RU/DE long-string wrap checks and Dynamic Type / `200%` font scale presets (with upper cap on handlebar HUD numerals).
- **Zero-Hardcode Verified**: 100% of colors, typography, spacing, radii, and touch targets (`44/52/64pt`, safe areas `59/34/20pt`) come exclusively from `TvTheme`.

## Running SwiftUI Showcase Tests

```bash
cd packages/design-system
swift test
```

## Importing in Host Previews

- **SwiftUI**: import `TraVerseDesignSystemCatalog` and render `TvDesignSystemCatalogView()`.
- **Jetpack Compose**: include `:catalog-app` and render `TvDesignSystemCatalogScreen()`.
