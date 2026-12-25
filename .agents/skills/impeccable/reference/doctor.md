# $impeccable doctor

Report and repair drift between this project's design artifacts (`PRODUCT.md`, `DESIGN.md`, design tokens, and platform references) and the actual codebase. This is maintenance, not design: redesign nothing, inspect only relevant context files and tokens, and run no other command as a side effect.

Keep two kinds of drift separate: **schema/structure drift** (deprecated sections, missing canonical headings, broken relative paths) and **truth drift** (code outgrew the docs; hand a specific gap to [document.md](document.md) for `DESIGN.md` or [init.md](init.md) for `PRODUCT.md`).

## Step 1: Audit project design artifacts

Inspect `PRODUCT.md`, `DESIGN.md` (if present), and the project's canonical token/component files directly:
- Check for broken file paths referenced in `DESIGN.md` or `PRODUCT.md`.
- Check for token/color/typography drift between `DESIGN.md` and the actual stylesheets, token JSON, or native theme files.
- Check for deprecated or contradictory sections (e.g. legacy `## Register` sections).
- In monorepos with native apps (`ios` / `android`), verify native modules follow [ios.md](ios.md) / [android.md](android.md) rather than inheriting web-only rules.

If no drift is found, say so in one line and stop.

## Step 2: Report and act by severity

Group findings clearly in one pass:
- **Safe hygiene fixes:** broken paths or obsolete metadata you can propose/fix with explicit approval.
- **Mention:** minor inconsistencies or monorepo inheritance notes (no immediate decision needed).
- **Route:** truth drift that belongs to [document.md](document.md) (`DESIGN.md` refresh) or [init.md](init.md) (`PRODUCT.md` refresh) — name the exact gap and run it only if asked.
