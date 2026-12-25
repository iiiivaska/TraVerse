# Region map

A region map names what is actually visible in the approved comp before asset production. It is not a page build or an asset approval.

1. Open the approved comp at full resolution and inventory every salient visual region using consistent coordinates (`id`, `kind`, `note`, and normalized or pixel bounds in the comp's dimensions).
2. Classify each region honestly:
   - **Raster (`plate`, `image`, `texture`):** illustrations, photographs, figures, product objects, sculpted/painted surfaces, and material textures.
   - **Semantic code (`text`, `control`, `chrome`):** live copy, buttons, inputs, navigation, and simple layout chrome.
3. Bound separate text elements separately so artwork in the gaps stays visible; a `container` region describes layout extent and never replaces its children.
4. Inspect each region's bounds against the original comp to confirm artwork fits cleanly with margins (or explicitly mark `bleed: true` when intentionally cropped at an edge).

If the request ends at mapping, stop with the map and any unresolved findings. To continue a build, proceed to plate production and [new-work.md](new-work.md).

## Containment

`parentId` identifies an enclosing `container: true` region. Parent and children keep separate IDs and bounds. Containment never transfers approval.

## What varies independently

Split regions by what varies independently: content the site swaps (room photos, products, people), moving parts (anything a hover or the signature interaction moves), and structure (frames, surrounds, ornament). A window with open shutters onto a room is three kinds of region: the surround as a plate with a transparent opening, the room as an image region beneath it, and each shutter as its own plate. Overlapping regions are composited in the page. Never bake a frame and the swappable view behind it into a single flat composite.

## Painted material

Never classify painted material (a figure, photograph, rich illustration, or metal/paper/fabric texture) as `text`, `control`, or `chrome` just to avoid producing an asset. Classify painted material as `plate`, `image`, or `texture` up front, and flag any deliberate code-drawn exception for the user during [component-review.md](component-review.md).

Comp crops are reference evidence only, never production assets.
