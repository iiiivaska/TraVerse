#!/usr/bin/env python3
"""
In-process C++ libvalhalla benchmark (run inside ghcr.io/gis-ops/docker-valhalla/valhalla).
Measures real Linux arm64 /proc/self/status RSS (VmRSS, VmHWM, RssAnon, RssFile),
mmap (tile_extract) vs loose tile_dir + LRU hard cap, cold/warm p50/p95 latencies,
3-Quest concurrent execution (Hypothesis 1), and Region Pack boundary safety (Hypothesis 3).
"""
import json
import multiprocessing as mp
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
    # Also capture smaps_rollup (Pss / Private_Dirty / Shared_Clean) when available
    try:
        with open("/proc/self/smaps_rollup", "r", encoding="utf-8") as f:
            for line in f:
                for k in ("Pss", "Private_Dirty", "Shared_Clean", "Rss"):
                    if line.startswith(k + ":"):
                        out[f"smaps_{k}"] = int(line.split()[1])
    except OSError:
        pass
    return out


def _parallel_actor_worker(
    cfg_path: str, req: dict, barrier_start, barrier_hold, result_queue, idx: int
) -> None:
    """
    Runs in its own OS process (zero Python GIL serialization) with a live Valhalla Actor,
    synchronizes on `barrier_start` so all 3 C++ route() calls execute simultaneously,
    holds the Actor alive across `barrier_hold` while reporting peak /proc/self/status
    and /proc/self/smaps_rollup memory, then exits.
    """
    mem_pre = read_proc_memory_kb()
    actor = valhalla.Actor(cfg_path)
    barrier_start.wait()
    t0 = time.perf_counter()
    res = actor.route(req)
    elapsed_ms = (time.perf_counter() - t0) * 1000.0
    barrier_hold.wait()
    mem_peak = read_proc_memory_kb()
    result_queue.put({
        "idx": idx,
        "dist_km": round(float(res["trip"]["summary"]["length"]), 2),
        "elapsed_ms": round(elapsed_ms, 2),
        "mem_pre_kb": mem_pre,
        "mem_peak_kb": mem_peak,
    })
    # Keep actor reference alive until after peak memory snapshot
    _ = actor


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

        # Sequential 3-Quest routing-only batch (3x actor.route on 1 serialized Actor)
        seq_batch_samples = []
        for _ in range(10):
            t_s = time.perf_counter()
            actor.route(reqs["quest_loop_1"])
            actor.route(reqs["quest_loop_2"])
            actor.route(reqs["quest_a_to_b"])
            seq_batch_samples.append((time.perf_counter() - t_s) * 1000.0)
        seq_batch_samples.sort()

        # Full End-to-End 3-Quest pipeline batch:
        # For each of the 3 Quests, measures (a) locate() waypoint safety snap for every
        # frontier waypoint, (b) route(), and (c) trace_attributes() post-route safety audit
        # on the encoded route geometry (both 1-pass per Quest and 3-Quest x 2-candidate sweep).
        e2e_1cand_samples = []
        for _ in range(10):
            t_e0 = time.perf_counter()
            for qk in ("quest_loop_1", "quest_loop_2", "quest_a_to_b"):
                qreq = reqs[qk]
                # Pre-route locate() safety snaps on intermediate frontier waypoints
                for loc in qreq["locations"][1:-1]:
                    actor.locate({
                        "locations": [{"lat": loc["lat"], "lon": loc["lon"]}],
                        "costing": "bicycle",
                        "costing_options": STRICT_CITY_COSTING,
                        "verbose": True,
                    })
                rout = actor.route(qreq)
                # Post-route trace_attributes() audit on each leg's encoded polyline
                for leg in rout["trip"]["legs"]:
                    actor.trace_attributes({
                        "encoded_polyline": leg["shape"],
                        "costing": "bicycle",
                        "costing_options": STRICT_CITY_COSTING,
                        "shape_match": "edge_walk",
                        "filters": {
                            "attributes": [
                                "shape",
                                "edge.way_id",
                                "edge.begin_shape_index",
                                "edge.end_shape_index",
                                "edge.length",
                                "edge.speed_limit",
                                "edge.lane_count",
                                "edge.road_class",
                                "edge.use",
                                "edge.surface",
                                "edge.cycle_lane",
                                "edge.sac_scale",
                            ],
                            "action": "include",
                        },
                    })
            e2e_1cand_samples.append((time.perf_counter() - t_e0) * 1000.0)
        e2e_1cand_samples.sort()
        mem_after_warm = read_proc_memory_kb()

        # True OS-parallel 3-Actor test via multiprocessing + Barrier (bypasses pybind11 GIL
        # serialization and holds all 3 live Actors simultaneously during peak memory capture).
        ctx = mp.get_context("spawn")
        barrier_start = ctx.Barrier(3)
        barrier_hold = ctx.Barrier(3)
        q = ctx.Queue()
        keys3 = ("quest_loop_1", "quest_loop_2", "quest_a_to_b")
        procs = [
            ctx.Process(
                target=_parallel_actor_worker,
                args=(cfg_path, reqs[k], barrier_start, barrier_hold, q, i),
            )
            for i, k in enumerate(keys3)
        ]
        t_par0 = time.perf_counter()
        for p in procs:
            p.start()
        worker_stats = [q.get(timeout=60) for _ in range(3)]
        for p in procs:
            p.join(timeout=30)
            if p.exitcode != 0:
                raise RuntimeError(f"Parallel Valhalla worker exited with code {p.exitcode}")
        par_3actors_wall_ms = (time.perf_counter() - t_par0) * 1000.0
        worker_stats.sort(key=lambda x: x["idx"])
        par_dists = [w["dist_km"] for w in worker_stats]
        par_route_max_ms = max(w["elapsed_ms"] for w in worker_stats)
        # Aggregate delta across all 3 simultaneously-live Actors:
        # Sum incremental dirty anon across all 3 Actors + shared mmap RssFile (counted once via max/Pss)
        sum_delta_anon_kb = sum(
            max(0, w["mem_peak_kb"]["RssAnon"] - w["mem_pre_kb"]["RssAnon"])
            for w in worker_stats
        )
        sum_pss_kb = sum(w["mem_peak_kb"].get("smaps_Pss", w["mem_peak_kb"]["VmRSS"]) for w in worker_stats)
        sum_private_dirty_kb = sum(
            w["mem_peak_kb"].get("smaps_Private_Dirty", w["mem_peak_kb"]["RssAnon"])
            for w in worker_stats
        )
        max_rss_file_kb = max(w["mem_peak_kb"]["RssFile"] for w in worker_stats)
        parallel_3_summary = {
            "barrier_synchronized_processes": 3,
            "max_concurrent_route_ms": round(par_route_max_ms, 2),
            "total_spawn_and_join_ms": round(par_3actors_wall_ms, 2),
            "sum_delta_rss_anon_kb": sum_delta_anon_kb,
            "sum_smaps_pss_kb": sum_pss_kb,
            "sum_smaps_private_dirty_kb": sum_private_dirty_kb,
            "max_rss_file_kb": max_rss_file_kb,
            "per_worker_route_ms": [w["elapsed_ms"] for w in worker_stats],
        }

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
            "seq_3_quests_routing_only_p50_ms": round(statistics.median(seq_batch_samples), 2),
            "seq_3_quests_routing_only_p95_ms": round(seq_batch_samples[int(0.95 * (len(seq_batch_samples) - 1))], 2),
            "e2e_3_quests_locate_route_audit_p50_ms": round(statistics.median(e2e_1cand_samples), 2),
            "e2e_3_quests_locate_route_audit_p95_ms": round(e2e_1cand_samples[int(0.95 * (len(e2e_1cand_samples) - 1))], 2),
            "parallel_3_actors": parallel_3_summary,
            "parallel_3_dists_km": [round(d, 2) for d in par_dists],
            "memory_kb": {
                "before_init": mem_before,
                "after_init": mem_after_init,
                "after_cold": mem_after_cold,
                "after_warm": mem_after_warm,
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
