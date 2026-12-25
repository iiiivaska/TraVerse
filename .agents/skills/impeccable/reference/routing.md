# Command guidance

## Workflow questions

Give advice without executing commands; the menu below is only for bare invocations. Consult relevant command references as needed for prerequisites and scope. If the user also requests execution, follow that request.

## No-argument routing: the context-aware menu

Read this when the user invokes `$impeccable` with no argument. They are asking "what should I do?" Make the menu context-aware by reading the project directly (`PRODUCT.md`, `DESIGN.md`, recent `git status` / `git diff`, and target UI files).

- If `PRODUCT.md` is missing, lead with `$impeccable init` (one line on why) and show the rest below; never silently jump into `init`.
- Otherwise, lead with the **2–3 highest-value next commands** grounded in what you observed in the repo, then show the full menu by category:
  - **Build:** `shape`, `init`, `document`, `extract` (`craft` deprecated)
  - **Evaluate:** `critique`, `audit`
  - **Refine:** `polish`, `bolder`, `quieter`, `distill`, `harden`, `onboard`
  - **Enhance:** `animate`, `colorize`, `typeset`, `layout`, `delight`, `overdrive`
  - **Fix:** `clarify`, `adapt`, `optimize`
  - **Iterate:** `live`, `generate` *(web variant workflows)*
- **Never auto-run a command; wait for confirmation.**

Reason over project signals:

- `DESIGN.md` missing while UI code exists → `document` (capture the visual system).
- No recent critique on a real surface → `critique <surface>` is a strong default.
- Unresolved P0/P1 findings from a recent audit/critique → `polish` (resolve defects systematically).
- Dirty git diff focused on one surface → scope `audit` or `polish` to those changed files specifically.
- Native platform (`ios`, `android`, or `adaptive`) → prefer native references (`audit.native.md`, `adapt.native.md`, `ios.md`, `android.md`) and skip web-only iteration (`live`, `generate`).
- Otherwise group by intent (build new / improve what's there / iterate visually), tailored to the current surface and platform.

Keep recommendations to 2–3 pointed picks with the exact command to type.
