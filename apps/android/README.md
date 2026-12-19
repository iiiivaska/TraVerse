# `apps/android` — Native Jetpack Compose Shell (Layer 4)

Тонкая нативная Android-оболочка TraVerse на **Jetpack Compose** и токенах **Design System** (`packages/design-system/android`), поверх общего KMP-ядра (`L1`–`L3`) и Layer-0 SDK (`ADR-001`, `ADR-005`).

## Архитектурная роль (`ADR-001` / `ADR-005`)

- **Минимальная ОС**: `Android API 28+` (Android 9+).
- **Граф зависимостей (`TraVerseAppGraph`)**: объединяет 7 KMP ViewModel (`L3`), физически изолированные SQLite БД (`main.sqlite`, `hk.sqlite`, `unlocked_hexes.sqlite`), персистентные локальные настройки (`AndroidLocalPreferences`: `riderId` с атомарным зеркалом `files/storage/rider_profile_v1.json`, `onboardingCompleted`, `activeRegionPackId`), атомарное хранилище износа цепи/колодок (`AndroidFileMaintenanceStore` в `files/storage/garage_maintenance_v1.json` со знаковыми смещениями), координатор автозагрузки Region Pack (`RegionPackInstallCoordinator` с байтовым прогрессом, записью в `region_packs` и `RegionPackHexIndexPort` поверх `RegionPackDemProvider`), живые квесты Valhalla + DEM (`QuestRouteMetricsCalculator`) и экспорт `.gpx` через `FileProvider`, биллинг `RevenueCat` и EU Observability (`ADR-006`).
- **Карта и Fog of War (`TraVerseLiveMapLibreHost`)**: реактивный `LiveMapHost` на `org.maplibre.gl:android-sdk-opengl:13.8.0` + `PMTiles`, включённая ODbL-атрибуция (`isAttributionEnabled = true`, `ADR-002 §5.1`), permission-gated `LocationComponent` (активация строго после выдачи разрешения) и `recenter` камеры.
- **Нативная линковка (`-Ptraverse.unifiedNative=true`)**: единый `libtraverse_native_core.so` (`apps/native-core`, static Valhalla 3.9.3) + изолированный `libtraverse_mapfog_gl.so` (`packages/map-fog-engine/android` на NDK r28 `c++_static`). Все 64-битные `.so` обязаны проходить `scripts/check-elf-16kb.py` (`PT_LOAD p_align >= 0x4000`).

## Проверки

```bash
gradle :apps:android:testDebugUnitTest :apps:android:assembleDebug --no-daemon
python3 packages/design-system/tools/check_zero_hardcode.py apps/android
```
