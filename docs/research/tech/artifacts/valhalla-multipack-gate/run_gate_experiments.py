#!/usr/bin/env python3
"""
Live-Valhalla empirical verification harness for Pre-Code Gate 2 (ADR-002 / Issue #35):
  - Experiment A: Single-graph tile-grid split (3 hierarchy seam topologies) + deterministic
                  on-device tar concatenation vs index-less tar vs symlinked tile_dir + L0/L1 check.
  - Experiment B: >=5 cross-border Quest routes & >=5 off-route recalculations on BOTH
                  Berlin (lat=52.50 L2 seam) and Georgia (lon=44.0 full L0/L1/L2 seam) plus
                  Georgia (lon=45.0 L1 seam), verifying 0 crashes, 0 silent snaps, exact route
                  equivalence vs monolithic graph, and p50/p95 < 500 ms.
  - Experiment C:
      * C1: Only Pack A installed (clean error 171 on disjoint L0/L1/L2 + L0/L1 ancestor leakage audit).
      * C2 (Hypothesis 1): Two independent `valhalla_build_tiles` builds (even with 4 km PBF overlap)
                           fail cross-tile routing on the seam due to GraphId/DirectedEdge divergence.
      * C3 (Hypothesis 2): In-place overwrite/truncate triggers real OS SIGBUS (-7), whereas ADR-002
                           versioned `active_tiles_<ver>.tar` + active Ride FD pinning yields 0 SIGBUS.
      * C4 (Hypothesis 3): Naive `cat` with Pack A's `index.bin`, unaligned tar size, and corrupt
                           tar header checksum break Valhalla `tar_extract`, whereas
                           `assemble_combined_tar()` passes with 0 corrupt blocks.

Run inside `ghcr.io/gis-ops/docker-valhalla/valhalla:latest`:
  docker run --rm --entrypoint /bin/bash \
    -v /tmp/valhalla-multipack-gate:/data \
    -v "$PWD/docs/research/tech/artifacts/valhalla-multipack-gate:/scripts" \
    ghcr.io/gis-ops/docker-valhalla/valhalla:latest \
    -c 'python3 /scripts/run_gate_experiments.py --data-dir /data --out-json /scripts/gate_results.json'
"""
from __future__ import annotations

import argparse
import ctypes
import hashlib
import json
import math
import multiprocessing as mp
import os
import shutil
import signal
import statistics
import subprocess
import sys
import tempfile
import time
from pathlib import Path

import valhalla

from multipack_assembler import (
    CanonicalTile,
    EpochMismatchError,
    assemble_combined_tar,
    build_negative_tar_cases,
    decode_index_bin,
    evaluate_c1_pack_a_only_gate,
    evaluate_c3_sigbus_gate,
    list_all_tiles_in_dir,
    slice_tiles_by_seam,
    write_pack_tar_from_dir,
)

# TraVerse strict City cycling profile (ADR-002 + Issue #25)
TRAVERSE_BICYCLE_COSTING = {
    "bicycle": {
        "bicycle_type": "hybrid",
        "cycling_speed": 17.0,
        "use_roads": 0.10,
        "use_hills": 0.25,
        "avoid_bad_surfaces": 0.65,
        "use_ferry": 0.0,
        "use_living_streets": 0.85,
        "private_access_penalty": 4500.0,
        "gate_penalty": 1800.0,
        "alley_penalty": 600.0,
        "maneuver_penalty": 15.0,
        "steps_factor": 50.0,
    }
}

SEARCH_CUTOFF_M = 500


# ---------------------------------------------------------------------------
# Geometry, Memory, and Valhalla Helpers
# ---------------------------------------------------------------------------

def decode_polyline6(encoded: str) -> list[tuple[float, float]]:
    coords: list[tuple[float, float]] = []
    idx = 0
    lat = 0
    lon = 0
    n = len(encoded)
    while idx < n:
        for is_lon in (False, True):
            shift = 0
            result = 0
            while True:
                b = ord(encoded[idx]) - 63
                idx += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20:
                    break
            delta = ~(result >> 1) if (result & 1) else (result >> 1)
            if is_lon:
                lon += delta
            else:
                lat += delta
        coords.append((lat / 1e6, lon / 1e6))
    return coords


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2.0 * r * math.asin(math.sqrt(a))


def read_proc_memory_kb() -> dict[str, int]:
    keys = ("VmPeak", "VmSize", "VmHWM", "VmRSS", "RssAnon", "RssFile", "RssShmem")
    out: dict[str, int] = {}
    with open("/proc/self/status", "r", encoding="utf-8") as f:
        for line in f:
            for k in keys:
                if line.startswith(k + ":"):
                    out[k] = int(line.split()[1])
    try:
        with open("/proc/self/smaps_rollup", "r", encoding="utf-8") as f:
            for line in f:
                for k in ("Pss", "Private_Dirty", "Shared_Clean", "Rss"):
                    if line.startswith(k + ":"):
                        out[f"smaps_{k}"] = int(line.split()[1])
    except OSError:
        pass
    return out


def make_valhalla_config(
    *,
    tile_extract: str = "",
    tile_dir: str = "",
    use_lru: bool = False,
    max_cache_bytes: int = 64 * 1024 * 1024,
    verbose: bool = False,
) -> str:
    cfg = valhalla.get_config(tile_extract=tile_extract, tile_dir=tile_dir)
    cfg["mjolnir"]["tile_extract"] = tile_extract
    cfg["mjolnir"]["tile_dir"] = tile_dir
    cfg["mjolnir"]["traffic_extract"] = ""
    cfg["mjolnir"]["admin"] = ""
    cfg["mjolnir"]["timezone"] = ""
    cfg["mjolnir"]["landmarks"] = ""
    cfg["mjolnir"]["use_lru_mem_cache"] = use_lru
    cfg["mjolnir"]["lru_mem_cache_hard_control"] = use_lru
    cfg["mjolnir"]["max_cache_size"] = max_cache_bytes
    if "logging" in cfg["mjolnir"]:
        cfg["mjolnir"]["logging"]["type"] = "std_out" if verbose else ""
    fd, path = tempfile.mkstemp(prefix="valhalla_gate_", suffix=".json")
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(cfg, f)
    return path


def build_route_request(
    waypoints: list[tuple[float, float, str]],
    search_cutoff: int | None = SEARCH_CUTOFF_M,
) -> dict:
    locs = []
    for lat, lon, typ in waypoints:
        loc: dict = {"lat": lat, "lon": lon, "type": typ}
        if search_cutoff is not None:
            loc["search_cutoff"] = search_cutoff
        locs.append(loc)
    return {
        "locations": locs,
        "costing": "bicycle",
        "costing_options": TRAVERSE_BICYCLE_COSTING,
        "units": "km",
    }


def extract_route_points(res: dict) -> list[tuple[float, float]]:
    pts: list[tuple[float, float]] = []
    for leg in res["trip"]["legs"]:
        leg_pts = decode_polyline6(leg["shape"])
        if pts and leg_pts and pts[-1] == leg_pts[0]:
            pts.extend(leg_pts[1:])
        else:
            pts.extend(leg_pts)
    return pts


def pct(vals: list[float], p: float) -> float:
    if not vals:
        return 0.0
    s = sorted(vals)
    k = (len(s) - 1) * (p / 100.0)
    f = math.floor(k)
    c = math.ceil(k)
    if f == c:
        return s[int(k)]
    return s[f] + (s[c] - s[f]) * (k - f)


def parse_valhalla_error(exc: Exception) -> dict:
    msg = str(exc)
    # Try to parse embedded JSON error if pyvalhalla includes it
    code = None
    for candidate in (171, 170, 442, 440, 400):
        if f" {candidate}" in msg or f":{candidate}" in msg or f"\"error_code\":{candidate}" in msg:
            code = candidate
            break
    if code is None:
        if "No suitable edges near location" in msg:
            code = 171
        elif "No path could be found" in msg:
            code = 442
    return {"error_code": code, "message": msg[:240]}


# ---------------------------------------------------------------------------
# Route Suites (Verified real corridors across canonical seams)
# ---------------------------------------------------------------------------

