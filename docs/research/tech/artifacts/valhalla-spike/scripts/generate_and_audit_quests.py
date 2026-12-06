#!/usr/bin/env python3
"""
TraVerse Issue #25 — Smart Frontier Corridor Quest Generator, GPX Exporter & Automated Safety Auditor.

Connects to a local Valhalla HTTP instance (started from the built bicycle-only Region Pack)
using real Uber H3 Res 10 (`h3` v4.x), generates 9 real cycling Quest routes across 2 contrasting
OSM geographies (Berlin = Tier-1 Western Europe; Tbilisi/Georgia = Eastern Europe/Caucasus sparse
cycling tags), exports validated GPX 1.1 files, and runs edge-by-edge OSM safety + dead-end
backtracking audits via Valhalla `trace_attributes` against the <= 20% kill criterion (T-3 / E-3).
"""
import argparse
import json
import math
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any, Dict, List, Optional, Set, Tuple

import h3

# ---------------------------------------------------------------------------
# Strict TraVerse Bicycle Costing Profiles (plus Naive Default control for H2)
# ---------------------------------------------------------------------------
PROFILES: Dict[str, Dict[str, Any]] = {
    "city": {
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
    },
    "road": {
        "bicycle_type": "road",
        "cycling_speed": 25.0,
        "use_roads": 0.35,
        "use_hills": 0.45,
        "avoid_bad_surfaces": 1.0,
        "use_ferry": 0.0,
        "use_living_streets": 0.40,
        "private_access_penalty": 4500.0,
        "gate_penalty": 1800.0,
        "alley_penalty": 900.0,
        "maneuver_penalty": 20.0,
    },
    "gravel": {
        "bicycle_type": "cross",
        "cycling_speed": 20.0,
        "use_roads": 0.08,
        "use_hills": 0.55,
        "avoid_bad_surfaces": 0.15,
        "use_ferry": 0.0,
        "use_living_streets": 0.70,
        "private_access_penalty": 4500.0,
        "gate_penalty": 1200.0,
        "alley_penalty": 300.0,
        "maneuver_penalty": 15.0,
    },
    "naive_default": {
        "bicycle_type": "hybrid",
    },
}


def post_valhalla(base_url: str, endpoint: str, payload: Dict[str, Any]) -> Dict[str, Any]:
    url = f"{base_url.rstrip('/')}/{endpoint.lstrip('/')}"
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        url, data=data, headers={"Content-Type": "application/json"}, method="POST"
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"Valhalla HTTP {e.code} on {endpoint}: {body}") from e


def decode_polyline6(encoded: str) -> List[Tuple[float, float]]:
    coords: List[Tuple[float, float]] = []
    idx = 0
    lat = 0
    lon = 0
    length = len(encoded)
    while idx < length:
        shift = 0
        result = 0
        while True:
            b = ord(encoded[idx]) - 63
            idx += 1
            result |= (b & 0x1F) << shift
            shift += 5
            if b < 0x20:
                break
        lat += ~(result >> 1) if (result & 1) else (result >> 1)

        shift = 0
        result = 0
        while True:
            b = ord(encoded[idx]) - 63
            idx += 1
            result |= (b & 0x1F) << shift
            shift += 5
            if b < 0x20:
                break
        lon += ~(result >> 1) if (result & 1) else (result >> 1)
        coords.append((lat / 1e6, lon / 1e6))
    return coords


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.atan2(math.sqrt(a), math.sqrt(1 - a))


def bearing_deg(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dl = math.radians(lon2 - lon1)
    x = math.sin(dl) * math.cos(p2)
    y = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(x, y)) + 360.0) % 360.0


def polyline_to_h3_res10(coords: List[Tuple[float, float]], step_m: float = 35.0) -> Set[str]:
    cells: Set[str] = set()
    if not coords:
        return cells
    cells.add(h3.latlng_to_cell(coords[0][0], coords[0][1], 10))
    for i in range(1, len(coords)):
        lat1, lon1 = coords[i - 1]
        lat2, lon2 = coords[i]
        d = haversine_m(lat1, lon1, lat2, lon2)
        steps = max(1, int(math.ceil(d / step_m)))
        for s in range(1, steps + 1):
            t = s / steps
            lat = lat1 + (lat2 - lat1) * t
            lon = lon1 + (lon2 - lon1) * t
            cells.add(h3.latlng_to_cell(lat, lon, 10))
    return cells


def is_nonzero_sac_scale(raw_value: Any) -> bool:
    """
    Valhalla `locate` (`DirectedEdge::json()`) serializes `sac_scale` directly on `edge`
    as a string enum ("none", "hiking", "mountain_hiking", "demanding_mountain_hiking", ...),
    whereas `trace_attributes` serializes it as an integer (0..6). Handle both forms.
    """
    if raw_value is None:
        return False
    if isinstance(raw_value, bool):
        return raw_value
    if isinstance(raw_value, (int, float)):
        return raw_value > 0
    s = str(raw_value).strip().lower()
    if s in ("", "0", "none", "no", "false"):
        return False
    return True


