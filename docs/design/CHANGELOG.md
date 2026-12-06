# Figma Design Changelog

Machine-readable and human-readable log of every meaningful change in the canonical `TraVerse` Figma file (mirrored visually on Figma page `00 · Cover & Changelog`).

**Rules for all agents (Design & Engineering):**
- **Design Agents**: prepend a new entry at the top whenever you add/modify Design Tokens (`01`), Component Library items (`02`), Interactive Prototypes (`20`), promote a flow to `[IN REVIEW]` / `[READY FOR DEV]` (`03`–`08`), or archive a superseded flow (`99`).
- **Implementation Agents**: read the latest entries here **before** coding a UI ticket so you immediately see token/component changes and exact approved `?node-id=...` links, and log `[READY FOR DEV] → [IMPLEMENTED]` upon PR merge.
- Keep entries concise, reverse-chronological, and secret/PII-free.

## Entry Template

```markdown
## [YYYY-MM-DD] · rev-NNN — <Short Title>
- **Author / Agent**: <Founder | Design Agent (Antigravity) | Dev Agent>
- **Linked Issue / PR**: #<issue> / PR #<pr>
- **Figma Page(s)**: `<page name>`
- **Node Link(s)**: `<https://www.figma.com/design/<fileKey>/...?node-id=...>`
- **Status Change**: `<WIP → IN REVIEW | IN REVIEW → READY FOR DEV | READY FOR DEV → IMPLEMENTED | Token/Component Update>`
- **Breaking Token / Component Changes**: `None` *(or list exact renamed/removed tokens/variants so code stays in sync)*
- **Summary**:
  - <Bullet 1: what changed and why>
  - <Bullet 2: cycling edge states covered>
```

---

## [2026-12-06] · rev-000 — Initialize Design-First System & Figma Architecture
- **Author / Agent**: Coordinator (Antigravity)
- **Linked Issue / PR**: Harness setup (pre-UI Stage 1)
- **Figma Page(s)**: `00 · System & Changelog` (`0:1`), `01 · Ready for Dev` (`12:2`), `02 · Prototypes & Experiments` (`12:3`)
- **Node Link(s)**:
  - File: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse
  - Cover: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=13-2
  - Visual Changelog: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=13-53
  - Design Tokens Section: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=13-72
  - Component Library Section: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=13-73
  - Ready for Dev Page: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=12-2
  - Prototypes & Experiments Page: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=12-3
- **Status Change**: `System Initialized`
- **Breaking Token / Component Changes**: `None`
- **Summary**:
  - Scaffolded live 3-page Figma Starter architecture in `TraVerse` (`qUk9Mi2T6aDBg2O11pd6We`) separating System & Changelog (`00`), founder-approved Ready for Dev (`01`), and Prototypes / Experiments / Archive (`02`).
  - Added visual Cover, Status Legend, and Changelog card on Page `00` (visually inspected via Figma screenshot) plus labeled Figma Sections (`[SYSTEM]`, `[READY FOR DEV]`, `[PROTOTYPE]`, `[EXPERIMENTAL]`, `[DEPRECATED]`).
  - Mirrored initial `rev-000` entry in Git (`docs/design/CHANGELOG.md`).