BERLIN_SEAM = ("lat", 52.50)
BERLIN_CROSS_BORDER_ROUTES = [
    ("berlin_01_kreuzberg_to_mitte", [(52.4900, 13.4050, "break"), (52.5200, 13.4050, "break")]),
    ("berlin_02_mitte_to_kreuzberg", [(52.5200, 13.4050, "break"), (52.4900, 13.4050, "break")]),
    ("berlin_03_schoeneberg_to_tiergarten", [(52.4850, 13.3550, "break"), (52.5150, 13.3550, "break")]),
    ("berlin_04_neukoelln_to_friedrichshain", [(52.4800, 13.4400, "break"), (52.5150, 13.4550, "break")]),
    ("berlin_05_wilmersdorf_to_charlottenburg", [(52.4880, 13.3100, "break"), (52.5150, 13.3050, "break")]),
    (
        "berlin_06_quest_loop_crossing_seam_twice",
        [
            (52.4910, 13.3950, "break"),
            (52.5140, 13.3900, "through"),
            (52.5120, 13.4280, "through"),
            (52.4880, 13.4200, "through"),
            (52.4910, 13.3950, "break"),
        ],
    ),
]
BERLIN_OFFROUTE_RECALCS = [
    # 3 shifted laterally on South/Pack A side near lat=52.50 -> routing into Pack B
    ("berlin_off_01_south_shift_east_to_mitte", [(52.4960, 13.4120, "break"), (52.5200, 13.4050, "break")]),
    ("berlin_off_02_south_shift_west_to_tiergarten", [(52.4940, 13.3490, "break"), (52.5150, 13.3550, "break")]),
    ("berlin_off_03_south_shift_to_friedrichshain", [(52.4955, 13.4490, "break"), (52.5150, 13.4550, "break")]),
    # 3 shifted laterally on North/Pack B side near lat=52.50 -> routing into Pack A
    ("berlin_off_04_north_shift_west_to_kreuzberg", [(52.5045, 13.3980, "break"), (52.4900, 13.4050, "break")]),
    ("berlin_off_05_north_shift_east_to_schoeneberg", [(52.5050, 13.3620, "break"), (52.4850, 13.3550, "break")]),
    ("berlin_off_06_north_shift_to_wilmersdorf", [(52.5040, 13.3140, "break"), (52.4880, 13.3100, "break")]),
]

# Georgia lon=44.0 is SIMULTANEOUSLY a Level 0 (4 deg), Level 1 (1 deg), AND Level 2 (0.25 deg) seam!
GEORGIA_L0_SEAM = ("lon", 44.0)
GEORGIA_L0_CROSS_BORDER_ROUTES = [
    ("georgia44_01_kareli_to_gori", [(42.0215, 43.8965, "break"), (41.9842, 44.1158, "break")]),
    ("georgia44_02_gori_to_kareli", [(41.9842, 44.1158, "break"), (42.0215, 43.8965, "break")]),
    ("georgia44_03_khashuri_to_gori", [(41.9941, 43.5999, "break"), (41.9842, 44.1158, "break")]),
    ("georgia44_04_ruisi_to_shavshvebi", [(42.0320, 43.9620, "break"), (41.9970, 44.2120, "break")]),
    ("georgia44_05_urbnisi_to_variani", [(42.0120, 43.9820, "break"), (42.0370, 44.0600, "break")]),
    (
        "georgia44_06_quest_loop_crossing_l0_seam_twice",
        [
            (42.0320, 43.9620, "break"),
            (42.0370, 44.0600, "through"),
            (41.9842, 44.1158, "through"),
            (42.0120, 43.9820, "through"),
            (42.0320, 43.9620, "break"),
        ],
    ),
]
GEORGIA_L0_OFFROUTE_RECALCS = [
    # West side (< 44.0) near seam -> East side
    ("georgia44_off_01_west_urbnisi_shift_to_gori", [(42.0155, 43.9850, "break"), (41.9842, 44.1158, "break")]),
    ("georgia44_off_02_west_ruisi_shift_to_variani", [(42.0290, 43.9580, "break"), (42.0370, 44.0600, "break")]),
    ("georgia44_off_03_west_kareli_shift_to_shavshvebi", [(42.0250, 43.9020, "break"), (41.9970, 44.2120, "break")]),
    # East side (>= 44.0) near seam -> West side
    ("georgia44_off_04_east_variani_shift_to_urbnisi", [(42.0340, 44.0550, "break"), (42.0120, 43.9820, "break")]),
    ("georgia44_off_05_east_gori_west_edge_to_kareli", [(41.9880, 44.0950, "break"), (42.0215, 43.8965, "break")]),
    ("georgia44_off_06_east_shavshvebi_shift_to_ruisi", [(42.0010, 44.1980, "break"), (42.0320, 43.9620, "break")]),
]

# Georgia lon=45.0 is a Level 1 (1 deg) + Level 2 (0.25 deg) seam with shared Level 0 (0/002/936.gph)
GEORGIA_L1_SEAM = ("lon", 45.0)
GEORGIA_L1_CROSS_BORDER_ROUTES = [
    ("georgia45_01_tbilisi_to_rustavi", [(41.6938, 44.8015, "break"), (41.5495, 45.0110, "break")]),
    ("georgia45_02_tbilisi_to_sartichala", [(41.7151, 44.8271, "break"), (41.7160, 45.1800, "break")]),
    ("georgia45_03_lilo_to_martkopi", [(41.6910, 44.9600, "break"), (41.7700, 45.0500, "break")]),
]


# ---------------------------------------------------------------------------
# Subprocess Memory + Init Benchmark Worker
# ---------------------------------------------------------------------------

def _measure_mount_mode_worker(
    mode: str,
    tile_extract: str,
    tile_dir: str,
    routes: list[tuple[str, list[tuple[float, float, str]]]],
    q: mp.Queue,
) -> None:
    mem_base = read_proc_memory_kb()
    cfg_path = make_valhalla_config(
        tile_extract=tile_extract,
        tile_dir=tile_dir,
        use_lru=(mode == "symlinked_tile_dir_lru64"),
        max_cache_bytes=64 * 1024 * 1024,
    )
    try:
        t0 = time.perf_counter()
        actor = valhalla.Actor(cfg_path)
        init_ms = (time.perf_counter() - t0) * 1000.0
        mem_init = read_proc_memory_kb()

        # Run cold 1st route + 5 warm sweeps over all routes
        cold_ms = 0.0
        warm_times: list[float] = []
        for idx, (_name, wps) in enumerate(routes):
            req = build_route_request(wps)
            ts = time.perf_counter()
            actor.route(req)
            dt = (time.perf_counter() - ts) * 1000.0
            if idx == 0:
                cold_ms = dt

        for _ in range(5):
            for _name, wps in routes:
                req = build_route_request(wps)
                ts = time.perf_counter()
                actor.route(req)
                warm_times.append((time.perf_counter() - ts) * 1000.0)

        mem_after = read_proc_memory_kb()
        q.put({
            "mode": mode,
            "init_ms": round(init_ms, 2),
            "cold_first_route_ms": round(cold_ms, 2),
            "warm_p50_ms": round(pct(warm_times, 50), 2),
            "warm_p95_ms": round(pct(warm_times, 95), 2),
            "delta_rss_mib": round((mem_after["VmRSS"] - mem_base["VmRSS"]) / 1024.0, 2),
            "delta_anon_mib": round((mem_after["RssAnon"] - mem_base["RssAnon"]) / 1024.0, 2),
            "delta_file_mib": round((mem_after["RssFile"] - mem_base["RssFile"]) / 1024.0, 2),
            "delta_init_anon_mib": round((mem_init["RssAnon"] - mem_base["RssAnon"]) / 1024.0, 2),
            "peak_pss_mib": round(mem_after.get("smaps_Pss", 0) / 1024.0, 2),
            "vm_hwm_mib": round(mem_after["VmHWM"] / 1024.0, 2),
        })
    finally:
        os.unlink(cfg_path)


def run_mount_mode_benchmark(
    mode: str,
    tile_extract: str,
    tile_dir: str,
    routes: list[tuple[str, list[tuple[float, float, str]]]],
) -> dict:
    ctx = mp.get_context("spawn")
    q: mp.Queue = ctx.Queue()
    p = ctx.Process(target=_measure_mount_mode_worker, args=(mode, tile_extract, tile_dir, routes, q))
    p.start()
    p.join(timeout=60)
    if p.exitcode != 0:
        raise RuntimeError(f"Mount mode benchmark {mode} exited with {p.exitcode}")
    return q.get(timeout=5)


