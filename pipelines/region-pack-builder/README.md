# `pipelines/region-pack-builder`

Deterministic offline build pipeline (Cloudflare R2 artifact generator per `ADR-002`, `#25`, `#35`, and `#60`) producing versioned `Region Pack` bundles compatible with `packages/offline-routing-core` (`tv_route_assemble_packs`).

## Artifacts in a `Region Pack`

1. `routing.tar` (+ `routing.tar.zst`) — deterministic POSIX `ustar` archive (`mtime=0`, `uid=0`, `gid=0`, sorted `(level, tile_id)` order, **strictly zero `index.bin`**, zero symlinks or path traversal), containing disjoint Level 2 (`0.25°`) tiles plus all present covering Level 0 (`4°`) / Level 1 (`1°`) ancestors from a single unified Valhalla build epoch (`graph_epoch_id`).
2. `basemap.pmtiles` — regional vector tiles validated against the 127-byte PMTiles v3 magic header, section bounds, zoom range, and pack `bbox` (plus `z0–z6` overview metadata).
3. `hex_index.bin.zst` — deterministic `TVHX` v1 binary index of rideable Uber H3 Res 10 `Hex` cells with per-hex SRTM/DEM elevation (`elevation_m`), DEM summary stats, CRC32 payload checksum, and Zstandard compression (`zstd -T1`, with explicit `TVZ1` zlib fallback when `zstd` is unavailable).
4. `manifest.json` — canonical R2 manifest (`schema_version=1`, `pack_id`, `pack_version`, `graph_epoch_id`, `epoch_fingerprint_sha256`, `graph_lua_sha256`, `bbox`, `owned_l2_tile_ids`, `ancestor_l0_l1_tile_ids`, `ancestor_sha256`, `min_compatible_abi_version`, and per-artifact byte sizes + SHA-256 digests).

## Canonical Configs

- `config/graph.lua` — TraVerse cycling-only Valhalla Lua profile (`#25` / `ADR-002`: blocks motorways, unprotected `highway=trunk`, steps, and impassable `sac_scale` trails; flags high-speed unprotected primary arterials). Its SHA-256 is bound into `graph_epoch_id`.
- `config/epoch_config.example.json` — canonical epoch configuration template.
- `config/moscow.json` — Full Moscow (MKAD, `ru-mow-moscow`, `6/6` Valhalla L2 tiles, single-tile SRTM `N55E037`).
- `config/moscow-center.json` — Compact Moscow Center CI/dev fixture config (`ru-mow-moscow-center`, `2/2` Valhalla L2 tiles).
- `config/saint-petersburg.json` — Full Saint Petersburg KAD ring (`ru-spe-saint-petersburg`, `bbox: [29.62, 59.78, 30.63, 60.13]`, `10/10` Valhalla L2 tiles `863398..863402, 864838..864842`, Geofabrik `northwestern-fed-district-latest.osm.pbf`, and 4-tile AWS Skadi SRTM DEM mosaic `N59E029`, `N59E030`, `N60E029`, `N60E030`).
- `config/forbidden_post2014_territories.geojson` — canonical zero-leak pre-2014 Russia border exclusion polygons (Crimea, Sevastopol, Donetsk, Luhansk, Zaporizhzhia, Kherson, Abkhazia, South Ossetia, plus adjacent Kharkiv and Sumy border guards).
- `config/russia/wave1/*.json` (`23` packs) and `config/russia/wave2/*.json` (`27` packs) — complete 50-pack pre-2014 Russia regional matrix across all 8 pre-2014 Geofabrik Federal Districts, including **18 individual subject packs for the Central Federal District (ЦФО: 1 subject = 1 pack)** with zero coverage holes (`poly_url` enabled on all border packs).

## Pre-2014 Border Hygiene, `.poly` Clipping & Local Planetiler

