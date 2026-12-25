# Visualize: Direction Comps & Asset Production

Load this from [new-work.md](new-work.md) on a comp-led build when image generation is available (for example, a harness-native image tool). A code-led contract skips this file by design, not by drift; do not load it then. `PRODUCT.md` is a precondition; `DESIGN.md` is one only on an established world, since a new or replacement world writes it at finish. Read the surface mode rules ([mode-persuade.md](mode-persuade.md), [mode-operate.md](mode-operate.md), or [mode-read.md](mode-read.md)) together with this file; mode rules win where they conflict. New-work has already resolved the visual world; this file must not reopen it.

A comp probe tests composition, narrative, hierarchy, density, focal moment, signature use, and image requirements. Keep the world's palette, typography direction, material language, component character, imagery stance, and motion grammar fixed.

## Generate three compositional options

Render three distinct high-fidelity north-star comps of the requested surface, saved in the workspace so they survive the session. Comp at the surface's real viewport: portrait at device size for a native app or mobile-first surface, desktop landscape otherwise. Base the comps on real content and the surface concepts already developed with the user. On an established world, anchor every comp on a screenshot of a representative existing page so palette, type, and component character carry over without leaking the reference page's own content.

- Keep each comp prompt concise (150–300 words): open with the screen type and product name rendered edge to edge with crisp readable text and no device/browser mockup frame; state the visitor's job and real content (names, numbers with units, primary action); state what leads the composition and its parts in reading order; state the frame (mark, navigation, utility controls) in one line. Leave arbitrary CSS values out except explicitly pinned colors, faces, or brand elements.
- Self-check every render: if it looks like a poster or a photograph with floating text, it is not a UI comp — regenerate.
- The subject must be visible and the visitor's job readable from the image alone.
- Commitment is depth, not visual clutter: let one dominant move carry the world while supporting regions stay legible at real reading size.
- Vary real structural choices across the three options (what leads, topology, sequence, density, focal framing) rather than making minor tidier versions of one layout.

Each comp is a direction test, not a pixel-locked screenshot specification. Core UI text, responsive behavior, accessibility, semantics, and interaction states remain implementation responsibilities.

## One approval point

Present all three comps together (inline or via workspace paths) and ask what should carry forward, what feels false to the world, and whether one option should be approved, combined, revised, or rejected. Stop and wait for the user's decision unless they explicitly delegated the choice.

Do not begin code until the user approves a direction or explicitly delegates the choice. Record the approved comp path and its prompt provenance in the surface brief or companion metadata, summarize what carries forward and what must not be literalized, return to [new-work.md](new-work.md), record the direction contract, and build.

## After approval: the comp becomes a spec

The approved comp is a north star for translation into semantic, responsive, accessible code, never a license to recompose. Do not rasterize core UI text or controls, and do not substitute a different visual driver after approval without asking.

Map regions per [region-map.md](region-map.md) and follow the phased workflow in [new-work-comp.md](new-work-comp.md): figures, product objects, shaded illustrations, and named textures ship as rasters (`plate` / `image` / `texture`), while text, controls, chrome, flat geometry, and interactive charts ship as semantic code. Dropping an image-native region is a scope decision the user makes at approval, never a silent flattening afterward.

## Plates and provenance

Produce every raster region's plate before writing page code, using the comp region crop as reference and removing UI text. Use native transparent PNGs for isolated cutouts (verify clean alpha on light and dark grounds; never chroma-key) and opaque rasters for full-frame imagery and textures. Record provenance (exact prompt or licensed asset origin plus region mapping) for every shipping raster, and delete any abandoned rasters in the same batch.

Return to [new-work.md](new-work.md) for the direction contract, phased build, and finishing pass.
