# Fixture Provenance (`packages/design-system`)

This SDK contains **zero** real user data, **zero** GPS tracks, **zero** PII, and **zero** binary media assets.

## Synthetic & Neutral Test Inputs

| Asset / Scope | Origin | Privacy / Legal Verification |
| --- | --- | --- |
| `tokens/*.json` | W3C DTCG Token SSOT synced from Figma `01` (`qUk9Mi2T6aDBg2O11pd6We`, `rev-004`) | Pure color hex codes, layout dimensions, font names, and elevation numbers; zero PII or secrets. |
| `generated/map-tokens.json` | Deterministically generated from `tokens/` by `tools/generate_tokens.py` | Pure RGBA overlay tint values for map fog and privacy mask styling; zero geographic coordinates. |
| `examples/catalog-app/` strings | Synthetic RU/DE localization wrap specimens (`150 M`, `018 H3`, `14.20 KM`, `38:04`) | Domain-neutral telemetry and UI wrap test copy; zero personal locations or user identifiers. |
