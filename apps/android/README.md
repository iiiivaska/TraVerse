# `apps/android` — Thin Native Jetpack Compose Shell (Layer 4)

> **GATE `#29 Stage B [READY FOR DEV]`**: В этом каталоге **запрещено** создавать продакшн-экраны и Jetpack Compose UI-вьюшки до утверждения соответствующих секций `[READY FOR DEV]` на странице `03 · Готово к разработке` канонического файла Figma (`docs/design/README.md`).

## Архитектурная роль (`ADR-001` / `ADR-005`)

- **Минимальная ОС**: `Android API 28+` (Android 9+).
- **Нативная линковкa (`-Ptraverse.unifiedNative=true`)**: единый `libtraverse_native_core.so` (`apps/native-core`) + изолированный `libtraverse_mapfog_gl.so` (`packages/map-fog-engine/android` на NDK r28 `c++_static` + `org.maplibre.gl:android-sdk-opengl:13.8.0`). Все 64-битные `.so` обязаны проходить `scripts/check-elf-16kb.py` (`PT_LOAD p_align >= 0x4000`).
