# New visual work: the comp-led build

The comp-led branch of [new-work.md](new-work.md) step 6. Both paths and step 7 of [new-work.md](new-work.md) still apply.

### Comp-led: the comp is a measured contract

When an approved comp exists, it is a spatial contract, not a mood board: only the user can downgrade its authority in explicit words. Execute the build in strict phases so layout, plates, and first-viewport fidelity are verified before expanding to the full page:

0. **comps.** Run the comp round from [visualize.md](visualize.md): three compositional comps of the requested surface at its real viewport, reviewed with the user until one is approved (skip if a surface round already locked a comp).
1. **spec.** Map every salient region in the approved comp following [region-map.md](region-map.md):
   - Classify painted material (`plate` / `image` / `texture`: illustrations, photographs, figures, product objects, surface textures) separately from semantic code regions (`text` / `control` / `chrome`).
   - Measure proportional boxes, sampled palette colors, cap heights, and closest self-hosted/system typefaces directly from the comp rather than guessing.
   - Anything drawn with shading, perspective, or figure detail ships as a plate — never replace artwork with a rough inline SVG or multi-vertex `clip-path`. Keep inline SVGs to small icons (<64px) and data-driven charts.
   - Anything not in the approved comp does not exist on the page: no invented borders, rules, boxes, or chrome. Only three concessions exist: closest obtainable typeface, icon glyphs (never control chrome), and fixing genuine comp defects like typos.
2. **plates.** Produce every raster region at asset resolution (at least 1.5x its rendered pixel size) using the comp region crop as reference with UI text removed — never ship a raw crop of the comp as a production asset.
   - Isolated figures, objects, or line drawings use native transparent PNGs; photographs and textures stay opaque. Verify real alpha on both light and dark grounds without chroma-keying.
   - Present the plates and code-vs-raster plan for human review per [component-review.md](component-review.md) before writing page code.
3. **hero.** Build only the first viewport first, at the comp's dimensions, placing every plate at its measured box before laying semantic text and controls over it. Match the approved comp's wording, cap heights, line counts, weights, and ink colors. Capture a screenshot and compare side by side against the comp; fix missing, contradicted, or drifted regions in batches. After three failed attempts, present the current first-viewport capture to the user per [component-review.md](component-review.md) instead of looping blindly.
4. **sections.** Build the rest of the surface inside the same corner language, line weights, spacing rhythm, and palette — nothing the comp never introduced.
5. **motion.** Author the signature interaction, reveals, and state transitions once, cohesively, rather than scattering ad-hoc hover effects.
6. **responsive.** Verify common desktop widths (`1280`–`1600px`) and mobile (`390px`), ensuring fluid columns keep every first-viewport element visible without displacement or overflow. Capture desktop and mobile screenshots and visually inspect both before finish review.
