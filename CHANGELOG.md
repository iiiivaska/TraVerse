# История изменений (CHANGELOG)

Все значимые изменения продукта **TraVerse** фиксируются в этом файле (формат [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), версионирование — [Semantic Versioning 2.0.0](https://semver.org/lang/ru/)).

Подробные правила веток, релизов и версионирования — в [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md). Изменения макетов Figma ведутся отдельно в [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md).

## [Unreleased]

### Stage 1 — Продуктовая прожарка, исследования и харнес
- Инициализирован мульти-агентный харнес с кросс-агентным паритетом (Antigravity, Claude Code, Codex, Gemini CLI, Cursor, Orca).
- Внедрена четырёхслойная защита от утечки секретов (`.gitignore`, кросс-агентный `secret-guard.py`, локальные `.githooks/*` + `gitleaks`, GitHub Actions CI).
- Настроена 7-страничная архитектура Design-First в Figma (`00–99`) с двойным Changelog дизайна.
- Завершены базовые исследования Stage 1: рынок и конкуренты (`#2`), API/ToS импорта (`#3`), карты/роутинг/MAU-экономика (`#4`), аудит нейминга (`#5`, `#12`), аудитория и JTBD (`#6`).
- Закреплена стратегия веток Trunk-Based Development (`main`, короткие `<type>/issue-<N>-<slug>`, `release/vX.Y`, `hotfix/vX.Y.Z`) и политика SemVer.
