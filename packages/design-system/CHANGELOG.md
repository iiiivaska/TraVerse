# Changelog

All notable changes to `TraVerseDesignSystem` (`packages/design-system`) are documented in this file.

## [1.0.0] - 2026-12-09

- Stabilized the `v1.0.0` cross-platform design-system contract: `147` Figma-backed W3C DTCG tokens across 3 themes (`AtlasLight`, `AtlasDark`, `SunlightHUD`) and `23` domain-neutral `Tv*` components with 1:1 SwiftUI (`iOS 16.4+` / `macOS 13+`) and Jetpack Compose (`Material 3`, `API 28+`) parity.
- Updated `examples/catalog-app/` (iOS + Android) header pill version label to `V1.0.0`.
- Promoted `TraVerseDesignSystem` / `com.traverse.designsystem` to stable `v1.0.0` for Split-Push release.

## [0.2.1] - 2026-12-08

- Aligned Android Gradle Plugin 8.8.2 and Kotlin/Compose plugins 2.1.20 with the consuming Android build.

## [0.2.0] - 2026-12-07

### Added
- Full Phase 2 Tier A library of **23 domain-neutral `Tv*` components** with 1:1 SwiftUI (`iOS 16.4+` / `macOS 13+` / `iOS 26 .glassEffect`) and Jetpack Compose (`Material 3`, `API 28+`) parity across 4 modules:
  - Controls: `TvPrimaryButton`, `TvSecondaryButton`, `TvRoundHudButton`, `TvPillSwitcher`, `TvTactileScrubber`, `TvInverseHeaderPill`, `TvLeaderRow`.
  - Navigation & Cards: `TvTopFloatingBar`, `TvTactileDock`, `TvMediaSummaryCard`, `TvProfileSummaryCard`, `TvDownloadRowCard`, `TvSelectableTierCard`.
  - Map Overlays & HUD: `TvManeuverBanner`, `TvMetricCell`, `TvStatusChip`, `TvOverlayBadge`, `TvWarningActionCard`.
  - States: `TvStatusBanner`, `TvAlertBanner`, `TvEmptyStateCard`, `TvToast`, `TvLoadingSkeleton`.
- Shared tokenized vector iconography (`TvIcon` / `TvIconView`) with zero third-party icon pack overhead and zero hardcoded colors or dimensions.
- Expanded interactive `examples/catalog-app/` (SwiftUI + Compose) showcasing all 23 components across `AtlasLight`, `AtlasDark`, `SunlightHUD`, `Reduce Transparency`, `RU/DE` long-string stress, and `200%` Dynamic Type / `fontScale`.
- SwiftUI component unit tests + opt-in `ImageRenderer` PNG snapshot harness (`DesignSystemComponentTests.swift`) and Android Compose JVM unit tests (`DesignSystemComponentsUnitTest.kt`).
- Android Compose `assembleDebug` + `testDebugUnitTest` CI job in `.github/workflows/ci.yml` and updated `consumer-rules.pro` R8 keep rules for `com.traverse.designsystem.components.**`.

## [0.1.0] - 2026-12-07

### Added
- Multi-file W3C DTCG Token SSOT (`tokens/`) covering all `147` Figma `01` variables (`rev-004`), `11` text styles, `3` elevation effect styles, `surface.glass` recipes, and `figma-sync-manifest.json`.
- Deterministic Python 3.9+ stdlib token validator and code generator (`tools/generate_tokens.py`) with 3-theme key parity checks, `SunlightHUD` strict opacity enforcement, mathematical WCAG 2.1 contrast verification, and `--check` CI drift mode.
- Generated SwiftUI (`DesignTokens.swift`), Jetpack Compose (`DesignTokens.kt`), compiled bundle (`tokens.json`), and Map/Fog bridge (`generated/map-tokens.json`).
- Lexical/AST Zero-Hardcode CI Gate (`tools/check_zero_hardcode.py`) plus synchronized `tools/swiftlint.yml` and `tools/detekt.yml`.
- Standalone SwiftPM (`Package.swift`) and Gradle (`settings.gradle.kts`, `build.gradle.kts`) manifests and interactive Phase 1 showcase (`examples/catalog-app/`).