- **Strict source allowlist**: `region_pack_builder/pre2014_borders.py` hard-rejects `russia-latest.osm.pbf` and any `crimean-fed-district*` URL. Only the 8 pre-2014 Geofabrik Federal Districts (+ `kaliningrad` + BBBike `Moscow`) are allowed for `ru-*` packs.
- **Osmosis `.poly` clipping**: configs with `poly_url` (cached in `<cache>/polys/`) or `poly_file` intersect `bbox` with the polygon via `shapely.prepared.prep`, clipping both `clip_roads()` (all way nodes strictly inside polygon) and `graph_cells()`.
- **Local Planetiler basemap**: pass `--basemap-source planetiler` (required on `.poly`-clipped or border-adjacent packs; auto-discovers JDK 25+ including `~/.cache/traverse/tooling/jdk-25` and `/opt/homebrew/opt/openjdk@25`, plus pinned Planetiler `v0.12.0` at `~/.cache/traverse-pack-builder/bin/planetiler.jar`) to generate `z0..z14` OpenMapTiles `basemap.pmtiles` locally with `--polygon=<clip.poly>` and strip the 6 excluded layers (`poi`, `housenumber`, `boundary`, `aeroway`, `aerodrome_label`, `mountain_peak`).
- **Post-build border gate**: run `uv run --no-project --python 3.12 --with-requirements pipelines/region-pack-builder/requirements-moscow-live.txt python pipelines/region-pack-builder/verify_pre2014_borders.py --packs-dir <dir>` or `cli.py validate --pack-dir <dir> --strict-pre2014` to enforce `0` H3 hexes, `0` routing edges/tiles (fail-closed on real `.gph` tiles without `pyvalhalla`), and `0` `place` labels inside forbidden territories.
- **Disjoint L2 ownership, individual CFO subject envelopes & nested city packs**: all 32 non-CFO configs across `wave1/` and `wave2/` are `0.25°`-aligned with zero unintentional `owned_l2_tile_ids` overlap; all 18 CFO subjects (`central-fed-district`) use individual `0.25°`-aligned subject-enclosing envelopes (border L2 tiles from the unified `graph_epoch_id` are deduplicated byte-for-byte by `tv_route_assemble_packs`, while H3 denominators follow `ADR-0008 §3` subject-polygon assignment); intentional nested city-inside-oblast pairs (matching `ADR-002` mobile download tiers) are `ru-spe-saint-petersburg ⊂ ru-len-oblast` and `ru-mow-moscow-center ⊂ ru-mow-moscow ⊂ ru-mos-region`.
- **R2 storage savings**: pass `--skip-routing-zst` to `cli.py publish-r2` to omit uploading unused `routing.tar.zst` (~20% R2 savings; publishes a consistent `manifest.json` without `artifacts.routing_tar_zst` and updated `catalog.json` digests/bytes).

## CLI Usage (Python 3.9+ stdlib)

```bash
# Build a Region Pack from real inputs
python3 pipelines/region-pack-builder/cli.py build \
  --pack-id eu-de-berlin-south \
  --pack-version 2026.12.01 \
  --bbox 13.0,52.25,13.75,52.5 \
  --epoch-config pipelines/region-pack-builder/config/epoch_config.example.json \
  --graph-lua pipelines/region-pack-builder/config/graph.lua \
  --tiles-dir /path/to/valhalla/tiles \
  --basemap-pmtiles /path/to/basemap.pmtiles \
  --hex-input-json /path/to/hexes.json \
  --output-dir /tmp/packs/eu-de-berlin-south

# Build synthetic bordering packs for local/CI verification
python3 pipelines/region-pack-builder/cli.py build \
  --synthetic-fixture \
  --pack-id eu-de-berlin-south --pack-version 2026.12.01 \
  --bbox 13.0,52.25,13.75,52.5 --seam-side south \
  --output-dir /tmp/packs/pack_a

# Validate a single Region Pack
python3 pipelines/region-pack-builder/cli.py validate --pack-dir /tmp/packs/pack_a

# Cross-verify 2+ Region Packs for unified graph_epoch_id, disjoint L2 ownership & shared L0/L1 SHA-256
python3 pipelines/region-pack-builder/cli.py verify-epoch --pack-dirs /tmp/packs/pack_a /tmp/packs/pack_b

# Emit canonical bicycle-only valhalla.json config
python3 pipelines/region-pack-builder/cli.py valhalla-config \
  --tile-dir /data/tiles --tile-extract /data/tiles.tar --output /tmp/valhalla.json

# Build and validate catalog.json (schema_version=1) from one or more Region Packs
python3 pipelines/region-pack-builder/cli.py catalog \
  --packs-dir /tmp/packs \
  --display-name ru-mow-moscow-center="Moscow Center" \
  --output /tmp/packs/catalog.json

python3 pipelines/region-pack-builder/cli.py catalog --validate-only /tmp/packs/catalog.json

# Dry-run or publish validated Region Packs to Cloudflare R2 (credentials strictly via env)
python3 pipelines/region-pack-builder/cli.py publish-r2 \
  --packs-dir /tmp/packs \
  --merge-remote-catalog-url https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev/catalog.json \
  --dry-run
```

