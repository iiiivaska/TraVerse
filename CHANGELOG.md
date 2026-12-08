# История изменений (CHANGELOG)

Все значимые изменения продукта **TraVerse** фиксируются в этом файле (формат [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), версионирование — [Semantic Versioning 2.0.0](https://semver.org/lang/ru/)).

Подробные правила веток, релизов и версионирования — в [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md). Изменения макетов Figma ведутся отдельно в [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md).

## [Unreleased]

## [1.0.0] - 2026-12-09

**Public MVP Launch — Milestone #4**

### Добавлено

- **Античит с реальным DEM `hex_index.bin.zst`**: интегрированы распаковка `zstd_decode` в C++20-ядре, сглаживание DEM-окна `150–200 м` на iOS и Android, а также режим `USER_OVERRIDDEN_DESCENT` для легитимных скоростных спусков.
- **Дистрибуция `Region Pack`**: добавлены генератор каталога `catalog.json`, идемпотентный публикатор в Cloudflare R2 (`pipelines/region-pack-builder`) и нативные HTTPS/Range загрузчики iOS и Android с `150 MiB` WAL-резервом и защитой от HTTPS→HTTP downgrade.
- **Живой GPS и надёжность записи**: реализованы `LiveCoreLocationAdapter`, потокобезопасная синхронизация через `pthread_rwlock_t` и фоновую `walQueue`, подключение `SimulatorHost liveGraph`, политика runtime-разрешений Android (`ACCESS_FINE_LOCATION`, `POST_NOTIFICATIONS`, Foreground Service на API 34+) и дисковый 1Hz WAL crash-recovery E2E.
- **Боевая монетизация `RevenueCat`**: интегрированы боевые SDK (`purchases-ios-spm 5.107.0` / `purchases:10.30.7`), хранилище квот `IosKeychainQuotaStore`, локальные напоминания об окончании триала на 11-й день (Day-11 trial reminders) и сквозной `14d` offline grace (`ADR-004`).
- **Версии мобильных приложений `1.0.0` (build `2`)**: Android (`versionName = "1.0.0"`, `versionCode = 2`) и iOS (`MARKETING_VERSION: "1.0.0"`, `CURRENT_PROJECT_VERSION: "2"`).

### Безопасность и комплаенс

- **Store Readiness & Compliance `v1.0.0`**: добавлены ссылки на политику конфиденциальности и условия использования (`https://traverse.bike/privacy` и `https://traverse.bike/terms`), подготовлен чеклист `docs/product/gtm/store-readiness-v1.md`, пройдена проверка `check-store-compliance.sh` с результатом **`critical=0, high=0`** на iOS и Android.
- **Шифрование биллинговой идентичности Android**: внедрено шифрованное хранилище `KeystoreBillingIdentityStore` на базе `AndroidKeyStore` (`AES-256-GCM`).
- **C++ Memory Safety CI**: настроены прогоны `ASan`/`UBSan`/`LSan`, `TSan`, `clang-tidy` (50/50 файлов чисто), скрытие 230 внутренних символов H3 и воспроизведение `seed_corpus` + soak-тест.

### Инфраструктура и SDK

- **Android static `Valhalla 3.9.3` SDK**: подключена статическая сборка через NDK r28 (`c++_static`, `TV_ROUTE_WITH_VALHALLA=ON`) с выравниванием ELF на `16 KB` и размером Release APK `23.38 MiB` (`<= 55 MiB`).
- **Четыре публичных Layer-0 SDK `v1.0.0`**: автономные пакеты `traverse-ride-recording-core`, `traverse-offline-routing-core`, `traverse-map-fog-engine` и `traverse-design-system` опубликованы через Split-Push с immutable-тегом **`v1.0.0`**; Gate 8 (`consumer-contract-gate.yml`, `check-consumer-contract.py`, SwiftPM/CMake consumer-контракты) переведён на `v1.0.0`.
- **AI Code Review Gate**: PR merge gate переведён на Antigravity AI Code Review (решение основателя `D-86 A`).

## [0.1.0] - 2026-12-08

**Internal Alpha — Milestone #3**

### Добавлено

- Атлас использует офлайн-пакет центра Москвы `ru-mow-moscow-center`. На iOS подключены карта MapLibre Metal, маска тумана Metal R8, маршрутизация Valhalla 3.9.3 и пять нативных портов.
- На Android карта работает на MapLibre 13.8.0 с GLES и GPU-рендерингом тумана. ZIP-импорт читает архив через файловый дескриптор.
- Запись и импорт поездок используют Uber H3 4.2.1 для расчёта открытых ячеек. Собственные парсеры FIT, GPX и TCX поддерживают потоковый импорт из ZIP, в том числе вложенные файлы `.gz`.
- Библиотека компонентов Figma rev-007 поддерживает три режима темы — AtlasLight, AtlasDark и SunlightHUD.

### Безопасность и комплаенс

- В манифесте конфиденциальности iOS указаны отсутствие трекинга и сбора данных и причина обращения к сведениям о свободном месте. Для TestFlight добавлена декларация шифрования.
- Импорт ограничивает размер распаковки и коэффициент расширения ZIP и gzip.

### Инфраструктура и SDK

- По ADR-005 подготовлены к раздельной публикации четыре автономных SDK версии 0.2.1 — `ride-recording-core`, `offline-routing-core`, `map-fog-engine` и `design-system`.
- Общие Kotlin Multiplatform модули `domain-core`, `storage` и `presentation-core` обслуживают нативные клиенты. Интеграция со Swift использует SKIE.
- Внедрена Enterprise Observability по ADR-006 с проверкой Gate 9. Для Android Gate 3 зафиксировал размер 14.94 MiB и проверил выравнивание ELF на 16 КБ.

### Stage 1 — Продуктовая прожарка, исследования и харнес
- Инициализирован мульти-агентный харнес с кросс-агентным паритетом (Antigravity, Claude Code, Codex, Gemini CLI, Cursor, Orca).
- Внедрена четырёхслойная защита от утечки секретов (`.gitignore`, кросс-агентный `secret-guard.py`, локальные `.githooks/*` + `gitleaks`, GitHub Actions CI).
- Настроена 7-страничная архитектура Design-First в Figma (`00–99`) с двойным Changelog дизайна.
- Завершены базовые исследования Stage 1: рынок и конкуренты (`#2`), API/ToS импорта (`#3`), карты/роутинг/MAU-экономика (`#4`), аудит нейминга (`#5`, `#12`), аудитория и JTBD (`#6`).
- Закреплена стратегия веток Trunk-Based Development (`main`, короткие `<type>/issue-<N>-<slug>`, `release/vX.Y`, `hotfix/vX.Y.Z`) и политика SemVer.
