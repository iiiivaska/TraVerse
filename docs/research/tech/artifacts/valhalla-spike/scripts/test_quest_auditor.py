#!/usr/bin/env python3
"""
Regression unit tests for the Valhalla spike Quest safety auditor & locate pre-filter.
Covers all 3 P1 edge-cases:
  1. Vehicular road `speed_limit` / `lane_count` vs bicycle costing `edge.speed`.
  2. Real Valhalla 3.5.1 `locate` (`DirectedEdge::json()`) `edge.sac_scale` string enum & `deadend`.
  3. Dead-end bidirectional backtracking distance counted inside `total_problematic_pct` & <=20% kill gate.
"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import generate_and_audit_quests as gq


class QuestSafetyAuditorRegressionTests(unittest.TestCase):
    def test_locate_rejects_string_sac_scale_and_deadend_on_real_valhalla_schema(self):
        # Exact Valhalla 3.5.1 DirectedEdge::json() layout: sac_scale is a string directly on `edge`
        hiking_edge = {
            "edge": {
                "classification": {
                    "classification": "service_other",
                    "use": "path",
                    "surface": "dirt",
                },
                "sac_scale": "demanding_mountain_hiking",
                "deadend": False,
                "not_thru": False,
                "destination_only": False,
                "cycle_lane": "none",
                "lane_count": 1,
            }
        }
        self.assertFalse(gq.is_safe_locate_edge(hiking_edge, "gravel"))
        self.assertFalse(gq.is_safe_locate_edge(hiking_edge, "city"))

        deadend_edge = {
            "edge": {
                "classification": {
                    "classification": "residential",
                    "use": "road",
                    "surface": "paved_smooth",
                },
                "sac_scale": "none",
                "deadend": True,
                "not_thru": False,
                "destination_only": False,
                "cycle_lane": "none",
                "lane_count": 1,
            }
        }
        self.assertFalse(gq.is_safe_locate_edge(deadend_edge, "city"))

        safe_edge = {
            "edge": {
                "classification": {
                    "classification": "residential",
                    "use": "road",
                    "surface": "paved_smooth",
                },
                "sac_scale": "none",
                "deadend": False,
                "not_thru": False,
                "destination_only": False,
                "cycle_lane": "dedicated",
                "lane_count": 2,
            }
        }
        self.assertTrue(gq.is_safe_locate_edge(safe_edge, "city"))
        self.assertTrue(gq.is_safe_locate_edge(safe_edge, "road"))

    def test_locate_rejects_high_speed_primary_from_edge_info_speed_limit(self):
        # Exact Valhalla 3.5.1 locate schema: speed_limit lives in edge_info, not edge.speeds
        fast_two_lane_primary = {
            "edge_info": {"speed_limit": 70, "way_id": 126880204},
            "edge": {
                "classification": {
                    "classification": "primary",
                    "use": "road",
                    "surface": "paved_smooth",
                },
                "speeds": {"default": 60, "constrained_flow": 0, "free_flow": 0},
                "sac_scale": "none",
                "deadend": False,
                "not_thru": False,
                "destination_only": False,
                "cycle_lane": "none",
                "lane_count": 2,
            },
        }
        self.assertFalse(gq.is_safe_locate_edge(fast_two_lane_primary, "city"))
        self.assertFalse(gq.is_safe_locate_edge(fast_two_lane_primary, "road"))

        # Same 2-lane primary WITH a dedicated cycle lane is safe
        protected_primary = {
            "edge_info": {"speed_limit": 70, "way_id": 126880205},
            "edge": {
                "classification": {
                    "classification": "primary",
                    "use": "road",
                    "surface": "paved_smooth",
                },
                "sac_scale": "none",
                "deadend": False,
                "not_thru": False,
                "destination_only": False,
                "cycle_lane": "dedicated",
                "lane_count": 2,
            },
        }
        self.assertTrue(gq.is_safe_locate_edge(protected_primary, "city"))

    def test_audit_uses_vehicular_speed_limit_not_bicycle_costing_speed(self):
        # Bicycle costing reports edge.speed=18 km/h, while OSM speed_limit=70 km/h on primary road!
        edges = [
            {
                "way_id": 126880204,
                "names": ["High Speed Primary"],
                "length": 3.0,
                "road_class": "primary",
                "use": "road",
                "surface": "paved_smooth",
                "cycle_lane": "none",
                "speed": 18.0,
                "speed_limit": 70.0,
                "lane_count": 2,
                "sac_scale": 0,
            },
            {
                "way_id": 999,
                "names": ["Quiet Residential"],
                "length": 7.0,
                "road_class": "residential",
                "use": "road",
                "surface": "paved_smooth",
                "cycle_lane": "none",
                "speed": 17.0,
                "speed_limit": 30.0,
                "lane_count": 1,
                "sac_scale": 0,
            },
        ]
        # Simple non-backtracking straight line (~10 km)
        coords = [(52.5000 + i * 0.0009, 13.4000) for i in range(100)]
        res = gq.evaluate_audit_edges(edges, coords, [], "city")
        self.assertAlmostEqual(res["hazard_breakdown_km"]["high_speed_primary_no_lane_km"], 3.0, places=2)
        self.assertGreaterEqual(res["total_problematic_pct"], 29.0)
        self.assertFalse(res["passes_20pct_kill_criterion"])

    def test_audit_counts_deadend_backtracking_against_20pct_kill_gate(self):
        # Clean residential loop with a long dead-end out-and-back spur (>30% bidirectional overlap)
        edges = [
            {
                "way_id": 1,
                "names": ["Park Track"],
                "length": 4.0,
                "road_class": "service_other",
                "use": "track",
                "surface": "compacted",
                "cycle_lane": "none",
                "speed": 18.0,
                "speed_limit": 0,
                "lane_count": 1,
                "sac_scale": 0,
            }
        ]
        # Out-and-back straight spur (1.0 km north, 1.0 km south along identical path -> ~100% backtrack)
        outbound = [(52.5000 + i * 0.0002, 13.4000) for i in range(46)]
        inbound = list(reversed(outbound))[1:]
        # Plus a small 1.2 km non-overlapping loop tail so total ~3.2 km, backtrack ~2.0 km (~62%)
        tail = [
            (52.5000, 13.4050),
            (52.4960, 13.4050),
            (52.4960, 13.4000),
            (52.5000, 13.4000),
        ]
        coords = outbound + inbound + tail
        res = gq.evaluate_audit_edges(edges, coords, [{"type": 12}], "gravel")
        self.assertGreater(res["backtrack_pct"], 40.0)
        self.assertGreater(res["total_problematic_pct"], 40.0)
        self.assertFalse(res["passes_20pct_kill_criterion"])

    def test_audit_does_not_double_count_hazardous_backtrack_spur(self):
        # 16.9 km clean loop with a single 2.0 km out-and-back spur on a 70 km/h primary road
        # Union problematic should be ~11.8% (PASS), NOT ~23.7% (double-counted FAIL).
        spur_out = [(52.5000 + i * 0.00045, 13.4000) for i in range(21)]  # ~1.0 km north
        spur_in = list(reversed(spur_out))[1:]  # ~1.0 km south along identical spur
        # 14.9 km clean non-backtracking square loop attached to origin
        east = [(52.5000, 13.4000 + i * 0.0025) for i in range(1, 23)]   # ~3.7 km east
        south = [(52.5000 - i * 0.0015, east[-1][1]) for i in range(1, 23)]  # ~3.7 km south
        west = [(south[-1][0], east[-1][1] - i * 0.0025) for i in range(1, 23)]  # ~3.7 km west
        north = [(south[-1][0] + i * 0.0015, 13.4000) for i in range(1, 23)]  # ~3.7 km north
        coords = spur_out + spur_in + east + south + west + north

        spur_end_idx = len(spur_out) + len(spur_in) - 1
        edges = [
            {
                "way_id": 1001,
                "begin_shape_index": 0,
                "end_shape_index": spur_end_idx,
                "names": ["Fast Primary Spur"],
                "length": 2.0,
                "road_class": "primary",
                "use": "road",
                "surface": "paved_smooth",
                "cycle_lane": "none",
                "speed": 20.0,
                "speed_limit": 70.0,
                "lane_count": 2,
                "sac_scale": 0,
            },
            {
                "way_id": 1002,
                "begin_shape_index": spur_end_idx,
                "end_shape_index": len(coords) - 1,
                "names": ["Clean Residential Loop"],
                "length": 14.9,
                "road_class": "residential",
                "use": "road",
                "surface": "paved_smooth",
                "cycle_lane": "dedicated",
                "speed": 20.0,
                "speed_limit": 30.0,
                "lane_count": 1,
                "sac_scale": 0,
            },
        ]
        res = gq.evaluate_audit_edges(edges, coords, [{"type": 12}], "city")
        # Both road-attr (~11.8%) and backtrack (~11.8%) are present, but their UNION must stay ~11.8% (< 15%), not 23.7%
        self.assertGreater(res["road_attr_problematic_pct"], 10.0)
        self.assertGreater(res["backtrack_pct"], 10.0)
        self.assertLess(res["total_problematic_pct"], 15.0)
        self.assertTrue(res["passes_20pct_kill_criterion"])

    def test_audit_route_edges_uses_response_shape_for_edge_indices(self):
        # Verify audit_route_edges decodes `ta["shape"]` (not downsampled input coords)
        # so edge `begin_shape_index`/`end_shape_index` align 1-to-1 with response geometry.
        from unittest.mock import patch

        # Encode a 4-point straight line (precision-6) using Valhalla polyline6 encoding
        def encode_poly6(pts):
            out = []
            prev_lat = prev_lon = 0
            for lat, lon in pts:
                for val in (round(lat * 1e6) - prev_lat, round(lon * 1e6) - prev_lon):
                    v = ~(val << 1) if val < 0 else (val << 1)
                    while v >= 0x20:
                        out.append(chr((0x20 | (v & 0x1F)) + 63))
                        v >>= 5
                    out.append(chr(v + 63))
                prev_lat, prev_lon = round(lat * 1e6), round(lon * 1e6)
            return "".join(out)

        # Response geometry has a 1 km out-and-back spur on indices 0..2 followed by 1 km clean leg 2..4
        resp_pts = [
            (52.5000, 13.4000),
            (52.5090, 13.4000),  # 1 km north
            (52.5000, 13.4000),  # 1 km south (backtrack!)
            (52.5000, 13.4150),  # ~1 km east
            (52.4910, 13.4150),  # 1 km south
        ]
        mock_ta = {
            "shape": encode_poly6(resp_pts),
            "edges": [
                {
                    "way_id": 1,
                    "begin_shape_index": 0,
                    "end_shape_index": 2,
                    "length": 2.0,
                    "road_class": "primary",
                    "use": "road",
                    "surface": "paved_smooth",
                    "cycle_lane": "none",
                    "speed": 20.0,
                    "speed_limit": 70.0,
                    "lane_count": 2,
                    "sac_scale": 0,
                },
                {
                    "way_id": 2,
                    "begin_shape_index": 2,
                    "end_shape_index": 4,
                    "length": 2.0,
                    "road_class": "residential",
                    "use": "road",
                    "surface": "paved_smooth",
                    "cycle_lane": "dedicated",
                    "speed": 20.0,
                    "speed_limit": 30.0,
                    "lane_count": 1,
                    "sac_scale": 0,
                },
            ],
        }
        # Pass intentionally different/shorter input coords to prove response shape is used
        coarse_input = [(52.5000, 13.4000), (52.4910, 13.4150)]
        with patch.object(gq, "post_valhalla", return_value=mock_ta) as mocked:
            res = gq.audit_route_edges("http://unused", coarse_input, [], "city")
            sent_attrs = mocked.call_args[0][2]["filters"]["attributes"]
            self.assertIn("shape", sent_attrs)
        # Spur (2 km of 4 km = 50%) is BOTH hazardous and backtracked; union must stay ~50%, not 100%
        self.assertAlmostEqual(res["total_problematic_pct"], 50.0, delta=3.0)

    def test_parallel_distinct_cycleways_15m_apart_not_flagged_as_backtrack(self):
        # 2.03 km rectangular loop along two separate parallel cycleways 15 m apart (distinct way_ids)
        # Must NOT be flagged as dead-end backtracking (0.0% backtrack, PASS).
        # At lat 52.5, 15 m east-west ~= 0.00022 deg lon
        dlon_15m = 15.0 / (111320.0 * 0.6088)
        north = [(52.5000 + i * 0.00045, 13.4000) for i in range(21)]  # ~1.0 km north (way 101)
        south = [(52.5000 + (20 - i) * 0.00045, 13.4000 + dlon_15m) for i in range(21)]  # ~1.0 km south (way 102)
        coords = north + south + [north[0]]
        n_end = len(north) - 1
        s_start = len(north)
        s_end = len(north) + len(south) - 1
        edges = [
            {
                "way_id": 101,
                "begin_shape_index": 0,
                "end_shape_index": n_end,
                "length": 1.0,
                "road_class": "service_other",
                "use": "cycleway",
                "surface": "paved_smooth",
                "cycle_lane": "separated",
                "speed": 20.0,
                "speed_limit": 0,
                "lane_count": 1,
                "sac_scale": 0,
            },
            {
                "way_id": 102,
                "begin_shape_index": s_start,
                "end_shape_index": s_end,
                "length": 1.0,
                "road_class": "service_other",
                "use": "cycleway",
                "surface": "paved_smooth",
                "cycle_lane": "separated",
                "speed": 20.0,
                "speed_limit": 0,
                "lane_count": 1,
                "sac_scale": 0,
            },
        ]
        res = gq.evaluate_audit_edges(edges, coords, [], "city")
        self.assertEqual(res["backtrack_pct"], 0.0)
        self.assertEqual(res["total_problematic_pct"], 0.0)
        self.assertTrue(res["passes_20pct_kill_criterion"])

    def test_candidate_selector_prefers_passing_route_over_lower_score_failing_route(self):
        failing = {
            "passes_20pct_kill_criterion": False,
            "hard_hazard_pct": 0.0,
            "total_problematic_pct": 21.0,
            "uturn_maneuver_count": 0,
        }
        passing = {
            "passes_20pct_kill_criterion": True,
            "hard_hazard_pct": 4.0,
            "total_problematic_pct": 15.0,
            "uturn_maneuver_count": 0,
        }
        # Even though raw weighted score(failing)=42 < score(passing)=50,
        # rank_frontier_candidate MUST strictly prefer the passing route.
        self.assertLess(gq.rank_frontier_candidate(passing), gq.rank_frontier_candidate(failing))


if __name__ == "__main__":
    unittest.main()