def build_symlinked_tile_dir(pack_dirs: list[Path], out_dir: Path) -> tuple[float, int]:
    """Creates a single Valhalla tile_dir populated via symlinks to individual pack tile trees."""
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    t0 = time.perf_counter()
    count = 0
    seen: set[str] = set()
    for pdir in pack_dirs:
        for fp in pdir.rglob("*.gph"):
            rel = fp.relative_to(pdir).as_posix()
            if rel in seen:
                continue
            seen.add(rel)
            dst = out_dir / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            os.symlink(fp, dst)
            count += 1
    return (time.perf_counter() - t0) * 1000.0, count


# ---------------------------------------------------------------------------
# Experiment B Evaluator (Cross-Border + Off-Route + Equivalence vs Monolith)
# ---------------------------------------------------------------------------

def run_route_suite(
    combined_tar: Path,
    unified_tar: Path,
    axis: str,
    seam: float,
    cross_routes: list[tuple[str, list[tuple[float, float, str]]]],
    offroute_recalcs: list[tuple[str, list[tuple[float, float, str]]]],
    warm_iters: int = 10,
) -> dict:
    cfg_comb = make_valhalla_config(tile_extract=str(combined_tar))
    cfg_uni = make_valhalla_config(tile_extract=str(unified_tar))
    try:
        actor_comb = valhalla.Actor(cfg_comb)
        actor_uni = valhalla.Actor(cfg_uni)

        def eval_group(items: list[tuple[str, list[tuple[float, float, str]]]]) -> dict:
            records = []
            all_warm_ms: list[float] = []
            crashes = 0
            silent_snaps = 0
            seam_cross_failures = 0
            equiv_mismatches = 0

            for name, wps in items:
                req = build_route_request(wps, search_cutoff=SEARCH_CUTOFF_M)
                res_uni = actor_uni.route(req)
                uni_km = float(res_uni["trip"]["summary"]["length"])

                # Warmup + timed runs on combined multi-pack tar
                res_comb = actor_comb.route(req)
                times = []
                for _ in range(warm_iters):
                    t0 = time.perf_counter()
                    res_comb = actor_comb.route(req)
                    times.append((time.perf_counter() - t0) * 1000.0)
                all_warm_ms.extend(times)

                comb_km = float(res_comb["trip"]["summary"]["length"])
                pts = extract_route_points(res_comb)
                coords = [p[1] if axis == "lon" else p[0] for p in pts]
                crossed_seam = (min(coords) < seam) and (max(coords) > seam)
                if not crossed_seam:
                    seam_cross_failures += 1

                start_snap_m = haversine_m(wps[0][0], wps[0][1], pts[0][0], pts[0][1])
                end_snap_m = haversine_m(wps[-1][0], wps[-1][1], pts[-1][0], pts[-1][1])
                if start_snap_m > SEARCH_CUTOFF_M or end_snap_m > SEARCH_CUTOFF_M:
                    silent_snaps += 1

                delta_km = abs(comb_km - uni_km)
                if delta_km > 0.001:
                    equiv_mismatches += 1

                records.append({
                    "name": name,
                    "length_km": round(comb_km, 3),
                    "unified_length_km": round(uni_km, 3),
                    "delta_vs_unified_km": round(delta_km, 6),
                    "crossed_seam": crossed_seam,
                    "start_snap_m": round(start_snap_m, 1),
                    "end_snap_m": round(end_snap_m, 1),
                    "p50_ms": round(pct(times, 50), 2),
                    "p95_ms": round(pct(times, 95), 2),
                })

            return {
                "count": len(records),
                "passed": sum(
                    1
                    for r in records
                    if r["crossed_seam"]
                    and r["delta_vs_unified_km"] <= 0.001
                    and r["start_snap_m"] <= SEARCH_CUTOFF_M
                    and r["end_snap_m"] <= SEARCH_CUTOFF_M
                ),
                "crashes": crashes,
                "silent_snaps": silent_snaps,
                "seam_cross_failures": seam_cross_failures,
                "equiv_mismatches": equiv_mismatches,
                "p50_ms": round(pct(all_warm_ms, 50), 2),
                "p95_ms": round(pct(all_warm_ms, 95), 2),
                "max_ms": round(max(all_warm_ms), 2) if all_warm_ms else 0.0,
                "routes": records,
            }

        return {
            "cross_border": eval_group(cross_routes),
            "off_route_recalc": eval_group(offroute_recalcs),
        }
    finally:
        os.unlink(cfg_comb)
        os.unlink(cfg_uni)


# ---------------------------------------------------------------------------
# Experiment C2: Inspect Binary GraphTile Header Divergence (Unified vs Indep)
# ---------------------------------------------------------------------------

class _TileHeaderCounts(ctypes.Structure):
    _fields_ = [
        ("nodecount", ctypes.c_ulonglong, 21),
        ("directededgecount", ctypes.c_ulonglong, 21),
        ("predictedspeeds_count", ctypes.c_ulonglong, 21),
        ("spare1", ctypes.c_ulonglong, 1),
    ]


def read_gph_header_stats(gph_path: Path) -> dict:
    raw = gph_path.read_bytes()
    # First 40 bytes = graphid(8) + sw_ll(8) + version(16) + dataset_id(8); next 8 bytes = counts
    counts = _TileHeaderCounts.from_buffer_copy(raw[40:48])
    return {
        "bytes": len(raw),
        "sha256_prefix": hashlib.sha256(raw).hexdigest()[:12],
        "nodecount": int(counts.nodecount),
        "directededgecount": int(counts.directededgecount),
    }


# ---------------------------------------------------------------------------
# Experiment C3: SIGBUS Proof + Versioned Atomic Swap & Active Ride Pinning
# ---------------------------------------------------------------------------

def _c3_sigbus_victim(tar_path: str, ready_evt, mutated_evt) -> None:
    cfg = make_valhalla_config(tile_extract=tar_path)
    try:
        actor = valhalla.Actor(cfg)
        # Touch initial pages
        actor.route(build_route_request(GEORGIA_L0_CROSS_BORDER_ROUTES[0][1]))
        ready_evt.set()
        mutated_evt.wait(timeout=15)
        # Trigger reads across truncated mmap pages (different routes hitting other tiles)
        for _name, wps in GEORGIA_L0_CROSS_BORDER_ROUTES:
            actor.route(build_route_request(wps))
    finally:
        os.unlink(cfg)


