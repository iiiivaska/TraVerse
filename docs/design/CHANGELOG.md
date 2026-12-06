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
- **Figma Page(s)**: `00 · Cover & Changelog`, `01 · Design Tokens`, `02 · Component Library`, `03 · Ready — <Epic>`, `20 · Prototypes (Interactive)`, `30 · Experiments & Sandbox`, `99 · Archive`
- **Node Link(s)**: `TBD — pending canonical TraVerse Figma file URL`
- **Status Change**: `System Initialized`
- **Breaking Token / Component Changes**: `None`
- **Summary**:
  - Defined strict multi-page Figma taxonomy separating Design Tokens, Component Library, Approved Ready-for-Dev screens, Interactive Prototypes, Experiments/Sandbox, and Archive.
  - Established machine-readable section status prefixes (`[EXPERIMENTAL]`, `[WIP]`, `[IN REVIEW]`, `[READY FOR DEV]`, `[IMPLEMENTED]`, `[DEPRECATED]`) and `<Epic>/<Screen>/<State>` frame naming.
  - Created dual-changelog workflow (Figma `00 · Cover & Changelog` + Git `docs/design/CHANGELOG.md`).
