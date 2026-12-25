### Purpose

Resolve one stable target, run two independent assessments, synthesize a design critique, persist a snapshot, and ask the user what to improve next. The chat response is the primary deliverable; the persisted snapshot is its archive.

### Hard Invariants

- Both Assessment A (holistic design review) and Assessment B (mechanical code & browser evidence) are required on web targets. Native platforms run Assessment A alone (see Assessment Orchestration).
- Whenever a sub-agent tool is exposed, Assessment A and Assessment B SHOULD run as two isolated sub-agents so deterministic findings never anchor design judgment. If running sequentially in a single context, complete Assessment A fully before collecting Assessment B evidence and note `⚠️ DEGRADED: single-context (<reason>)` on the first line.
- Viewable targets require browser or simulator inspection when available. Any local server started only for critique must be stopped before reporting unless the user asks to keep it.
- Write the entire report first and place the closing questions last, with nothing after them. A run that ends with neither targeted questions nor a literal `Questions skipped: <reason>` line is incomplete.

### Setup

1. **Resolve the target** to a concrete file path or URL, preferring a source path over a dev-server URL when both refer to the same surface because paths stay stable while ports drift.
2. **Read `.impeccable/critique/ignore.md`** if present and silently drop matching findings. It is the only prior-run input the review and its scores consume.

### Assessment Orchestration

**Native platforms** (`ios` / `android` / `adaptive`): Assessment B web browser checks do not apply. Run Assessment A directly against source and simulator/device captures using [ios.md](ios.md) / [android.md](android.md); this is the complete native method and carries no degraded banner.

On web targets, delegate Assessment A and Assessment B to separate sub-agents when available so neither sees the other's output until synthesis. Desktop apps run sequentially so both agents do not drive one window at once. When no sub-agent tool is available (or in a read-only/delegated run), read [critique-rubric.md](critique-rubric.md), finish Assessment A completely, then run Assessment B, synthesize, and declare the method in the report header (closing delegated runs with `Questions skipped: delegated run`).

When browser automation is available, each assessment opens its own fresh tab rather than reusing an existing tab (except desktop apps).

### Assessment A: Design Review

Read relevant source files and visually inspect the live page when browser automation is available; think like a design director. When the app cannot run and committed visual-regression goldens or screenshot fixtures exist, inspect them and verify their target and freshness against current tokens, CSS, components, or assets.

Evaluate:
- **Design specificity:** Is the composition, interaction, and visual language grounded in this product, or could an unrelated product use it unchanged? Judge this before seeing detector output.
- **Holistic design:** Hierarchy, information architecture, emotional fit, discoverability, composition, typography, color, accessibility, states, copy, and edge cases.
- **Cognitive load:** Consult the Cognitive Load Assessment in [critique-rubric.md](critique-rubric.md) and report checklist failures and decision points with more than four visible options.
- **Emotional journey:** Peak-end rule, emotional valleys, and reassurance at high-stakes moments.
- **Nielsen heuristics:** Consult the Heuristics Scoring Guide in [critique-rubric.md](critique-rubric.md) and score all ten heuristics from 0 to 4, marking any heuristic the mode-applicability rule allows as `n/a` rather than forcing a score.
- **Persona red flags:** Select personas using the table in [critique-rubric.md](critique-rubric.md), plus 1 to 2 project-specific personas from PRODUCT.md's `## Users` when present, and walk each through the primary action.

Pass the path to [critique-rubric.md](critique-rubric.md) when Assessment A runs in a sub-agent so the parent skips loading it; read it directly when A runs inline or on native targets.

Report every defect as its own finding (`F1`, `F2`, and so on) with P0-P3 severity, heuristic, location, what is wrong, and the fix, without capping or bundling so the next run can verify each one. For every heuristic below 4, name the findings whose fixes earn its next point (`F3, F7 -> 3`), P0 and P1 first. Return the design-specificity verdict, heuristic scores with next points, cognitive load, emotional journey, 2 to 3 strengths, every finding, persona red flags, and provocative questions.

### Assessment B: Mechanical Code and Browser Evidence

On web targets, Assessment B collects deterministic evidence independently of Assessment A until both finish:

