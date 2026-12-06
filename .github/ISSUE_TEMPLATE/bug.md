---
name: Bug Report
about: Report a reproducible defect with cycling/offline/GPS context and verification steps
title: "fix(): "
labels: ["needs-triage"]
---

## Context & Symptom

<!-- What failed, which screen/flow was affected, and how severe is the impact? -->

## Steps to Reproduce

1. 
2. 
3. 

## Expected vs Actual Behavior

- **Expected**:
- **Actual**:

## Environment & Cycling Conditions

- Platform / OS version: (iOS / Android / Prototype)
- Connectivity: (Online / Offline / Flaky)
- GPS / Permissions state: (Active / Denied / Tunnel / Background)

## Visual Proof / Logs

<!-- Attach redacted logs or screenshots (never include tokens, keys, or personal home GPS coordinates) -->

## Acceptance Criteria & Regression Verification

- [ ] Failing regression test written first (`tdd`) reproducing the root cause
- [ ] Root cause fixed without regressions across full test suite (`verification-before-completion`)
- [ ] Reproduction steps verified manually/visually with fresh screenshot attached to PR
