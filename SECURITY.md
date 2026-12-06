# Security & Secret Hygiene Policy

TraVerse handles sensitive location data (GPS Tracks, home/work privacy zones) and third-party developer credentials (Strava, Apple App Store Connect, Google Play Console, map/backend providers). Zero secrets or private user data may ever enter Git history, GitHub Issues, Pull Requests, or screenshots.

## 1. Non-Negotiable Rules (Humans & AI Agents)

1. **Never commit secrets or signing artifacts** to any branch (including `main`, feature branches, and `pr-assets`).
2. **Never paste tokens, API keys, passwords, cookies, or personal PII** into GitHub Issue bodies, Issue comments, PR descriptions, commit messages, `.mcp.json`, or `docs/**`.
3. **Never include real credentials or personal home GPS coordinates in PR screenshots or test fixtures** — use synthetic/redacted fixtures only.
4. **Never bypass security hooks** (`--no-verify`) to silence a secret finding; fix the root cause instead.
5. **Use `.env.example` for documentation only** (empty values or obvious `<PLACEHOLDER>` strings); keep real values in gitignored local `.env` or a dedicated secret manager.

## 2. Forbidden Files (Blocked by `.gitignore`, Git Hooks & CI)

- Environment files: `.env`, `.env.*` *(except `.env.example`)*
- Apple signing & App Store Connect keys: `AuthKey_*.p8`, `*.p8`, `*.p12`, `*.mobileprovision`
- Android & Firebase credentials: `*.keystore`, `*.jks`, `google-services.json`, `GoogleService-Info.plist`
- Cloud / Service Accounts & SSH keys: `*service-account*.json`, `*service_account*.json`, `*credentials*.json`, `*.pem`, `*.key`, `id_rsa*`, `id_ed25519*`, `.secrets/**`

## 3. Four-Layer Automated Defense

| Layer | Mechanism | What it blocks |
| --- | --- | --- |
| **1. Ignore rules** | [`.gitignore`](.gitignore) | Prevents accidental `git add` of `.env*`, signing keys, service accounts, and `.secrets/` |
| **2. Cross-agent pre-tool guards** | [`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py) wired into [`.agents/hooks.json`](.agents/hooks.json) *(Antigravity)*, [`.claude/settings.json`](.claude/settings.json) *(Claude Code + native `permissions.deny`)*, [`.codex/hooks.json`](.codex/hooks.json) *(Codex `Bash` & `apply_patch`)*, [`.gemini/settings.json`](.gemini/settings.json) *(Gemini CLI)*, and [`.cursor/hooks.json`](.cursor/hooks.json) *(Cursor)* | Intercepts file writes, patches, and shell commands (`git`, `gh`, redirects, secret literals) *before* execution across every supported AI runtime |
| **3. Local Git hooks** | [`.githooks/pre-commit`](.githooks/pre-commit), [`commit-msg`](.githooks/commit-msg), [`pre-push`](.githooks/pre-push) | Blocks forbidden files, secret literals, large binaries (>5 MiB), non-Conventional commits, and force-pushes to `main` across all Orca worktrees and **any** agent or human (chains local `gitleaks` automatically) |
| **4. Server-side CI** | [`.github/workflows/security.yml`](.github/workflows/security.yml) + [`pr-checks.yml`](.github/workflows/pr-checks.yml) | Runs `scripts/check-secrets.py`, cross-agent `secret-guard.py --self-test`, and `gitleaks` across full history, and scans PR titles/bodies on every push and PR |

## 4. Planned Secret Management Architecture (Stage 2)

Before Stage 2 engineering introduces real backend, OAuth, or store-release credentials, lock an explicit Secret Management ADR (`docs/adr/`):

- **Local development**: gitignored `.env` loaded via OS keychain / secret CLI (e.g., 1Password CLI `op`, Doppler, or Infisical — chosen in Stage 2).
- **CI/CD & Store Releases**: GitHub Actions Encrypted Repository/Environment Secrets (`ASC_*`, `GPLAY_*`, signing certs) with least-privilege scopes and short-lived OIDC tokens where supported.
- **Mobile clients**: never embed privileged secret keys (`service_role`, Strava `client_secret`, private signing keys) inside iOS/Android app bundles; route privileged exchanges through the backend.

## 5. Incident Response (If a Secret Is Ever Exposed)

Treat any pushed secret as compromised immediately — removing it in a follow-up commit is **not** sufficient:

1. **Revoke & rotate** the exposed credential immediately at the provider (GitHub, Apple, Google, Strava, Mapbox, etc.).
2. **Purge Git history** (`git filter-repo` or BFG) and force-update refs only after rotation.
3. **Audit access logs** at the provider for unauthorized usage during the exposure window.
4. **Add a regression rule** to `scripts/check-secrets.py` / `.gitleaks.toml` if the token pattern was missed.