1. **Source & style audit:** Check markup, stylesheets, and components against [craft-floor.md](craft-floor.md) and `DESIGN.md` tokens (contrast ratios, touch target sizes, overflow risks, broken images, hard-coded colors, semantic HTML, ARIA labels, keyboard focus, `prefers-reduced-motion`). Always report the exact files, URLs, and viewports inspected.
2. **Browser inspection (when available):** Open a fresh tab at desktop (`1440px`) and mobile (`390px`) viewports using MCP browser or Playwright tools; inspect computed styles, console errors, network failures, horizontal overflow, and screenshots across 3–5 representative views on multi-view targets.
3. **Desktop apps** (Electron, NW.js, CEF, WebView2): launch with a local-only DevTools port (`--remote-debugging-port=9222`, bound to `127.0.0.1`), keep the window visible on screen, inspect DOM/computed styles and capture screenshots via CDP (`Page.captureScreenshot`), and restore the window state afterward. Tauri on macOS (WKWebView) and Linux (WebKitGTK) expose no CDP: audit source only and note so in Run Notes.

Return mechanical findings and counts, browser console/layout findings, false positives, and any skipped or failed checks with concrete reasons.

### Generate Combined Critique Report

Synthesize both assessments into one cohesive design-director critique rather than concatenating them, calling out agreement, issues only the detector caught, and detector false positives. Present the full structured report in chat rather than a summary and link.

Codex final-answer note: `$impeccable critique` produces a full report artifact, so the chat response should exceed concise close-out length. Never title it "Critique Summary" unless asked for a summary.

#### Report header provenance

Declare the method on the first line:
- Dual-agent: `Method: dual-agent (A: <agent-id> · B: <agent-id>)`
- Degraded: `⚠️ DEGRADED: single-context (<reason>)`
- Native: `Method: design review only (detector not applicable, native platform)`

#### Design Health Score
> *Use Assessment A's scores and the rating bands under [Scoring the report](#scoring-the-report).*

| # | Heuristic | Score | Key Issue |
|---|-----------|-------|-----------|
| 1 | Visibility of System Status | ? | [specific finding and next point, or "n/a" if solid] |
| 2 | Match System / Real World | ? | |
| 3 | User Control and Freedom | ? | |
| 4 | Consistency and Standards | ? | |
| 5 | Error Prevention | ? | |
| 6 | Recognition Rather Than Recall | ? | |
| 7 | Flexibility and Efficiency | ? | |
| 8 | Aesthetic and Minimalist Design | ? | |
| 9 | Error Recovery | ? | |
| 10 | Help and Documentation | ? | |
| **Total** | | **??/[applicable max]** | **[Rating band]** |

The applicable maximum is 4 times the number of scored heuristics (never print `/40` over a partial set). Score honestly: a 4 means genuinely excellent, and most real interfaces land between 20 and 32 out of 40. On Persuade and Experience surfaces, heuristics 7, 10, or any genuinely inapplicable heuristic may be marked `n/a` with a one-line reason, renormalizing the total and rating band (for example **24/32**) and recording both `max_score` and `na_heuristics` in the snapshot.

#### Design Specificity Verdict

**Start here.** State whether the work feels authored for this product or category-interchangeable.
- **LLM assessment:** Unanchored evaluation of coherence, structural sameness, category-interchangeable choices, and missed product character.
- **Deterministic scan:** Summarize detector counts, file locations, newly caught issues, and false positives. On native platforms, write `not applicable (native platform)` instead.
- **Visual overlays:** If injection succeeded, note that overlays are visible in the **[Human]** tab and summarize console output; if injection failed, say no reliable overlay is available and give the fallback signal.

#### Overall Impression
A brief gut reaction covering what works, what fails, and the single biggest opportunity.

#### What's Working
Highlight 2 to 3 specific strengths and why they work.

#### Priority Issues
List the 3 to 5 highest-impact problems ordered by importance, tagged with **P0-P3 severity**:
- **[F? · P?] What:** Name the problem clearly.
- **Why it matters:** How it hurts users or product goals.
- **Fix:** Concrete fix.
- **Suggested command:** From $impeccable adapt, $impeccable animate, $impeccable audit, $impeccable bolder, $impeccable clarify, $impeccable colorize, $impeccable critique, $impeccable delight, $impeccable distill, $impeccable document, $impeccable harden, $impeccable layout, $impeccable onboard, $impeccable optimize, $impeccable overdrive, $impeccable polish, $impeccable quieter, $impeccable shape, $impeccable typeset.

#### Persona Red Flags
> *Use Assessment A's selected personas from [critique-rubric.md](critique-rubric.md) plus 1 to 2 project personas from PRODUCT.md `## Users` and `## Brand Commitments` when PRODUCT.md has a `## Users` section.*

