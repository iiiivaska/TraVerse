# Branching, Merging & Semantic Versioning Policy

Canonical Git branching, milestone, release, and versioning contract for all human contributors and AI agents (**100% Antigravity / Gemini**, Gemini CLI, Orca workers) in **TraVerse**.

## 1. Core Model: Trunk-Based Development (NO Long-Lived `develop` / `epic` Branches)

Parallel AI agents running in isolated Orca worktrees suffer severe merge-conflict drift on long-lived `develop` or `epic/*` branches. TraVerse therefore uses **Trunk-Based Development + Short-Lived Store Release Branches**:

- **`main` is the single always-releasable trunk.** Every commit on `main` must pass CI (`Security & Secret Scan` + `PR Hygiene & Harness Checks` + app/backend test suite once Stage 2 code starts). Never force-push or delete `main` (enforced by `.githooks/pre-push`).
- **Milestones (вехи) live in GitHub Milestones & Wayfinder Maps — NOT long-lived Git branches.** Unfinished multi-ticket features merge into `main` incrementally in small vertical slices behind **Feature Flags** (off by default until the milestone is complete).
- **Every task runs in a short-lived branch + dedicated Orca worktree** (target lifetime: hours to 2–3 days max).

## 2. Branch Taxonomy

| Branch Pattern | Base | Merges Into | Lifetime | Purpose |
| --- | --- | --- | --- | --- |
| `main` | — | — | Permanent | Always-green, releasable trunk. |
| `<type>/issue-<N>-<slug>` | `main` | `main` (Squash & Merge) | Short (≤ 3 days) | One task / ticket (`feat`, `fix`, `docs`, `chore`, `refactor`, `test`, `ci`, `research`, `product`, `design`). Always 1 Orca worktree = 1 branch. |
| `release/v<MAJOR>.<MINOR>` | `main` | Tag `v<MAJOR>.<MINOR>.<PATCH>` + cherry-pick fixes back to `main` | Short (store review window, ~1–7 days) | Stabilization freeze for TestFlight / Google Play beta or App Store / Play Store submission while `main` keeps moving. Only `fix/*` bugfixes allowed; no new features. Deleted after release ships & fixes sync to `main`. |
| `hotfix/v<MAJOR>.<MINOR>.<PATCH>-<slug>` | Tag `vX.Y.Z` | Tag `vX.Y.(Z+1)` + cherry-pick to `main` | Hours | Urgent production crash/security fix for a live store build when `main` already moved ahead. |
| `pr-assets` | Orphan | Never merged | Permanent (orphan) | Private PR review screenshots uploaded via `./scripts/pr-screenshot.sh`. Never merge into `main`. |

## 3. Sync, Merge & Cleanup Rules (Mandatory for All Agents)

1. **Stay fresh against `main`**: before opening a PR (and before merging if `main` moved), rebase onto `origin/main` (`git fetch origin && git rebase origin/main`) and re-run verification checks (`verification-before-completion`).
2. **Squash & Merge by default**: merge task PRs into `main` via **Squash & Merge** (`gh pr merge <PR> --squash --delete-branch`) so `main` stays strictly linear, every PR equals one clean Conventional Commit, and reverting a regression is a single `git revert`.
3. **Zero stale branches**:
   - GitHub repository setting `delete_branch_on_merge` is enabled (automatically deletes merged remote task branches).
   - After a PR is merged, delete the local task branch and close/remove its Orca worktree once no longer needed.
   - Never leave abandoned branches or duplicate branches for the same issue.
4. **All changes to GitHub `origin/main` go through a Pull Request**: NEVER run direct `git push origin main` (blocked by `.agents/hooks/secret-guard.py`). Even small harness, CI, or docs maintenance must be pushed on a short-lived branch (`chore/<slug>` / `docs/<slug>`), reviewed via PR + CI + `AI Code Review Gate` (Antigravity `gemini-4-carbon` / `gemini-4-neon`; 100% Gemini-only — no Claude, Codex, or OpenAI), and landed via `gh pr merge <PR> --squash --delete-branch` (local `main` only fast-forwards from `origin/main` via `./scripts/sync-main.sh`).

## 4. Semantic Versioning (`SemVer`) & Mobile Store Build Numbers

TraVerse follows **Semantic Versioning 2.0.0** (`vMAJOR.MINOR.PATCH`), anchored via annotated Git tags (`git tag -a vX.Y.Z -m "Release vX.Y.Z"`):

- **Pre-1.0 (`v0.Y.Z`)**:
  - `v0.1.0` — first internal alpha (TestFlight Internal / Play Internal Track).
  - `v0.Y.0` — each new milestone beta (`M1`, `M2`, `M3`...).
  - `v0.Y.Z` — bugfix builds within a pre-1.0 milestone.
