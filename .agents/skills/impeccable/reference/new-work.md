# New visual work

Use this flow for a new surface or replacement visual identity. PRODUCT.md owns product truth, DESIGN.md owns durable visual decisions, and a surface brief holds route strategy. Complete [init.md](init.md) first if PRODUCT.md is missing (never for missing DESIGN.md).

## 1. Decide what is already true

Read DESIGN.md, representative code, tokens, components, and assets.

- **Redesign:** preserve product truth, content, function, constraints, and explicit brand commitments; replace the old visual world rather than polishing it.
- **Established world:** inherit it. Missing DESIGN.md never erases coherent code identity; document it instead of inventing one.
- **Incomplete brand:** preserve confirmed assets and recognizable traits, then expand the system with the user for this surface.
- **Seeded world:** `DESIGN.md` names a directional visual world with no code carrying it yet (starter CSS does not count). Treat it as established unless the user explicitly asks for a redesign (step 4 of [new-work-world.md](new-work-world.md)). Its prose and colors stay directional until the first build resolves them and `document` records the system.
- **World named in the request:** honor the requested world directly, confirm durable visual constraints in `DESIGN.md` if replacing an existing system, then proceed to step 2 and surface structure exploration.
- **No visual authority:** create a new world with the user.

A section, component, feature, or state inside an established surface inherits that surface. Never turn a local addition into a new identity exercise.

## 2. Ask what will change the work

Before implementation, get the user's answer through the structured question tool when available. Ask two or three related questions. Skip settled facts, not the questions: DESIGN.md settles the visual world, not this surface's purpose or concept.

- **Persuade:** who must act, what they should believe, which real proof, content, or assets earn that belief.
- **Operate:** the task, information, important states, frequency, constraints.
- **Read:** the reader's question, source material, structure, wayfinding.
- **Experience:** what leads, how exploration unfolds, which interaction or transition matters.

Across modes, ask what success looks like, what must remain untouched, and what would make a polished result feel wrong. Never ask for CSS values or canned aesthetic lanes. On a new or replacement world these are product questions only: avoid anchoring on a visual style before completing the direction derivation in [new-work-world.md](new-work-world.md).

## 3. Choose the right amount of invention

### Extend an existing surface

Inherit its world and composition. Resolve only the new purpose, content, hierarchy, states, interaction, and how the addition joins the surrounding experience. No concept tournament, and no DESIGN.md change unless the user approves a durable system change.

### Create a whole surface inside an established world

Keep the visual system fixed. Derive five to seven materially different structures from the content, task, and user behavior, ordered by resonance. A whole new page, screen, or flow is open unless the user's own words fix its layout; the kind of content (a pricing table, a list of dates, a form) never settles it. Narrow the list to three distinct structural options (lead plus two contrasting alternates) and present them with plain-word names, one-sentence theses, and honest trade-offs:

- **Comp-led (with image generation):** Generate equal-fidelity comps under [visualize.md](visualize.md) and the surface mode file, anchored on an existing page screenshot or `DESIGN.md` reference image.
- **Code-led (or without image generation):** Present concise layout descriptions, wireframes, or first-viewport HTML sketches. Where pages already built in this world exist, prefer code-led sketches unless the user asks for generated comps.
- **Locking an option sets the build path:** A locked comp builds comp-led and discharges [visualize.md](visualize.md)'s three-option round; a locked sketch builds code-led matching that composition. Skip structural exploration for local extensions or narrow, specified requests.

### Create or replace the visual world

Read [new-work-world.md](new-work-world.md), follow it, and return for step 4 once a direction is locked.

### The build path of a decision round

- **Defaults:** Operate and Read are always code-led. Persuade and Experience default to comp-led only when image generation writes full-resolution rasters to disk; otherwise state code-led directly.
- **Comp-led:** The approved comp is law, verified closely during finish review; fix rounds are expected.
- **Code-led:** The chosen sketch sets composition, and ambition lives in FIRST VIEWPORT plus a named signature interaction and motion grammar.

## 4. Commit the world

