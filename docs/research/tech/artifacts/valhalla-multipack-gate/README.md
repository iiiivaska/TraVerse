# Valhalla Multi-Pack Tile-Grid Gate Artifacts (Issue #35 / ADR-002 Pre-Code Gate 2)

Reproducible scripts, unit tests, and live-Valhalla benchmark metrics backing [`docs/research/tech/valhalla-multipack-border-gate.md`](../../valhalla-multipack-border-gate.md).

> **Zero Binaries in Git**: All `.osm.pbf`, `.gph`, `.tar`, and `.tar.zst` files are generated strictly in `/tmp/valhalla-multipack-gate/` and never committed.

## Contents

- [`prepare_datasets.sh`](./prepare_datasets.sh) — Prepares `/tmp/valhalla-multipack-gate/` by reusing (or downloading/building) unified bicycle-only Valhalla graphs for **Berlin** and **Georgia**, splitting both PBFs with overlap buffers (`±0.05°` at `lon = 44.0°` and `±0.03°` at `lat = 52.50°`), and building independent `valhalla_build_tiles` graphs for Experiment C2.
- [`split_pbf_for_c2.py`](./split_pbf_for_c2.py) — Splits an `.osm.pbf` into two overlapping halves (`uv run --with osmium`) while preserving complete ways and relations.
- [`multipack_assembler.py`](./multipack_assembler.py) — Reference implementation of canonical Valhalla tile-grid slicing (`4° / 1° / 0.25°`), deterministic multi-pack tar assembly with unified `index.bin` (`<QII`), shared-ancestor SHA-256 epoch verification, atomic versioned `active_tiles_<hash>.tar` swap, and Hypothesis 3 negative tar generators.
- [`test_multipack_assembler.py`](./test_multipack_assembler.py) — Local unit tests for `multipack_assembler.py` (no Docker required).
- [`run_gate_experiments.py`](./run_gate_experiments.py) — Live in-process C++ `valhalla.Actor` verification harness executing Experiments A, B, C1, C2, C3, and C4 inside `ghcr.io/gis-ops/docker-valhalla/valhalla:latest` and asserting all 9 gate criteria before exiting `0`.
- [`gate_results.json`](./gate_results.json) — Machine-readable empirical measurements from the `2026-12-06` verification run (`all_gates_passed: true`, 9/9 assertions passing).

## Reproduction Steps

```bash
# 1. Run local unit tests for the deterministic tar assembler (no Docker required)
python3 -m unittest discover -s docs/research/tech/artifacts/valhalla-multipack-gate -p "test_*.py" -v

# 2. Prepare unified & independent (C2) bicycle-only Valhalla graphs in /tmp/valhalla-multipack-gate
bash docs/research/tech/artifacts/valhalla-multipack-gate/prepare_datasets.sh /tmp/valhalla-multipack-gate

# 3. Execute Experiments A, B, C1, C2, C3, and C4 against live C++ Valhalla in Docker (exits 0 iff all 9 gates pass)
docker run --rm --entrypoint /bin/bash \
  -v /tmp/valhalla-multipack-gate:/data \
  -v "$PWD/docs/research/tech/artifacts/valhalla-multipack-gate:/scripts" \
  ghcr.io/gis-ops/docker-valhalla/valhalla:latest \
  -c 'python3 /scripts/run_gate_experiments.py --data-dir /data --out-json /scripts/gate_results.json'
```
