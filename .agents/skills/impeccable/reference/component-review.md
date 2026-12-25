# Plan and asset review

Use this checkpoint on comp-led builds once every raster region has its plate produced, before any page code exists. The approved comp is the reference. The user reviews two things: the plates that will ship, and the production plan for everything else (which regions code draws). A painted region planned as code is the most expensive mistake a comp-led build makes, and this checkpoint catches it early. Text, controls, and chrome are judged later in the assembled first viewport.

## Present the plan and plates

List every mapped region from [region-map.md](region-map.md) with its medium (`plate` / `image` / `texture` vs `text` / `control` / `chrome`), the generated plate asset paths for every raster region, and the approved comp reference. Verify that no raster region lacks its plate before presenting to the user. Wait for explicit user review and approval — never self-approve on the user's behalf.

## Act on feedback

Apply the user's decisions as given, never your own favorable verdict in their place:

- **approve:** once every item is approved and the inventory is confirmed, advance to building the first viewport.
- **revise (a plate):** regenerate that plate at the same path with the user's feedback.
- **revise with split (an asset):** split that region into its independent layers — a frame plate with a transparent opening (`plate`, same box), the content as its own `image` region at the opening's box, and each moving part (`<id>-frame`, `<id>-view`, `<id>-shutter-left`) as its own plate — then produce the updated plates.
- **revise (a plan item):** update the region map as requested (resize/extend a raster region, split painted material into its own plate, or adjust a code region) and produce any new plates.
- **reclassify (a code region):** change that region's kind to the chosen medium, update its material note, and produce the new plates.
- **missing:** add the region to the map and produce its plate if it is raster.

Present only what changed in the next review round; unchanged decisions carry over.

## Assemble and review the first viewport

Build the first viewport from the approved plates and plan, capture screenshots at the comp's viewport dimensions, and inspect them against the approved comp. After three failed hero or responsive attempts before a first viewport is accepted, stop iterating and present the current first-viewport capture beside the approved comp so the user can settle visual trade-offs directly.

Verify that every referenced stylesheet, script, plate, image, and font loads cleanly from local project paths with zero broken requests, external font drift, or unreferenced plates.

Acceptance closes human review for the first viewport: preserve the accepted direction while completing the remaining sections, responsive behavior, finish review, and `DESIGN.md` documentation. Shared stylesheet edits do not reopen approval; a later explicit user change starts a new task.