## Distribution Catalog (`catalog.json`, `schema_version = 1`) & Cloudflare R2 Publisher

`catalog.json` is the root static index served from Cloudflare R2 (`$0` egress):

- `schema_version`: integer `1`
- `generated_at`: UTC ISO-8601 timestamp
- `packs[]`: sorted by `pack_id`, each entry containing:
  - `pack_id`: strict identifier matching `^[a-z0-9][a-z0-9_-]*$` (rejects path traversal and dots)
  - `display_name`: rider-facing pack label
  - `bbox`: `{ min_lon, min_lat, max_lon, max_lat }`
  - `total_bytes`: total byte size of required downloadable artifacts (`basemap.pmtiles`, `routing.tar`, `hex_index.bin.zst`, `manifest.json`)
  - `hex_count`: rideable H3 Res 10 `Hex` count from `hex_index.bin.zst`
  - `manifest_path`: safe relative path without leading `/` or `..` (e.g. `packs/ru-mow-moscow-center/2026.12.01/manifest.json`)
  - `manifest_sha256`: 64-character lowercase SHA-256 hex digest of `manifest.json`
  - `epoch`: `graph_epoch_id`

`publish-r2` reads `R2_ACCOUNT_ID`, `R2_BUCKET`, `R2_ACCESS_KEY_ID`, and `R2_SECRET_ACCESS_KEY` strictly from environment variables (optional `boto3` dependency for live uploads; `--dry-run` works with stdlib only), sets `Cache-Control: public, max-age=31536000, immutable` on versioned artifacts and `manifest.json` and `public, max-age=300` on `catalog.json`, skips unchanged objects by SHA-256 metadata, and enforces strict atomic upload ordering: **artifacts → `manifest.json` → `catalog.json` last**.

## Tests

```bash
python3 -m unittest discover -s pipelines/region-pack-builder/tests -v
```

## Regional Packs (`ru-mow-moscow`, `ru-spe-saint-petersburg` & `ru-mow-moscow-center`)

From the repository root, build and validate any regional pack config (single-tile `dem_source` or multi-tile AWS Skadi `dem_base_url` mosaic):

```bash
# Full Moscow (MKAD, ru-mow-moscow — 6/6 L2 tiles, 1 SRTM DEM tile N55E037)
python3 scripts/build-moscow-region-pack.py --config pipelines/region-pack-builder/config/moscow.json
python3 pipelines/region-pack-builder/cli.py validate --pack-dir build/test-packs/ru-mow-moscow

# Full Saint Petersburg (KAD ring, ru-spe-saint-petersburg — 10/10 L2 tiles, 4 SRTM DEM tiles N59E029..N60E030)
python3 scripts/build-moscow-region-pack.py --config pipelines/region-pack-builder/config/saint-petersburg.json
python3 pipelines/region-pack-builder/cli.py validate --pack-dir build/test-packs/ru-spe-saint-petersburg

# Moscow Center (legacy/CI default, ru-mow-moscow-center)
python3 scripts/build-moscow-region-pack.py --output-dir build/test-packs/ru-mow-moscow-center
python3 pipelines/region-pack-builder/cli.py validate --pack-dir build/test-packs/ru-mow-moscow-center
```

