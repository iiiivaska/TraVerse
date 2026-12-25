> **Additional context needed**: only the target element or section, when the request does not name one uniquely.

Generate produces focused visual variants of a named element or section using [live.md](live.md)'s identity-preserving planning discipline and [craft-floor.md](craft-floor.md). Read [live.md](live.md) first if you have not this session.

**Web & preview surfaces.** On native `ios`, `android`, or `adaptive` projects, apply `bolder`, `quieter`, `layout`, or `polish` directly to the native component or build SwiftUI/Compose previews to compare options.

## Step 1: Parse the request

Extract three parts from the user's request:
- **Count:** any requested count, defaulting to 3 (cap at 8).
- **Action** (map wording onto the command vocabulary):
  - bold, bolder, stronger, punchier → `bolder`
  - quiet, calmer, softer, toned down → `quieter`
  - simpler, minimal, stripped → `distill`
  - refined, tightened, polished → `polish`
  - font and type words → `typeset`
  - color words → `colorize`
  - arrangement and spacing words → `layout`
  - device and breakpoint words → `adapt`
  - motion words → `animate`
  - playful words → `delight`
  - rule-breaking words → `overdrive`
  - Intent without a vocabulary word ("warmer", "more editorial") → general `impeccable` with that intent as the brief.
  - No direction at all ("better", "options", bare "variants") → ask one concise question offering the vocabulary (`bolder`, `quieter`, `distill`, `polish`, `typeset`, `colorize`, `layout`, `animate`, `delight`, `overdrive`) and wait for the answer.
- **Target element/section:** locate the exact component/file rendering the requested element in the repo.

## Step 2: Plan and produce variants

1. Follow [live.md](live.md) Phases A–D (extract the identity lock from `DESIGN.md`/tokens/styles, choose default vs departure mode, commit each variant to a distinct primary axis, and run the squint test).
2. Read the matching `reference/<action>.md` playbook and [craft-floor.md](craft-floor.md).
3. Produce the requested variants cleanly in a local preview route, Storybook story, or isolated demo container without breaking production code, and capture desktop/mobile screenshots if a browser tool is available.

## Step 3: Present, apply, and clean up

1. Present each variant concisely with its primary axis and visual preview/screenshots.
2. Once the user picks a keeper (or combines pieces), apply the accepted variant cleanly to the real source component using semantic classes and canonical tokens.
3. Remove all temporary variant scaffolding and verify the final rendered result.
