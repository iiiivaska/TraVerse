# Changelog

All notable changes to `TraVerseDesignSystem` (`packages/design-system`) are documented in this file.

## [0.1.0] - 2026-12-07

### Added
- Multi-file W3C DTCG Token SSOT (`tokens/`) covering all `147` Figma `01` variables (`rev-004`), `11` text styles, `3` elevation effect styles, `surface.glass` recipes, and `figma-sync-manifest.json`.
- Deterministic Python 3.9+ stdlib token validator and code generator (`tools/generate_tokens.py`) with 3-theme key parity checks, `SunlightHUD` strict opacity enforcement, mathematical WCAG 2.1 contrast verification, and `--check` CI drift mode.
- Generated SwiftUI (`DesignTokens.swift`), Jetpack Compose (`DesignTokens.kt`), compiled bundle (`tokens.json`), and Map/Fog bridge (`generated/map-tokens.json`).
- Lexical/AST Zero-Hardcode CI Gate (`tools/check_zero_hardcode.py`) plus synchronized `tools/swiftlint.yml` and `tools/detekt.yml`.
- Standalone SwiftPM (`Package.swift`) and Gradle (`settings.gradle.kts`, `build.gradle.kts`) manifests and interactive Phase 1 showcase (`examples/catalog-app/`).
