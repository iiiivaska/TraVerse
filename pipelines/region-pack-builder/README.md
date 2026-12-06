# `pipelines/region-pack-builder`

Offline build pipeline (Cloudflare R2 artifact generator per `ADR-002` & `#35`) producing versioned `Region Pack` bundles combining:

1. Offline vector map data (`Protomaps PMTiles` + `z0–z6` overview extract).
2. Unified `Valhalla` routing tiles (`tiles.tar` stamped with deterministic `graph_epoch_id` and shared L0/L1 tile SHA-256 manifest for `#35` multi-pack assembly).
3. Precomputed rideable `Hex` index (`hex_index.bin.zst`) + elevation tiles.

Implementation begins in Track 2 after the Track 1 monorepo scaffold (`#45`) and Design System Token SSOT (`#46`) land.