## Bundled Global `z0–z6` Overview Basemap (`<= 2.5 MiB`)

`scripts/build-world-overview-pmtiles.py` (backed by `region_pack_builder/overview_basemap.py`) builds and verifies `assets/basemap/world-overview-z0-z6.pmtiles` from OpenFreeMap `z0–z6` vector tiles (`5,461` XYZ addresses, stripped to `water`, `waterway`, `landcover`, `landuse`, `park`, `boundary`, `transportation`, `place` with compacted MVT string tables and a hard `<= 2.5 MiB` / `2,621,440` B gate):

```bash
# Verify the bundled global overview asset (pure stdlib, no network)
python3 scripts/build-world-overview-pmtiles.py --verify

# Rebuild from live OpenFreeMap tiles (cached in build/test-packs/.overview-cache)
python3 scripts/build-world-overview-pmtiles.py
```

The live build uses Python 3.12 and the wheels pinned in `requirements-moscow-live.txt`.
With `uv` installed the command creates an isolated environment automatically. Alternatively,
install those requirements in a Python 3.12 venv and run the same script there. The standalone
validator needs the `zstd` executable or the Python `zstandard` module to read the live pack.

The Moscow extract from [BBBike](https://download.bbbike.org/osm/bbbike/Moscow/), the
dated [OpenFreeMap](https://openfreemap.org/quick_start/) MVTs and the
[Mapzen Skadi elevation grid](https://registry.opendata.aws/terrain-tiles/) are cached
in `build/test-packs/.moscow-cache/`. Preserve that directory to reproduce a snapshot.
A fresh cache downloads the latest BBBike extract. The OSM replication timestamp and PBF
digest identify that build. Pass `--cache-dir PATH` to reuse the inputs across worktrees.
Map attribution is OpenFreeMap, © OpenMapTiles, © OpenStreetMap contributors (ODbL).
Use the OpenMapTiles source-layer names with a local MapLibre style and local glyphs for offline labels.

The 5 December 2026 snapshot yields four GPH tiles, ~11.1 MiB raw routing tar (~3.7 MiB
compressed), ~9.1 MiB vector basemap (130 XYZ tiles, z0–14), ~19 KiB compressed TVHX,
and a JSON manifest. The test bbox intersects two L2 tiles, assigned explicitly to this
standalone graph epoch. The graph uses the canonical cycling Lua profile. TVHX samples its
edge geometries every 15 m, with elevations read at the H3 centers from N55E037.
For the Gorky Park → Luzhniki checkpoints, Valhalla 3.9.3 returns 11.526 km on these streets.
The default SDK build (`TV_ROUTE_WITH_VALHALLA=OFF`) exercises assembly, mounting and L2
coverage and returns a three-point, 3.369 km geometry.

The offline CI command works with Python 3.9+ stdlib and uses a separate fixture epoch:

```bash
python3 scripts/build-moscow-region-pack.py --offline-fixture --output-dir build/test-packs/moscow-fixture
python3 -m unittest discover -s pipelines/region-pack-builder/tests -p test_moscow_pack_e2e.py -v
```

`tests/fixtures/moscow/inputs.zip` contains four compact native Valhalla 3.9.3 tiles built
from OSM ways on the reference route and around the checkpoints, 157 corresponding H3/SRTM
records, and one sparse OpenFreeMap MVT over the Kremlin per zoom. Both modes pass their
inputs to the canonical builder and validator. The C++ test calls the SDK's assemble,
open and route APIs when CMake and a C++ compiler are available.