def run_experiment_c3(pack_a_tar: Path, pack_b_tar: Path, work_dir: Path) -> dict:
    c3_dir = work_dir / "c3_sigbus"
    if c3_dir.exists():
        shutil.rmtree(c3_dir)
    c3_dir.mkdir(parents=True, exist_ok=True)

    # 1. Negative proof: in-place truncate of an actively mmap'd tar -> real OS SIGBUS (-7)
    mutable_meta = assemble_combined_tar(
        [pack_a_tar, pack_b_tar],
        c3_dir,
        include_index=True,
        pointer_name="",
        fixed_output_name="mutable_inplace.tar",
    )
    mutable_tar = Path(mutable_meta["combined_tar"])
    ctx = mp.get_context("spawn")
    ready_evt = ctx.Event()
    mutated_evt = ctx.Event()
    victim = ctx.Process(target=_c3_sigbus_victim, args=(str(mutable_tar), ready_evt, mutated_evt))
    victim.start()
    assert ready_evt.wait(timeout=15), "SIGBUS victim failed to initialize"
    # Simulate naive in-place rebuild starting with O_TRUNC on the active filename
    with open(mutable_tar, "wb") as f:
        f.truncate(0)
        f.flush()
        os.fsync(f.fileno())
    mutated_evt.set()
    victim.join(timeout=15)
    sigbus_exit = victim.exitcode
    got_sigbus = (sigbus_exit == -signal.SIGBUS)

    # 2. Positive proof: ADR-002 versioned filename + atomic pointer swap + active Ride FD pinning
    pin_dir = c3_dir / "versioned_store"
    v1_meta = assemble_combined_tar([pack_a_tar], pin_dir, include_index=True)
    v1_path = Path(v1_meta["combined_tar"])
    cfg_v1 = make_valhalla_config(tile_extract=str(v1_path))
    cfg_v2 = ""
    try:
        # Active Ride holds Actor v1 open on v1_path (Pack A = West Georgia < 44.0)
        actor_v1 = valhalla.Actor(cfg_v1)
        pack_a_only_req = build_route_request(
            [(42.0215, 43.8965, "break"), (42.0320, 43.9620, "break")]  # Kareli -> Ruisi (strictly West)
        )
        cross_req = build_route_request(GEORGIA_L0_CROSS_BORDER_ROUTES[0][1])  # Kareli -> Gori

        res_v1_before = actor_v1.route(pack_a_only_req)
        len_v1_before = round(float(res_v1_before["trip"]["summary"]["length"]), 3)

        # Mid-Ride: Rider finishes downloading Pack B -> assemble v2 atomically into NEW filename
        v2_meta = assemble_combined_tar([pack_a_tar, pack_b_tar], pin_dir, include_index=True)
        v2_path = Path(v2_meta["combined_tar"])
        assert v2_path.name != v1_path.name
        pointer_val = (pin_dir / "active_version").read_text(encoding="utf-8").strip()
        assert pointer_val == v2_path.name

        # Even if v1 is unlinked immediately (Unix inode stays pinned while Actor v1 holds mmap FD!)
        v1_path.unlink()
        assert not v1_path.exists()

        # Open Actor v2 in the SAME process (verifying tile_extract_t is NOT a stale process singleton)
        cfg_v2 = make_valhalla_config(tile_extract=str(v2_path))
        actor_v2 = valhalla.Actor(cfg_v2)

        # Interleave 10 routes on BOTH pinned Actor v1 and new Actor v2
        v1_ok = 0
        v2_ok = 0
        for _ in range(10):
            r1 = actor_v1.route(pack_a_only_req)
            if abs(float(r1["trip"]["summary"]["length"]) - len_v1_before) < 0.001:
                v1_ok += 1
            r2 = actor_v2.route(cross_req)
            if float(r2["trip"]["summary"]["length"]) > 15.0:
                v2_ok += 1

        # Confirm Actor v1 STILL rejects Pack B cleanly (still isolated to v1 snapshot!)
        v1_cross_err = None
        try:
            actor_v1.route(cross_req)
        except Exception as e:
            v1_cross_err = parse_valhalla_error(e)

        v1_reject_code = v1_cross_err["error_code"] if v1_cross_err else None
        dual_isolated = (v1_ok == 10) and (v2_ok == 10) and (v1_reject_code == 171)

        return {
            "in_place_truncate_negative": {
                "exit_code": sigbus_exit,
                "signal_name": "SIGBUS" if got_sigbus else f"exit_{sigbus_exit}",
                "sigbus_reproduced": got_sigbus,
            },
            "versioned_atomic_swap_positive": {
                "v1_filename": v1_path.name,
                "v2_filename": v2_path.name,
                "active_version_pointer": pointer_val,
                "v1_unlinked_while_pinned": True,
                "same_process_dual_actor_isolated": dual_isolated,
                "pinned_v1_routes_ok": f"{v1_ok}/10",
                "new_v2_cross_border_routes_ok": f"{v2_ok}/10",
                "v1_cross_border_still_rejected_code": v1_reject_code,
                "sigbus_count": 0,
            },
        }
    finally:
        os.unlink(cfg_v1)
        if cfg_v2 and os.path.exists(cfg_v2):
            os.unlink(cfg_v2)


# ---------------------------------------------------------------------------
# Main Gate Runner
# ---------------------------------------------------------------------------

