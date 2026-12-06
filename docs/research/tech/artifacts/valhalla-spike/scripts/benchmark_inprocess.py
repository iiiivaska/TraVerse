#!/usr/bin/env python3
"""
In-process C++ libvalhalla benchmark (run inside ghcr.io/gis-ops/docker-valhalla/valhalla).
Measures real Linux arm64 /proc/self/status RSS (VmRSS, VmHWM, RssAnon, RssFile),
mmap (tile_extract) vs loose tile_dir + LRU hard cap, cold/warm p50/p95 latencies,
3-Quest concurrent execution (Hypothesis 1), and Region Pack boundary safety (Hypothesis 3).
"""
import concurrent.futures
import json
import os
import statistics
import subprocess
import sys
import tempfile
import time
from pathlib import Path

import valhalla


def read_proc_memory_kb() -> dict:
    keys = ("VmPeak", "VmSize", "VmHWM", "VmRSS", "RssAnon", "RssFile", "RssShmem")
    out = {}
    with open("/proc/self/status", "r", encoding="utf-8") as f:
        for line in f:
            for k in keys:
                if line.startswith(k + ":"):
                    parts = line.split()
                    out[k] = int(parts[1])  # kB
    return out


def make_config(base_cfg_path: str, mode: str, max_cache_bytes: int = 64 * 1024 * 1024) -> str:
    with open(base_cfg_path, "r", encoding="utf-8") as f:
        cfg = json.load(f)
    if mode == "mmap_tar":
        cfg["mjolnir"]["tile_dir"] = ""
        cfg["mjolnir"]["use_lru_mem_cache"] = False
        cfg["mjolnir"]["lru_mem_cache_hard_control"] = False
    elif mode == "loose_lru64":
        cfg["mjolnir"]["tile_extract"] = ""
        cfg["mjolnir"]["use_lru_mem_cache"] = True
        cfg["mjolnir"]["lru_mem_cache_hard_control"] = True
        cfg["mjolnir"]["max_cache_size"] = max_cache_bytes
    else:
        raise ValueError(f"Unknown mode: {mode}")
    fd, path = tempfile.mkstemp(prefix=f"valhalla_{mode}_", suffix=".json")
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(cfg, f)
    return path


STRICT_CITY_COSTING = {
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
    }
}


