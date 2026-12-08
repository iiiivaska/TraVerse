# История изменений (CHANGELOG)

Все значимые изменения продукта **TraVerse** фиксируются в этом файле (формат [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), версионирование — [Semantic Versioning 2.0.0](https://semver.org/lang/ru/)).

Подробные правила веток, релизов и версионирования — в [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md). Изменения макетов Figma ведутся отдельно в [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md).

## [Unreleased]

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