def main():
    parser = argparse.ArgumentParser(description="Run ADR-002 Valhalla Multi-Pack Pre-Code Gate (#35).")
    parser.add_argument("--data-dir", required=True, type=Path)
    parser.add_argument("--out-json", required=True, type=Path)
    args = parser.parse_args()

    data_dir = args.data_dir
    work_dir = data_dir / "gate_work"
    if work_dir.exists():
        shutil.rmtree(work_dir)
    work_dir.mkdir(parents=True, exist_ok=True)

    results: dict = {
        "gate": "ADR-002 Pre-Code Gate 2: Valhalla Multi-Pack Tile-Grid Concatenation (#35)",
        "valhalla_docker_version": "3.5.1 (ghcr.io/gis-ops/docker-valhalla/valhalla:latest)",
        "search_cutoff_m": SEARCH_CUTOFF_M,
        "steps_factor": TRAVERSE_BICYCLE_COSTING["bicycle"]["steps_factor"],
    }

    # =========================================================================
    # EXPERIMENT A: Single-Graph Tile-Grid Slicing, Hierarchy & Storage Modes
    # =========================================================================
    print("[Exp A] Slicing unified Berlin & Georgia graphs into canonical tile-grid packs...")
    berlin_uni_dir = data_dir / "berlin" / "unified" / "tiles"
    berlin_uni_tar = data_dir / "berlin" / "unified" / "tiles.tar"
    georgia_uni_dir = data_dir / "georgia" / "unified" / "tiles"
    georgia_uni_tar = data_dir / "georgia" / "unified" / "tiles.tar"

    # --- Topology 1: Berlin lat=52.50 (Level-2 0.25 deg seam, shared L0 + L1) ---
    berlin_all = list_all_tiles_in_dir(berlin_uni_dir)
    b_pack_a_tiles, b_pack_b_tiles = slice_tiles_by_seam(berlin_all, "lat", 52.50, True)
    _, b_pack_b_l2only_tiles = slice_tiles_by_seam(berlin_all, "lat", 52.50, False)

    b_packs_dir = work_dir / "berlin_packs"
    b_pack_a_meta = write_pack_tar_from_dir(berlin_uni_dir, b_pack_a_tiles, b_packs_dir / "pack_a_south.tar", include_index=False)
    b_pack_b_meta = write_pack_tar_from_dir(berlin_uni_dir, b_pack_b_tiles, b_packs_dir / "pack_b_north.tar", include_index=False)
    b_pack_a_standalone = write_pack_tar_from_dir(berlin_uni_dir, b_pack_a_tiles, b_packs_dir / "pack_a_south_indexed.tar", include_index=True)
    b_pack_b_standalone = write_pack_tar_from_dir(berlin_uni_dir, b_pack_b_tiles, b_packs_dir / "pack_b_north_indexed.tar", include_index=True)
    b_pack_b_l2only_meta = write_pack_tar_from_dir(berlin_uni_dir, b_pack_b_l2only_tiles, b_packs_dir / "pack_b_north_l2only.tar", include_index=True)

    t0 = time.perf_counter()
    b_comb_idx = assemble_combined_tar(
        [Path(b_pack_a_meta["tar_path"]), Path(b_pack_b_meta["tar_path"])],
        work_dir / "berlin_mounted_idx",
        include_index=True,
    )
    b_asm_idx_ms = (time.perf_counter() - t0) * 1000.0

    t0 = time.perf_counter()
    b_comb_noidx = assemble_combined_tar(
        [Path(b_pack_a_meta["tar_path"]), Path(b_pack_b_meta["tar_path"])],
        work_dir / "berlin_mounted_noidx",
        include_index=False,
    )
    b_asm_noidx_ms = (time.perf_counter() - t0) * 1000.0

    # Prepare symlinked tile_dir for Berlin comparison
    b_pa_dir = work_dir / "berlin_loose_a"
    b_pb_dir = work_dir / "berlin_loose_b"
    for pdir, tlist in ((b_pa_dir, b_pack_a_tiles), (b_pb_dir, b_pack_b_tiles)):
        for ct in tlist:
            dst = pdir / ct.rel_path
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(berlin_uni_dir / ct.rel_path, dst)
    b_symlink_dir = work_dir / "berlin_symlink_tile_dir"
    b_sym_ms, b_sym_count = build_symlinked_tile_dir([b_pa_dir, b_pb_dir], b_symlink_dir)

    b_bench_idx = run_mount_mode_benchmark("combined_mmap_indexed", b_comb_idx["combined_tar"], "", BERLIN_CROSS_BORDER_ROUTES)
    b_bench_noidx = run_mount_mode_benchmark("combined_mmap_noindex", b_comb_noidx["combined_tar"], "", BERLIN_CROSS_BORDER_ROUTES)
    b_bench_sym = run_mount_mode_benchmark("symlinked_tile_dir_lru64", "", str(b_symlink_dir), BERLIN_CROSS_BORDER_ROUTES)

    # Check Level 0/1 ancestor necessity: Pack B standalone (with L0/L1) vs Pack B L2-only (without L0/L1)
    north_berlin_routes = [
        ("north_01_spandau_to_pankow", [(52.5350, 13.2000, "break"), (52.5680, 13.4020, "break")]),
        ("north_02_charlottenburg_to_lichtenberg", [(52.5160, 13.3050, "break"), (52.5150, 13.4950, "break")]),
        ("north_03_tiergarten_to_prenzlauerberg", [(52.5150, 13.3550, "break"), (52.5420, 13.4250, "break")]),
    ]
    cfg_pb_full = make_valhalla_config(tile_extract=b_pack_b_standalone["tar_path"])
    cfg_pb_l2 = make_valhalla_config(tile_extract=b_pack_b_l2only_meta["tar_path"])
    hierarchy_check = []
    try:
        act_full = valhalla.Actor(cfg_pb_full)
        act_l2 = valhalla.Actor(cfg_pb_l2)
        for rname, wps in north_berlin_routes:
            req = build_route_request(wps)
            r_full = act_full.route(req)
            full_km = round(float(r_full["trip"]["summary"]["length"]), 3)
            try:
                r_l2 = act_l2.route(req)
                l2_km = round(float(r_l2["trip"]["summary"]["length"]), 3)
                l2_status = "routed_detour" if abs(l2_km - full_km) > 0.05 else "routed_same"
                l2_err = None
            except Exception as e:
                l2_km = None
                l2_status = "failed"
                l2_err = parse_valhalla_error(e)
            hierarchy_check.append({
                "name": rname,
                "with_l0_l1_km": full_km,
                "l2_only_km": l2_km,
                "l2_only_status": l2_status,
                "l2_only_error": l2_err,
            })
    finally:
        os.unlink(cfg_pb_full)
        os.unlink(cfg_pb_l2)

    # --- Topology 2: Georgia lon=45.0 (Level-1 1.0 deg seam, shared L0 only) ---
    georgia_all = list_all_tiles_in_dir(georgia_uni_dir)
    g45_a_tiles, g45_b_tiles = slice_tiles_by_seam(georgia_all, "lon", 45.0, True)
    g45_dir = work_dir / "georgia45_packs"
    g45_a_meta = write_pack_tar_from_dir(georgia_uni_dir, g45_a_tiles, g45_dir / "pack_a_west45.tar", include_index=True)
    g45_b_meta = write_pack_tar_from_dir(georgia_uni_dir, g45_b_tiles, g45_dir / "pack_b_east45.tar", include_index=True)
    t0 = time.perf_counter()
    g45_comb = assemble_combined_tar(
        [Path(g45_a_meta["tar_path"]), Path(g45_b_meta["tar_path"])],
        work_dir / "georgia45_mounted",
        include_index=True,
    )
    g45_asm_ms = (time.perf_counter() - t0) * 1000.0

    # --- Topology 3: Georgia lon=44.0 (FULL L0 + L1 + L2 strictly disjoint seam!) ---
    g44_a_tiles, g44_b_tiles = slice_tiles_by_seam(georgia_all, "lon", 44.0, True)
    g44_overlap = set(g44_a_tiles) & set(g44_b_tiles)
    assert len(g44_overlap) == 0, f"Expected 0 overlap across lon=44.0, got {g44_overlap}"

    g44_dir = work_dir / "georgia44_packs"
    g44_a_meta = write_pack_tar_from_dir(georgia_uni_dir, g44_a_tiles, g44_dir / "pack_a_west44.tar", include_index=False)
    g44_b_meta = write_pack_tar_from_dir(georgia_uni_dir, g44_b_tiles, g44_dir / "pack_b_east44.tar", include_index=False)
    g44_a_idx_meta = write_pack_tar_from_dir(georgia_uni_dir, g44_a_tiles, g44_dir / "pack_a_west44_indexed.tar", include_index=True)
    g44_b_idx_meta = write_pack_tar_from_dir(georgia_uni_dir, g44_b_tiles, g44_dir / "pack_b_east44_indexed.tar", include_index=True)

    t0 = time.perf_counter()
    g44_comb_idx = assemble_combined_tar(
        [Path(g44_a_meta["tar_path"]), Path(g44_b_meta["tar_path"])],
        work_dir / "georgia44_mounted_idx",
        include_index=True,
    )
    g44_asm_idx_ms = (time.perf_counter() - t0) * 1000.0

    t0 = time.perf_counter()
    g44_comb_noidx = assemble_combined_tar(
        [Path(g44_a_meta["tar_path"]), Path(g44_b_meta["tar_path"])],
        work_dir / "georgia44_mounted_noidx",
        include_index=False,
    )
    g44_asm_noidx_ms = (time.perf_counter() - t0) * 1000.0

    # Prepare symlinked tile_dir for Georgia lon=44.0
    g_pa_dir = work_dir / "georgia44_loose_a"
    g_pb_dir = work_dir / "georgia44_loose_b"
    for pdir, tlist in ((g_pa_dir, g44_a_tiles), (g_pb_dir, g44_b_tiles)):
        for ct in tlist:
            dst = pdir / ct.rel_path
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(georgia_uni_dir / ct.rel_path, dst)
    g_symlink_dir = work_dir / "georgia44_symlink_tile_dir"
    g_sym_ms, g_sym_count = build_symlinked_tile_dir([g_pa_dir, g_pb_dir], g_symlink_dir)

    g44_bench_idx = run_mount_mode_benchmark("combined_mmap_indexed", g44_comb_idx["combined_tar"], "", GEORGIA_L0_CROSS_BORDER_ROUTES)
    g44_bench_noidx = run_mount_mode_benchmark("combined_mmap_noindex", g44_comb_noidx["combined_tar"], "", GEORGIA_L0_CROSS_BORDER_ROUTES)
    g44_bench_sym = run_mount_mode_benchmark("symlinked_tile_dir_lru64", "", str(g_symlink_dir), GEORGIA_L0_CROSS_BORDER_ROUTES)

    results["experiment_a"] = {
        "berlin_lat52_50_l2_seam": {
            "pack_a_south": b_pack_a_meta,
            "pack_b_north": b_pack_b_meta,
            "shared_ancestor_tiles": sorted(ct.rel_path for ct in (set(b_pack_a_tiles) & set(b_pack_b_tiles))),
            "combined_indexed": {**b_comb_idx, "assembly_ms": round(b_asm_idx_ms, 2)},
            "combined_noindex": {**b_comb_noidx, "assembly_ms": round(b_asm_noidx_ms, 2)},
            "symlink_tile_dir": {"assembly_ms": round(b_sym_ms, 2), "tile_count": b_sym_count},
            "mount_benchmarks": [b_bench_idx, b_bench_noidx, b_bench_sym],
            "l0_l1_hierarchy_necessity_check": hierarchy_check,
        },
        "georgia_lon45_00_l1_seam": {
            "pack_a_west45": g45_a_meta,
            "pack_b_east45": g45_b_meta,
            "shared_ancestor_tiles": sorted(ct.rel_path for ct in (set(g45_a_tiles) & set(g45_b_tiles))),
            "combined_indexed": {**g45_comb, "assembly_ms": round(g45_asm_ms, 2)},
        },
        "georgia_lon44_00_full_l0_l1_l2_seam": {
            "pack_a_west44": g44_a_meta,
            "pack_b_east44": g44_b_meta,
            "shared_ancestor_tiles": [],
            "combined_indexed": {**g44_comb_idx, "assembly_ms": round(g44_asm_idx_ms, 2)},
            "combined_noindex": {**g44_comb_noidx, "assembly_ms": round(g44_asm_noidx_ms, 2)},
            "symlink_tile_dir": {"assembly_ms": round(g_sym_ms, 2), "tile_count": g_sym_count},
            "mount_benchmarks": [g44_bench_idx, g44_bench_noidx, g44_bench_sym],
        },
    }

    # =========================================================================
    # EXPERIMENT B: Cross-Border Quests & Off-Route Recalculation
    # =========================================================================
    print("[Exp B] Running cross-border routes & off-route recalculations...")
    exp_b_berlin = run_route_suite(
        Path(b_comb_idx["combined_tar"]),
        berlin_uni_tar,
        "lat",
        52.50,
        BERLIN_CROSS_BORDER_ROUTES,
        BERLIN_OFFROUTE_RECALCS,
        warm_iters=10,
    )
    exp_b_georgia44 = run_route_suite(
        Path(g44_comb_idx["combined_tar"]),
        georgia_uni_tar,
        "lon",
        44.0,
        GEORGIA_L0_CROSS_BORDER_ROUTES,
        GEORGIA_L0_OFFROUTE_RECALCS,
        warm_iters=10,
    )
    exp_b_georgia45 = run_route_suite(
        Path(g45_comb["combined_tar"]),
        georgia_uni_tar,
        "lon",
        45.0,
        GEORGIA_L1_CROSS_BORDER_ROUTES,
        [],
        warm_iters=10,
    )
    results["experiment_b"] = {
        "berlin_lat52_50": exp_b_berlin,
        "georgia_lon44_00": exp_b_georgia44,
        "georgia_lon45_00": exp_b_georgia45,
    }

    # =========================================================================
    # EXPERIMENT C1: Only Pack A Installed (Disjoint L0/L1/L2 + L0/L1 Leakage Audit)
    # =========================================================================
    print("[Exp C1] Testing Only-Pack-A boundary behavior & L0/L1 ancestor leakage...")
    c1_results: dict = {}

    # C1a: Georgia lon=44.0 (strictly disjoint L0/L1/L2 -> Pack A West only)
    cfg_g44_a = make_valhalla_config(tile_extract=g44_a_idx_meta["tar_path"])
    try:
        act_g44_a = valhalla.Actor(cfg_g44_a)
        c1_g44_cases = []
        for cname, wps, cutoff in [
            ("west_to_east_with_cutoff500", [(42.0215, 43.8965, "break"), (41.9842, 44.1158, "break")], 500),
            ("offroute_past_seam_2_5km_with_cutoff500", [(42.0150, 44.0300, "break"), (42.0215, 43.8965, "break")], 500),
            ("both_in_pack_b_with_cutoff500", [(41.9842, 44.1158, "break"), (41.9250, 44.4250, "break")], 500),
            ("west_to_east_NO_cutoff_control", [(42.0215, 43.8965, "break"), (41.9842, 44.1158, "break")], None),
            ("strictly_inside_pack_a_near_seam", [(42.0215, 43.8965, "break"), (42.0120, 43.9820, "break")], 500),
        ]:
            t0 = time.perf_counter()
            try:
                res = act_g44_a.route(build_route_request(wps, search_cutoff=cutoff))
                dt = (time.perf_counter() - t0) * 1000.0
                pts = extract_route_points(res)
                end_snap = haversine_m(wps[-1][0], wps[-1][1], pts[-1][0], pts[-1][1])
                c1_g44_cases.append({
                    "name": cname,
                    "status": "routed",
                    "length_km": round(float(res["trip"]["summary"]["length"]), 3),
                    "end_snap_m": round(end_snap, 1),
                    "elapsed_ms": round(dt, 2),
                })
            except Exception as e:
                dt = (time.perf_counter() - t0) * 1000.0
                c1_g44_cases.append({
                    "name": cname,
                    "status": "error",
                    **parse_valhalla_error(e),
                    "elapsed_ms": round(dt, 2),
                })
        c1_results["georgia_lon44_disjoint_all_levels_pack_a_only"] = c1_g44_cases
    finally:
        os.unlink(cfg_g44_a)

    # C1b: Berlin lat=52.50 (shared L0 + L1 -> Pack A South only) — test L0/L1 ancestor leakage!
    cfg_b_a = make_valhalla_config(tile_extract=b_pack_a_standalone["tar_path"])
    try:
        act_b_a = valhalla.Actor(cfg_b_a)
        c1_berlin_cases = []
        for cname, wps in [
            ("south_to_north_primary_arterial_mitte", [(52.4900, 13.4050, "break"), (52.5200, 13.4050, "break")]),
            ("south_to_north_deep_residential_pankow", [(52.4900, 13.4050, "break"), (52.5850, 13.4120, "break")]),
            ("south_to_north_grunewald_forest_pack_b", [(52.4900, 13.4050, "break"), (52.5140, 13.2180, "break")]),
        ]:
            t0 = time.perf_counter()
            try:
                res = act_b_a.route(build_route_request(wps, search_cutoff=500))
                dt = (time.perf_counter() - t0) * 1000.0
                pts = extract_route_points(res)
                end_snap = haversine_m(wps[-1][0], wps[-1][1], pts[-1][0], pts[-1][1])
                c1_berlin_cases.append({
                    "name": cname,
                    "status": "leaked_via_shared_l0_l1",
                    "length_km": round(float(res["trip"]["summary"]["length"]), 3),
                    "end_snap_m": round(end_snap, 1),
                    "elapsed_ms": round(dt, 2),
                })
            except Exception as e:
                dt = (time.perf_counter() - t0) * 1000.0
                c1_berlin_cases.append({
                    "name": cname,
                    "status": "error",
                    **parse_valhalla_error(e),
                    "elapsed_ms": round(dt, 2),
                })
        c1_results["berlin_lat52_50_shared_l0_l1_pack_a_only_leakage_audit"] = c1_berlin_cases
    finally:
        os.unlink(cfg_b_a)

    # C1c: Georgia lon=45.0 (disjoint L1 + L2, shared L0 only -> Pack A West45 only)
    cfg_g45_a = make_valhalla_config(tile_extract=g45_a_meta["tar_path"])
    try:
        act_g45_a = valhalla.Actor(cfg_g45_a)
        c1_g45_cases = []
        for cname, wps in [
            ("tbilisi_to_rustavi_primary_near_l0", [(41.6938, 44.8015, "break"), (41.5495, 45.0110, "break")]),
            ("tbilisi_to_sartichala_east_village", [(41.7151, 44.8271, "break"), (41.7160, 45.1800, "break")]),
            ("lilo_to_martkopi_local_road_east", [(41.6910, 44.9600, "break"), (41.7700, 45.0500, "break")]),
        ]:
            t0 = time.perf_counter()
            try:
                res = act_g45_a.route(build_route_request(wps, search_cutoff=500))
                dt = (time.perf_counter() - t0) * 1000.0
                pts = extract_route_points(res)
                end_snap = haversine_m(wps[-1][0], wps[-1][1], pts[-1][0], pts[-1][1])
                c1_g45_cases.append({
                    "name": cname,
                    "status": "leaked_via_shared_l0",
                    "length_km": round(float(res["trip"]["summary"]["length"]), 3),
                    "end_snap_m": round(end_snap, 1),
                    "elapsed_ms": round(dt, 2),
                })
            except Exception as e:
                dt = (time.perf_counter() - t0) * 1000.0
                c1_g45_cases.append({
                    "name": cname,
                    "status": "error",
                    **parse_valhalla_error(e),
                    "elapsed_ms": round(dt, 2),
                })
        c1_results["georgia_lon45_shared_l0_only_pack_a_only_leakage_audit"] = c1_g45_cases
    finally:
        os.unlink(cfg_g45_a)

    results["experiment_c1"] = c1_results

    # =========================================================================
    # EXPERIMENT C2 (Hypothesis 1): Independent valhalla_build_tiles vs Unified Graph
    # =========================================================================
    print("[Exp C2] Testing two independent valhalla_build_tiles builds stitched across seam...")
    c2_dir = data_dir / "c2"
    indep_gw_dir = c2_dir / "georgia_west" / "tiles"
    indep_ge_dir = c2_dir / "georgia_east" / "tiles"

    # Slice canonical West tiles (< 44.0) from Build A and canonical East tiles (>= 44.0) from Build B
    gw_all = list_all_tiles_in_dir(indep_gw_dir)
    ge_all = list_all_tiles_in_dir(indep_ge_dir)
    indep_gw_tiles, _ = slice_tiles_by_seam(gw_all, "lon", 44.0, True)
    _, indep_ge_tiles = slice_tiles_by_seam(ge_all, "lon", 44.0, True)
    assert len(set(indep_gw_tiles) & set(indep_ge_tiles)) == 0

    c2_work = work_dir / "c2_georgia44"
    c2_pa = write_pack_tar_from_dir(indep_gw_dir, indep_gw_tiles, c2_work / "indep_west44.tar", include_index=False)
    c2_pb = write_pack_tar_from_dir(indep_ge_dir, indep_ge_tiles, c2_work / "indep_east44.tar", include_index=False)
    c2_comb = assemble_combined_tar(
        [Path(c2_pa["tar_path"]), Path(c2_pb["tar_path"])],
        c2_work / "mounted",
        include_index=True,
    )

    # Compare binary header counts on a border tile pair across lon=44.0 (unified vs indep)
    border_tile_diffs = []
    for rel in ("0/002/935.gph", "0/002/936.gph", "1/047/383.gph", "1/047/384.gph", "1/047/743.gph", "1/047/744.gph"):
        uni_p = georgia_uni_dir / rel
        indep_p = (indep_gw_dir / rel) if (CanonicalTile.from_rel_path(rel).center[1] < 44.0) else (indep_ge_dir / rel)
        if uni_p.is_file() and indep_p.is_file():
            u_st = read_gph_header_stats(uni_p)
            i_st = read_gph_header_stats(indep_p)
            border_tile_diffs.append({
                "tile": rel,
                "unified": u_st,
                "independent": i_st,
                "identical_bytes": u_st["sha256_prefix"] == i_st["sha256_prefix"],
                "nodecount_delta": i_st["nodecount"] - u_st["nodecount"],
                "edgecount_delta": i_st["directededgecount"] - u_st["directededgecount"],
            })

    # Run all 6 Georgia lon=44.0 cross-border routes + 2 strictly intra-pack control routes on indep combined tar
    cfg_c2_g44 = make_valhalla_config(tile_extract=c2_comb["combined_tar"])
    cfg_uni_g44 = make_valhalla_config(tile_extract=str(georgia_uni_tar))
    c2_g44_routes = []
    c2_g44_intra = []
    try:
        act_c2 = valhalla.Actor(cfg_c2_g44)
        act_uni_g44 = valhalla.Actor(cfg_uni_g44)
        for rname, wps in GEORGIA_L0_CROSS_BORDER_ROUTES:
            uni_res = act_uni_g44.route(build_route_request(wps, search_cutoff=500))
            uni_km = round(float(uni_res["trip"]["summary"]["length"]), 3)
            try:
                res = act_c2.route(build_route_request(wps, search_cutoff=500))
                pts = extract_route_points(res)
                seg_dists = [haversine_m(*pts[k], *pts[k + 1]) for k in range(len(pts) - 1)]
                max_jump_m = max(seg_dists) if seg_dists else 0.0
                teleport_jumps = [round(d, 1) for d in seg_dists if d > 1000.0]
                poly_km = round(sum(seg_dists) / 1000.0, 3)
                rep_km = round(float(res["trip"]["summary"]["length"]), 3)
                corrupted = bool(teleport_jumps) or abs(rep_km - uni_km) > 0.5
                c2_g44_routes.append({
                    "name": rname,
                    "status": "silent_teleport_corruption" if corrupted else "routed",
                    "length_km": rep_km,
                    "unified_length_km": uni_km,
                    "polyline_km": poly_km,
                    "max_segment_jump_m": round(max_jump_m, 1),
                    "teleport_jumps_gt_1km_m": teleport_jumps,
                    "corrupted": corrupted,
                })
            except Exception as e:
                c2_g44_routes.append({
                    "name": rname,
                    "status": "failed",
                    "unified_length_km": uni_km,
                    "corrupted": True,
                    **parse_valhalla_error(e),
                })
        # Control: strictly inside West and strictly inside East still route without teleport jumps!
        for rname, wps in [
            ("control_inside_west_kareli_to_ruisi", [(42.0215, 43.8965, "break"), (42.0320, 43.9620, "break")]),
            ("control_inside_east_gori_to_shavshvebi", [(41.9842, 44.1158, "break"), (41.9970, 44.2120, "break")]),
        ]:
            try:
                res = act_c2.route(build_route_request(wps, search_cutoff=500))
                pts = extract_route_points(res)
                max_jump_m = max(haversine_m(*pts[k], *pts[k + 1]) for k in range(len(pts) - 1))
                c2_g44_intra.append({
                    "name": rname,
                    "status": "routed",
                    "length_km": round(float(res["trip"]["summary"]["length"]), 3),
                    "max_segment_jump_m": round(max_jump_m, 1),
                })
            except Exception as e:
                c2_g44_intra.append({"name": rname, "status": "failed", **parse_valhalla_error(e)})
    finally:
        os.unlink(cfg_c2_g44)
        os.unlink(cfg_uni_g44)

    # Also test C2 on Berlin lat=52.50 (independent South + North builds with +/-0.03 deg PBF buffer)
    indep_bs_dir = c2_dir / "berlin_south" / "tiles"
    indep_bn_dir = c2_dir / "berlin_north" / "tiles"
    bs_tiles, _ = slice_tiles_by_seam(list_all_tiles_in_dir(indep_bs_dir), "lat", 52.50, True)
    _, bn_tiles = slice_tiles_by_seam(list_all_tiles_in_dir(indep_bn_dir), "lat", 52.50, True)
    c2_b_work = work_dir / "c2_berlin"
    c2_bs_tar = write_pack_tar_from_dir(indep_bs_dir, bs_tiles, c2_b_work / "indep_south.tar", include_index=False)
    c2_bn_tar = write_pack_tar_from_dir(indep_bn_dir, bn_tiles, c2_b_work / "indep_north.tar", include_index=False)

    berlin_epoch_blocked = False
    berlin_epoch_msg = ""
    try:
        assemble_combined_tar(
            [Path(c2_bs_tar["tar_path"]), Path(c2_bn_tar["tar_path"])],
            c2_b_work / "mounted_strict",
            verify_shared_tile_sha256=True,
        )
    except EpochMismatchError as e:
        berlin_epoch_blocked = True
        berlin_epoch_msg = str(e)

    # Even if forced (verify_shared_tile_sha256=False), run Berlin cross-border + north-of-buffer routes!
    c2_b_forced = assemble_combined_tar(
        [Path(c2_bs_tar["tar_path"]), Path(c2_bn_tar["tar_path"])],
        c2_b_work / "mounted_forced",
        verify_shared_tile_sha256=False,
    )
    cfg_c2_b = make_valhalla_config(tile_extract=c2_b_forced["combined_tar"])
    cfg_uni_b = make_valhalla_config(tile_extract=str(berlin_uni_tar))
    c2_berlin_routes = []
    try:
        act_c2_b = valhalla.Actor(cfg_c2_b)
        act_uni_b = valhalla.Actor(cfg_uni_b)
        berlin_c2_probe = BERLIN_CROSS_BORDER_ROUTES + BERLIN_OFFROUTE_RECALCS + [
            ("berlin_north_above_buffer_spandau_to_pankow", [(52.5350, 13.2000, "break"), (52.5680, 13.4020, "break")]),
        ]
        for rname, wps in berlin_c2_probe:
            uni_km = round(float(act_uni_b.route(build_route_request(wps, search_cutoff=500))["trip"]["summary"]["length"]), 3)
            try:
                res = act_c2_b.route(build_route_request(wps, search_cutoff=500))
                rep_km = round(float(res["trip"]["summary"]["length"]), 3)
                delta = round(abs(rep_km - uni_km), 3)
                c2_berlin_routes.append({
                    "name": rname,
                    "status": "diverged_route" if delta > 0.05 else "routed",
                    "length_km": rep_km,
                    "unified_length_km": uni_km,
                    "delta_vs_unified_km": delta,
                })
            except Exception as e:
                c2_berlin_routes.append({
                    "name": rname,
                    "status": "failed",
                    "unified_length_km": uni_km,
                    **parse_valhalla_error(e),
                })
    finally:
        os.unlink(cfg_c2_b)
        os.unlink(cfg_uni_b)

    results["experiment_c2_independent_builds"] = {
        "georgia_lon44_zero_shared_tiles_buffered_pbf": {
            "pbf_overlap_buffer_deg": 0.05,
            "combined_tile_count": c2_comb["tile_count"],
            "border_tile_header_diffs": border_tile_diffs,
            "cross_border_corrupted_or_failed": sum(1 for r in c2_g44_routes if r["corrupted"]),
            "cross_border_total": len(c2_g44_routes),
            "max_teleport_jump_m": max(
                (r.get("max_segment_jump_m", 0.0) for r in c2_g44_routes), default=0.0
            ),
            "cross_border_routes": c2_g44_routes,
            "intra_pack_controls": c2_g44_intra,
        },
        "berlin_lat52_50_shared_ancestors_buffered_pbf": {
            "pbf_overlap_buffer_deg": 0.03,
            "sha256_epoch_guard_blocked_merge": berlin_epoch_blocked,
            "sha256_epoch_guard_error": berlin_epoch_msg,
            "forced_merge_diverged_or_failed": sum(
                1 for r in c2_berlin_routes if r["status"] in ("failed", "diverged_route")
            ),
            "forced_merge_total": len(c2_berlin_routes),
            "forced_merge_routes": c2_berlin_routes,
        },
    }

    # =========================================================================
    # EXPERIMENT C3 (Hypothesis 2): mmap / SIGBUS & Active Ride Pinning
    # =========================================================================
    print("[Exp C3] Testing mmap SIGBUS negative proof + versioned atomic swap pinning...")
    results["experiment_c3_mmap_sigbus_safety"] = run_experiment_c3(
        Path(g44_a_meta["tar_path"]),
        Path(g44_b_meta["tar_path"]),
        work_dir,
    )

    # =========================================================================
    # EXPERIMENT C4 (Hypothesis 3): Naive cat index.bin / Unaligned / Corrupt Header
    # =========================================================================
    print("[Exp C4] Testing tar header / index.bin / 512-byte alignment hazards...")
    neg_tars = build_negative_tar_cases(
        Path(g44_a_idx_meta["tar_path"]),
        Path(g44_b_idx_meta["tar_path"]),
        work_dir / "c4_negative_tars",
    )

    def probe_tar_via_subprocess(tar_p: Path, route_wps: list[tuple[float, float, str]]) -> dict:
        """Runs Actor init + single route in a subprocess so we capture exact Valhalla C++ logs."""
        code = f"""
import json, tempfile, os, valhalla
cfg = valhalla.get_config(tile_extract={str(tar_p)!r}, tile_dir="")
cfg["mjolnir"]["tile_dir"] = ""
cfg["mjolnir"]["traffic_extract"] = ""
if "logging" in cfg["mjolnir"]:
    cfg["mjolnir"]["logging"]["type"] = "std_out"
fd, p = tempfile.mkstemp(suffix=".json")
with os.fdopen(fd, "w") as f:
    json.dump(cfg, f)
try:
    act = valhalla.Actor(p)
    req = {json.dumps(build_route_request(route_wps, search_cutoff=500))}
    res = act.route(req)
    print("RESULT_JSON:" + json.dumps({{"status": "routed", "length_km": round(float(res["trip"]["summary"]["length"]), 3)}}))
except Exception as e:
    print("RESULT_JSON:" + json.dumps({{"status": "error", "message": str(e)[:240]}}))
finally:
    os.unlink(p)
"""
        proc = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, timeout=30)
        logs = (proc.stdout + "\n" + proc.stderr).strip()
        res_json = {"status": "crash", "exit_code": proc.returncode}
        for line in logs.splitlines():
            if line.startswith("RESULT_JSON:"):
                res_json = json.loads(line[len("RESULT_JSON:") :])
        relevant_logs = [
            ln.strip()
            for ln in logs.splitlines()
            if any(k in ln for k in ("Tile extract", "corrupt", "invalid archive", "usable tiles"))
        ]
        return {**res_json, "valhalla_logs": relevant_logs}

    sample_g44_wps = GEORGIA_L0_CROSS_BORDER_ROUTES[0][1]
    c4_naive = probe_tar_via_subprocess(neg_tars["naive_cat_with_index"], sample_g44_wps)
    c4_unaligned = probe_tar_via_subprocess(neg_tars["unaligned_tail"], sample_g44_wps)
    c4_corrupt = probe_tar_via_subprocess(neg_tars["corrupt_header_checksum"], sample_g44_wps)
    c4_clean = probe_tar_via_subprocess(Path(g44_comb_idx["combined_tar"]), sample_g44_wps)

    results["experiment_c4_tar_hazards"] = {
        "naive_cat_with_index_bin": {
            "pack_a_tiles": g44_a_idx_meta["tile_count"],
            "pack_b_tiles": g44_b_idx_meta["tile_count"],
            **c4_naive,
        },
        "unaligned_512b_tar": c4_unaligned,
        "corrupt_header_checksum": {
            "corrupted_tile": neg_tars["corrupted_tile_name"],
            **c4_corrupt,
        },
        "deterministic_assembled_combined_tar": c4_clean,
    }

    # =========================================================================
    # Gate Assertions (Exit non-zero if any required gate fails!)
    # =========================================================================
    checks = {
        "exp_b_berlin_cross_border_all_pass": (
            exp_b_berlin["cross_border"]["passed"] == len(BERLIN_CROSS_BORDER_ROUTES)
            and exp_b_berlin["cross_border"]["crashes"] == 0
            and exp_b_berlin["cross_border"]["silent_snaps"] == 0
            and exp_b_berlin["cross_border"]["p95_ms"] < 500.0
        ),
        "exp_b_berlin_offroute_all_pass": (
            exp_b_berlin["off_route_recalc"]["passed"] == len(BERLIN_OFFROUTE_RECALCS)
            and exp_b_berlin["off_route_recalc"]["crashes"] == 0
            and exp_b_berlin["off_route_recalc"]["silent_snaps"] == 0
            and exp_b_berlin["off_route_recalc"]["p95_ms"] < 500.0
        ),
        "exp_b_georgia44_cross_border_all_pass": (
            exp_b_georgia44["cross_border"]["passed"] == len(GEORGIA_L0_CROSS_BORDER_ROUTES)
            and exp_b_georgia44["cross_border"]["crashes"] == 0
            and exp_b_georgia44["cross_border"]["silent_snaps"] == 0
            and exp_b_georgia44["cross_border"]["p95_ms"] < 500.0
        ),
        "exp_b_georgia44_offroute_all_pass": (
            exp_b_georgia44["off_route_recalc"]["passed"] == len(GEORGIA_L0_OFFROUTE_RECALCS)
            and exp_b_georgia44["off_route_recalc"]["crashes"] == 0
            and exp_b_georgia44["off_route_recalc"]["silent_snaps"] == 0
            and exp_b_georgia44["off_route_recalc"]["p95_ms"] < 500.0
        ),
        "exp_b_georgia45_l1_seam_all_pass": (
            exp_b_georgia45["cross_border"]["passed"] == len(GEORGIA_L1_CROSS_BORDER_ROUTES)
            and exp_b_georgia45["cross_border"]["crashes"] == 0
            and exp_b_georgia45["cross_border"]["silent_snaps"] == 0
            and exp_b_georgia45["cross_border"]["p95_ms"] < 500.0
        ),
        "exp_c1_pack_a_only_all_topologies_clean_171": evaluate_c1_pack_a_only_gate(c1_results),
        "exp_c2_independent_builds_broken_on_seam": (
            results["experiment_c2_independent_builds"]["georgia_lon44_zero_shared_tiles_buffered_pbf"]["cross_border_corrupted_or_failed"] == len(GEORGIA_L0_CROSS_BORDER_ROUTES)
            and results["experiment_c2_independent_builds"]["georgia_lon44_zero_shared_tiles_buffered_pbf"]["max_teleport_jump_m"] > 5000.0
            and all(
                ctrl.get("status") == "routed" and ctrl.get("max_segment_jump_m", 9999.0) < 1000.0
                for ctrl in c2_g44_intra
            )
            and berlin_epoch_blocked
            and results["experiment_c2_independent_builds"]["berlin_lat52_50_shared_ancestors_buffered_pbf"]["forced_merge_diverged_or_failed"] > 0
        ),
        "exp_c3_sigbus_reproduced_and_versioned_pinning_safe": evaluate_c3_sigbus_gate(
            results["experiment_c3_mmap_sigbus_safety"]
        ),
        "exp_c4_tar_hazards_reproduced_and_clean_tar_passes": (
            c4_naive["status"] == "error"
            and any(f"tile count: {g44_a_idx_meta['tile_count']}" in ln for ln in c4_naive["valhalla_logs"])
            and c4_unaligned["status"] == "error"
            and any("invalid archive size" in ln for ln in c4_unaligned["valhalla_logs"])
            and any("corrupt blocks" in ln for ln in c4_corrupt["valhalla_logs"])
            and c4_clean["status"] == "routed"
            and any(f"tile count: {g44_comb_idx['tile_count']}" in ln for ln in c4_clean["valhalla_logs"])
            and not any("corrupt blocks" in ln for ln in c4_clean["valhalla_logs"])
        ),
    }
    results["gate_assertions"] = checks
    results["all_gates_passed"] = all(checks.values())

    args.out_json.parent.mkdir(parents=True, exist_ok=True)
    args.out_json.write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
    print(f"\nWrote {args.out_json}")
    for k, v in checks.items():
        print(f"  [{'PASS' if v else 'FAIL'}] {k}")

    if not results["all_gates_passed"]:
        sys.exit(1)


if __name__ == "__main__":
    main()
