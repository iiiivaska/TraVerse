# `apps/ios` — Thin Native SwiftUI Shell (Layer 4)

> **GATE `#29 Stage B [READY FOR DEV]`**: В этом каталоге **запрещено** создавать продакшн-экраны и SwiftUI-вьюшки до утверждения соответствующих секций `[READY FOR DEV]` на странице `03 · Готово к разработке` канонического файла Figma (`docs/design/README.md`).

## Архитектурная роль (`ADR-001` / `ADR-005`)

- **Минимальная ОС**: `iOS 16.4+` (нативный Liquid Glass `.glassEffect(_:in:)` под `@available(iOS 26.0, *)`, `.ultraThinMaterial` fallback на `16.4–25`).
- **Слой DAG (`L4 → {L3, L2, L0}`)**: тонкий Composition Root, потребляющий `packages/presentation-core` (через Touchlab SKIE `AsyncSequence`), `packages/storage`, `packages/platform-adapters`, `packages/map-fog-engine` и `packages/design-system`.
- **Единый нативный фреймворк**: линкует `TraVerseNativeCore.xcframework` ровно один раз (собирается из `apps/native-core` через `OBJECT`-библиотеки `ride-recording-core`, `offline-routing-core`, `map-fog-engine/fog-prep`).