def sample_requests(region: str) -> dict:
    if region == "berlin":
        return {
            "quest_loop_1": {
                "locations": [
                    {"lat": 52.5200, "lon": 13.4050, "type": "break"},
                    {"lat": 52.5365, "lon": 13.4285, "type": "through"},
                    {"lat": 52.5290, "lon": 13.4520, "type": "through"},
                    {"lat": 52.5110, "lon": 13.4380, "type": "through"},
                    {"lat": 52.5200, "lon": 13.4050, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "quest_loop_2": {
                "locations": [
                    {"lat": 52.5200, "lon": 13.4050, "type": "break"},
                    {"lat": 52.5020, "lon": 13.3850, "type": "through"},
                    {"lat": 52.4950, "lon": 13.4180, "type": "through"},
                    {"lat": 52.5120, "lon": 13.4240, "type": "through"},
                    {"lat": 52.5200, "lon": 13.4050, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "quest_a_to_b": {
                "locations": [
                    {"lat": 52.5163, "lon": 13.3777, "type": "break"},
                    {"lat": 52.4862, "lon": 13.2550, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "offroute_recalc": {
                "locations": [
                    {"lat": 52.5320, "lon": 13.4360, "type": "break"},
                    {"lat": 52.5290, "lon": 13.4520, "type": "through"},
                    {"lat": 52.5200, "lon": 13.4050, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "boundary_tests": [
                {
                    "name": "inside_to_outside_brandenburg",
                    "req": {
                        "locations": [
                            {"lat": 52.5200, "lon": 13.4050},
                            {"lat": 52.7500, "lon": 13.8500},  # well outside Berlin PBF
                        ],
                        "costing": "bicycle",
                        "costing_options": STRICT_CITY_COSTING,
                    },
                },
                {
                    "name": "both_outside_extract",
                    "req": {
                        "locations": [
                            {"lat": 48.1351, "lon": 11.5820},  # Munich
                            {"lat": 48.1500, "lon": 11.6000},
                        ],
                        "costing": "bicycle",
                        "costing_options": STRICT_CITY_COSTING,
                    },
                },
                {
                    "name": "near_western_edge_spandau_to_potsdam_border",
                    "req": {
                        "locations": [
                            {"lat": 52.5350, "lon": 13.1650},
                            {"lat": 52.4250, "lon": 13.1150},  # near Berlin SW edge
                        ],
                        "costing": "bicycle",
                        "costing_options": STRICT_CITY_COSTING,
                    },
                },
            ],
        }
    else:  # georgia (Tbilisi)
        return {
            "quest_loop_1": {
                "locations": [
                    {"lat": 41.7151, "lon": 44.8271, "type": "break"},
                    {"lat": 41.7290, "lon": 44.7810, "type": "through"},
                    {"lat": 41.7120, "lon": 44.7520, "type": "through"},
                    {"lat": 41.7010, "lon": 44.7950, "type": "through"},
                    {"lat": 41.7151, "lon": 44.8271, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "quest_loop_2": {
                "locations": [
                    {"lat": 41.7151, "lon": 44.8271, "type": "break"},
                    {"lat": 41.7450, "lon": 44.7750, "type": "through"},
                    {"lat": 41.7380, "lon": 44.7420, "type": "through"},
                    {"lat": 41.7180, "lon": 44.7700, "type": "through"},
                    {"lat": 41.7151, "lon": 44.8271, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "quest_a_to_b": {
                "locations": [
                    {"lat": 41.6938, "lon": 44.8015, "type": "break"},
                    {"lat": 41.7440, "lon": 44.7380, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "offroute_recalc": {
                "locations": [
                    {"lat": 41.7220, "lon": 44.7780, "type": "break"},
                    {"lat": 41.7120, "lon": 44.7520, "type": "through"},
                    {"lat": 41.7151, "lon": 44.8271, "type": "break"},
                ],
                "costing": "bicycle",
                "costing_options": STRICT_CITY_COSTING,
                "units": "km",
            },
            "boundary_tests": [
                {
                    "name": "inside_to_outside_armenia",
                    "req": {
                        "locations": [
                            {"lat": 41.6938, "lon": 44.8015},
                            {"lat": 40.1792, "lon": 44.4991},  # Yerevan outside Georgia PBF
                        ],
                        "costing": "bicycle",
                        "costing_options": STRICT_CITY_COSTING,
                    },
                },
                {
                    "name": "both_outside_extract",
                    "req": {
                        "locations": [
                            {"lat": 40.1792, "lon": 44.4991},
                            {"lat": 40.1900, "lon": 44.5200},
                        ],
                        "costing": "bicycle",
                        "costing_options": STRICT_CITY_COSTING,
                    },
                },
            ],
        }


def run_single_mode(region: str, base_cfg: str, mode: str) -> dict:
    mem_before = read_proc_memory_kb()
    cfg_path = make_config(base_cfg, mode)
    try:
        t_init0 = time.perf_counter()
        actor = valhalla.Actor(cfg_path)
        init_ms = (time.perf_counter() - t_init0) * 1000.0
        mem_after_init = read_proc_memory_kb()

        reqs = sample_requests(region)

        # Cold first query
        t0 = time.perf_counter()
        res_cold = actor.route(reqs["quest_loop_1"])
        cold_ms = (time.perf_counter() - t0) * 1000.0
        cold_km = res_cold["trip"]["summary"]["length"]
        mem_after_cold = read_proc_memory_kb()

        # Warm benchmark: 20 iterations per query type
        timings = {}
        for name in ("quest_loop_1", "quest_loop_2", "quest_a_to_b", "offroute_recalc"):
            samples = []
            dist_km = 0.0
            for _ in range(20):
                t_s = time.perf_counter()
                out = actor.route(reqs[name])
                samples.append((time.perf_counter() - t_s) * 1000.0)
                dist_km = out["trip"]["summary"]["length"]
            samples.sort()
            timings[name] = {
                "dist_km": round(dist_km, 2),
                "p50_ms": round(statistics.median(samples), 2),
                "p95_ms": round(samples[int(0.95 * (len(samples) - 1))], 2),
                "max_ms": round(max(samples), 2),
            }

        # Sequential 3-Quest generation batch (realistic mobile serialized actor)
        seq_batch_samples = []
        for _ in range(10):
            t_s = time.perf_counter()
            actor.route(reqs["quest_loop_1"])
            actor.route(reqs["quest_loop_2"])
            actor.route(reqs["quest_a_to_b"])
            seq_batch_samples.append((time.perf_counter() - t_s) * 1000.0)
        seq_batch_samples.sort()
        mem_after_warm = read_proc_memory_kb()

        # Parallel 3-Quest test with 3 separate actors (worst-case RAM Hypothesis 1!)
        t_par0 = time.perf_counter()
        def worker_task(req_key):
            a = valhalla.Actor(cfg_path)
            r = a.route(reqs[req_key])
            return r["trip"]["summary"]["length"]

        with concurrent.futures.ThreadPoolExecutor(max_workers=3) as ex:
            futs = [ex.submit(worker_task, k) for k in ("quest_loop_1", "quest_loop_2", "quest_a_to_b")]
            par_dists = [f.result() for f in futs]
        par_3actors_ms = (time.perf_counter() - t_par0) * 1000.0
        mem_after_par3 = read_proc_memory_kb()

        # Boundary tests (Hypothesis 3 - E-1)
        boundary_results = []
        for bt in reqs["boundary_tests"]:
            t_b0 = time.perf_counter()
            try:
                out = actor.route(bt["req"])
                boundary_results.append({
                    "name": bt["name"],
                    "status": "routed",
                    "length_km": round(out["trip"]["summary"]["length"], 2),
                    "elapsed_ms": round((time.perf_counter() - t_b0) * 1000.0, 2),
                })
            except Exception as exc:
                boundary_results.append({
                    "name": bt["name"],
                    "status": "graceful_error",
                    "error": str(exc),
                    "elapsed_ms": round((time.perf_counter() - t_b0) * 1000.0, 2),
                })

        return {
            "region": region,
            "mode": mode,
            "init_ms": round(init_ms, 2),
            "cold_first_quest_ms": round(cold_ms, 2),
            "cold_dist_km": round(cold_km, 2),
            "warm_timings": timings,
            "seq_3_quests_p50_ms": round(statistics.median(seq_batch_samples), 2),
            "seq_3_quests_p95_ms": round(seq_batch_samples[int(0.95 * (len(seq_batch_samples) - 1))], 2),
            "parallel_3_actors_ms": round(par_3actors_ms, 2),
            "parallel_3_dists_km": [round(d, 2) for d in par_dists],
            "memory_kb": {
                "before_init": mem_before,
                "after_init": mem_after_init,
                "after_cold": mem_after_cold,
                "after_warm": mem_after_warm,
                "after_parallel_3_actors": mem_after_par3,
            },
            "boundary_tests": boundary_results,
        }
    finally:
        if os.path.exists(cfg_path):
            os.remove(cfg_path)


def main():
    if len(sys.argv) == 4 and sys.argv[1] == "--worker":
        # Run isolated subprocess for clean VmHWM measurement
        region, base_cfg, mode = sys.argv[2], sys.argv[3], os.environ["BENCH_MODE"]
        res = run_single_mode(region, base_cfg, mode)
        print(json.dumps(res))
        return

    data_root = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("/data")
    results = []
    for region in ("berlin", "georgia"):
        base_cfg = str(data_root / region / "bicycle" / "valhalla.json")
        for mode in ("mmap_tar", "loose_lru64"):
            env = os.environ.copy()
            env["BENCH_MODE"] = mode
            proc = subprocess.run(
                [sys.executable, __file__, "--worker", region, base_cfg],
                capture_output=True,
                text=True,
                env=env,
                check=True,
            )
            results.append(json.loads(proc.stdout.strip().splitlines()[-1]))
    out_json = data_root / "inprocess_benchmark.json"
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(results, f, indent=2)
    print(json.dumps(results, indent=2))


if __name__ == "__main__":
    main()
