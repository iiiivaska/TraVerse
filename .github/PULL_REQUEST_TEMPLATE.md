## Summary

Closes #<!-- issue number -->

<!-- 1-3 sentences explaining what changed and why -->

## Acceptance Criteria Verification

<!-- Copy EVERY criterion from the linked ticket and cite the concrete evidence (test name, command, or screenshot). All must pass before marking Ready for Review. -->

| # | Acceptance Criterion | Status | Evidence |
| --- | --- | --- | --- |
| 1 | | [ ] | |

## User Flow Verified

<!-- Exact end-to-end flow walked through after the final edit (simulator, emulator, Playwright/browser, or CLI) -->

1. 
2. 

## Visual Proof (Screenshots)

<!-- For UI changes: link the approved Figma frame(s), verify visual parity against Figma `get_screenshot` & design tokens, visually inspect every captured PNG yourself first, then attach via:
     ./scripts/pr-screenshot.sh <slug> <path/to/image.png> "<caption text>"
     Write "N/A — non-UI change" only if zero UI/visual surfaces were touched. -->

- Approved `[READY FOR DEV]` Figma Frame(s): <!-- URL or N/A -->
- Visual parity & Design System tokens/components verified: [ ] Yes / N/A
- `docs/design/CHANGELOG.md` checked/updated (if UI/design changed): [ ] Yes / N/A

## Automated Checks (Fresh Run)

<!-- Paste exact commands run AFTER the final edit and their observed outcomes (`verification-before-completion`) -->

- [ ] Tests: `<command>` → `X passed, 0 failed`
- [ ] Typecheck / Lint / Build: `<command>` → `exit 0`
- [ ] Two-axis self-review (`code-review` against `main`): Standards + Spec checked

## Adversarial Bug Hypotheses Tested

<!-- List 3-5 concrete failure modes you tried to trigger, how you tested them, and what happened -->

- [ ] **Hypothesis 1**: <what could break> → **Test**: <how tested> → **Result**: <passed / bug caught & fixed>
- [ ] **Hypothesis 2**: <what could break> → **Test**: <how tested> → **Result**: <passed / bug caught & fixed>
- [ ] **Hypothesis 3**: <what could break> → **Test**: <how tested> → **Result**: <passed / bug caught & fixed>

## Domain & Architecture Check

- [ ] Terminology matches `CONTEXT.md` (or `CONTEXT.md` updated in this PR)
- [ ] Respects existing `docs/adr/` decisions (or new ADR added if hard-to-reverse trade-off)