Pick a color strategy before picking colors: Restrained (neutrals tinted from the world plus one accent; common on screens people operate or read, where the mode's rules still ask colour to do real jobs), Committed (one saturated color carries 30-60% of the surface), Full palette (3-4 named roles), or Drenched (the surface IS the color). Persuade and Experience surfaces have permission for the bolder strategies; take them when the brief allows. Color commits at page scale: fields that own whole regions, not accents scattered over a neutral ground. Dark or light is never a default: write one sentence of physical scene (who uses this, where, under what light) and let it force the answer.

Choose faces like objects from the subject's world, in the mode's register. Operate and Read surfaces are well served by system stacks and workhorse UI faces; Persuade and Experience surfaces want faces with a point of view, and these training-data defaults mean you stopped looking: Fraunces, Playfair Display, Cormorant, Lora, Crimson, Newsreader, Syne, Space Grotesk, Space Mono, IBM Plex, Inter-as-display, DM Sans, DM Serif, Outfit, Plus Jakarta Sans, Instrument Sans. Naming one of these faces anyway requires a reason no other face could satisfy, and a subject association is never that reason: books wanting a serif, bookshops wanting hand-lettering, and tech wanting a mono are the associations the list exists to break.

Calibration: AI-generated interfaces cluster around a few looks regardless of subject: warm cream ground, high-contrast serif display, and a terracotta or signal-red accent; near-black with one neon accent and glowing edges; broadsheet-editorial hairlines, italic display serif, and small tracked mono labels; flat saturated ink with black boxes, hard offset shadows, and heavy condensed display type. All are legitimate when the brief calls for them. Where the brief leaves the aesthetic free, landing in one means the self-check failed: if someone could guess your aesthetic from the category alone, or from category-plus-avoidance, rework until neither answer is obvious. Energy is not the enemy of trust: a brief's negative constraints (no gamification, no hype) rule out those devices, not exuberance, and adjectives describing the product's behavior (quiet support, calm coaching) do not dictate the surface's energy. A bookish, warm, or child-facing subject does not soften the calibration: book cloth, thread, jackets, endpapers, and shelf ephemera span the whole saturated spectrum, and cream paper is the smallest corner of that world; landing on cream plus serif for a book subject is the default wearing the subject's clothes. A brief-pinned world pins the world, not its softest rendition: the pinned world's full material range stays in play, and a rendition matching what any model ships for that world failed the self-check at execution rather than selection.

## 5. Record the decision

Before writing code, record the chosen direction as a development-only contract under `## Direction contract` in the relevant surface brief (creating or updating it even when no other strategy needs persistence). Write six short blocks (~150 words; do not count words):

- **THESIS:** The one idea this surface owns and the category default it refuses.
- **OWN-WORLD:** The palette and component language, recognizable with content removed.
- **STORY:** What the visitor understands, believes, and does.
- **FIRST VIEWPORT:** Exact composition, scale, and primary action placement.
- **FORM:** The chosen form, its provenance (derived candidate or quoted brief pin), and core structural constraints.
- **FINISH:** Verbatim: `"unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance"`.

If any block reads like a mood, the direction is not decided yet.

Never copy the direction contract into implementation source or any browser-delivered artifact: no HTML or framework comments, hidden DOM, `<template>`, `data-*` attributes, rendered JSX or TSX, serialized props or state, React Server Component payloads, client bundles, metadata or JSON-LD, accessibility-only text, or sibling served files.

On a new or replacement world, write `DESIGN.md` from the built world at finish (section 7); ordinary extensions do not rewrite `DESIGN.md`.

Keep the surface brief concise (scope, mode, audience, job, proof, constraints, direction contract, open decisions) without duplicating `PRODUCT.md` or `DESIGN.md` tokens.

On comp-led builds with any image generation available (native or API fallback), never skip [visualize.md](visualize.md) (three options: chosen decision comp plus two variations, unless a surface roll locked a comp). On code-led builds, skip by contract and carry ambition in FIRST VIEWPORT and the named signature interaction.

For `shape`, return the direction to [shape.md](shape.md) and stop before persistence or implementation.

## 6. Build with full commitment

Build the assigned direction, not a safer interpretation of it. The form supplies structure, reading order, component conventions, and native motion; the product supplies every fact. Commit every atom: nav, buttons, inputs, and links are rebuilt in the form's vocabulary, and a stock component inside a committed form is a lapse. Land the first build fully committed; the passes that follow exist to make the committed thing clear and effective, never to dilute it. In unattended work, the safe rendition is the known risk.

### Comp-led: the comp is a measured contract

On a comp-led build, read [new-work-comp.md](new-work-comp.md) before writing the spec or any code, and follow it: the measured contract, the spec, and the build-phase gates live there.

### Both paths

- **The first viewport is a thesis, not a header.** Demonstrate the mechanism immediately, at the scale the form has in life; do not trap the concept inside a standard hero or card shell. The memory test: if someone left after one viewport, what would they describe an hour later? If the honest answer is a mood, the concept has not committed yet.
- **Prove, don't claim.** Show the subject doing its job: the interface at work, the mechanism dramatized, specifics a competitor could not copy-paste. Demonstration data is design material: author it at full fidelity and label it synthetic; claims stay uninventable.
- **Author the assets; never substitute chrome.** Great surfaces live on carefully made content: names, entries, copy, covers, thumbnails, textures. In greenfield work every blank the ask round left open is yours to author at production fidelity; content is authorable, claims are labelable, no section is omittable. Gradients, glass, generic icon tiles, and many-vertex `clip-path` polygons where an authored asset belongs are the gap wearing chrome; the detector flags the last two.
- **Draw a print material in its own technique.** On a code-led build, a world whose illustration is engraved, etched, or pen-and-ink is drawn as line: strokes carry the form, hatching (SVG patterns clipped to each shape) carries the tone, and colour sits inside the lines as a translucent wash. Flat fills under a thin outline read as clip-art, which the finish reviewer sends back for a rebuild. Use the world's own assets or one drawn subject per plate; never write a drawing engine.
- **Build the form's web leverage.** When the chosen world names a technique (canvas, WebGL, view transitions, generative motion), build the technique itself, not a static imitation of it.
- **Pace the scroll like a studio.** Vary density, scale, image, motion, and quiet inside one grammar; a dense passage earns a quiet one, and the page ends anchored by a real close. One spacing rhythm throughout, with more space above a heading than below it.
- **Use real, verified imagery when the brief implies it.** Search for the subject's physical object rather than the category; one decisive photo beats five mediocre ones. Verify stock URLs resolve.
- **Author motion as material.** Give the page the form's native motion once, orchestrated, rather than scattered hover effects. Bound expensive effects and keep content visible by default.

Preserve semantics, accessibility, performance, responsiveness, project conventions, and working behavior.

## 7. Inspect and finish

### Capture and self-check

Inspect target sizes in one capture pass per breakpoint:

- **Web:** Capture desktop (e.g. `1440px`) and mobile (e.g. `390px`) screenshots using MCP browser tools or Playwright; verify fold framing, visual gaps, sample labels, and working primary actions.
- **Native:** Capture shipped device classes per OS (`phone.png`, `tablet.png`, suffixed per OS on adaptive) per the platform reference ([ios.md](ios.md) / [android.md](android.md)).
- **Interactive surfaces:** Drive every reachable state (open, closed, hover, focus, error, empty, overlong) for overlap and clipping; on WebKit/iPhone where Tab skips links and Option-Tab draws a native ring, press Tab once then focus via script evaluation.

Validate captures before reviewing: clear stale screenshots before recapturing so every capture is newer than the last edit, settle motion, shoot full-page from the top, match comp dimensions, and visually inspect every image to catch blank, wrong, or half-loaded regions.

Walk the direction contract over captures: every STORY action works, code-drawn subjects read at shipped size, and Persuade surfaces explain what, why, and the primary action in seconds. On comp-led builds, visually compare the rendered first viewport against the approved comp side by side and fix missing or contradicted regions. Batch material fixes and confirm once.

### Finish review handoff

Perform a dedicated, unanchored finish review pass over the captures, source code, direction contract, [craft-floor.md](craft-floor.md), and platform reference (`[ios.md](ios.md)` / `[android.md](android.md)` on native). When subagents are available, delegate the finish review to a fresh reviewer using [degraded/finish-reviewer.md](degraded/finish-reviewer.md) as its rubric; otherwise run it inline in a clean review pass after leaving build context, disclosed in one line.

Act on the disposition word (one of four):

- **recapture:** Evidence failed; recapture cleanly for a fresh full review, never a verdict pass.
- **rebuild:** Fidelity failed wholesale; re-derive named regions/assets and send recaptures for a fresh review. Inform the user; consult only on a second rebuild or discarding approved content.
- **ship:** Report the verdict at scope and proceed to docs.
- **fix:** Batch material fixes strictly from reviewer findings, rebuild once, and recapture the same files; verify each visual fix by recapturing and re-inspecting that exact region. Send recaptures for a Verdict Pass. Unattended runs get one round (final verdict); attended runs may take a second if fixes stay partial, then let the user choose between shipping and another round. Stop when a round resolves nothing.

Rasters created or replaced in a rebuild/fix round keep [visualize.md](visualize.md)'s provenance rules; delete abandoned rasters in the same batch and record prompt/origin provenance for every shipping raster.

Report the final verdict under the reviewer's disposition word and scope without softening open findings or calling a Verdict Pass whole-surface approval. When the user challenges `ship` with evidence, run a fresh full review rather than patching inline.

### Documentation and close

After the last correction, if `DESIGN.md` exists at the write boundary on a new/replacement world or approved system change, show it first and ask whether to refresh, overwrite, or merge (seeded worlds' first builds auto-refresh). Follow [document.md](document.md) (and [degraded/documenter.md](degraded/documenter.md) when running inline) to write or update `DESIGN.md` with actual observed tokens; extensions check against the incumbent system, preserve files, report evidence, and leave pre-existing drift alone.

Open the final response with one line stating the surface is ready and how to open/verify it (URL, serve command, or path), or what remains, then the verdict at scope. Report findings only on shipping files.
