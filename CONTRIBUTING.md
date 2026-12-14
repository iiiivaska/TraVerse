# Руководство по участию и разработке (`CONTRIBUTING.md`)

Единые стандарты работы для людей и ИИ-агентов (Antigravity/Gemini, Claude Code, Codex, Gemini CLI, Cursor, воркеры Orca) в репозитории **TraVerse**.

## 1. Первоначальная настройка (1 раз после клонирования)

```bash
./scripts/setup-hooks.sh
```

Команда активирует `.githooks/pre-commit` (+ локальный `gitleaks`), `.githooks/commit-msg` и `.githooks/pre-push` сразу для основного репозитория и всех связанных Orca Git worktree.

## 2. Языковая политика

- **Русский язык (основной язык для фаундера)**: `README.md`, `CONTRIBUTING.md`, `SECURITY.md`, `PRODUCT.md`, `docs/product/**`, `docs/research/market/**`, `docs/design/**` (включая `CHANGELOG.md`), **все тикеты GitHub Issues, описания PR и комментарии**, **все оформления, обложки, описания и Changelog в Figma** (с сохранением машиночитаемых префиксов `[READY FOR DEV]`, `[EXPERIMENTAL]` и т.д.), а также обсуждения с фаундером.
- **Английский язык (код и внутренняя инфраструктура агентов)**: `AGENTS.md`, `.agents/skills/**`, `docs/agents/**`, `CONTEXT.md`, `docs/adr/**`, `docs/research/tech/**`, исходный код, идентификаторы, тесты и префиксы Conventional Commits (`feat|fix|docs|...`; сам текст заголовка коммита/PR может быть на русском или английском).

## 3. Стратегия веток, слияние и версионирование

Полный регламент — в [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md). Используем **Trunk-Based Development** (без долгоживущих веток `develop` / `epic/*`, чтобы параллельные ИИ-агенты не тонули в конфликтах):

- **`main`** — единственная всегда готовая к релизу ветка. **Все изменения в GitHub `origin/main` вливаются строго через Pull Request** (прямой `git push origin main` заблокирован кросс-агентным хуком `.agents/hooks/secret-guard.py`).
- **Задачи**: перед стартом новой задачи/worktree синхронизируемся с актуальным `origin/main` (`./scripts/sync-main.sh --force-fetch` на `main` для оркестратора, `./scripts/sync-main.sh --apply` в ветке воркера на старте, между этапами и перед PR; при старте каждой сессии агентов работает автоматический `SessionStart`-хук `.agents/hooks/session-sync.py`). Каждая задача живёт в короткоживущей ветке `<type>/issue-<N>-<short-slug>` в отдельном Orca worktree (например: `feat/issue-14-hex-overlay`, `design/issue-12-fog-onboarding`, `research/issue-3-imports-tos`). Слияние в `main` — через **Squash & Merge** (`gh pr merge <PR> --squash --delete-branch`).
- **Крупные вехи (Milestones)**: отслеживаются через **GitHub Milestones** и **Feature Flags** в `main`, а не долгоживущими ветками.
- **Релизы и хотфиксы для сторов**: `release/vX.Y` — короткая ветка стабилизации на время ревью в App Store / Google Play (только фиксы, без новых фич); `hotfix/vX.Y.Z-<slug>` — срочный патч от релизного тега с обратным переносом в `main`.
- **Версионирование**: **SemVer** (`v0.Y.Z` до публичного запуска, далее `vMAJOR.MINOR.PATCH` + монотонный номер сборки iOS/Android) и фиксация заметных изменений в корневом [`CHANGELOG.md`](CHANGELOG.md).
- Перед стартом обязательно заклеймить тикет (`gh issue edit <N> --add-assignee @me`) и привязать worktree в Orca к Issue/PR ([`docs/agents/orchestration.md`](docs/agents/orchestration.md)).
- **Гигиена контекста оркестраторов**: оркестраторы отслеживают заполненность контекста через кросс-агентный хук `.agents/hooks/context-watch.py` и `python3 scripts/context-budget.py`. После завершения логического блока или перед сменой фазы оркестратор предлагает фаундеру переключение (в панели **Decisions** или в чате), и **только после явного ОКа** запускает нового оркестратора с той же моделью, тем же уровнем рассуждений и автоматически включённой панелью **Decisions** через `scripts/orchestrator-handoff.py --approved-by-owner`.

## 4. Conventional Commits и заголовки PR

И локальный хук (`.githooks/commit-msg`), и CI (`.github/workflows/pr-checks.yml`) требуют формат Conventional Commits:

```text
<type>(<optional-scope>): <краткое описание>
```

Допустимые типы: `feat`, `fix`, `docs`, `chore`, `refactor`, `test`, `ci`, `build`, `perf`, `style`, `revert`, `research`, `assets`.

Примеры:
- `feat(fog): отрисовка открытых H3-гексов на офлайн-карте (#14)`
- `fix(gps): фильтрация поездок на авто из разблокировки гексов`
- `docs(product): фиксация MVP-скоупа и юнит-экономики (#10)`
- `chore(security): усиление кросс-агентной проверки секретов`

## 5. Подход Design-First в Figma

