# $impeccable hooks

This repository intentionally omits external binary detector hooks and runs Impeccable in pure autonomous markdown mode. Instead of installing third-party post-edit hooks, apply [craft-floor.md](craft-floor.md), [audit.md](audit.md) / [audit.native.md](audit.native.md), and the project's own CI/lint checks directly.

## Triage design findings

When reviewing mechanical or visual findings during `audit`, `critique`, or `polish`, triage each finding into three outcomes:

- **Real design problem:** fix it at the root (token, shared component, or layout); never suppress a real defect.
- **Confident false positive or sanctioned exception:** document the narrowest exception with concrete evidence (e.g. demo fixture, deliberate brand commitment, or explicit user confirmation).
- **Unsure:** leave the finding visible with a one-line explanation and ask the user if it blocks shipping.

Prefer project-native lint/style rules and explicit token overrides over ad-hoc inline suppressions.