def is_safe_locate_edge(edge_entry: Dict[str, Any], profile_name: str) -> bool:
    """
    Pure helper validating a single Valhalla `locate` (`verbose: true`) edge entry.
    Rejects motorways, trunks, steps, ferries, private/alleys, dead-ends, non-thru spurs,
    hiking trails (`edge.sac_scale != "none"`), high-speed primaries without bike lanes,
    and unpaved surfaces on `road` profiles.
    """
    edge_meta = edge_entry.get("edge") or {}
    cls_obj = edge_meta.get("classification") or {}

    cls = str(cls_obj.get("classification", "")).lower()
    use = str(cls_obj.get("use", "")).lower()
    surface = str(cls_obj.get("surface", "")).lower()

    # Check sac_scale directly on `edge` (Valhalla 3.5.1 DirectedEdge::json() schema)
    # as well as nested fallback for forward/backward compatibility.
    sac_raw = edge_meta.get("sac_scale")
    if sac_raw is None:
        sac_raw = cls_obj.get("sac_scale")
    if is_nonzero_sac_scale(sac_raw):
        return False

    if cls in ("motorway", "trunk"):
        return False
    if use in ("steps", "ferry", "alley", "driveway", "parking_aisle"):
        return False
    if edge_meta.get("deadend") is True or edge_meta.get("not_thru") is True:
        return False
    if edge_meta.get("destination_only") is True:
        return False

    # Reject high-speed primaries without cycle lane at waypoint snap time.
    # Note: Valhalla `locate` serializes `speed_limit` under `edge_info.speed_limit`
    # (see valhalla src/baldr/edgeinfo.cc), not under `edge.speeds`.
    cycle_lane = str(edge_meta.get("cycle_lane", "none")).lower()
    edge_info = edge_entry.get("edge_info") or {}
    speeds_obj = edge_meta.get("speeds") or {}
    speed_limit = float(
        edge_info.get("speed_limit") or speeds_obj.get("speed_limit") or 0
    )
    lane_count = int(edge_meta.get("lane_count", 0) or 0)
    if cls == "primary" and use == "road" and cycle_lane == "none":
        if speed_limit >= 60.0 or (speed_limit == 0.0 and lane_count >= 3):
            return False

    if profile_name == "road" and surface in ("dirt", "gravel", "path", "impassable", "compacted"):
        return False
    return True


def snap_safe_frontier_point(
    base_url: str,
    lat: float,
    lon: float,
    profile_name: str,
    max_snap_m: float = 250.0,
) -> Optional[Tuple[float, float]]:
    """
    Pre-routing waypoint safety gate via Valhalla `locate` (`verbose: true`).
    Prevents Valhalla from routing Riders onto dangerous roads, hiking trails,
    or dead-end spurs just to tag a closed H3 Res 10 Hex (T-3 mitigation).
    """
    try:
        loc = post_valhalla(
            base_url,
            "locate",
            {
                "locations": [{"lat": lat, "lon": lon}],
                "costing": "bicycle",
                "costing_options": {"bicycle": PROFILES[profile_name]},
                "verbose": True,
            },
        )
    except Exception:
        return None
    if not loc or not isinstance(loc, list):
        return None
    edges = loc[0].get("edges") or []
    if not edges:
        return None
    best = edges[0]
    clat = best.get("correlated_lat")
    clon = best.get("correlated_lon")
    if clat is None or clon is None:
        return None
    if haversine_m(lat, lon, clat, clon) > max_snap_m:
        return None
    if not is_safe_locate_edge(best, profile_name):
        return None
    return (clat, clon)


def compute_backtrack_segments(
    coords: List[Tuple[float, float]],
    seg_step_m: float = 25.0,
    seg_way_ids: Optional[List[Optional[int]]] = None,
) -> Tuple[float, float, List[Tuple[float, float]]]:
    """
    Measures true dead-end / out-and-back bidirectional backtracking distance (km) along a route.
    Subdivides each polyline segment `coords[i] -> coords[i+1]` into ~25 m micro-segments and
    marks any micro-segment whose opposite-heading twin (>= 145 deg) lies on the SAME graph
    way (`way_id` match within 22 m), preventing false positives on parallel divided cycleways
    or opposite canal banks. When `seg_way_ids` is absent (geometry-only calls), uses a tight
    5 m overlap tolerance so distinct 15 m parallel paths are not misclassified.
    Returns `(backtrack_km, total_geom_km, per_segment_stats)` where `per_segment_stats[i]` is
    `(seg_len_km, seg_backtrack_km)` for segment `i` (`0 <= i < len(coords) - 1`).
    """
    if len(coords) < 2:
        return (0.0, 0.0, [])

    # (mid_lat, mid_lon, heading_deg, len_m, seg_idx)
    micro: List[Tuple[float, float, float, float, int]] = []
    seg_lens_m: List[float] = [0.0] * (len(coords) - 1)
    total_m = 0.0
    for i in range(len(coords) - 1):
        lat1, lon1 = coords[i]
        lat2, lon2 = coords[i + 1]
        d = haversine_m(lat1, lon1, lat2, lon2)
        seg_lens_m[i] = d
        if d < 0.5:
            continue
        total_m += d
        hdg = bearing_deg(lat1, lon1, lat2, lon2)
        steps = max(1, int(math.ceil(d / seg_step_m)))
        step_len = d / steps
        for s in range(steps):
            t = (s + 0.5) / steps
            mlat = lat1 + (lat2 - lat1) * t
            mlon = lon1 + (lon2 - lon1) * t
            micro.append((mlat, mlon, hdg, step_len, i))

    if not micro:
        return (0.0, 0.0, [(0.0, 0.0)] * (len(coords) - 1))

    lat_cell = 30.0 / 111320.0
    cos_lat = max(0.2, math.cos(math.radians(micro[0][0])))
    lon_cell = 30.0 / (111320.0 * cos_lat)
    grid: Dict[Tuple[int, int], List[int]] = {}
    for idx, (mlat, mlon, _, _, _) in enumerate(micro):
        gx, gy = int(math.floor(mlat / lat_cell)), int(math.floor(mlon / lon_cell))
        grid.setdefault((gx, gy), []).append(idx)

    seg_backtrack_m: List[float] = [0.0] * (len(coords) - 1)
    backtrack_m = 0.0
    for idx, (mlat, mlon, hdg, step_len, seg_idx) in enumerate(micro):
        gx, gy = int(math.floor(mlat / lat_cell)), int(math.floor(mlon / lon_cell))
        w1 = seg_way_ids[seg_idx] if (seg_way_ids and seg_idx < len(seg_way_ids)) else None
        is_reversed = False
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for j in grid.get((gx + dx, gy + dy), ()):
                    if abs(j - idx) <= 2:
                        continue
                    lat2, lon2, hdg2, _, seg_idx2 = micro[j]
                    w2 = seg_way_ids[seg_idx2] if (seg_way_ids and seg_idx2 < len(seg_way_ids)) else None
                    # If both segments carry graph way_ids, require matching way_id so distinct
                    # parallel cycleways or opposite canal paths are never flagged as backtracking.
                    if w1 is not None and w2 is not None:
                        if w1 != w2:
                            continue
                        dist_tol = 22.0
                    else:
                        dist_tol = 5.0
                    ang_diff = abs((hdg - hdg2 + 180.0) % 360.0 - 180.0)
                    if ang_diff >= 145.0 and haversine_m(mlat, mlon, lat2, lon2) <= dist_tol:
                        is_reversed = True
                        break
                if is_reversed:
                    break
            if is_reversed:
                break
        if is_reversed:
            backtrack_m += step_len
            seg_backtrack_m[seg_idx] += step_len

    per_seg = [
        (seg_lens_m[i] / 1000.0, seg_backtrack_m[i] / 1000.0)
        for i in range(len(coords) - 1)
    ]
    return (backtrack_m / 1000.0, total_m / 1000.0, per_seg)