- **Public Launch (`v1.0.0`+)**:
  - **MAJOR (`X.0.0`)**: breaking backend/API/sync schema change or major generational app milestone.
  - **MINOR (`x.Y.0`)**: backwards-compatible user-facing feature release.
  - **PATCH (`x.y.Z`)**: bugfix / hotfix / crash patch without new features.
- **iOS & Android Mapping (Stage 2+)**:
  - User-visible version (`CFBundleShortVersionString` on iOS, `versionName` on Android) = `MAJOR.MINOR.PATCH` (without leading `v`).
  - Monotonic build number (`CFBundleVersion` on iOS, `versionCode` on Android) = strictly increasing integer (e.g., CI build counter or `YYYYMMDDNN`), never reused across uploads to TestFlight / Google Play.
- **Release Notes & Changelog**:
  - Update root [`CHANGELOG.md`](../../CHANGELOG.md) *(Russian, Keep a Changelog format)* under `[Unreleased]` as notable user-facing work merges, and cut a versioned section + GitHub Release (`gh release create vX.Y.Z`) on every tagged release.

## 5. Store Pre-Submission Compliance Gate (`release/vX.Y` — iOS & Android)

Every iOS (TestFlight external beta / App Store) and Android (Google Play) release candidate on `release/vX.Y` MUST pass the automated + manual compliance gate powered by **[`mjmirza/app-store-compliance`](https://github.com/mjmirza/app-store-compliance)** (128 rejection patterns, `PrivacyInfo.xcprivacy` / Data safety checks, and 117 tracked regulatory deadlines; kept outside the repo in `~/repositories/app-store-compliance` to preserve license boundaries):

1. **Automated code/manifest scan (local + CI + cross-agent pre-submit hook)**:
   - Run locally before uploading any build:
     ```bash
     ./scripts/check-store-compliance.sh --bootstrap --platform ios     # iOS (or --platform both)
     ```
   - `.agents/hooks/secret-guard.py` automatically runs this guard across all 5 agents before any store upload/submit command (`asc`, `fastlane`, `xcrun altool/notarytool`, `xcodebuild -exportArchive`, `gplay`, `gradle publishReleaseBundle`, `eas submit`), hard-blocking (`deny`) on exit code `2` (`[CRITICAL]` rejection risks).
   - `.github/workflows/store-compliance.yml` runs the pinned playbook commit on every `release/v*` push/PR (and on manual `workflow_dispatch`) and posts the report to `$GITHUB_STEP_SUMMARY`.
2. **Manual reviewer readiness & qualitative audit**:
   - Pair the automated scan with the `apple-appstore-reviewer` skill (codebase review for Apple 5.1.3 HealthKit `hk.sqlite` isolation, `Privacy Zone`, StoreKit 2 / RevenueCat restore flows, Location Always/WhenInUse strings, and zero-login core loop).
   - Walk `~/repositories/app-store-compliance/docs/PRE-SUBMISSION-CHECKLIST.md`, check all upcoming regulatory deadlines surfaced by the guard, and fill App Review Notes using `~/repositories/app-store-compliance/templates/REVIEW-NOTES-TEMPLATE.md`.
   - Refresh the local playbook rules periodically before a release with `./scripts/check-store-compliance.sh --update` (and update the pinned SHA in `scripts/check-store-compliance.sh` & `.github/workflows/store-compliance.yml` after auditing upstream diffs).

## 6. Unified Release Flow on GitHub Environments & `release-please` (`#160`)

TraVerse runs a `$0` unified release and promotion pipeline natively inside GitHub Actions with **GitHub Environments** (`internal`, `staging`, `production`) and **`release-please`**:

### 6.1 Provisioning GitHub Environments & Workflow PR Permissions

Run the idempotent provisioner (safe `--dry-run` by default; pass `--apply` to mutate live GitHub settings):

```bash
./scripts/setup-github-environments.sh --dry-run
./scripts/setup-github-environments.sh --apply
```

It configures:
- **Repository Actions workflow permissions**: keeps `default_workflow_permissions=read` (least privilege) and enables `can_approve_pull_request_reviews=true` so `release-please` can open and maintain rolling Release PRs without a personal PAT.
- **Three GitHub Environments** with secret isolation and custom branch/tag deployment policies:
  - `internal` — no required reviewers; allowed branches: `main`, `release/v*`, `hotfix/v*`.
  - `staging` — no required reviewers; allowed branches/tags: `main`, `release/v*`, `hotfix/v*`, `v*`.
  - `production` — **Required Reviewer: `iiiivaska`** with `prevent_self_review: false` (so the solo founder can 1-click approve from GitHub Web / GitHub Mobile); allowed branches/tags: `main`, `release/v*`, `hotfix/v*`, `v*`.

### 6.2 Rolling Release PR & Chained Promotion (`main` → `staging` → Approve → `production`)

- **Version SSOT**: root [`VERSION`](../../VERSION), [`.release-please-manifest.json`](../../.release-please-manifest.json), and [`release-please-config.json`](../../release-please-config.json) (also syncs `MARKETING_VERSION` in `apps/ios/TraVerseApp/project.yml` and generates Russian sections in root [`CHANGELOG.md`](../../CHANGELOG.md)).
- **Layer-0 SDK decoupling**: `release-please` versions only the TraVerse product release (`vX.Y.Z`). Downstream Layer-0 SDK immutable tags (`ADR-005` Gate 8, `.github/workflows/split-push-sdk.yml`) remain strictly decoupled.
- **Zero-PAT chained promotion** (`.github/workflows/release-please.yml`):
  1. On normal `push` to `main`, `release-please` opens/updates a rolling Release PR (`chore(release): выпустить vX.Y.Z`; `.github/workflows/pr-checks.yml` exempts `github-actions[bot]` on `release-please--*` branches from human PR-template body sections while keeping Conventional Title + Secret Scan intact).
  2. Merging the Release PR creates annotated tag `vX.Y.Z` + GitHub Release and immediately chains inside the same workflow via `needs.release-please.outputs.release_created == 'true'` (bypassing GitHub's `GITHUB_TOKEN` cross-workflow trigger restriction without any PAT):
     - **`staging-android`** (`.github/workflows/android-release-reusable.yml`, `environment: staging`): builds APK + AAB using cached NDK r28 Valhalla 3.9.3 SDK (`./scripts/build-android-release.sh --both`), verifies Gate 3 + Store Compliance, and signs SLSA build provenance via GitHub OIDC (`actions/attest-build-provenance@v2`).
     - **`deploy-staging`** (`environment: staging`): runs Store Compliance (`--platform both`), optional Cloudflare Pages `staging` preview deploy (`wrangler@3.114.17`), and HTTPS smoke healthchecks on `https://traverse-bike.pages.dev/{,privacy/,terms/}` (HTTP 200 + `Content-Security-Policy` `form-action 'none'` + `Referrer-Policy: no-referrer`) and R2 `catalog.json`.
     - **Single 1-Click Approval Frontier (`environment: production`)**: **`production-android`** (builds signed production APK + AAB with isolated `production` keystore/runtime secrets, `require_signed: true` on live runs, and OIDC provenance), **`deploy-production-site`** (deploys `site/` via pinned `wrangler@3.114.17` with post-deploy HTTPS smoke healthcheck and non-interactive `--yes` rollback on failure), and opt-in **`promote-testflight-rc`** (`run_testflight_rc=true`) all wait behind the exact same single `production` approval click.
     - **`promote-production`** (runs after `production-android` + `deploy-production-site` with zero second approval prompt): verifies SHA-256 checksums, hard-rejects any `*-unsigned.apk` on live runs (`dry_run=false`), and attaches signed `android-release.apk`, `android-release.aab`, and `SHA256SUMS.txt` to GitHub Release `vX.Y.Z`.
  3. Both reusable mobile release workflows (`android-release-reusable.yml` and `ios-testflight-reusable.yml`) verify any non-empty `inputs.ref` against official `origin` refs (`main`, `release/v*`, `hotfix/v*`, `tags/v*`) in an isolated `refs/trusted/*` namespace immediately after checkout and before build/secret steps, blocking raw fork/PR commit SHAs.
  4. Manual re-promotion or dry-run is available anytime via `workflow_dispatch` inputs `promote_tag`, `dry_run`, and `run_testflight_rc`.

### 6.3 Workflow-to-Environment Binding Matrix

| Workflow | Environment Binding | Trigger / Behavior |
| --- | --- | --- |
| `.github/workflows/release-please.yml` | `staging` → `production` | Auto on `main` push + manual `workflow_dispatch` (`promote_tag`, `dry_run`, `run_testflight_rc`) |
| `.github/workflows/android-release-reusable.yml` | `internal` / `staging` / `production` | Reusable (`workflow_call`) + manual `workflow_dispatch`; Gate 3 + OIDC provenance attestation |
| `.github/workflows/testflight-internal.yml` | `internal` (when `upload_to_asc=true`) | Manual 1-click TestFlight Internal button |
| `.github/workflows/testflight-external.yml` | `staging` (when `upload_to_asc=true`) | Manual 1-click TestFlight External Beta button |
| `.github/workflows/testflight-rc.yml` | `production` (when `upload_to_asc=true`) | Manual 1-click TestFlight Release Candidate button (1-click Approve) |
| `.github/workflows/region-pack-publish-r2.yml` | `staging` (`dry_run=true`) / `production` (`dry_run=false`) | Manual R2 Region Pack build & publish |
| `.github/workflows/split-push-sdk.yml` | `production` on `Job 2: publish` (`dry_run=false`) | Manual Layer-0 SDK downstream mirror (`ADR-005`) |
