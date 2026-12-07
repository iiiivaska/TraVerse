# TraVerse (`traverse.bike`)

[![Security & Secret Scan](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml)
[![PR Hygiene & Harness Checks](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml)
[![CI Enforcement Gates](https://github.com/iiiivaska/TraVerse/actions/workflows/ci-gates.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/ci-gates.yml)
[![KMP Domain Core & Storage CI](https://github.com/iiiivaska/TraVerse/actions/workflows/kmp-domain-storage.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/kmp-domain-storage.yml)

> **Глобальное offline-first / local-first мобильное приложение для велоисследований (iOS + Android)** *(витринное имя в сторах — `TraVerse: Cycling Atlas`)*. Превращает реальный мир вокруг дома в личный вело-атлас с **Туманом войны (`Fog of War`)**, сеткой уличных гексов (**H3 Res 10**), квестами-маршрутами (**`Quest`**) в нераскрытый туман, **100% on-device велороутингом `Valhalla`**, надёжной записью GPS (`1Hz WAL`), велогаражом и легальным 100% локальным импортом истории поездок.

---

## Продуктовые столпы (`v1.0` Ultra-Lean Local-First MVP)

| Столп | Что даёт райдеру |
| --- | --- |
| **Туман войны, гексы и квесты** | Карта скрыта туманом; треки рассеивают его мягким коридором и открывают уличные гексы **H3 Res 10** (`~152 м`), а `Quest`-маршруты ведут в неизведанные зоны рядом с домом без токсичных стриков и гонки за секундами. |
| **Офлайн-запись GPS и On-Device `Valhalla`** | 1Hz append-only WAL-запись треков, сегментный античит с учётом рельефа (e-bike safe) и 100% локальный C++ велороутинг `Valhalla` внутри скачиваемых `Region Pack` (Cloudflare R2, `$0` egress). |
| **Приватность и локальный импорт** | Нативная запись + 1-тап чтение **Apple HealthKit** (изолированная `hk.sqlite` по Apple 5.1.3) + Share Sheet `.fit`/`.gpx`/`.tcx` + локальный потоковый Bulk ZIP (clean-room C++20 парсер без Garmin SDK и без Strava API v3 OAuth) + `Privacy Zone` и ручной `.zip` бэкап Атласа. |
| **Велогараж (`Bike Garage`)** | Учёт велосипедов, автовыбор велопрофиля `Valhalla` и пробега (`v1.0`), напоминания ТО (`v1.1`). |
| **Швы на Post-MVP с дня 1** | `UUIDv7`, `Ride.provenance`, `Hex.provenance_bitmask` и `Privacy Zone` заложены в локальную модель данных для последующего выхода в социальное сравнение с друзьями, групповые заезды и облачный синк. |

См. [`PRODUCT.md`](PRODUCT.md), финальный PRD [`docs/product/00-product-spec.md`](docs/product/00-product-spec.md) и канонический глоссарий [`CONTEXT.md`](CONTEXT.md).

---

## Зафиксированная архитектура `v1.0` (`ADR-001`–`ADR-005`)

Архитектурный стек утверждён и прошёл ревью **Dual-Model Architecture Advisory Council** (Claude Opus 5.5 + ChatGPT Astra 6.2), см. индекс [`docs/adr/README.md`](docs/adr/README.md):

- **Общая бизнес-логика и хранение**: **Kotlin Multiplatform** — [`packages/domain-core`](packages/domain-core) (L1), [`packages/storage`](packages/storage) (L2, SQLDelight Dual-DB `main.sqlite` + `hk.sqlite` + `unlocked_hex_cache`), [`packages/platform-adapters`](packages/platform-adapters) и [`packages/presentation-core`](packages/presentation-core) (L3, ViewModels + `StateFlow` через SKIE).
- **Нативный UI (L4)**: тонкие оболочки **SwiftUI** ([`apps/ios`](apps/ios/README.md), `iOS 16.4+`, Liquid Glass на `iOS 26+`) и **Jetpack Compose** ([`apps/android`](apps/android/README.md), `Android API 28+`).
- **4 автономных Split-Push Layer-0 SDK (`ADR-005`)**:
  - [`packages/map-fog-engine`](packages/map-fog-engine/README.md) — `B1-split`: C++20/C11 `fog-prep` (CPU-каллинг 40K/500K) + `MapLibre Native` Metal (iOS) / изолированный GLESv3 `libtraverse_mapfog_gl.so` на `android-sdk-opengl:13.8.0` (`#34`).
  - [`packages/offline-routing-core`](packages/offline-routing-core/README.md) — C++20/C11 `Valhalla` (16 MB pthread actor) + `#35` multi-pack POSIX `ustar` tar assembler с `active_version` swap и `0 SIGBUS`.
  - [`packages/ride-recording-core`](packages/ride-recording-core/README.md) — C++20/C11 1Hz `fsync` binary WAL (`N-1` + `flock`), DEM-античит, clean-room парсер FIT/GPX/TCX/streaming ZIP (RFC 1951 + `libFuzzer`/`ASan`), delta-varint `cellset` и сферический `circle clip`.
  - [`packages/design-system`](packages/design-system/README.md) — W3C DTCG Token SSOT (`147` переменных Figma `01`), детерминированный кодоген SwiftUI / Compose / `map-tokens.json`, AST zero-hardcode Gate 6 и `catalog-app`.
- **Единый нативный бинарник приложения**: [`apps/native-core`](apps/native-core) (`TraVerseNativeCore` — CMake `OBJECT`-линковка `ride-recording-core` + `offline-routing-core` + `fog-prep`, 0 дублированных `.so`/символов, 16 KB ELF alignment).
- **Монетизация**: `RevenueCat` + чистый KMP `EntitlementEngine` с 14-дневным fail-open офлайн-грейсом (`ADR-004`).

---

## Статус проекта и индекс артефактов

| Этап / Трек | Ключевые артефакты | Статус |
| --- | --- | --- |
| **Этап 1: Продуктовая прожарка и PRD (`#1`–`#14`)** | [`00-product-spec.md`](docs/product/00-product-spec.md), [`01-audience-and-jtbd.md`](docs/product/01-audience-and-jtbd.md), [`02-features-and-mvp-scope.md`](docs/product/02-features-and-mvp-scope.md), [`03-monetization-and-unit-economics.md`](docs/product/03-monetization-and-unit-economics.md), [`04-constraints-and-risks.md`](docs/product/04-constraints-and-risks.md) | **Завершено (100%)** |
| **Рынок, API/ToS и unit-экономика (`#2`–`#4`)** | [`competitors-and-pricing.md`](docs/research/market/competitors-and-pricing.md), [`activity-imports-api-tos.md`](docs/research/tech/activity-imports-api-tos.md), [`maps-routing-unit-economics.md`](docs/research/tech/maps-routing-unit-economics.md) | **Завершено** |
| **Нейминг, ASO, GTM и полевой тест (`#5`, `#12`, `#14`, `#27`)** | [`naming-audit.md`](docs/product/gtm/naming-audit.md), [`naming-round-2.md`](docs/product/gtm/naming-round-2.md), [`naming-round-3.md`](docs/product/gtm/naming-round-3.md), [`aso-and-store-listing.md`](docs/product/gtm/aso-and-store-listing.md), [`launch-and-growth-loops.md`](docs/product/gtm/launch-and-growth-loops.md), [`rider-validation-protocol.md`](docs/product/gtm/rider-validation-protocol.md) | **Завершено** |
| **Тех-спайки и Pre-Code Gates (`#25`, `#34`, `#35`)** | [`valhalla-on-device-spike.md`](docs/research/tech/valhalla-on-device-spike.md), [`android-maplibre-vulkan-vs-gles-gate.md`](docs/research/tech/android-maplibre-vulkan-vs-gles-gate.md), [`valhalla-multipack-border-gate.md`](docs/research/tech/valhalla-multipack-border-gate.md) | **Завершено (PASS)** |
| **ADRs `001`–`005` (`#28`, `#43`)** | [`ADR-001`](docs/adr/001-mobile-stack-and-modular-workspace.md) · [`ADR-002`](docs/adr/002-map-fog-engine-and-region-pack-pipeline.md) · [`ADR-003`](docs/adr/003-local-storage-wal-gps-provenance-and-imports.md) · [`ADR-004`](docs/adr/004-billing-entitlements-and-offline-grace.md) · [`ADR-005`](docs/adr/005-split-push-sdk-repos-and-design-system.md) | **Принято (Accepted)** |
| **Design-First в Figma (`#26`, `#29`)** | [`docs/design/README.md`](docs/design/README.md), [`moodboard-v2.md`](docs/design/moodboard-v2.md), [`design-system-and-prototype.md`](docs/design/design-system-and-prototype.md), [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md) | **Этап A на ревью (`01`/`02`/`20`); Stage B `[READY FOR DEV]` ждёт апрува / квоты Starter** |
| **Этап 3 (`v0.1.0`): Монорепо, CI Gates и Token SSOT (`#45`, `#46`)** | [`CMakeLists.txt`](CMakeLists.txt), [`settings.gradle.kts`](settings.gradle.kts), [`packages/design-system`](packages/design-system/README.md) | **Завершено** |
| **Walking Skeleton L1–L2 & Layer-0 SDK (`#49`–`#52`)** | `domain-core` + `storage` (`#49`), `ride-recording-core` (`#50`), `offline-routing-core` (`#51`), `map-fog-engine` (`#52`) | **Завершено (`v0.1.0`)** |
| **Конвейер `Region Pack` и нативные оболочки L3–L4** | [`pipelines/region-pack-builder`](pipelines/region-pack-builder/README.md), `presentation-core`, `platform-adapters`, [`apps/ios`](apps/ios/README.md), [`apps/android`](apps/android/README.md) | **Каркас готов; UI-экраны ждут `[READY FOR DEV]`** |

---

## Структура репозитория

```text
.
├── AGENTS.md                        # Единая инструкция для всех ИИ-агентов (CLAUDE.md и GEMINI.md — симлинки)
├── PRODUCT.md                       # Продуктовый гайдлайн v1.0, столпы, анти-цели и границы MVP (RU)
├── CONTEXT.md                       # Канонический словарь домена без деталей реализации (EN)
├── CONTRIBUTING.md                  # Ветки, версионирование, Conventional Commits, TDD и PR-гейт (RU)
├── SECURITY.md                      # Политика защиты секретов, запрещённые файлы и реагирование (RU)
├── CHANGELOG.md                     # Продуктовый журнал релизов и изменений по SemVer (RU)
├── CMakeLists.txt                   # Единая CMake-сборка TraVerseNativeCore + 3 C++20 Layer-0 SDK
├── settings.gradle.kts              # Gradle Composite Builds (4 Layer-0 SDK + модули L1–L4)
├── build.gradle.kts                 # Корневая конфигурация Gradle / Kotlin Multiplatform
├── cmake/                           # Общий тулчейн и lock-файл нативных зависимостей (deps.lock.cmake)
├── gradle/                          # Version Catalog (libs.versions.toml)
├── apps/
│   ├── ios/                         # Тонкая SwiftUI-оболочка iOS 16.4+ (L4, заблокирована гейтом #29 Stage B)
│   ├── android/                     # Тонкая Jetpack Compose-оболочка Android API 28+ (L4, гейт #29 Stage B)
│   └── native-core/                 # Единый бинарник TraVerseNativeCore (OBJECT-линковка C++20 SDK)
├── packages/
│   ├── design-system/               # Layer-0 SDK: 147 Figma-токенов DTCG, кодоген SwiftUI/Compose, AST Gate 6
│   ├── map-fog-engine/              # Layer-0 SDK (B1-split): C++ fog-prep + iOS Metal + Android GLESv3
│   ├── offline-routing-core/        # Layer-0 SDK: C++ Valhalla actor + #35 multi-pack tar assembler
│   ├── ride-recording-core/         # Layer-0 SDK: 1Hz WAL, DEM античит, FIT/GPX/TCX/ZIP, H3 v4, circle clip
│   ├── domain-core/                 # L1 KMP: доменные модели, UUIDv7, дедупликация, PrivacyZonePolicy, Entitlements
│   ├── storage/                     # L2 KMP: SQLDelight Dual-DB (main.sqlite + hk.sqlite + cache) и .zip бэкап
│   ├── platform-adapters/           # L2 KMP: адаптеры платформенных сервисов iOS/Android
│   └── presentation-core/           # L3 KMP: общие ViewModels и StateFlow (SKIE)
├── pipelines/
│   └── region-pack-builder/         # Офлайн-конвейер сборки Region Pack (.pmtiles + Valhalla tiles.tar + hex_index)
├── tests/                           # Интеграционные и unit-тесты Python-инструментов и CI-гейтов
├── .agents/
│   ├── skills/                      # 25 проектных скиллов (симлинки в .claude/skills/ и .gemini/skills/)
│   ├── hooks/                       # Кросс-агентные хуки: secret-guard.py, session-sync.py, context-watch.py
│   └── hooks.json                   # Подключение хуков для Antigravity
├── .claude/                         # Claude Code: settings.json (хуки + permissions.deny) и симлинк скиллов
├── .codex/                          # OpenAI Codex: hooks.json (SessionStart, UserPromptSubmit, PreToolUse)
├── .gemini/                         # Gemini CLI: settings.json (SessionStart, BeforeAgent, BeforeTool) и скиллы
├── .cursor/                         # Cursor: hooks.json (beforeShellExecution и preToolUse)
├── .githooks/                       # Локальные Git-хуки: pre-commit (+ gitleaks), commit-msg и pre-push
├── .github/
│   ├── CODEOWNERS                   # Автоназначение ревьюера (@iiiivaska) на входящие PR
│   ├── dependabot.yml               # Еженедельные обновления GitHub Actions (`ci(deps):`)
│   ├── release.yml                  # Автоматическая группировка русских Release Notes для тегов vX.Y.Z
│   ├── ISSUE_TEMPLATE/              # Русские шаблоны задач и баг-репортов (с Verification Flow)
│   ├── PULL_REQUEST_TEMPLATE.md     # PR-гейт на русском (AC, скриншоты, Figma-паритет, гипотезы багов, README)
│   └── workflows/
│       ├── security.yml             # Скан секретов (Gitleaks + check-secrets.py) и self-tests харнеса
│       ├── pr-checks.yml            # Conventional title, шаблон PR, синхронизация README.md, валидация конфигов
│       ├── codex-review-gate.yml    # Commit Status «Codex Code Review Gate» (жёсткий блокер мерджа)
│       ├── ci-gates.yml             # Архитектурные CI-гейты ADR-001/005 (DAG, символы, 16 KB ELF, фикстуры)
│       ├── design-system-gate.yml   # Gate 6: детерминизм токенов, контраст WCAG и AST zero-hardcode
│       ├── kmp-domain-storage.yml   # Тесты и сборка KMP L1 domain-core и L2 storage
│       └── split-push-sdk.yml       # Безопасная 2-job allowlist публикация 4 автономных Layer-0 SDK
├── .mcp.json                        # Проектные MCP (Context7, Exa, Firecrawl, Figma, Playwright — без секретов)
├── docs/
│   ├── agents/                      # Трекер задач, роутинг моделей Orca, delivery-workflow, review-guidelines, toolbox
│   ├── product/                     # Финальный PRD, JTBD, скоуп, монетизация, ограничения и GTM/ASO (RU)
│   ├── research/market/             # Разборы конкурентов и отзывов по первоисточникам (RU)
│   ├── research/tech/               # Технические спайки, Pre-Code Gates (#34/#35) и MAU-экономика (EN)
│   ├── design/                      # Design-First в Figma, мудборд, прототип, политика квот Starter и Changelog (RU)
│   └── adr/                         # Принятые Architecture Decision Records (ADR-001..ADR-005 + матрица трассировки)
└── scripts/
    ├── setup-hooks.sh               # Активация .githooks и chmod +x для основного репо и всех Orca worktree
    ├── sync-main.sh                 # Безопасная синхронизация main/воркеров с origin/main и харнесом
    ├── context-budget.py            # Контроль заполненности контекста и параметров текущей сессии
    ├── orchestrator-handoff.py      # Запуск нового оркестратора (та же модель/effort, Decisions ON) после ОКа
    ├── arch-council.py              # Параллельный совет архитекторов: Claude Opus (Antigravity) + ChatGPT Astra (Codex)
    ├── check-secrets.py             # Zero-dependency сканер секретов и запрещённых файлов
    ├── check-readme-sync.py         # Контроль актуальности README.md перед PR и в CI (структура, ссылки, diff)
    ├── check-pr-merge-gate.py       # Жёсткий гейт мерджа PR (CI + Codex Code Review + 0 открытых тредов)
    ├── codex-pr-review.sh           # Кросс-модельное AI-ревью PR на gpt-6.2-sol (квота ChatGPT, не API)
    ├── pr-screenshot.sh             # Загрузка приватных скриншотов PR в orphan-ветку `pr-assets`
    ├── check-dag-and-boundaries.py  # CI Gate 1: проверка ацикличного DAG модулей и границ слоёв ADR-001/005
    ├── check-symbol-hygiene.py      # CI Gate 2: аудит экспортируемых C-ABI символов TraVerseNativeCore
    ├── check-elf-16kb.py            # CI Gate 3: проверка выравнивания 16 KB PT_LOAD для Android `.so`
    ├── check-sdk-fixtures.py        # CI Gate 5: проверка синтетичности фикстур и запрета реальных GPS/EXIF
    └── stage-sdk-publish.py         # CI Gate 7: детерминированная allowlist-сборка снапшота для Split-Push SDK
```

---

## Быстрый старт и локальные проверки

### 1. Клонирование и активация обязательных Git-хуков

```bash
git clone https://github.com/iiiivaska/TraVerse.git
cd TraVerse
./scripts/setup-hooks.sh
```

Скрипт один раз прописывает `core.hooksPath = .githooks` в `.git/config`, автоматически защищая основной чекаут и каждый дочерний Orca worktree.

### 2. Проверка безопасности, README и архитектурных гейтов

```bash
python3 scripts/check-secrets.py --self-test && python3 scripts/check-secrets.py --all
python3 scripts/check-readme-sync.py --check-structure
python3 .agents/hooks/secret-guard.py --self-test
python3 scripts/check-dag-and-boundaries.py
python3 scripts/check-sdk-fixtures.py
```

Дополнительный локальный слой сканирования секретов (подхватывается `.githooks/pre-commit` автоматически):

```bash
brew install gitleaks
```

### 3. Сборка и тесты ядра (C++20 + KMP)

```bash
# Единый нативный бинарник TraVerseNativeCore + smoke-тесты
cmake -S . -B build -DTRAVERSE_UNIFIED_BUILD=ON -DTRAVERSE_BUILD_TESTS=ON
cmake --build build --parallel
ctest --test-dir build --output-on-failure

# KMP L1 domain-core и L2 storage (JVM-тесты)
gradle :packages:domain-core:jvmTest :packages:storage:jvmTest
```

### 4. Локальные переменные окружения (когда понадобятся)

```bash
cp .env.example .env
```

Никогда не коммить `.env` и реальные ключи. Полные правила — в [`SECURITY.md`](SECURITY.md).

---

## Мульти-агентный инженерный харнес

Репозиторий настроен с **полным кросс-агентным паритетом** для **Antigravity (Gemini)**, **Claude Code**, **OpenAI Codex**, **Gemini CLI**, **Cursor**, **Orca** и любых других агентов:

| Агент | Инструкции | Скиллы | Кросс-агентные хуки | Git и CI-гейты |
| --- | --- | --- | --- | --- |
| **Antigravity** | `AGENTS.md` / `GEMINI.md` | `.agents/skills/` | [`.agents/hooks.json`](.agents/hooks.json) *(PreToolUse, SessionStart, PreInvocation)* | `.githooks/` + GitHub Actions |
| **Claude Code** | `CLAUDE.md` → `AGENTS.md` | `.claude/skills/` → `.agents/skills/` | [`.claude/settings.json`](.claude/settings.json) *(хуки + `permissions.deny`)* | `.githooks/` + GitHub Actions |
| **OpenAI Codex** | `AGENTS.md` | `.agents/skills/` | [`.codex/hooks.json`](.codex/hooks.json) *(подтвердить доверие через `/hooks`)* | `.githooks/` + GitHub Actions |
| **Gemini CLI** | `GEMINI.md` → `AGENTS.md` | `.gemini/skills/` → `.agents/skills/` | [`.gemini/settings.json`](.gemini/settings.json) | `.githooks/` + GitHub Actions |
| **Cursor** | `AGENTS.md` | `.agents/skills/` | [`.cursor/hooks.json`](.cursor/hooks.json) | `.githooks/` + GitHub Actions |
| **Любой другой агент** | `AGENTS.md` | `.agents/skills/` | — | `.githooks/` + GitHub Actions |

- **Единые источники правды (`README.md` — не SSOT)**: `README.md` служит только обзорной навигацией для людей; источником правды для решений и разработки всегда являются **исходный код, тесты, конфиги сборки и CI**, а также [`docs/adr/`](docs/adr/README.md), [`CONTEXT.md`](CONTEXT.md), [`PRODUCT.md`](PRODUCT.md) / [`docs/product/`](docs/product/00-product-spec.md), [`AGENTS.md`](AGENTS.md), `.agents/skills/` (25 скиллов), [`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py) и [файл TraVerse в Figma](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse). При любом расхождении обновляется `README.md`.
- **Автоконтроль свежести `README.md` перед PR**: кросс-агентный PreToolUse-хук [`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py) перехватывает `gh pr create` (не `--draft`) и `gh pr ready`, запуская [`scripts/check-readme-sync.py`](scripts/check-readme-sync.py) — если в ветке добавлены/обновлены модули, ADR, спеки, скрипты, хуки, скиллы или CI workflow без обновления `README.md` (либо есть битая ссылка), открытие PR блокируется до синхронизации. То же проверяет CI [`pr-checks.yml`](.github/workflows/pr-checks.yml).
- **Design-First в Figma и политика квот Starter**: [`docs/design/README.md`](docs/design/README.md) и [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md) — дизайн-система и флоу утверждаются в Figma (`[READY FOR DEV]` на странице `03`) до вёрстки в `apps/ios` и `apps/android`; при исчерпании бесплатной квоты Figma Starter MCP UI-ветка DAG ставится на паузу без обхода Design-First.
- **Оркестрация, роутинг моделей, передача эстафеты и Совет архитекторов**: [`docs/agents/orchestration.md`](docs/agents/orchestration.md) — Antigravity (`Gemini Neon`) координирует, делает тех-спайки, Figma, архитектуру и код; Codex (`Sol`/`Astra`) ведёт рынок и GTM/ASO. Для ключевых архитектурных планов, ADR и сложных багов точечно созывается совет двух моделей ([`scripts/arch-council.py`](scripts/arch-council.py): **Claude Opus** `medium` по подписке Antigravity + **ChatGPT Astra** `high` по подписке Codex). Оркестраторы отслеживают свой контекст (`context-watch.py` + [`scripts/context-budget.py`](scripts/context-budget.py)) и после ОКа фаундера передают эстафету новому оркестратору с включённой панелью **Decisions** и мобильным зеркалом в чат ([`scripts/orchestrator-handoff.py`](scripts/orchestrator-handoff.py)).
- **Ветки, PR-гейт и нейроревьюер (без API-биллинга)**: [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md), [`docs/agents/delivery-workflow.md`](docs/agents/delivery-workflow.md) и [`docs/agents/review-guidelines.md`](docs/agents/review-guidelines.md) — Trunk-Based Development, Squash & Merge, обязательный `Codex Code Review Gate` ([`scripts/check-pr-merge-gate.py`](scripts/check-pr-merge-gate.py) + [`scripts/codex-pr-review.sh`](scripts/codex-pr-review.sh) на `gpt-6.2-sol`), визуальный контроль скриншотов через [`scripts/pr-screenshot.sh`](scripts/pr-screenshot.sh) и замкнутый цикл автопочинки `[P0]`/`[P1]`.
- **Stage 2 каталог инструментов и verified Context7 IDs**: [`docs/agents/toolbox.md`](docs/agents/toolbox.md).

---

## Безопасность и правила участия

- **Четырёхслойная защита секретов**: `.gitignore` + кросс-агентный pre-tool охранник ([`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py)) + локальные `.githooks/` (`pre-commit` с `gitleaks`, `commit-msg`, `pre-push`) + серверный CI в GitHub Actions (`security.yml`).
- **Правила контрибуции**: [`CONTRIBUTING.md`](CONTRIBUTING.md)
- **Политика безопасности и действия при утечке**: [`SECURITY.md`](SECURITY.md)