def compute_backtrack_km(coords: List[Tuple[float, float]], seg_step_m: float = 25.0) -> Tuple[float, float]:
    b_km, tot_km, _ = compute_backtrack_segments(coords, seg_step_m=seg_step_m)
    return (b_km, tot_km)


def find_smart_frontier_waypoints(
    base_url: str,
    origin: Tuple[float, float],
    explored_hexes: Set[str],
    profile_name: str,
    target_bearing_deg: float,
    ring_distance: int,
    spread_deg: float = 34.0,
    num_waypoints: int = 3,
) -> List[Tuple[float, float]]:
    """
    Smart Frontier Corridor: selects 2 or 3 safe unexplored H3 Res 10 frontier waypoints
    beyond the explored donut around `origin`, forming a clean loop into Fog of War.
    """
    origin_cell = h3.latlng_to_cell(origin[0], origin[1], 10)
    ring_cells = list(h3.grid_ring(origin_cell, ring_distance))
    if num_waypoints == 2:
        desired_bearings = [
            (target_bearing_deg - spread_deg * 0.7) % 360.0,
            (target_bearing_deg + spread_deg * 0.7) % 360.0,
        ]
    else:
        desired_bearings = [
            (target_bearing_deg - spread_deg) % 360.0,
            target_bearing_deg % 360.0,
            (target_bearing_deg + spread_deg) % 360.0,
        ]
    chosen: List[Tuple[float, float]] = []
    for target_b in desired_bearings:
        candidates = []
        for c in ring_cells:
            if c in explored_hexes:
                continue
            clat, clon = h3.cell_to_latlng(c)
            b = bearing_deg(origin[0], origin[1], clat, clon)
            diff = abs((b - target_b + 180.0) % 360.0 - 180.0)
            if diff <= 18.0:
                candidates.append((diff, clat, clon))
        candidates.sort(key=lambda x: x[0])
        snapped = None
        for _, clat, clon in candidates[:15]:
            snapped = snap_safe_frontier_point(base_url, clat, clon, profile_name)
            if snapped:
                break
        if snapped:
            chosen.append(snapped)
    return chosen