Walk each persona through the primary action and name the exact elements and interactions that fail them rather than generic persona traits.

#### Minor Observations
Brief notes on smaller issues worth fixing.

#### Questions to Consider
Provocative questions that could unlock stronger solutions.

#### All Findings
Give the total count in chat (or the full table when no snapshot is saved). List every surviving finding one per row: `| ID | P | H | Where | What | Fix |`.

#### Run Notes
Final chat only (exclude from persisted snapshot body so stale persistence status is never archived). Compactly report each skipped or failed step with the observed reason and fallback used, plus final snapshot write and trend status.

Codex Run Notes also report target slug, ignore list, assessment independence, CLI detector, browser visibility, overlay injection, live server cleanup, and temp-file cleanup.

Be direct, specific, and honest: name exact elements, state user impact, give concrete fixes (never "consider exploring"), prioritize ruthlessly, and never soften criticism.

### Deliver the Report

Deliver the complete report in chat before running any persistence steps, because composing straight into a file without delivering in chat fails the command. Continue after persistence with the trend line and closing questions.

### Since Last Run

Only when an earlier run left a snapshot: open the newest `.impeccable/critique/*.md` whose frontmatter `target_identity` matches this target, unless it says `closed: true`. Open it only after delivering the report, and **never** alter this report's scores or findings. Check each row of its `All Findings` table (or Priority Issues on older snapshots) against current code or what this run's assessments observed, marking each earlier ID `fixed`, `partly fixed`, `still open`, or `unchecked`.

### Persist the Snapshot (Optional)

Deliver the complete report in chat first. If the user or workflow tracks critique history under `.impeccable/critique/`, write a clean markdown snapshot (excluding Run Notes and closing questions) directly with your file tool and compare scores against the newest prior snapshot for the same target to summarize the trend in one line. Persistence is optional and never blocks closing the run.

### Ask the User

In the same message after the delivered report and trend line, ask 2 to 4 concrete, finding-grounded questions with 2 to 3 options each. Ask with Codex's structured user-input/question tool when available, or directly in chat if it is not, and wait for the answer before continuing. Cover priority direction (top issue categories), design intent (if a tonal mismatch appeared), scope (top 3, critical only, or all issues), and optional off-limits constraints if many areas are affected. Never ask generic audience questions or end with only open-ended prompts.

Skipping is permitted only when the report has **fewer than 3 Priority Issues** or on a read-only or delegated run. Emit either the targeted questions or the literal line `Questions skipped: <reason>` naming the count or delegated run.

### Recommended Actions

After receiving answers, list prioritized commands from $impeccable adapt, $impeccable animate, $impeccable audit, $impeccable bolder, $impeccable clarify, $impeccable colorize, $impeccable critique, $impeccable delight, $impeccable distill, $impeccable document, $impeccable harden, $impeccable layout, $impeccable onboard, $impeccable optimize, $impeccable overdrive, $impeccable polish, $impeccable quieter, $impeccable shape, $impeccable typeset matching the user's priorities, scope, and off-limits constraints, mapping each Priority Issue with specific focus context, skipping zero-issue commands, and ending with `$impeccable polish` if any fixes were recommended. Close with:

> You can ask me to run these one at a time, all at once, or in any order you prefer.
>
> Re-run `$impeccable critique` after fixes to see your score improve.

---

## Reference Material

Assessment A scores against [critique-rubric.md](critique-rubric.md).

### Scoring the report

| Score Range (of 40) | Percentage | Rating | What It Means |
|---|---|---|---|
| 36–40 | 90%+ | Excellent | Minor polish only; ship it |
| 28–35 | 70%+ | Good | Address weak areas, solid foundation |
| 20–27 | 50%+ | Acceptable | Significant improvements needed before users are happy |
| 12–19 | 30%+ | Poor | Major UX overhaul required; core experience broken |
| 0–11 | <30% | Critical | Redesign needed; unusable in current state |

When heuristics were scored `n/a`, read the band from the percentage (for example 24/32 is 75%, which is Good).

#### Issue Severity (P0–P3)

- **P0 (Blocking):** Prevents task completion entirely; fix immediately.
- **P1 (Major):** Causes significant difficulty or confusion; fix before release.
- **P2 (Minor):** Annoyance with a workaround; fix in the next pass.
- **P3 (Polish):** Nice to fix with no real user impact; fix if time permits.

Rule of thumb: if a user would contact support about it, it is at least P1.
