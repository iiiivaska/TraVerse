# Live variant iteration (autonomous markdown workflow)

Iterative design exploration for web surfaces: select a target element or section, plan distinct identity-respecting variants, preview them in the project's existing local dev server / Storybook / sandbox route, and promote the accepted variant cleanly into production source.

**Web only.** For native `ios`, `android`, or `adaptive` surfaces, apply `bolder`, `quieter`, `layout`, `typeset`, or `polish` directly to SwiftUI / Compose components and verify in Simulator / Emulator / Previews.

## Prerequisites

- A local checkout with a dev server, component preview, or static HTML page.
- Never modify production CSP or browser security settings to preview variants.
- Read `PRODUCT.md`, `DESIGN.md`, and [craft-floor.md](craft-floor.md) before authoring variants. **Precedence:** `DESIGN.md` wins on visual decisions; `PRODUCT.md` wins on durable product and voice; the task brief wins on surface strategy.

## Plan three variants: identity first, then mode, then axes

Vary **within identity**, never three off-brand resets. Run four phases in order:

### Phase A: Extract the identity (non-skippable)

Check `DESIGN.md`, CSS variables / design tokens, computed styles on the element and its parent, and sibling components in priority order. Write ONE concrete sentence recording real surface/accent values (not "warm"), loaded font pairing, layout topology (stacked, side-by-side, grid, asymmetric, or overlay), surface treatment (corners, borders, shadows, ornament density), and copy voice. Skip an axis rather than fabricate; never name an aesthetic family. This is the **identity lock**: every variant must read as one brand side by side.

### Phase B: Pick mode (default vs departure)

- **Default (~90%):** preserves identity and varies expression within it.
- **Departure:** rejects identity ONLY on explicit current-request redesign intent ("redesign this", "rebuild from scratch", "something completely different"). When unsure, use default.

### Phase C: Plan three variants

- **Default mode:** commit each variant to a DIFFERENT primary axis inside the identity lock:
  1. **Hierarchy** (what commands the eye)
  2. **Layout topology** (stacked, side-by-side, grid, asymmetric, or overlay)
  3. **Typographic system** (pairing logic, scale ratio, case, and weight within available faces)
  4. **Color strategy** (existing palette role: Restrained, Committed, Full palette, or Drenched; existing tokens only)
  5. **Density** (minimal, comfortable, or dense)
  6. **Structural decomposition** (merge, split, or progressive disclosure)
  New fonts, hues, or aesthetic families belong to departure mode only.
- **Departure mode:** derive three directions from `PRODUCT.md` through physical, spatial, or material experiences. Each must differ from the others and the current surface, reject generic choices, and fit one concrete sentence naming a real-world referent.

### Phase D: Squint test

- **Default:** verify every variant against the Phase A lock (palette, type, or rhetoric drift means rework) and confirm three distinct primary axes.
- **Departure:** assign three distinct concrete aesthetic families (no overlapping labels) and three one-line descriptions that do not rhyme.

**Action-specific invocations** vary along the action's dimension (staying within existing faces and tokens in default mode): `bolder` (scale, saturation, or structure); `quieter` (color, ornament, or spacing); `distill` (visual noise, redundant content, or nested structure); `polish` (rhythm, hierarchy, or micro-details); `typeset` (scale ratio, case, weight, or pairing on departure); `colorize` (palette roles and contrast strategies); `layout` (structural arrangement, not minor padding tweaks); `adapt` (mobile-first, tablet, desktop, or low-data); `animate` (cascade stagger, clip wipe, scale-and-focus, morph); `delight` (micro-interaction, typographic surprise, illustrated accent); `overdrive` (break scale, structure, motion, or state transitions).

## Preview parameters (optional coarse knobs)

When building interactive previews or Storybook stories, expose at most 0–4 coarse composition-sized controls (e.g. `density`, `color-amount`, `scale`) scaled to element size: leaf/tiny elements get 0; small cards 0–1; medium sections 1–2; large heroes 2–3 (hard cap 4). Keep controls meaningful rather than exposing micro-margins.

## Deliver, review, and clean up

1. Present the variants cleanly (side-by-side preview route, Storybook stories, or screenshots captured via browser/Playwright tools at desktop and mobile viewports).
2. Wait for the user's selection or feedback.
3. Promote ONLY the accepted variant directly into production source using semantic classes and canonical design tokens, delete any temporary variant switchers/preview scaffolding, and verify the final rendered state before closing.
