# Valhalla On-Device Spike Artifacts (Issue #25)

Reproducible scripts, 9 validated `.gpx` cycling `Quest` routes across two contrasting OSM geographies (**Berlin, Germany** and **Tbilisi, Georgia**), and the full edge-by-edge OSM safety audit backing [`docs/research/tech/valhalla-on-device-spike.md`](../../valhalla-on-device-spike.md).

> **Zero Binaries in Git**: Heavy OSM `.pbf` files, Valhalla `.tar` graphs, `.xcframework`, and `.so` binaries are generated strictly in `/tmp/valhalla-spike/` and never committed.

## Contents

- `routes/` — 9 validated GPX 1.1 files (audited for road hazards via vehicular `edge.speed_limit` + bidirectional dead-end backtracking):
  - `01_berlin_city_donut_loop.gpx` — Berlin `City` Smart Frontier Donut Loop (`7.13 km`, `+36` H3 Res 10 `Hex`es, `0.00%` problematic)
  - `02_berlin_road_explorer_loop.gpx` — Berlin `Road` Paved Explorer Loop (`14.30 km`, `+112` `Hex`es, `6.47%` backtrack, `0.00%` road hazard)
  - `03_berlin_gravel_forest_loop.gpx` — Berlin `Gravel` Grunewald Forest Loop (`14.78 km`, `+99` `Hex`es, `13.38%` backtrack, `0.00%` road hazard)
  - `04_berlin_city_a_to_b.gpx` — Berlin `City` `A→B` Quest (`6.68 km`, `+68` `Hex`es, `0.00%` problematic)
  - `05_berlin_city_offroute_recalc.gpx` — Berlin `City` Off-Route Recalculation (`7.30 km`, `+54` `Hex`es, `0.00%` problematic)
  - `06_tbilisi_city_donut_loop.gpx` — Tbilisi `City` Urban Frontier Donut Loop (`14.77 km`, `+67` `Hex`es, `12.41%` union — `1.39%` road ∪ `12.31%` backtrack)
  - `07_tbilisi_road_valley_loop.gpx` — Tbilisi `Road` Valley Loop (`14.85 km`, `+97` `Hex`es, `10.93%` union — `1.19%` E117 trunk + `7.86%` 70 km/h primary ∪ `1.88%` backtrack)
  - `08_tbilisi_gravel_hills_loop.gpx` — Tbilisi `Gravel` Lisi Lake & Foothills Loop (`9.53 km`, `+57` `Hex`es, `20.22%` union — `0.00%` hard hazard, `4.38%` approach ∪ `15.84%` hill valley stem; FAIL vs `≤ 20%` gate)
  - `09_tbilisi_city_a_to_b_recalc.gpx` — Tbilisi `City` `A→B` + Off-Route Recalc (`13.24 km`, `+88` `Hex`es, `11.00%` union)
- `audit_report.json` — Edge-by-edge `trace_attributes` safety + backtracking breakdown, naive-default control metrics, and adversarial Hypothesis 2 / Hypothesis 3 probe outputs.
- `scripts/`:
  - `build_graphs.sh` — Downloads Berlin & Georgia `.osm.pbf` into `/tmp/valhalla-spike/graphs` and builds both multimodal and bicycle-only Valhalla graphs + `.tar` / `.gz` measurements via Docker.
  - `benchmark_inprocess.py` — Runs directly inside `ghcr.io/gis-ops/docker-valhalla/valhalla:latest` using in-process C++ `valhalla.Actor` to measure `/proc/self/status` `VmRSS`/`VmHWM`/`RssAnon`/`RssFile`, cold/warm `p50`/`p95` latencies, 3-Actor concurrency, and boundary crash safety.
  - `generate_and_audit_quests.py` — Runs the Smart Frontier Corridor H3 Res 10 candidate-loop selector (`uv run --with h3`), exports and validates all 9 `.gpx` files, audits every edge via `trace_attributes` (`speed_limit`, `sac_scale`, `backtrack_km`), and executes adversarial H2/H3 probes.
  - `test_quest_auditor.py` — Unit regression tests covering Valhalla 3.5.1 `locate` string `sac_scale`/`deadend` rejection, vehicular `speed_limit` vs bicycle `edge.speed`, and dead-end backtracking in the `≤ 20%` kill gate.
  - `render_previews.py` — Renders 2× PNG visualizations of routes over real Uber H3 Res 10 grids via headless Chromium.

## Reproduction Steps

```bash
# 1. Build real multimodal & bicycle-only Valhalla graphs in /tmp/valhalla-spike/graphs
bash docs/research/tech/artifacts/valhalla-spike/scripts/build_graphs.sh /tmp/valhalla-spike/graphs

# 2. Run in-process C++ RAM (mmap vs LRU), latency & boundary benchmarks
docker run --rm --entrypoint /bin/bash \
  -v /tmp/valhalla-spike/graphs:/data \
  -v "$PWD/docs/research/tech/artifacts/valhalla-spike/scripts:/scripts:ro" \
  ghcr.io/gis-ops/docker-valhalla/valhalla:latest \
  -c 'python3 /scripts/benchmark_inprocess.py /data'

# 3. Start ephemeral localhost Valhalla services and regenerate/audit all 9 GPX routes
#    (see generate_and_audit_quests.py --berlin-url and --georgia-url flags)
uv run --with h3 python3 docs/research/tech/artifacts/valhalla-spike/scripts/generate_and_audit_quests.py \
  --berlin-url http://127.0.0.1:18002 \
  --georgia-url http://127.0.0.1:18003 \
  --out-dir docs/research/tech/artifacts/valhalla-spike \
  --preview-json /tmp/valhalla-spike/routes_h3_preview.json

# 4. Render H3 Res 10 PNG map previews
python3 docs/research/tech/artifacts/valhalla-spike/scripts/render_previews.py \
  --preview-json /tmp/valhalla-spike/routes_h3_preview.json \
  --out-dir /tmp/valhalla-spike/previews
```
