# `apps/ios` — Thin Native SwiftUI Shell (Layer 4)

Тонкий нативный iOS-слой (`iOS 16.4+`) из двух SwiftPM-таргетов:

- **`TraVerseAppCore`** — не-UI Composition Root (`TraVerseAppGraph`, порты локации/HealthKit/RevenueCat/Observability, `DlopenNativeCoreBridge`, адаптеры SKIE `Kmp*Adapter`).
- **`TraVerseAppUI`** — тонкий SwiftUI UI для всех 5 утверждённых флоу / 19 экранов (`rev-006`, Figma `[READY FOR DEV]` на `03 · Готово к разработке`), построенный строго на токенах `TvTheme` и 23 `Tv*` компонентах из `packages/design-system` (Gate 6: 0 хардкода) с `.glassEffect()` на iOS 26, `.ultraThinMaterial` на iOS 16.4–25 и строго непрозрачным `SunlightHUD`.

## Архитектурная роль (`ADR-001` / `ADR-005` / `ADR-006`)

- **Слой DAG (`L4 → {L3, L2, L0}`)**: потребляет `packages/presentation-core` (через Touchlab SKIE `AsyncSequence`), `packages/design-system`, `packages/storage`, `packages/platform-adapters` и `packages/map-fog-engine`.
- **Единый нативный фреймворк**: линкует `TraVerseNativeCore.xcframework` ровно один раз (собирается из `apps/native-core` через `OBJECT`-библиотеки `ride-recording-core`, `offline-routing-core`, `map-fog-engine/fog-prep`).

## Живой Атлас в iOS Simulator

На Apple Silicon нужны Xcode с iOS Simulator, CMake, XcodeGen, Gradle 8.13 с JDK 21 и настроенным Android SDK для конфигурации KMP-монорепозитория, а также заголовки Boost (Homebrew или переменная `BOOST_HEADERS`). Из корня репозитория запустите `apps/ios/SimulatorHost/run.sh /путь/к/ru-mow-moscow-center`. Второй аргумент задаёт UDID симулятора, третий — экран, например `Map/Home/Dark`. При первой сборке скрипт получает Valhalla Mobile 0.6.6 и базу часовых поясов. Локальный Region Pack остаётся в контейнере приложения. Для нестандартного пути к Gradle задайте `GRADLE`. Приложение вычисляет велосипедный маршрут через C11 Valhalla и H3 Res 10 на симуляторе.