def evaluate_audit_edges(
    edges: List[Dict[str, Any]],
    coords: List[Tuple[float, float]],
    maneuvers: List[Dict[str, Any]],
    profile_name: str,
) -> Dict[str, Any]:
    """
    Pure safety + dead-end backtracking auditor over Valhalla `trace_attributes` edges
    and route coordinates. Separated from network I/O for deterministic unit testing.

    Note on road speed: `edge.speed` in Valhalla `trace_attributes` is the bicycle costing
    speed (~17–25 km/h), NOT vehicular traffic speed. We therefore use `edge.speed_limit`
    (OSM `maxspeed`) and `edge.lane_count` to identify high-speed unprotected `primary` roads.
    """
    total_km = 0.0
    hard_hazard_km = 0.0
    undesirable_km = 0.0
    surface_km: Dict[str, float] = {}
    road_class_km: Dict[str, float] = {}
    use_km: Dict[str, float] = {}
    cycle_infra_km = 0.0
    flagged_segments: List[Dict[str, Any]] = []

    hazard_breakdown = {
        "motorway_or_trunk_unprotected_km": 0.0,
        "steps_km": 0.0,
        "ferry_km": 0.0,
        "hiking_sac_km": 0.0,
        "impassable_km": 0.0,
        "high_speed_primary_no_lane_km": 0.0,
        "alley_driveway_parking_km": 0.0,
        "unpaved_on_road_bike_km": 0.0,
        "deadend_backtrack_km": 0.0,
    }

    # Map polyline segment indices to OSM `way_id` when edges carry `begin_shape_index`/`end_shape_index`,
    # so `compute_backtrack_segments` distinguishes true same-way dead-end backtracking from distinct
    # parallel cycleways or opposite sides of a boulevard/canal.
    n_segs = max(0, len(coords) - 1)
    seg_way_ids: List[Optional[int]] = [None] * n_segs
    for e in edges:
        wid = e.get("way_id")
        b_idx = e.get("begin_shape_index")
        e_idx = e.get("end_shape_index")
        if wid is not None and isinstance(b_idx, int) and isinstance(e_idx, int):
            if 0 <= b_idx < e_idx <= n_segs:
                for si in range(b_idx, e_idx):
                    seg_way_ids[si] = int(wid)

    # Measure per-segment bidirectional backtracking once so we can compute the exact
    # union (road_hazard U backtrack) without double-counting hazardous dead-end spurs.
    backtrack_km, geom_km, per_seg = compute_backtrack_segments(coords, seg_way_ids=seg_way_ids)
    hazard_breakdown["deadend_backtrack_km"] = backtrack_km

    # Precompute cumulative distance prefix sums over polyline segments for fallback
    # alignment when synthetic test edges omit `begin_shape_index`/`end_shape_index`.
    n_segs = len(per_seg)
    seg_cum_start: List[float] = []
    seg_cum_end: List[float] = []
    acc = 0.0
    for slen, _ in per_seg:
        seg_cum_start.append(acc)
        acc += slen
        seg_cum_end.append(acc)

    seg_flagged_road: List[bool] = [False] * n_segs
    cum_edge_km = 0.0
    total_edge_km_hint = sum(float(e.get("length", 0.0) or 0.0) for e in edges)
    scale_edge_to_geom = (geom_km / total_edge_km_hint) if (total_edge_km_hint > 0 and geom_km > 0) else 1.0

    for e in edges:
        km = float(e.get("length", 0.0) or 0.0)
        e_start_km = cum_edge_km * scale_edge_to_geom
        cum_edge_km += km
        e_end_km = cum_edge_km * scale_edge_to_geom
        total_km += km
        rcls = str(e.get("road_class", "unknown")).lower()
        use = str(e.get("use", "road")).lower()
        surf = str(e.get("surface", "unknown")).lower()
        clane = str(e.get("cycle_lane", "none")).lower()
        sac_nonzero = is_nonzero_sac_scale(e.get("sac_scale", 0))
        speed_limit = float(e.get("speed_limit", 0.0) or 0.0)
        lane_count = int(e.get("lane_count", 0) or 0)

        surface_km[surf] = surface_km.get(surf, 0.0) + km
        road_class_km[rcls] = road_class_km.get(rcls, 0.0) + km
        use_km[use] = use_km.get(use, 0.0) + km
        if use in ("cycleway", "path", "living_street", "track") or clane in ("dedicated", "separated", "shared"):
            cycle_infra_km += km

        reasons = []
        is_hard = False
        is_undesirable = False

        if rcls in ("motorway", "trunk") and clane != "separated" and use != "cycleway":
            is_hard = True
            hazard_breakdown["motorway_or_trunk_unprotected_km"] += km
            reasons.append(f"unprotected_{rcls}")
        if use == "steps":
            is_hard = True
            hazard_breakdown["steps_km"] += km
            reasons.append("steps")
        if use == "ferry":
            is_hard = True
            hazard_breakdown["ferry_km"] += km
            reasons.append("ferry")
        if sac_nonzero:
            is_hard = True
            hazard_breakdown["hiking_sac_km"] += km
            reasons.append(f"sac_scale_{e.get('sac_scale')}")
        if surf == "impassable":
            is_hard = True
            hazard_breakdown["impassable_km"] += km
            reasons.append("impassable")

        if not is_hard:
            # Use vehicular OSM speed_limit (>= 60 km/h) or untagged 3+ lane primary arterial
            if rcls == "primary" and clane == "none" and use == "road":
                if speed_limit >= 60.0 or (speed_limit == 0.0 and lane_count >= 3):
                    is_undesirable = True
                    hazard_breakdown["high_speed_primary_no_lane_km"] += km
                    reasons.append(
                        f"high_speed_primary_no_lane(limit={int(speed_limit)},lanes={lane_count})"
                    )
            if use in ("alley", "driveway", "parking_aisle"):
                is_undesirable = True
                hazard_breakdown["alley_driveway_parking_km"] += km
                reasons.append(f"use_{use}")
            if profile_name == "road" and surf in ("dirt", "gravel", "path"):
                is_undesirable = True
                hazard_breakdown["unpaved_on_road_bike_km"] += km
                reasons.append(f"unpaved_{surf}_on_road")

        if is_hard:
            hard_hazard_km += km
        elif is_undesirable:
            undesirable_km += km

        if (is_hard or is_undesirable) and n_segs > 0:
            b_idx = e.get("begin_shape_index")
            e_idx = e.get("end_shape_index")
            if isinstance(b_idx, int) and isinstance(e_idx, int) and 0 <= b_idx < e_idx <= n_segs:
                for si in range(b_idx, e_idx):
                    seg_flagged_road[si] = True
            else:
                for si in range(n_segs):
                    if seg_cum_end[si] > e_start_km and seg_cum_start[si] < e_end_km:
                        seg_flagged_road[si] = True

        if reasons:
            flagged_segments.append({
                "way_id": e.get("way_id"),
                "names": e.get("names", []),
                "length_m": round(km * 1000.0, 1),
                "road_class": rcls,
                "use": use,
                "surface": surf,
                "cycle_lane": clane,
                "speed_limit_kph": speed_limit,
                "lane_count": lane_count,
                "severity": "hard_hazard" if is_hard else "undesirable",
                "reasons": reasons,
            })

    # Count sharp U-turn maneuvers (Valhalla maneuver types 12=UturnRight, 13=UturnLeft)
    uturn_count = sum(1 for m in maneuvers if int(m.get("type", 0)) in (12, 13))

    # Exact union (road_hazard U backtrack): only add backtracking distance from segments
    # NOT already counted as road-attribute hazards, preventing double-counting.
    non_hazard_backtrack_km = sum(
        per_seg[i][1] for i in range(n_segs) if not seg_flagged_road[i]
    )
    union_problematic_km = hard_hazard_km + undesirable_km + non_hazard_backtrack_km

    denom = max(total_km, geom_km, 1e-6)
    hard_pct = (hard_hazard_km / denom) * 100.0
    road_attr_prob_pct = ((hard_hazard_km + undesirable_km) / denom) * 100.0
    backtrack_pct = (backtrack_km / max(geom_km, denom)) * 100.0
    total_prob_pct = min(100.0, (union_problematic_km / denom) * 100.0)
    cycle_infra_pct = (cycle_infra_km / denom) * 100.0

    return {
        "edge_count": len(edges),
        "audited_km": round(total_km, 3),
        "hard_hazard_km": round(hard_hazard_km, 3),
        "hard_hazard_pct": round(hard_pct, 2),
        "undesirable_road_km": round(undesirable_km, 3),
        "road_attr_problematic_pct": round(road_attr_prob_pct, 2),
        "backtrack_km": round(backtrack_km, 3),
        "backtrack_pct": round(backtrack_pct, 2),
        "total_problematic_pct": round(total_prob_pct, 2),
        "passes_20pct_kill_criterion": total_prob_pct <= 20.0 and hard_pct <= 5.0,
        "cycle_friendly_infra_pct": round(cycle_infra_pct, 2),
        "uturn_maneuver_count": uturn_count,
        "hazard_breakdown_km": {k: round(v, 3) for k, v in hazard_breakdown.items()},
        "road_class_km": {k: round(v, 3) for k, v in sorted(road_class_km.items())},
        "surface_km": {k: round(v, 3) for k, v in sorted(surface_km.items())},
        "use_km": {k: round(v, 3) for k, v in sorted(use_km.items())},
        "flagged_segments_sample": flagged_segments[:15],
        "flagged_segments_total": len(flagged_segments),
    }


