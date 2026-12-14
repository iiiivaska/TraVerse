# AI Code Review Guidelines & Closed-Loop Protocol

Canonical review constitution for **all** AI PR reviewers in **TraVerse** (tiered to conserve weekly `Claude Opus 5.5` quota; per founder decision **D-86 A**, neither OpenAI Codex GitHub App nor local Codex CLI is used):
- **Selective High-Risk AI PR Reviewer**: Antigravity on **`claude-opus-5-5`** (`--effort medium` by default, read-only PR review, publishing the structured marker below) — used selectively for large or high-risk PRs: new core modules, C++/JNI/KMP/SQLite/cryptography/anti-cheat, security/secrets/privacy, architecture/ADRs, and large multi-module features.
- **Standard AI PR Reviewer**: Antigravity on **`gemini-4-neon`** (`--effort medium`–`high`, separate read-only worker, publishing the structured marker below) — used for small fixes, CI/YAML/`Info.plist`/script tweaks, unit tests, and docs/chore PRs.
- **Author Self-Review**: `code-review` skill (Standards + Spec) before opening the PR.

---

## 1. Reviewer Output Contract

- **Language**: Write all review summaries and inline/PR comments in **Russian** (keep code identifiers, file paths, CLI commands, and canonical `CONTEXT.md` terms intact).
- **Signal over noise**: Be concise, specific, and grounded in exact `file:line` references and concrete failure scenarios. Never invent issues just to leave a comment.
- **Clean pass format**: If no `P0` or `P1` issues exist, state explicitly:
  > `Проверено: критичных проблем (P0/P1) не обнаружено.`
- **Never leak secrets or PII** in review comments.

---

## 2. Project Context Every Reviewer Must Check

Evaluate every diff against these repository sources of truth (read the relevant ones before flagging):

1. **`SECURITY.md`**: Zero secrets, API keys, signing certs, tokens, or personal home GPS coordinates in code, docs, configs, or screenshots.
2. **`CONTEXT.md`**: Canonical domain vocabulary (e.g., `Track`, `Route`, `Hex`, `Territory`, `Fog of War`, `Rider`, `Bike`, `Maintenance Schedule`, `Group Ride`, `Privacy Zone`).
3. **`PRODUCT.md` & `docs/adr/`**: Product non-goals (exploration & community first, not fitness/FTP coaching) and recorded architectural constraints.
4. **`docs/design/README.md`**: For any UI PR, verify it implements a founder-approved `[READY FOR DEV]` Figma section (never `[EXPERIMENTAL]` / `[WIP]`), reuses tokens/components, and handles cycling edge states.
5. **`docs/agents/delivery-workflow.md` & Linked Ticket**: Check whether all Acceptance Criteria, fresh tests (`tdd`), visual proof (for UI), and bug hypotheses are actually satisfied by the diff — not just checked off in text.

---

## 3. Severity Rubric: What IS a Bug vs. What Is NOT

