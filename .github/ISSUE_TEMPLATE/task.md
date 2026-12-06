---
name: Engineering / Feature / Architecture Task
about: Structured vertical-slice task with context, execution order, acceptance criteria, and verification flow
title: ""
labels: ["needs-triage"]
---

## Context

<!-- Why this task exists, current state, domain vocabulary (CONTEXT.md), and relevant ADR constraints -->

## Goal

<!-- Exact user-facing or architectural outcome in 1-3 sentences -->

## Action Points (Execution Order)

1. <!-- Step 1 (prefactor / seam / vertical slice) -->
2. <!-- Step 2 -->
3. <!-- Step 3 -->

## Acceptance Criteria

- [ ] <!-- Binary, independently verifiable criterion 1 -->
- [ ] <!-- Binary, independently verifiable criterion 2 -->

## Verification Flow

### Automated checks
- [ ] Unit / integration tests (`tdd` at public seams)
- [ ] Typecheck, linter, and build exit 0

### End-to-end user flow to execute
1. <!-- Exact user action / navigation step -->
2. <!-- Expected observable state -->

### Visual proof required (screenshots inspected & attached to PR)
- [ ] <!-- Key screen / state 1 (e.g., happy path) — verify visual parity vs approved Figma frame -->
- [ ] <!-- Edge / error / offline / empty state -->

### Initial bug hypotheses to test
- [ ] <!-- Potential failure mode 1 (e.g., offline, GPS drift, race condition, invalid input) -->
- [ ] <!-- Potential failure mode 2 -->

## Links & References

- Parent / Map: #
- Spec / Research / ADR:
- Approved Figma Frame(s) *(required before UI code — see `docs/design/README.md`)*:

## Blocked by

- None (can start immediately)