Вся вёрстка пользовательского интерфейса идёт **только** после согласования макета в каноническом файле Figma `TraVerse` ([`docs/design/README.md`](docs/design/README.md)):

1. **Design-агент** проектирует токены (`01 · Дизайн-токены`), компоненты (`02 · Библиотека компонентов`), черновики (`30 · Эксперименты и черновики`) и кликабельные сценарии (`20 · Прототипы`), обновляет `docs/design/CHANGELOG.md` + визуальный Changelog в Figma (`00`) и передаёт на ревью фаундеру.
2. **Фаундер** согласует макет и переносит секцию на страницу `03 · Готово к разработке` с префиксом `[READY FOR DEV]`.
3. **Dev-агент** в отдельном тикете переносит в код только `[READY FOR DEV]` секции со страницы `03+` и сверяет скриншоты приложения с эталонным скриншотом из Figma.

## 6. Структура тикетов и обязательный цикл самопроверки

Каждый тикет разработки, архитектуры, дизайна или продуктового поведения оформляется на **русском языке** по шаблону [`.github/ISSUE_TEMPLATE/task.md`](.github/ISSUE_TEMPLATE/task.md) (Контекст, Цель, План выполнения, Критерии приёмки, Сценарий проверки, Ссылки, Заблокировано).

Перед открытием PR (подробнее в [`docs/agents/delivery-workflow.md`](docs/agents/delivery-workflow.md)):
1. **TDD**: пишем падающие поведенческие тесты по публичным интерфейсам до реализации (`tdd`).
2. **Свежие доказательства**: прогоняем тесты, линтер, тайпчек и сборку **после финальной правки** (`verification-before-completion`).
3. **Пользовательский флоу и визуальный контроль**: проходим сценарий целиком, делаем скриншоты ключевых и пограничных состояний, **сами просматриваем каждый PNG** (и сверяем с Figma для UI), затем прикладываем в PR через `./scripts/pr-screenshot.sh <slug> <path> "<подпись>"`.
4. **Охота на баги**: формулируем и проверяем 3–5 конкретных гипотез поломок (офлайн, дрейф GPS, приватность дома, отказы в разрешениях, гонки, невалидный ввод).
5. **Двухстороннее ревью и проверка целостности `README.md`**: прогоняем `code-review` (Standards + Spec) относительно `main` и проверяем `python3 scripts/check-readme-sync.py --diff-base origin/main` (автоматически запускается хуком `.agents/hooks/secret-guard.py` перед `gh pr create` / `gh pr ready` и в `pr-checks.yml`). Корневой `README.md` держим тонким (только крупные модули, ссылки на индексы и быстрый старт — без дерева отдельных файлов и статусов тикетов, чтобы параллельные PR не конфликтовали; детали модулей живут в `packages/<pkg>/README.md`). При этом `README.md` — **обзорная витрина, а не источник правды**: истиной являются код, тесты, конфиги сборки/CI, `docs/adr/`, `CONTEXT.md`, `docs/product/` и Figma `[READY FOR DEV]`.
6. **PR-гейт, мониторинг CI, нейроревьюер и доведение до влития**: открываем PR на русском по шаблону [`.github/PULL_REQUEST_TEMPLATE.md`](.github/PULL_REQUEST_TEMPLATE.md), закрываем каждый чекбокс критериев приёмки конкретными доказательствами и **обязательно дожидаемся всех проверок CI (`gh pr checks <PR> --watch`)** и вердикта нейроревьюера **Antigravity AI Code Review** (двухуровневая политика для экономии недельной квоты Claude: `claude-opus-5-5` с `--effort medium` по умолчанию — выборочно для крупных или рискованных PR: новые core-модули, C++/JNI/KMP/SQLite/криптография/anti-cheat, безопасность/секреты/приватность, архитектура/ADR, большие многомодульные фичи; `gemini-4-neon` с `--effort medium`–`high` в отдельном read-only воркере — для небольших фиксов, CI/YAML/`Info.plist`/скриптов подстройки, юнит-тестов и docs/chore PR; маркер `<!-- ai-review:antigravity head=<SHA> reviewer=<model> verdict=<APPROVE|REQUEST_CHANGES> -->`; по решению D-86 A локальный Codex и Codex GitHub App не используются; регламент — [`docs/agents/review-guidelines.md`](docs/agents/review-guidelines.md)). Если упал CI или ревьюер нашёл валидный `[P0]`/`[P1]` — чиним в этой же ветке PR, добавляем регрессионный тест, пушим, отвечаем в треде и снова ждём зелёного CI (лимит 2 раунда ревью; ложные срабатывания аргументированно закрываем ссылкой на ADR/спеку). Переводим PR в `Ready for Review` (или вливаем через `gh pr merge <PR> --squash --delete-branch`, если задача предполагает влитие) **только после полностью зелёного CI, `AI Code Review Gate` и закрытых `P0`/`P1`**.

## 7. Безопасность и гигиена секретов

Никогда не коммить, не вставляй в тикеты/PR и не прикладывай на скриншотах реальные ключи, токены, сертификаты подписи, пароли или личные домашние GPS-координаты. Полная политика — в [`SECURITY.md`](SECURITY.md).
