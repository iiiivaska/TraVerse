# TraVerse Design System (`packages/design-system`)

Autonomous, domain-neutral Layer-0 Design System SDK providing a single W3C DTCG Token Source of Truth (`147` Figma `01` variables, `rev-004`) compiled deterministically for **SwiftUI (`iOS 16.4+` / `macOS 13+`)**, **Jetpack Compose (`API 28+`)**, and the **Map/Fog JSON token bridge** (`generated/map-tokens.json`).

## Scope (Phase 1 — Token SSOT & Zero-Hardcode Gate)

- **Multi-File W3C DTCG Token SSOT (`tokens/`)**:
  - `primitives.json`: `37` private `Color/Primitives` (`porcelain`, `slate`, `amber`, `cobalt`, `emerald`, `vermilion`, `fog/*`, `privacy/*`).
  - `themes/atlas-light.json`, `themes/atlas-dark.json`, `themes/sunlight-hud.json`: `27 × 3 = 81` semantic tokens with `100%` key parity, strict primitive aliasing, opaque `SunlightHUD` enforcement (`alpha == 1.0`), and mathematical WCAG 2.1 contrast validation.
  - `metrics.json`: `18` layout, corner-radius, glove touch-target (`44 / 52 / 64pt`), and safe-area (`59 / 34 / 20pt`) tokens.
  - `typography.json`: `11` typography variables + `11` semantic text styles (`Oswald`, `JetBrains Mono` with tabular numerals and slashed zero, `Inter`).
  - `elevation.json`: `3` elevation styles + `surface.glass` platform recipes (`iOS 26` `.glassEffect`, `iOS 16.4–25` `.ultraThinMaterial`, `Reduce Transparency` / `SunlightHUD` opaque fallback).
  - `figma-sync-manifest.json`: `147`-entry Figma sync manifest (`figmaFileId: qUk9Mi2T6aDBg2O11pd6We`, `changelogRev: rev-004`).
- **Deterministic Codegen (`tools/generate_tokens.py`)**: pure Python 3.9+ stdlib script generating `tokens/tokens.json`, `generated/map-tokens.json`, `DesignTokens.swift`, and `DesignTokens.kt`, with `--check` CI drift detection.
- **AST Zero-Hardcode CI Gate (`tools/check_zero_hardcode.py` + `swiftlint.yml` / `detekt.yml`)**: lexical/structural analyzer banning hardcoded colors, raw font constructors, and non-zero layout literals outside `Generated/`.
- **Interactive Showcase (`examples/catalog-app/`)**: SwiftUI and Jetpack Compose catalog demonstrating live theme switching, glass/material/reduce-transparency recipes, RU/DE wrap stress, and Dynamic Type / `200%` font scaling.

## Quick Verification

```bash
python3 tools/generate_tokens.py --check
python3 tools/check_zero_hardcode.py .
swift test
```

## Documentation

- [API.md](./API.md) — Public SwiftUI, Jetpack Compose, Map/Fog bridge, and CLI reference.
- [CHANGELOG.md](./CHANGELOG.md) — Versioned SDK release history.
- [fixtures/PROVENANCE.md](./fixtures/PROVENANCE.md) — Synthetic-only fixture provenance.
- [THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md) — Font and specification attributions.