### `[P0]` — Blocker (MUST fix before merge)
- **Security & Privacy**: Secret/token/credential/cert leak; auth/permission bypass; SQLi/XSS/command injection; leaking personal home/work coordinates outside Privacy Zones; storing privileged backend secrets in mobile app bundles.
- **Data Loss & Corruption**: Silent loss or corruption of offline recorded `Track` / `Ride` / unlocked `Hex` state or broken offline→online sync reconciliation.
- **Crashes & Broken Core Flows**: Guaranteed crash, deadlock, unhandled exception on main ride/map/import paths, or broken build/CI.
- **Legal / Platform ToS Violations**: Violating Strava API ToS (e.g., exposing one user's Strava data to others or ML training), Apple HealthKit / Google Health Connect rules, or map/tile provider licensing/caching limits (`docs/research/tech/`).
- **Process / Spec Breach**: Shipping UI without an approved `[READY FOR DEV]` Figma frame; violating an accepted ADR; leaving a ticket Acceptance Criterion unmet or faking test/verification evidence.

### `[P1]` — Real Bug / High-Risk Regression (MUST fix before merge)
- **Logic & Geo Math Errors**: Wrong H3 hex resolution/indexing, distance/mileage calculation, elevation/speed anti-cheat thresholds (car/train vs bike), timezone/unit mismatches.
- **Cycling & Mobile Edge-Case Failures**: Broken behavior on zero connectivity, GPS urban-canyon drift, tunnel dropouts, cafe pause point clusters, location/health/notification permission denial, or OS background-kill/resume.
- **Concurrency & Idempotency**: Race conditions, duplicate activity imports creating double mileage/hexes, rapid double-tap bugs, stale cache overwrites.
- **Performance, Battery & Outdoor UX**: Unbounded GPS polling / battery drain, memory leaks on map layers, unreadable low-contrast HUD in bright sunlight, or sub-44pt/48dp tap targets for gloved riding.
- **Missing Verification**: New non-trivial logic or bug fix shipped without a focused regression/behavior test at the public seam.

### `[P2]` — Improvement (Non-blocking — author discretion)
- Minor readability improvements, small helper extractions, or clearer error messages without correctness/security impact.
- Widespread noise comments (narration of "what the code does", decorative banners, redundant docblocks repeating signatures) or extra `.md` docs inside internal L1–L3 monorepo modules — briefly remind of the `WHY / INVARIANT` only policy without blocking merge (unless a comment actively misstates a critical invariant, which is `[P1]`).

### Explicitly NOT Bugs (DO NOT Flag — Zero Nitpicks)
- Formatting, whitespace, trailing commas, or import order (handled by linters/formatters).
- Subjective variable/function renaming that does not violate `CONTEXT.md` or cause genuine ambiguity.
- Missing comments or docblocks on self-evident code — TraVerse follows a `WHY / INVARIANT` only policy (only rare 1-line comments for hidden external traps, platform constraints, or legal/ABI invariants).
- Speculative over-engineering ("what if we need multi-region sharding in 5 years?").
- Complimentary filler or nitpicking already-documented deliberate trade-offs in `docs/adr/`.

---

## 4. Required Review Output Format

For each finding, use this exact structure:

```markdown
- **[P0|P1|P2] `path/to/file.ext:LINE` — Краткая суть проблемы**
  - **Почему это проблема / сценарий поломки**: конкретное условие (офлайн, обрыв GPS, дубль импорта, нарушение ADR и т.д.).
  - **Как исправить**: минимальное, точное направление правки.
```

End with a 1-line summary:
`Итого: P0: <n>, P1: <n>, P2: <n> — <Готово к мерджу | Нужны правки по P0/P1>.`

### Structured Marker for `AI Code Review Gate`

Every Antigravity AI Code Review comment MUST include this exact HTML comment marker on the evaluated PR head commit:

```markdown
<!-- ai-review:antigravity head=<SHA> reviewer=<claude-opus-5-5|gemini-4-neon> verdict=<APPROVE|REQUEST_CHANGES> -->
```

- `head`: 7–40 hex characters matching the PR's current `headRefOid` prefix.
- `reviewer`: non-empty model slug (`claude-opus-5-5` selectively for large/high-risk PRs — new core modules, C++/JNI/KMP/SQLite/crypto/anti-cheat, security/secrets/privacy, architecture/ADRs, large multi-module features; `gemini-4-neon` for small fixes, CI/YAML/`Info.plist`/script tweaks, unit tests, and docs/chore PRs).
- `verdict`: `APPROVE` (zero blocking `P0`/`P1` findings) or `REQUEST_CHANGES` (blocking `P0`/`P1` findings remain).

Recommended helper (auto-resolves PR `headRefOid`, runs `scripts/check-secrets.py`, and posts the comment):

```bash
python3 scripts/check-pr-merge-gate.py <PR_NUM> --post-review \
  --reviewer claude-opus-5-5 \
  --verdict APPROVE \
  --body-file /tmp/pr-review.md
```

---

## 5. Closed-Loop Agent Response Protocol & Hard Merge Blocker

**AI Code Review is a hard merge blocker** enforced at two layers (Codex GitHub App and local Codex CLI are **not** used per founder decision D-86 A):
- **GitHub UI Commit Status (`.github/workflows/ai-review-gate.yml`)**: publishes **`AI Code Review Gate`** directly on the PR's head SHA (`🟡 Pending` until an Antigravity review marker exists for the latest SHA, `❌ Failure` on `verdict=REQUEST_CHANGES` or unresolved review threads, `✅ Success` only when the latest valid marker on `headRefOid` has `verdict=APPROVE` with 0 unresolved threads). Legacy `Codex Code Review Gate` statuses on previously opened PRs are ignored.
- **Cross-agent Pre-Tool Hook (`.agents/hooks/secret-guard.py` → `scripts/check-pr-merge-gate.py`)**: physically **denies `gh pr merge`** across Antigravity, Claude Code, Codex, Gemini CLI, and Cursor while CI is not green, Antigravity AI Code Review is missing/stale/requested changes, or any unresolved review thread remains.

When a local agent (Antigravity, Claude Code, Gemini CLI, Cursor, Orca worker) opens or maintains a PR:

1. **Wait for CI + Antigravity AI Code Review**: Run `python3 scripts/check-pr-merge-gate.py <PR> --wait` (waits until CI checks and Antigravity AI Code Review complete on the latest `headRefOid`, returning exit `0` only when clear to merge or exit `1` immediately on failures/`REQUEST_CHANGES`).
   - Also inspect PR comments (`gh pr view <PR> --comments`) and inline review threads (`gh api repos/iiiivaska/TraVerse/pulls/<PR>/comments`).
   - Never invoke local `codex` or comment `@codex review` — Antigravity reviewers (`claude-opus-5-5` / `gemini-4-neon`) publish the `<!-- ai-review:antigravity ... -->` marker directly.
2. **Mandatory Critical Triage of Every AI Review Comment**:
   - Evaluate every finding against actual source code, tests, `CONTEXT.md`, and accepted `docs/adr/` specs before touching code — **never edit code blindly "just to appease a reviewer"**.
   - **Valid `[P0]` / `[P1]`**: fix the root cause on the **same PR branch**, add a focused regression test (`tdd`), re-run local checks (`verification-before-completion`), push, reply in the PR thread with the fix summary + commit SHA, resolve the thread, request Round 2 Antigravity re-review on the new SHA, and re-watch CI + `check-pr-merge-gate.py <PR> --wait`.
   - **False positive, nitpick, or speculative micro-race outside the documented contract**: reject it explicitly — reply concisely in Russian in the PR thread citing the exact `file:line`, `CONTEXT.md` term, or `docs/adr/` invariant explaining why the current code is intentional, and **resolve the thread** instead of adding speculative defensive churn.
3. **Handle `[P2]` Pragmatically**: Apply only if trivial and strictly safer; otherwise briefly acknowledge, resolve, and do not delay merge.
4. **Hard Stop-Gap After 2 Rounds (Max `≤ 2` Review Rounds)**:
   - Automated fix → re-review loops are strictly capped at **2 rounds** per PR.
   - If open or disputed `[P0]`/`[P1]` threads remain after Round 2, the worker **MUST STOP immediately** (never launch Round 3+ silently), leave a concise Russian summary of the unresolved threads, and **escalate the thread list to the coordinator (`orca orchestration ask`) / founder for arbitration**.
