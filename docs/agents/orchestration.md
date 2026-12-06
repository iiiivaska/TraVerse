# Orca Orchestration & Model Routing Policy

Canonical role, model, and effort routing rules for multi-agent runs in Orca (`orchestration` skill).

## 1. Role & Agent Split

- **Orchestrator (Coordinator)**: **Antigravity (`--agent antigravity`)** running the latest **Gemini Neon** model (baseline: `gemini-4-neon`). Plans the batch, chooses worker model + `--effort`, supervises progress, resolves questions, and integrates results.
- **Creative, Market & Web Research Workers**: **Codex (`--agent codex`)** running the latest **Sol** or **Astra** model (baseline: `gpt-6.2-sol`, `gpt-6.2-astra`). Owns:
  - Market & competitor research (`docs/research/market/`), App Store / Google Play review mining, web searches
  - Product positioning, naming & collision audits (`docs/product/gtm/`), copywriting, ASO, marketing loops, monetization/pricing research
- **Technical Research & Engineering Workers**: **Antigravity (`--agent antigravity`)** running the latest **Gemini Neon** model (baseline: `gemini-4-neon`) in isolated worker sessions. Owns:
  - Technical, geospatial, mapping, routing, API/ToS, and MAU unit-cost spikes (`docs/research/tech/`)
  - Architecture, ADRs, interactive prototypes (`docs/design/`), feature implementation, TDD/tests, debugging, and code reviews

## 2. Dynamic Latest-Version Selection

Treat `gpt-6.2-sol`, `gpt-6.2-astra`, and `gemini-4-neon` as the baseline as of Dec 2026, not a frozen pin:

- Always prefer the **newest available version** in the matching model family (`gpt-<latest>-sol`, `gpt-<latest>-astra`, `gemini-<latest>-neon`) exposed by the local Orca / CLI model catalog.
- When newer versions release (e.g., `6.3+` / `7.x` for Sol/Astra or `4.5+` / `5.x` for Neon), automatically switch to the newest matching family model without waiting for a manual doc edit.

## 3. Complexity → Model & Effort Selection

The orchestrator selects the exact model variant and `--effort` per task complexity (passing both `--model` and `--effort` together on `orca orchestration worker-start`):

| Work Type & Complexity | Agent | Model Family | Effort |
| --- | --- | --- | --- |
| Simple web lookup, naming/domain/store check, short copy draft | `codex` | Latest **Sol** (`gpt-6.2-sol`) | `medium` (or `low` for trivial checks) |
| Deep multi-source market/competitor teardown, pricing/review synthesis, GTM/ASO strategy | `codex` | Latest **Astra** (`gpt-6.2-astra`) or **Sol** (`gpt-6.2-sol`) | `high`–`xhigh` (`max` only for exhaustive multi-source synthesis) |
| Scoped technical lookup, small fix, focused unit test | `antigravity` | Latest **Neon** (`gemini-4-neon`) | `medium` |
| Deep geo/API/ToS/unit-cost spike, architecture, prototype, multi-file feature, code review | `antigravity` | Latest **Neon** (`gemini-4-neon`) | `high`–`xhigh` |

## 4. Orca Dispatch Hygiene

- Load the version-matched guide first (`orca skills get orchestration` and `references/parallel-start.md` for parallel fan-out).
- Start independent workers in parallel (up to ~4 at once) in isolated Git worktrees (`--worktree new-child --name <short-slug>`) with `--environment local` and `--spec-file <path>` (write multiline specs to files rather than shell heredocs).
- Instruct every worker to claim its GitHub issue (`gh issue edit <n> --add-assignee @me`), commit its deliverable on its worktree branch, post a concise resolution summary on the issue (or leave closure to the coordinator if specified), and finish with `worker_done`.
- Never poll workers in a loop; end the coordinator turn after dispatching and let Orca wake the coordinator as workers finish.
