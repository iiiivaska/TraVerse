# TraVerse (`traverse.bike`)

[![Security & Secret Scan](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml)
[![PR Hygiene & Harness Checks](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml)
[![CI Enforcement Gates](https://github.com/iiiivaska/TraVerse/actions/workflows/ci-gates.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/ci-gates.yml)
[![KMP Domain Core & Storage CI](https://github.com/iiiivaska/TraVerse/actions/workflows/kmp-domain-storage.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/kmp-domain-storage.yml)

> **Глобальное offline-first / local-first мобильное приложение для велоисследований (iOS + Android)** *(витринное имя в сторах — `TraVerse: Cycling Atlas`)*. Превращает окрестности вокруг дома в личный вело-атлас с **Туманом войны (`Fog of War`)**, сеткой уличных гексов (**H3 Res 10**), квестами-маршрутами (**`Quest`**), **100% on-device велороутингом `Valhalla`**, надёжной записью GPS (`1Hz WAL`), велогаражом и легальным 100% локальным импортом поездок.
>
> *Примечание: этот файл — краткая обзорная витрина для людей, а **не источник правды**. При любых решениях и разработке ориентируйся на исходный код, тесты, конфиги сборки/CI и канонические артефакты ниже; живой статус задач и этапов ведётся в [GitHub Issues](https://github.com/iiiivaska/TraVerse/issues) и [Milestones](https://github.com/iiiivaska/TraVerse/milestones).*

---

## Продуктовые столпы (`v1.0` Local-First Solo MVP)

| Столп | Суть |
| --- | --- |
| **Туман войны, гексы и квесты** | Мягкий коридор раскрытия вдоль трека + прогресс и `Quest`-маршруты по уличной сетке **H3 Res 10** (`~152 м`), без токсичных стриков и гонки за секундами. |
| **Офлайн-запись GPS и On-Device `Valhalla`** | 1Hz WAL-запись треков, сегментный DEM-античит (e-bike safe) и 100% локальный C++ велороутинг внутри `Region Pack` (Cloudflare R2, `$0` egress). |
| **Приватность и локальный импорт** | Нативная запись + 1-тап чтение **Apple HealthKit** (изолированная `hk.sqlite` по Apple 5.1.3) + Share Sheet `.fit`/`.gpx`/`.tcx` + локальный потоковый Bulk ZIP (clean-room C++20 парсер, без Strava API v3 OAuth) + `Privacy Zone` и ручной `.zip` бэкап Атласа. |
| **Велогараж и швы на Post-MVP** | Учёт велосипедов и пробега (`Bike Garage`) + заложенные с дня 1 локальные швы (`UUIDv7`, `provenance`, `Privacy Zone`) для друзей, групповых заездов и облачного синка. |

---

## Модульная архитектура монорепо

Утверждённый стек (`v1.0`, подробности и матрица трассировки — в [`docs/adr/README.md`](docs/adr/README.md)): **Kotlin Multiplatform** + нативный **SwiftUI** (`iOS 16.4+`) / **Jetpack Compose** (`Android API 28+`) + **4 автономных Split-Push Layer-0 SDK** + единый нативный бинарник `TraVerseNativeCore` + `RevenueCat`.

Детальная документация, публичные API и журналы изменений каждого модуля живут **рядом с его кодом**:

| Слой | Модуль | Назначение |
| --- | --- | --- |
| **L4 · Apps** | [`apps/ios`](apps/ios/README.md) | Тонкая нативная SwiftUI-оболочка (`iOS 16.4+`, гейт Figma `[READY FOR DEV]`). |
| **L4 · Apps** | [`apps/android`](apps/android/README.md) | Тонкая нативная Jetpack Compose-оболочка (`Android API 28+`, гейт Figma `[READY FOR DEV]`). |
| **L4 · Native** | [`apps/native-core`](apps/native-core) | Единый бинарник `TraVerseNativeCore` (CMake `OBJECT`-линковка C++20 SDK, 16 KB ELF alignment). |
| **L3 · KMP** | [`packages/presentation-core`](packages/presentation-core) | Общие ViewModels и `StateFlow` (Touchlab SKIE). |
| **L2 · KMP** | [`packages/storage`](packages/storage) | SQLDelight Dual-DB (`main.sqlite` + `hk.sqlite` + перестраиваемый `unlocked_hex_cache`) и `.zip` бэкап. |
| **L2 · KMP** | [`packages/platform-adapters`](packages/platform-adapters) | Платформенные адаптеры сервисов iOS / Android. |
| **L1 · KMP** | [`packages/domain-core`](packages/domain-core) | Чистая доменная логика: модели, `UUIDv7`, дедупликация, `PrivacyZonePolicy`, `EntitlementEngine`. |
| **L0 · SDK** | [`packages/map-fog-engine`](packages/map-fog-engine/README.md) | `B1-split`: C++20 `fog-prep` + `MapLibre Native` Metal (iOS) / изолированный GLESv3 `android-sdk-opengl:13.8.0`. |
| **L0 · SDK** | [`packages/offline-routing-core`](packages/offline-routing-core/README.md) | C++20 `Valhalla` (16 MB pthread actor) + multi-pack POSIX `ustar` tar assembler (`0 SIGBUS`). |
| **L0 · SDK** | [`packages/ride-recording-core`](packages/ride-recording-core/README.md) | C++20 1Hz WAL (`N-1`), DEM-античит, clean-room FIT/GPX/TCX/ZIP, H3 v4 `cellset` и `circle clip`. |
| **L0 · SDK** | [`packages/design-system`](packages/design-system/README.md) | W3C DTCG Token SSOT из Figma `01`, кодоген SwiftUI / Compose / `map-tokens.json`, AST zero-hardcode gate. |
| **Pipelines** | [`pipelines/region-pack-builder`](pipelines/region-pack-builder/README.md) | Офлайн-сборка версионированных `Region Pack` (`.pmtiles` + `Valhalla tiles.tar` + `hex_index`). |
| **Tests** | [`tests/integration-e2e`](tests/integration-e2e) | Gate 4 и сквозные не-UI E2E-тесты (`:tests:integration-e2e`: `L0 JNI → L1 → L2 → L3`). |

Корневые конфиги сборки: [`CMakeLists.txt`](CMakeLists.txt), [`settings.gradle.kts`](settings.gradle.kts), [`build.gradle.kts`](build.gradle.kts).

---

## Точки входа и источники правды

| Область | Канонический индекс |
| --- | --- |
| **Продукт и PRD** | [`PRODUCT.md`](PRODUCT.md) · [`docs/product/00-product-spec.md`](docs/product/00-product-spec.md) · [`docs/product/README.md`](docs/product/README.md) |
| **Доменный словарь** | [`CONTEXT.md`](CONTEXT.md) |
| **Архитектура (ADRs)** | [`docs/adr/README.md`](docs/adr/README.md) |
| **Дизайн-система и Figma** | [`docs/design/README.md`](docs/design/README.md) · [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md) · [Файл `TraVerse` в Figma](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse) |
| **Исследования (рынок / тех)** | [`docs/research/market/README.md`](docs/research/market/README.md) · [`docs/research/tech/README.md`](docs/research/tech/README.md) |
| **Агентский харнес и процессы** | [`AGENTS.md`](AGENTS.md) · [`docs/agents/orchestration.md`](docs/agents/orchestration.md) · [`docs/agents/delivery-workflow.md`](docs/agents/delivery-workflow.md) · [`docs/agents/review-guidelines.md`](docs/agents/review-guidelines.md) · [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md) · [`docs/agents/toolbox.md`](docs/agents/toolbox.md) |
| **Контрибуция, безопасность, релизы** | [`CONTRIBUTING.md`](CONTRIBUTING.md) · [`SECURITY.md`](SECURITY.md) · [`CHANGELOG.md`](CHANGELOG.md) |

---

## Быстрый старт

```bash
# 1. Клонирование и активация локальных Git-хуков (защищает основной чекаут и все Orca worktree)
git clone https://github.com/iiiivaska/TraVerse.git
cd TraVerse
./scripts/setup-hooks.sh

# 2. Базовые локальные проверки (секреты, ссылки/модули README, архитектурный DAG)
python3 scripts/check-secrets.py --all
python3 scripts/check-readme-sync.py --check-structure
python3 scripts/check-dag-and-boundaries.py

# 3. Сборка и тесты нативного C++20 ядра (TraVerseNativeCore)
cmake -S . -B build -DTRAVERSE_UNIFIED_BUILD=ON -DTRAVERSE_BUILD_TESTS=ON
cmake --build build --parallel
ctest --test-dir build --output-on-failure

# 4. Тесты KMP-модулей (L1 domain-core + L2 storage)
gradle :packages:domain-core:jvmTest :packages:storage:jvmTest
```

Рекомендуется установить локальный `gitleaks` (`brew install gitleaks` — подхватывается `.githooks/pre-commit`). Локальные секреты хранятся только в gitignored `.env` (шаблон — [`.env.example`](.env.example)), см. [`SECURITY.md`](SECURITY.md).

---

## Мульти-агентный харнес

Единый кросс-агентный контракт работает одинаково для **Antigravity (Gemini)**, **Claude Code**, **OpenAI Codex**, **Gemini CLI**, **Cursor** и **Orca**:

- **Инструкции и скиллы**: [`AGENTS.md`](AGENTS.md) (`CLAUDE.md` и `GEMINI.md` — симлинки) и проектные скиллы в `.agents/skills/` (симлинки в `.claude/skills/` и `.gemini/skills/`).
- **Кросс-агентные хуки**: защита от утечек секретов, запрет прямого `git push` в `origin/main`, pre-PR проверка модулей/ссылок `README.md` и жёсткий `AI Code Review Gate` (Antigravity) перед `gh pr merge` (`.agents/hooks/secret-guard.py`), автосинк с `origin/main` при старте сессии (`.agents/hooks/session-sync.py`) и контроль контекста оркестратора (`.agents/hooks/context-watch.py`).
- **Доставка только через PR**: изменения в GitHub `main` идут через короткоживущие ветки, Pull Request, CI-проверки, ревью **Antigravity AI Code Review** (`Claude Opus 5.5` / `Gemini 4 Neon`) и **Squash & Merge** — см. [`CONTRIBUTING.md`](CONTRIBUTING.md) и [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md).
