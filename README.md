# TraVerse *(рабочее название — финальный бренд уточняется)*

[![Security & Secret Scan](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml)
[![PR Hygiene & Harness Checks](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml)

> **Глобальное офлайн-приложение для велоисследований (iOS + Android)**, превращающее реальный мир в карту с **Туманом войны (Fog of War)**, открытием гексагональных территорий, геймификацией, сравнением открытой карты с друзьями, групповыми заездами, велогаражом с техобслуживанием и импортом активностей.

---

## Продуктовые столпы

| Столп | Что даёт райдеру |
| --- | --- |
| **Туман войны и глобальные гексы** | Карта мира скрыта туманом; велосипедные треки открывают карту вдоль маршрута, разблокируют глобальные гексы и двигают достижения исследователя. |
| **Офлайн-маршруты и запись заездов** | Построение веломаршрутов и надёжная запись GPS-треков без мобильной связи с доступом к уже открытой территории офлайн. |
| **Социальное сравнение и групповые заезды** | Сравнение открытого Тумана войны и гексов с друзьями и совместные заезды — фокус на исследовании и комьюнити, а не на спортивном фитнес-коучинге. |
| **Велогараж** | Учёт нескольких велосипедов, пробега по каждому байку и расписания ТО по километражу и времени. |
| **Импорт активностей** | Загрузка истории велозаездов из Strava, Apple Health, Android Health Connect и файлов GPX/FIT строго в рамках официальных API/ToS. |

См. [`PRODUCT.md`](PRODUCT.md) для продуктового брифа и [`CONTEXT.md`](CONTEXT.md) для канонического доменного глоссария.

---

## Стадия проекта и индекс исследований

Репозиторий сейчас находится на этапе **Stage 1: Продуктовая прожарка, техническая проработка и спецификации** (отслеживается на [Wayfinder Map #1](https://github.com/iiiivaska/TraVerse/issues/1)). Мобильный и бэкенд-стек намеренно остаются **TBD** до фиксации продуктовых ограничений и ADR (`docs/adr/`).

| Трек | Артефакт | Статус |
| --- | --- | --- |
| **Продуктовый бриф** | [`PRODUCT.md`](PRODUCT.md) | Активный черновик |
| **Доменный глоссарий** | [`CONTEXT.md`](CONTEXT.md) | Каноническая терминология |
| **Рынок и конкуренты (#2)** | [`docs/research/market/competitors-and-pricing.md`](docs/research/market/competitors-and-pricing.md) | Завершено |
| **API и ToS импорта (#3)** | [`docs/research/tech/activity-imports-api-tos.md`](docs/research/tech/activity-imports-api-tos.md) | Завершено |
| **Карты, роутинг и MAU-экономика (#4)** | [`docs/research/tech/maps-routing-unit-economics.md`](docs/research/tech/maps-routing-unit-economics.md) | Завершено |
| **Аудит нейминга и коллизий (#5)** | [`docs/product/gtm/naming-audit.md`](docs/product/gtm/naming-audit.md) | Завершено |
| **Аудитория и JTBD (#6)** | [`docs/product/README.md`](docs/product/README.md) | В работе / прожарка #6–#10 |
| **Дизайн-система и Figma** | [`docs/design/README.md`](docs/design/README.md) · [`CHANGELOG.md`](docs/design/CHANGELOG.md) | Инициализировано |

---

## Структура репозитория

```text
.
├── AGENTS.md                        # Единая инструкция для всех ИИ-агентов (CLAUDE.md и GEMINI.md — симлинки)
├── PRODUCT.md                       # Продуктовое видение, столпы, анти-цели и открытые вопросы (RU)
├── CONTEXT.md                       # Канонический словарь домена без деталей реализации (EN)
├── CONTRIBUTING.md                  # Ветки, версионирование, Conventional Commits, TDD и PR-гейт (RU)
├── SECURITY.md                      # Политика защиты секретов, запрещённые файлы и реагирование (RU)
├── CHANGELOG.md                     # Продуктовый журнал релизов и изменений по SemVer (RU)
├── .agents/
│   ├── skills/                      # Проектные скиллы (симлинки в .claude/skills/ и .gemini/skills/)
│   ├── hooks/                       # Кросс-агентные хуки: secret-guard.py, session-sync.py, context-watch.py
│   └── hooks.json                   # Подключение хуков для Antigravity
├── .claude/                         # Claude Code: settings.json (хуки + permissions.deny) и симлинк скиллов
├── .codex/                          # OpenAI Codex: hooks.json (PreToolUse для Bash и apply_patch)
├── .gemini/                         # Gemini CLI: settings.json (BeforeTool) и симлинк скиллов
├── .cursor/                         # Cursor: hooks.json (beforeShellExecution и preToolUse)
├── .githooks/                       # Локальные Git-хуки: pre-commit (+ gitleaks), commit-msg и pre-push
├── .github/
│   ├── ISSUE_TEMPLATE/              # Русские шаблоны задач и баг-репортов (с Verification Flow)
│   ├── PULL_REQUEST_TEMPLATE.md     # PR-гейт на русском (AC, скриншоты, Figma-паритет, гипотезы багов)
│   └── workflows/                   # CI: сканирование секретов (Gitleaks + встроенный) и гигиена PR
├── .mcp.json                        # Проектные MCP (Context7, Exa, Firecrawl, Figma, Playwright — без секретов)
├── docs/
│   ├── agents/                      # Трекер задач, роутинг моделей Orca, delivery-workflow и Stage 2 каталог
│   ├── product/                     # Продуктовые спецификации, монетизация, ограничения и GTM/ASO (RU)
│   ├── research/market/             # Разборы конкурентов и отзывов по первоисточникам (RU)
│   ├── research/tech/               # Технические и юнит-экономические спайки (EN)
│   ├── design/                      # Подход Design-First в Figma, структура файла и Changelog дизайна (RU)
│   └── adr/                         # Architecture Decision Records (создаются для ключевых решений)
└── scripts/
    ├── setup-hooks.sh               # Активация .githooks для основного репо и всех Orca worktree
    ├── sync-main.sh                 # Безопасная синхронизация main/воркеров с origin/main и харнесом
    ├── context-budget.py            # Контроль заполненности контекста и параметров текущей сессии
    ├── orchestrator-handoff.py      # Запуск нового оркестратора (та же модель/effort, Decisions ON) после ОКа
    ├── arch-council.py              # Параллельный совет архитекторов: Claude Opus (Antigravity, medium) + ChatGPT Astra (Codex, high)
    ├── check-secrets.py             # Zero-dependency сканер секретов и запрещённых файлов
    ├── check-pr-merge-gate.py       # Жёсткий гейт мерджа PR (CI + Codex Code Review + 0 открытых тредов)
    ├── codex-pr-review.sh           # Кросс-модельное AI-ревью PR на gpt-6.2-sol (квота ChatGPT, не API)
    └── pr-screenshot.sh             # Загрузка приватных скриншотов PR в orphan-ветку `pr-assets`
```

---

## Быстрый старт

### 1. Клонирование и активация обязательных Git-хуков

```bash
git clone https://github.com/iiiivaska/TraVerse.git
cd TraVerse
./scripts/setup-hooks.sh
```

Скрипт один раз прописывает `core.hooksPath = .githooks` в `.git/config`, автоматически защищая основной чекаут и каждый дочерний Orca worktree.

### 2. Проверка инструментов безопасности

```bash
python3 scripts/check-secrets.py --self-test
python3 scripts/check-secrets.py --all
python3 .agents/hooks/secret-guard.py --self-test
```

Дополнительный локальный слой сканирования (подхватывается в `.githooks/pre-commit` автоматически):

```bash
brew install gitleaks
```

### 3. Локальные переменные окружения (когда понадобятся)

```bash
cp .env.example .env
```

Никогда не коммить `.env` и реальные ключи. Полные правила — в [`SECURITY.md`](SECURITY.md).

---

## Мульти-агентный инженерный харнес

Репозиторий настроен с **полным кросс-агентным паритетом** для **Antigravity (Gemini)**, **Claude Code**, **OpenAI Codex**, **Gemini CLI**, **Cursor**, **Orca** и любых других агентов:

| Агент | Инструкции | Скиллы | Pre-Tool хук безопасности | Git и CI-гейты |
| --- | --- | --- | --- | --- |
| **Antigravity** | `AGENTS.md` / `GEMINI.md` | `.agents/skills/` | [`.agents/hooks.json`](.agents/hooks.json) | `.githooks/` + GitHub Actions |
| **Claude Code** | `CLAUDE.md` → `AGENTS.md` | `.claude/skills/` → `.agents/skills/` | [`.claude/settings.json`](.claude/settings.json) *(хуки + `permissions.deny`)* | `.githooks/` + GitHub Actions |
| **OpenAI Codex** | `AGENTS.md` | `.agents/skills/` | [`.codex/hooks.json`](.codex/hooks.json) *(подтвердить доверие через `/hooks`)* | `.githooks/` + GitHub Actions |
| **Gemini CLI** | `GEMINI.md` → `AGENTS.md` | `.gemini/skills/` → `.agents/skills/` | [`.gemini/settings.json`](.gemini/settings.json) | `.githooks/` + GitHub Actions |
| **Cursor** | `AGENTS.md` | `.agents/skills/` | [`.cursor/hooks.json`](.cursor/hooks.json) | `.githooks/` + GitHub Actions |
| **Любой другой агент** | `AGENTS.md` | `.agents/skills/` | — | `.githooks/` + GitHub Actions |

- **Единые источники правды**: [`AGENTS.md`](AGENTS.md) для правил, `.agents/skills/` для скиллов, [`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py) для защиты от утечки секретов и [файл TraVerse в Figma](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse) для дизайна.
- **Design-First в Figma**: [`docs/design/README.md`](docs/design/README.md) и [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md) — дизайн-система, компоненты и флоу сначала проектируются и согласуются в Figma (`[READY FOR DEV]`), а затем отдельный Dev-агент переносит их в код и проверяет визуальное совпадение.
- **Оркестрация, роутинг моделей и передача эстафеты**: [`docs/agents/orchestration.md`](docs/agents/orchestration.md) — Antigravity (`Gemini Neon`) координирует, делает технические спайки, дизайн в Figma, архитектуру и код; Codex (`Sol`/`Astra`) ведёт рыночный ресёрч, нейминг и GTM/ASO. Для ключевых архитектурных планов, ADR, выбора фреймворков и сложных багов архитектор точечно созывает параллельный совет двух моделей через [`scripts/arch-council.py`](scripts/arch-council.py) (**Claude Opus** на `medium` по подписке Antigravity + **ChatGPT Astra** на `high` по подписке Codex). Каждая задача живёт в своём изолированном Orca worktree, привязанном к GitHub Issue и PR. Оркестраторы отслеживают размер контекста (`context-watch.py` + `scripts/context-budget.py`) и после логического блока (только после ОКа фаундера) автоматически запускают нового оркестратора с той же моделью/effort и включённой панелью **Decisions** (`scripts/orchestrator-handoff.py`).
- **Ветки и версионирование**: [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md) + [`CHANGELOG.md`](CHANGELOG.md) — Trunk-Based Development на `main`, Squash & Merge с автоудалением веток, GitHub Milestones + Feature Flags для вех, `release/vX.Y` для сторов и SemVer `vX.Y.Z`.
- **Нейроревьюер PR (без API-биллинга)**: [`docs/agents/review-guidelines.md`](docs/agents/review-guidelines.md) + секция `## Review guidelines` в `AGENTS.md` — облачный OpenAI Codex GitHub App + локальный [`scripts/codex-pr-review.sh`](scripts/codex-pr-review.sh) (`gpt-6.2-sol` на квоте ChatGPT), строгая рубрика `P0`/`P1` без нитпиков и замкнутый цикл автопочинки комментариев локальными агентами.
- **Контроль качества и PR-гейт**: [`docs/agents/delivery-workflow.md`](docs/agents/delivery-workflow.md) — структурированные тикеты на русском с `Verification Flow`, TDD, `verification-before-completion`, визуальная проверка скриншотов через `./scripts/pr-screenshot.sh`, 3–5 гипотез багов и двухсторонний `code-review`.
- **Stage 2 каталог инструментов**: [`docs/agents/toolbox.md`](docs/agents/toolbox.md) — мобильные скиллы/MCP и CLI для релизов в TestFlight (`asc`) и Google Play (`gplay`).

---

## Безопасность и правила участия

- **Четырёхслойная защита секретов**: `.gitignore` + кросс-агентный pre-tool охранник ([`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py)) + локальные `.githooks/` (`pre-commit` с `gitleaks`, `commit-msg`, `pre-push`) + серверный CI в GitHub Actions (`security.yml`).
- **Правила контрибуции**: [`CONTRIBUTING.md`](CONTRIBUTING.md)
- **Политика безопасности и действия при утечке**: [`SECURITY.md`](SECURITY.md)