def audit_route_edges(
    base_url: str,
    coords: List[Tuple[float, float]],
    maneuvers: List[Dict[str, Any]],
    profile_name: str,
) -> Dict[str, Any]:
    """
    Fetches edge-by-edge attributes from Valhalla `trace_attributes` and delegates
    scoring to `evaluate_audit_edges`.
    """
    shape = [{"lat": round(lat, 6), "lon": round(lon, 6)} for lat, lon in coords]
    if len(shape) > 2500:
        stride = max(1, len(shape) // 2500)
        shape = shape[::stride] + [shape[-1]]

    payload = {
        "shape": shape,
        "costing": "bicycle",
        "costing_options": {"bicycle": PROFILES[profile_name]},
        "shape_match": "edge_walk",
        "filters": {
            "attributes": [
                "shape",
                "edge.way_id",
                "edge.begin_shape_index",
                "edge.end_shape_index",
                "edge.names",
                "edge.length",
                "edge.speed",
                "edge.speed_limit",
                "edge.lane_count",
                "edge.road_class",
                "edge.use",
                "edge.surface",
                "edge.cycle_lane",
                "edge.bicycle_network",
                "edge.sac_scale",
                "edge.tunnel",
                "edge.bridge",
                "edge.internal_intersection",
            ],
            "action": "include",
        },
    }
    try:
        ta = post_valhalla(base_url, "trace_attributes", payload)
    except Exception:
        payload["shape_match"] = "map_snap"
        ta = post_valhalla(base_url, "trace_attributes", payload)

    matched_shape = ta.get("shape")
    if isinstance(matched_shape, str) and matched_shape:
        used_coords = decode_polyline6(matched_shape)
    else:
        used_coords = [(p["lat"], p["lon"]) for p in shape]
    return evaluate_audit_edges(ta.get("edges", []), used_coords, maneuvers, profile_name)


def write_and_validate_gpx(path: Path, name: str, description: str, coords: List[Tuple[float, float]]) -> Dict[str, Any]:
    path.parent.mkdir(parents=True, exist_ok=True)
    gpx = ET.Element(
        "gpx",
        {
            "version": "1.1",
            "creator": "TraVerse Valhalla Spike (Issue #25)",
            "xmlns": "http://www.topografix.com/GPX/1/1",
        },
    )
    meta = ET.SubElement(gpx, "metadata")
    ET.SubElement(meta, "name").text = name
    ET.SubElement(meta, "desc").text = description
    trk = ET.SubElement(gpx, "trk")
    ET.SubElement(trk, "name").text = name
    seg = ET.SubElement(trk, "trkseg")
    for lat, lon in coords:
        if not (math.isfinite(lat) and math.isfinite(lon)):
            raise ValueError(f"Non-finite coordinate in {name}: {lat}, {lon}")
        ET.SubElement(seg, "trkpt", {"lat": f"{lat:.6f}", "lon": f"{lon:.6f}"})

    tree = ET.ElementTree(gpx)
    ET.indent(tree, space="  ")
    tree.write(path, encoding="utf-8", xml_declaration=True)

    # Re-parse & validate from disk
    parsed = ET.parse(path)
    ns = {"gpx": "http://www.topografix.com/GPX/1/1"}
    pts = parsed.findall(".//gpx:trkpt", ns)
    assert len(pts) >= 20, f"Too few points ({len(pts)}) in {path}"
    dist_m = 0.0
    prev = None
    for pt in pts:
        la = float(pt.attrib["lat"])
        lo = float(pt.attrib["lon"])
        assert -90.0 <= la <= 90.0 and -180.0 <= lo <= 180.0
        if prev is not None:
            dist_m += haversine_m(prev[0], prev[1], la, lo)
        prev = (la, lo)
    assert dist_m >= 1000.0, f"Route too short ({dist_m:.1f}m) in {path}"
    return {
        "file": path.name,
        "points": len(pts),
        "haversine_km": round(dist_m / 1000.0, 2),
        "bytes": path.stat().st_size,
        "valid_xml": True,
    }


def route_and_decode(
    base_url: str, locs: List[Dict[str, Any]], profile_name: str
) -> Tuple[Dict[str, Any], List[Tuple[float, float]], List[Dict[str, Any]], float]:
    req_payload = {
        "locations": locs,
        "costing": "bicycle",
        "costing_options": {"bicycle": PROFILES[profile_name]},
        "units": "km",
    }
    t0 = time.perf_counter()
    resp = post_valhalla(base_url, "route", req_payload)
    elapsed_ms = (time.perf_counter() - t0) * 1000.0
    all_coords: List[Tuple[float, float]] = []
    all_maneuvers: List[Dict[str, Any]] = []
    for leg in resp["trip"]["legs"]:
        leg_coords = decode_polyline6(leg["shape"])
        if all_coords and leg_coords:
            all_coords.extend(leg_coords[1:])
        else:
            all_coords.extend(leg_coords)
        all_maneuvers.extend(leg.get("maneuvers", []))
    return (resp, all_coords, all_maneuvers, elapsed_ms)


def rank_frontier_candidate(audit: Dict[str, Any]) -> Tuple[int, float]:
    """
    Deterministic candidate ranking key: any route passing the <=20% kill criterion
    strictly outranks every failing route before comparing weighted quality scores.
    """
    gate_tier = 0 if audit.get("passes_20pct_kill_criterion") else 1
    score = (
        float(audit.get("hard_hazard_pct", 0.0)) * 5.0
        + float(audit.get("total_problematic_pct", 0.0)) * 2.0
        + int(audit.get("uturn_maneuver_count", 0)) * 3.0
    )
    return (gate_tier, score)


def select_best_frontier_loop(
    base_url: str,
    sc: Dict[str, Any],
) -> Tuple[List[Dict[str, Any]], Dict[str, Any], List[Tuple[float, float]], List[Dict[str, Any]], Dict[str, Any], float]:
    """
    Production-style Smart Frontier candidate loop selector:
    Tests 4 candidate bearing/spread configurations and strictly prefers candidates
    passing the <=20% kill criterion before minimizing combined hazards + backtracking + U-turns.
    """
    origin = sc["origin"]
    profile_name = sc["profile"]
    best = None
    best_rank: Tuple[int, float] = (2, float("inf"))

    candidate_specs = [
        (sc["bearing"], sc["spread"], 2),
        ((sc["bearing"] + 18.0) % 360.0, sc["spread"], 2),
        ((sc["bearing"] - 18.0) % 360.0, sc["spread"], 2),
        (sc["bearing"], sc["spread"] + 12.0, 3),
    ]

    for b_deg, spr, n_wp in candidate_specs:
        fps = find_smart_frontier_waypoints(
            base_url, origin, sc["explored"], profile_name, b_deg, sc["ring"], spr, n_wp
        )
        if len(fps) < 2:
            continue
        locs: List[Dict[str, Any]] = [{"lat": origin[0], "lon": origin[1], "type": "break", "search_cutoff": 500}]
        for fp in fps:
            locs.append({
                "lat": fp[0],
                "lon": fp[1],
                "type": "through",
                "radius": 200,
                "search_cutoff": 500,
            })
        locs.append({"lat": origin[0], "lon": origin[1], "type": "break", "search_cutoff": 500})
        try:
            resp, coords, mans, elapsed_ms = route_and_decode(base_url, locs, profile_name)
            audit = audit_route_edges(base_url, coords, mans, profile_name)
        except Exception:
            continue
        cand_rank = rank_frontier_candidate(audit)
        if cand_rank < best_rank:
            best_rank = cand_rank
            best = (locs, resp, coords, mans, audit, elapsed_ms)

    assert best is not None, f"Failed to generate any valid frontier loop for {sc['id']}"
    return best


def run_region_suite(
    region: str,
    base_url: str,
    routes_dir: Path,
    preview_out: List[Dict[str, Any]],
) -> List[Dict[str, Any]]:
    results = []

    if region == "berlin":
        home = (52.5200, 13.4050)  # Berlin Mitte
        donut_hexes = set(h3.grid_disk(h3.latlng_to_cell(home[0], home[1], 10), 10))
        scenarios = [
            {
                "id": "01_berlin_city_donut_loop",
                "title": "Berlin City — Smart Frontier Donut Loop (Mitte → Prenzlauer Berg / Friedrichshain)",
                "type": "frontier_loop",
                "profile": "city",
                "origin": home,
                "explored": donut_hexes,
                "bearing": 65.0,
                "ring": 18,
                "spread": 36.0,
            },
            {
                "id": "02_berlin_road_explorer_loop",
                "title": "Berlin Road — Paved Explorer Loop (Charlottenburg → Spandau / Havel, avoiding A100)",
                "type": "frontier_loop",
                "profile": "road",
                "origin": (52.5150, 13.3050),
                "explored": set(h3.grid_disk(h3.latlng_to_cell(52.5150, 13.3050, 10), 9)),
                "bearing": 285.0,
                "ring": 20,
                "spread": 38.0,
            },
            {
                "id": "03_berlin_gravel_forest_loop",
                "title": "Berlin Gravel — Grunewald Forest & Lake Frontier Loop",
                "type": "frontier_loop",
                "profile": "gravel",
                "origin": (52.4950, 13.2750),
                "explored": set(h3.grid_disk(h3.latlng_to_cell(52.4950, 13.2750, 10), 7)),
                "bearing": 215.0,
                "ring": 18,
                "spread": 42.0,
            },
            {
                "id": "04_berlin_city_a_to_b",
                "title": "Berlin City — A→B Exploration Quest (Brandenburg Gate → Tempelhofer Feld)",
                "type": "a_to_b",
                "profile": "city",
                "waypoints": [(52.5163, 13.3777), (52.4985, 13.3850), (52.4730, 13.4030)],
                "explored": donut_hexes,
            },
            {
                "id": "05_berlin_city_offroute_recalc",
                "title": "Berlin City — Off-Route Recalculation Back to Quest Frontier",
                "type": "offroute",
                "profile": "city",
                "waypoints": [(52.5335, 13.4180), (52.5290, 13.4520), (52.5200, 13.4050)],
                "explored": donut_hexes,
            },
        ]
    else:  # georgia (Tbilisi)
        home = (41.7120, 44.7820)  # Tbilisi Saburtalo/Vera border
        donut_hexes = set(h3.grid_disk(h3.latlng_to_cell(home[0], home[1], 10), 9))
        scenarios = [
            {
                "id": "06_tbilisi_city_donut_loop",
                "title": "Tbilisi City — Urban Frontier Donut Loop (Vake / Saburtalo / Mtkvari)",
                "type": "frontier_loop",
                "profile": "city",
                "origin": home,
                "explored": donut_hexes,
                "bearing": 335.0,
                "ring": 16,
                "spread": 40.0,
            },
            {
                "id": "07_tbilisi_road_valley_loop",
                "title": "Tbilisi Road — Paved Valley Explorer Loop (Saburtalo → Didube / Digomi)",
                "type": "frontier_loop",
                "profile": "road",
                "origin": (41.7250, 44.7700),
                "explored": set(h3.grid_disk(h3.latlng_to_cell(41.7250, 44.7700, 10), 8)),
                "bearing": 350.0,
                "ring": 18,
                "spread": 36.0,
            },
            {
                "id": "08_tbilisi_gravel_hills_loop",
                "title": "Tbilisi Gravel — Lisi Lake & Foothills Exploration Loop",
                "type": "frontier_loop",
                "profile": "gravel",
                "origin": (41.7280, 44.7480),
                "explored": set(h3.grid_disk(h3.latlng_to_cell(41.7280, 44.7480, 10), 6)),
                "bearing": 295.0,
                "ring": 15,
                "spread": 42.0,
            },
            {
                "id": "09_tbilisi_city_a_to_b_recalc",
                "title": "Tbilisi City — A→B Quest & Off-Route Recalc (Freedom Sq → Lisi Park)",
                "type": "a_to_b",
                "profile": "city",
                "waypoints": [(41.6938, 44.8015), (41.7160, 44.7690), (41.7415, 44.7365)],
                "explored": donut_hexes,
            },
        ]

    for sc in scenarios:
        profile_name = sc["profile"]
        if sc["type"] == "frontier_loop":
            locs, resp, all_coords, all_maneuvers, audit, elapsed_ms = select_best_frontier_loop(
                base_url, sc
            )
        else:
            wps = sc["waypoints"]
            locs = []
            for idx, wp in enumerate(wps):
                loc_obj: Dict[str, Any] = {
                    "lat": wp[0],
                    "lon": wp[1],
                    "type": "break" if idx in (0, len(wps) - 1) else "through",
                    "search_cutoff": 500,
                }
                if idx not in (0, len(wps) - 1):
                    loc_obj["radius"] = 120
                locs.append(loc_obj)
            resp, all_coords, all_maneuvers, elapsed_ms = route_and_decode(base_url, locs, profile_name)
            audit = audit_route_edges(base_url, all_coords, all_maneuvers, profile_name)

        trip = resp["trip"]
        route_hexes = polyline_to_h3_res10(all_coords)
        new_hexes = route_hexes - sc["explored"]

        gpx_info = write_and_validate_gpx(
            routes_dir / f"{sc['id']}.gpx",
            sc["title"],
            f"Profile={profile_name}, Region={region}, NewHexesRes10={len(new_hexes)}",
            all_coords,
        )

        # Hypothesis 2 A/B Control: route SAME waypoints with naive Valhalla default bicycle costing
        naive_resp, naive_coords, naive_maneuvers, _ = route_and_decode(base_url, locs, "naive_default")
        naive_audit = audit_route_edges(base_url, naive_coords, naive_maneuvers, profile_name)

        record = {
            "id": sc["id"],
            "region": region,
            "title": sc["title"],
            "quest_type": sc["type"],
            "profile": profile_name,
            "route_ms": round(elapsed_ms, 2),
            "distance_km": round(float(trip["summary"]["length"]), 2),
            "duration_min": round(float(trip["summary"]["time"]) / 60.0, 1),
            "total_hexes_res10": len(route_hexes),
            "new_unexplored_hexes_res10": len(new_hexes),
            "unexplored_hex_ratio_pct": round(100.0 * len(new_hexes) / max(len(route_hexes), 1), 1),
            "gpx": gpx_info,
            "audit_strict": audit,
            "audit_naive_control": {
                "distance_km": round(float(naive_resp["trip"]["summary"]["length"]), 2),
                "hard_hazard_pct": naive_audit["hard_hazard_pct"],
                "road_attr_problematic_pct": naive_audit["road_attr_problematic_pct"],
                "backtrack_pct": naive_audit["backtrack_pct"],
                "total_problematic_pct": naive_audit["total_problematic_pct"],
                "cycle_friendly_infra_pct": naive_audit["cycle_friendly_infra_pct"],
                "uturn_maneuver_count": naive_audit["uturn_maneuver_count"],
                "hazard_breakdown_km": naive_audit["hazard_breakdown_km"],
            },
        }
        results.append(record)

        if sc["id"] in (
            "01_berlin_city_donut_loop",
            "02_berlin_road_explorer_loop",
            "06_tbilisi_city_donut_loop",
            "08_tbilisi_gravel_hills_loop",
        ):
            preview_out.append({
                "id": sc["id"],
                "region": region,
                "title": sc["title"],
                "profile": profile_name,
                "distance_km": record["distance_km"],
                "duration_min": record["duration_min"],
                "new_hexes_count": len(new_hexes),
                "total_hexes_count": len(route_hexes),
                "hard_hazard_pct": audit["hard_hazard_pct"],
                "backtrack_pct": audit["backtrack_pct"],
                "total_problematic_pct": audit["total_problematic_pct"],
                "cycle_infra_pct": audit["cycle_friendly_infra_pct"],
                "naive_problematic_pct": naive_audit["total_problematic_pct"],
                "origin": [locs[0]["lat"], locs[0]["lon"]],
                "waypoints": [[l["lat"], l["lon"]] for l in locs],
                "strict_coords": [[round(a, 5), round(b, 5)] for a, b in all_coords],
                "naive_coords": [[round(a, 5), round(b, 5)] for a, b in naive_coords],
                "explored_polygons": [
                    [[round(p[0], 5), round(p[1], 5)] for p in h3.cell_to_boundary(c)]
                    for c in sorted(sc["explored"])
                ],
                "new_hex_polygons": [
                    [[round(p[0], 5), round(p[1], 5)] for p in h3.cell_to_boundary(c)]
                    for c in sorted(new_hexes)
                ],
                "revisited_hex_polygons": [
                    [[round(p[0], 5), round(p[1], 5)] for p in h3.cell_to_boundary(c)]
                    for c in sorted(route_hexes & sc["explored"])
                ],
            })

    return results


def run_adversarial_probes(berlin_url: str, georgia_url: str) -> Dict[str, Any]:
    """
    Explicitly tests Hypothesis 2 (unfiltered raw H3 centroids near motorways/trunks/steps)
    and Hypothesis 3 (Region Pack boundary snapping with vs without search_cutoff=500).
    """
    probes: Dict[str, Any] = {}

    # H2-A: Raw H3 centroid on/adjacent to Tbilisi E117 / Marshal Gelovani trunk
    raw_tbilisi_pts = [
        {"lat": 41.7340, "lon": 44.7735, "type": "break"},
        {"lat": 41.7510, "lon": 44.7765, "type": "through"},
        {"lat": 41.7205, "lon": 44.7820, "type": "break"},
    ]
    _, naive_coords, naive_mans, _ = route_and_decode(georgia_url, raw_tbilisi_pts, "naive_default")
    naive_audit = audit_route_edges(georgia_url, naive_coords, naive_mans, "road")

    _, strict_coords, strict_mans, _ = route_and_decode(georgia_url, raw_tbilisi_pts, "city")
    strict_audit = audit_route_edges(georgia_url, strict_coords, strict_mans, "city")

    probes["h2_tbilisi_trunk_corridor"] = {
        "naive_problematic_pct": naive_audit["total_problematic_pct"],
        "naive_hard_hazard_pct": naive_audit["hard_hazard_pct"],
        "naive_hazards_km": {k: v for k, v in naive_audit["hazard_breakdown_km"].items() if v > 0},
        "strict_city_problematic_pct": strict_audit["total_problematic_pct"],
        "strict_city_hard_hazard_pct": strict_audit["hard_hazard_pct"],
        "strict_city_hazards_km": {k: v for k, v in strict_audit["hazard_breakdown_km"].items() if v > 0},
    }

    # H3-Fix: Berlin inside->outside Brandenburg with search_cutoff=500 vs default (35 km)
    try:
        r_def = post_valhalla(
            berlin_url,
            "route",
            {
                "locations": [{"lat": 52.5200, "lon": 13.4050}, {"lat": 52.7500, "lon": 13.8500}],
                "costing": "bicycle",
                "costing_options": {"bicycle": PROFILES["city"]},
            },
        )
        h3_default_status = f"silently_snapped_to_border_{r_def['trip']['summary']['length']:.2f}km"
    except Exception as e:
        h3_default_status = f"error:{e}"

    try:
        r_cut = post_valhalla(
            berlin_url,
            "route",
            {
                "locations": [
                    {"lat": 52.5200, "lon": 13.4050, "search_cutoff": 500},
                    {"lat": 52.7500, "lon": 13.8500, "search_cutoff": 500},
                ],
                "costing": "bicycle",
                "costing_options": {"bicycle": PROFILES["city"]},
            },
        )
        h3_cutoff_status = f"routed_{r_cut['trip']['summary']['length']:.2f}km"
    except Exception as e:
        h3_cutoff_status = f"clean_error:{str(e)[:120]}"

    probes["h3_boundary_search_cutoff"] = {
        "without_search_cutoff": h3_default_status,
        "with_search_cutoff_500m": h3_cutoff_status,
    }
    return probes


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--berlin-url", required=True)
    parser.add_argument("--georgia-url", required=True)
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--preview-json", required=True)
    args = parser.parse_args()

    out_dir = Path(args.out_dir)
    routes_dir = out_dir / "routes"
    routes_dir.mkdir(parents=True, exist_ok=True)

    previews: List[Dict[str, Any]] = []
    all_results = []
    all_results.extend(run_region_suite("berlin", args.berlin_url, routes_dir, previews))
    all_results.extend(run_region_suite("georgia", args.georgia_url, routes_dir, previews))
    adversarial = run_adversarial_probes(args.berlin_url, args.georgia_url)

    passed = sum(1 for r in all_results if r["audit_strict"]["passes_20pct_kill_criterion"])
    summary = {
        "generated_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "total_routes": len(all_results),
        "routes_passing_20pct_kill_criterion": passed,
        "all_gpx_valid": all(r["gpx"]["valid_xml"] for r in all_results),
        "avg_strict_hard_hazard_pct": round(
            sum(r["audit_strict"]["hard_hazard_pct"] for r in all_results) / len(all_results), 2
        ),
        "avg_strict_road_attr_problematic_pct": round(
            sum(r["audit_strict"]["road_attr_problematic_pct"] for r in all_results) / len(all_results), 2
        ),
        "avg_strict_backtrack_pct": round(
            sum(r["audit_strict"]["backtrack_pct"] for r in all_results) / len(all_results), 2
        ),
        "avg_strict_problematic_pct": round(
            sum(r["audit_strict"]["total_problematic_pct"] for r in all_results) / len(all_results), 2
        ),
        "avg_naive_problematic_pct": round(
            sum(r["audit_naive_control"]["total_problematic_pct"] for r in all_results) / len(all_results), 2
        ),
        "adversarial_probes": adversarial,
        "routes": all_results,
    }

    with open(out_dir / "audit_report.json", "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2)

    with open(args.preview_json, "w", encoding="utf-8") as f:
        json.dump(previews, f)

    print(
        f"Generated {len(all_results)} GPX routes ({passed}/{len(all_results)} pass <=20% kill criterion). "
        f"Avg hard hazard: {summary['avg_strict_hard_hazard_pct']}%, "
        f"Avg road-attr prob: {summary['avg_strict_road_attr_problematic_pct']}%, "
        f"Avg backtrack: {summary['avg_strict_backtrack_pct']}%, "
        f"Avg total problematic (strict vs naive): {summary['avg_strict_problematic_pct']}% vs {summary['avg_naive_problematic_pct']}%."
    )
    for r in all_results:
        s = r["audit_strict"]
        n = r["audit_naive_control"]
        flag = "PASS" if s["passes_20pct_kill_criterion"] else "FAIL"
        print(
            f"  [{flag}] {r['id']:31s} | {r['distance_km']:5.2f} km | +{r['new_unexplored_hexes_res10']:3d} H3 | "
            f"hard={s['hard_hazard_pct']:4.1f}% road={s['road_attr_problematic_pct']:4.1f}% "
            f"btrk={s['backtrack_pct']:4.1f}% tot={s['total_problematic_pct']:4.1f}% (naive={n['total_problematic_pct']:4.1f}%) | "
            f"infra={s['cycle_friendly_infra_pct']:4.1f}% | ut={s['uturn_maneuver_count']}"
        )


if __name__ == "__main__":
    main()
