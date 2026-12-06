# Политика безопасности и защиты секретов (`SECURITY.md`)

TraVerse работает с чувствительными геолокационными данными (GPS-треки, зоны приватности дома/работы) и учётными данными внешних сервисов (Strava, Apple App Store Connect, Google Play Console, картографические и бэкенд-провайдеры). Ни один секрет и ни одни приватные данные не должны попасть в историю Git, GitHub Issues, Pull Requests, Figma или скриншоты.

## 1. Железные правила (для людей и ИИ-агентов)

1. **Никогда не коммитить секреты и ключи подписи** ни в одну ветку (`main`, фичевые ветки, `pr-assets`).
2. **Никогда не вставлять токены, API-ключи, пароли, cookies и личные PII** в тексты и комментарии GitHub Issues / PR, сообщения коммитов, `.mcp.json`, макеты Figma или `docs/**`.
3. **Никогда не показывать реальные ключи и личные координаты дома на скриншотах PR или в тестовых фикстурах** — только синтетические или замазанные данные.
4. **Никогда не обходить хуки безопасности** (`--no-verify`) для скрытия найденного секрета — нужно устранять первопричину.
5. **`.env.example` используется только для документации** (пустые значения или явные плейсхолдеры `<PLACEHOLDER>`); реальные значения хранятся только в gitignored `.env` или в менеджере секретов.

## 2. Запрещённые файлы (блокируются `.gitignore`, хуками и CI)

- Файлы окружения: `.env`, `.env.*` *(кроме `.env.example`)*
- Ключи и профили Apple / App Store Connect: `AuthKey_*.p8`, `*.p8`, `*.p12`, `*.mobileprovision`
- Ключи Android и Firebase: `*.keystore`, `*.jks`, `google-services.json`, `GoogleService-Info.plist`
- Облачные сервис-аккаунты и SSH-ключи: `*service-account*.json`, `*service_account*.json`, `*credentials*.json`, `*.pem`, `*.key`, `id_rsa*`, `id_ed25519*`, `.secrets/**`

## 3. Четырёхслойная автоматическая защита

| Слой | Механизм | Что блокирует |
| --- | --- | --- |
| **1. Исключения Git** | [`.gitignore`](.gitignore) | Предотвращает случайный `git add` для `.env*`, ключей подписи, сервис-аккаунтов и `.secrets/` |
| **2. Кросс-агентный pre-tool охранник** | [`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py), подключённый в [`.agents/hooks.json`](.agents/hooks.json) *(Antigravity)*, [`.claude/settings.json`](.claude/settings.json) *(Claude Code + нативный `permissions.deny`)*, [`.codex/hooks.json`](.codex/hooks.json) *(Codex `Bash` и `apply_patch`)*, [`.gemini/settings.json`](.gemini/settings.json) *(Gemini CLI)* и [`.cursor/hooks.json`](.cursor/hooks.json) *(Cursor)* | Перехватывает запись/правку файлов, патчи, shell-редиректы, литералы секретов в командах (`git`, `gh`, `curl` и т.д.), `--no-verify` и `--force` **до** выполнения |
| **3. Локальные Git-хуки** | [`.githooks/pre-commit`](.githooks/pre-commit), [`commit-msg`](.githooks/commit-msg), [`pre-push`](.githooks/pre-push) | Блокируют запрещённые файлы, секреты, крупные бинарники (> 5 МБ), неформатные коммиты и force-push в `main` во всех Orca worktree и для **любого** агента (автоматически запускают локальный `gitleaks`) |
| **4. Серверный CI** | [`.github/workflows/security.yml`](.github/workflows/security.yml) + [`pr-checks.yml`](.github/workflows/pr-checks.yml) | Прогоняют `scripts/check-secrets.py`, кросс-агентные тесты `secret-guard.py --self-test` и `gitleaks` по всей истории Git + сканируют заголовки и описания PR |

## 4. Планируемая архитектура хранения секретов (Stage 2)

До появления реальных ключей бэкенда, OAuth и релизов в сторах на Stage 2 фиксируется отдельный ADR (`docs/adr/`):

- **Локальная разработка**: gitignored `.env` с загрузкой из системного Keychain / CLI-менеджера секретов (например, 1Password CLI `op`, Doppler или Infisical — выбор на Stage 2).
- **CI/CD и релизы в сторах**: GitHub Actions Encrypted Secrets (`ASC_*`, `GPLAY_*`, сертификаты подписи) с минимальными правами и короткоживущими OIDC-токенами где возможно.
- **Мобильные клиенты**: никогда не зашивать привилегированные ключи (`service_role`, `client_secret` Strava, приватные ключи подписи) в сборки iOS/Android — все привилегированные обмены идут через бэкенд.

## 5. План действий при случайной утечке секрета

Любой секрет, попавший в удалённый репозиторий, считается скомпрометированным немедленно (удаление новым коммитом **недостаточно**):

1. **Немедленно отозвать и перевыпустить** ключ/токен у провайдера (GitHub, Apple, Google, Strava, Mapbox и т.д.).
2. **Очистить историю Git** (`git filter-repo` или BFG) и обновить ветки только после отзыва ключа.
3. **Проверить логи доступа** у провайдера на несанкционированное использование за окно утечки.
4. **Добавить регрессионное правило** в `scripts/check-secrets.py` / `.gitleaks.toml`, если паттерн токена не сработал.
