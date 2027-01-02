from __future__ import annotations

import json
import math
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

_PIPELINE_ROOT = str(Path(__file__).resolve().parents[1])
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.epoch import (
    BBox,
    DEFAULT_GRAPH_LUA_PATH,
    EpochConfig,
    EpochConfigError,
    MAX_HEX_DENOMINATOR_VERSION,
    compute_graph_epoch_id,
    generate_valhalla_config,
    parse_hex_denominator_version,
    validate_hex_denominator_version_int,
)


class TestBBoxValidation(unittest.TestCase):
    def test_valid_bbox_parses_and_serializes(self) -> None:
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        self.assertEqual(bbox.as_dict(), {
            "min_lon": 13.0,
            "min_lat": 52.25,
            "max_lon": 13.75,
            "max_lat": 52.5,
        })

    def test_rejects_inverted_empty_or_out_of_range_bbox(self) -> None:
        invalid_cases = [
            (13.0, 52.5, 13.75, 52.25),
            (13.0, 52.5, 13.75, 52.5),
            (13.75, 52.25, 13.0, 52.5),
            (13.0, 52.25, 13.0, 52.5),
            (-181.0, 10.0, 10.0, 20.0),
            (10.0, 10.0, 181.0, 20.0),
            (10.0, -91.0, 20.0, 20.0),
            (10.0, 10.0, 20.0, 91.0),
            (math.nan, 10.0, 20.0, 20.0),
            (10.0, math.inf, 20.0, 20.0),
        ]
        for coords in invalid_cases:
            with self.subTest(coords=coords):
                with self.assertRaises(EpochConfigError):
                    BBox.from_values(*coords)

    def test_rejects_boolean_bbox_coordinates(self) -> None:
        with self.assertRaises(EpochConfigError):
            BBox.from_values(False, 0.0, True, 1.0)  # type: ignore[arg-type]


class TestEpochAndValhallaConfig(unittest.TestCase):
    def test_canonical_graph_lua_implements_valhalla_lua_contract(self) -> None:
        self.assertTrue(DEFAULT_GRAPH_LUA_PATH.is_file())
        lua_text = DEFAULT_GRAPH_LUA_PATH.read_text(encoding="utf-8")
        for symbol in (
            "function ways_proc",
            "function nodes_proc",
            "function rels_proc",
            "function rel_members_proc",
            "motorway",
            "trunk",
            "cycleway",
            "sac_scale",
        ):
            self.assertIn(symbol, lua_text)

        lua_bin = shutil.which("luajit") or shutil.which("lua5.3") or shutil.which("lua")
        if not lua_bin:
            return

        probe_script = f"""
dofile({json.dumps(str(DEFAULT_GRAPH_LUA_PATH))})

local f1, kv1, p1, r1 = ways_proc({{highway="cycleway"}}, 1)
assert(f1 == 0 and kv1.bike_forward == "true" and kv1.bike_backward == "true" and kv1.auto_forward == "false" and p1 == 0 and r1 == 0)

local f2, _ = ways_proc({{highway="motorway"}}, 1)
assert(f2 == 1)

local f3, _ = ways_proc({{highway="trunk"}}, 1)
assert(f3 == 1)

local f4, kv4 = ways_proc({{highway="trunk", cycleway="track"}}, 2)
assert(f4 == 0 and kv4.bike_forward == "true" and tonumber(kv4.cycle_lane_right) == 3 and tonumber(kv4.cycle_lane_left) == 3)

local f4b, kv4b = ways_proc({{highway="secondary", ["cycleway:right"]="lane"}}, 2)
assert(f4b == 0 and tonumber(kv4b.cycle_lane_right) == 2 and tonumber(kv4b.cycle_lane_left or 0) == 0)

local f5, _ = ways_proc({{highway="steps"}}, 1)
assert(f5 == 1)

local f6, _ = ways_proc({{highway="path", sac_scale="alpine_hiking"}}, 2)
assert(f6 == 1)

local f7, kv7 = ways_proc({{highway="primary", maxspeed="70"}}, 2)
assert(f7 == 0 and tonumber(kv7.cycle_lane_right) == 0 and tonumber(kv7.cycle_lane_left) == 0 and kv7.shoulder_right == "false" and tonumber(kv7.max_speed) == 70)

local f8, kv8 = ways_proc({{highway="residential", junction="roundabout"}}, 2)
assert(f8 == 0 and kv8.bike_forward == "true" and kv8.bike_backward == "false" and kv8.roundabout == "true")

local f8b, kv8b = ways_proc({{highway="residential", junction="roundabout", oneway="-1"}}, 3)
assert(f8b == 0 and kv8b.bike_forward == "false" and kv8b.bike_backward == "true" and kv8b.roundabout == "true")

local f9, kv9 = ways_proc({{highway="residential", oneway="yes", ["oneway:bicycle"]="no"}}, 3)
assert(f9 == 0 and kv9.bike_forward == "true" and kv9.bike_backward == "true")

local f10, kv10 = ways_proc({{highway="cycleway", ["oneway:bicycle"]="yes"}}, 2)
assert(f10 == 0 and kv10.bike_forward == "true" and kv10.bike_backward == "false")

local f11, kv11 = ways_proc({{highway="cycleway", ["oneway:bicycle"]="-1"}}, 2)
assert(f11 == 0 and kv11.bike_forward == "false" and kv11.bike_backward == "true" and kv11.oneway == "false" and kv11.oneway_reverse == "true")

local f12, kv12 = ways_proc({{highway="track", oneway="yes", ["mtb:scale"]="1"}}, 3)
assert(f12 == 0 and kv12.bike_forward == "true" and kv12.bike_backward == "false" and kv12.oneway == "true" and kv12.oneway_reverse == "false")

local f13, _ = ways_proc({{highway="residential", vehicle="no"}}, 2)
assert(f13 == 1)

local f14, kv14 = ways_proc({{highway="residential", vehicle="no", bicycle="yes"}}, 3)
assert(f14 == 0 and kv14.bike_forward == "true" and kv14.bike_backward == "true")

local f15, kv15 = ways_proc({{highway="residential", ["bicycle:forward"]="no"}}, 2)
assert(f15 == 0 and kv15.bike_forward == "false" and kv15.bike_backward == "true")

local f16, kv16 = ways_proc({{highway="residential", ["bicycle:backward"]="no"}}, 2)
assert(f16 == 0 and kv16.bike_forward == "true" and kv16.bike_backward == "false")

local nf1, nkv1 = nodes_proc({{barrier="wall"}}, 1)
assert(nf1 == 0 and nkv1.access_mask ~= nil)

local rf1, rkv1 = rels_proc({{type="route", route="bicycle", network="ncn"}}, 3)
assert(rf1 == 0 and rkv1.bike_network_mask == 1)

local rf2, rkv2 = rels_proc({{type="restriction", restriction="no_left_turn"}}, 2)
assert(rf2 == 0 and rkv2["restriction"] == 0)

local rf3, rkv3 = rels_proc({{type="restriction", restriction="no_left_turn", except="bus;bicycle"}}, 3)
assert(rf3 == 0 and rkv3["restriction"] == 0 and rkv3["restriction:bicycle"] == nil and rkv3["except"] == "bus;bicycle")
"""
        proc = subprocess.run([lua_bin, "-e", probe_script], capture_output=True, text=True, check=False)
        self.assertEqual(proc.returncode, 0, f"{lua_bin} failed:\n{proc.stdout}\n{proc.stderr}")

    def test_graph_epoch_id_is_deterministic_and_sensitive_to_graph_lua_and_params(self) -> None:
        base_cfg = EpochConfig(
            epoch_name="2026-12-01-eu-bicycle-v1",
            osm_snapshot_timestamp="2026-12-01T00:00:00Z",
            osm_snapshot_sha256="a" * 64,
            valhalla_version="3.9.3",
            valhalla_graph_schema_version="3.9",
            h3_library_version="4.5.1",
            hex_denominator_version=20261201,
        )
        with tempfile.TemporaryDirectory() as tmp:
            lua_a = Path(tmp) / "graph_a.lua"
            lua_b = Path(tmp) / "graph_b.lua"
            lua_a.write_text(DEFAULT_GRAPH_LUA_PATH.read_text(encoding="utf-8"), encoding="utf-8")
            lua_b.write_text(DEFAULT_GRAPH_LUA_PATH.read_text(encoding="utf-8") + "\n-- drift\n", encoding="utf-8")

            epoch_1, fp_1, lua_hash_1 = compute_graph_epoch_id(base_cfg, lua_a)
            epoch_2, fp_2, lua_hash_2 = compute_graph_epoch_id(base_cfg, lua_a)
            self.assertEqual(epoch_1, epoch_2)
            self.assertEqual(fp_1, fp_2)
            self.assertEqual(lua_hash_1, lua_hash_2)
            self.assertTrue(epoch_1.startswith("2026-12-01-eu-bicycle-v1-"))

            epoch_mut, fp_mut, lua_hash_mut = compute_graph_epoch_id(base_cfg, lua_b)
            self.assertNotEqual(lua_hash_1, lua_hash_mut)
            self.assertNotEqual(fp_1, fp_mut)
            self.assertNotEqual(epoch_1, epoch_mut)

            changed_osm = EpochConfig(
                epoch_name=base_cfg.epoch_name,
                osm_snapshot_timestamp="2026-12-02T00:00:00Z",
                osm_snapshot_sha256=base_cfg.osm_snapshot_sha256,
                valhalla_version=base_cfg.valhalla_version,
                valhalla_graph_schema_version=base_cfg.valhalla_graph_schema_version,
                h3_library_version=base_cfg.h3_library_version,
                hex_denominator_version=base_cfg.hex_denominator_version,
            )
            epoch_osm, _, _ = compute_graph_epoch_id(changed_osm, lua_a)
            self.assertNotEqual(epoch_1, epoch_osm)

    def test_generate_valhalla_config_enforces_bicycle_only_and_safety_guardrails(self) -> None:
        cfg = generate_valhalla_config(
            tile_dir="/data/tiles",
            tile_extract="/data/tiles.tar",
            graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
        )
        mjolnir = cfg["mjolnir"]
        self.assertTrue(mjolnir["include_bicycle"])
        self.assertFalse(mjolnir["include_driving"])
        self.assertFalse(mjolnir["include_pedestrian"])
        self.assertFalse(mjolnir["include_driveways"])
        self.assertFalse(mjolnir["shortcuts"])
        self.assertFalse(mjolnir["use_lru_mem_cache"])
        self.assertEqual(mjolnir["admin"], "")
        self.assertEqual(mjolnir["timezone"], "")
        self.assertEqual(mjolnir["landmarks"], "")
        self.assertEqual(cfg["traverse"]["search_cutoff_m"], 500)
        self.assertEqual(cfg["traverse"]["steps_factor"], 50.0)
        self.assertIn("city", cfg["traverse"]["costing_profiles"])
        self.assertIn("road", cfg["traverse"]["costing_profiles"])
        self.assertIn("gravel", cfg["traverse"]["costing_profiles"])
        self.assertEqual(len(cfg["traverse"]["graph_lua_sha256"]), 64)

        example_path = DEFAULT_GRAPH_LUA_PATH.parent / "epoch_config.example.json"
        loaded = EpochConfig.from_json_file(example_path)
        self.assertEqual(loaded.valhalla_graph_schema_version, "3.9")
        self.assertEqual(loaded.hex_denominator_version, 20261201)
        self.assertIs(type(loaded.hex_denominator_version), int)
        self.assertEqual(json.loads(example_path.read_text(encoding="utf-8"))["epoch_name"], loaded.epoch_name)

        bad_abi_raw = json.loads(example_path.read_text(encoding="utf-8"))
        bad_abi_raw["min_compatible_abi_version"] = True
        with self.assertRaises(EpochConfigError):
            EpochConfig.from_dict(bad_abi_raw)


class TestHexDenominatorVersion(unittest.TestCase):
    def test_accepts_canonical_yyyymmdd_and_yyyymmddnn_integers(self) -> None:
        for val in (20240229, 20261201, 20270102, 2027010201, 2027010299, 19700101):
            with self.subTest(val=val):
                self.assertEqual(validate_hex_denominator_version_int(val), val)
                self.assertEqual(parse_hex_denominator_version(val), val)

    def test_normalizes_legacy_date_strings_to_canonical_int(self) -> None:
        cases = [
            ("2026.12.01", 20261201),
            ("2026-12-01", 20261201),
            ("2024.02.29", 20240229),
            ("2027.01.02.01", 2027010201),
            ("2027-01-02-01", 2027010201),
        ]
        for raw, expected in cases:
            with self.subTest(raw=raw):
                parsed = parse_hex_denominator_version(raw)
                self.assertEqual(parsed, expected)
                self.assertIs(type(parsed), int)

    def test_rejects_out_of_range_invalid_dates_and_bad_types(self) -> None:
        invalid_values: list[object] = [
            -20261201,
            0,
            1,
            2,
            1234567,
            202612010,
            MAX_HEX_DENOMINATOR_VERSION + 1,
            19691231,
            20260010,
            20261301,
            20260229,
            20260230,
            20260431,
            2026023001,
            True,
            False,
            20261201.0,
            None,
            [],
            {},
            "",
            "1",
            "20261201",
            "2026.02.29",
            "2026.02.30",
            "2026.13.01",
            "2026.12-01",
            "2026.12.01\n",
            " 2026.12.01 ",
            "2026.12.01.1",
            "٢٠٢٦.١٢.٠١",
            "２０２６.１２.０１",
            "not-a-date",
        ]
        for bad in invalid_values:
            with self.subTest(bad=bad):
                with self.assertRaises(EpochConfigError):
                    parse_hex_denominator_version(bad)

    def test_epoch_config_dataclass_enforces_int_and_from_dict_accepts_legacy_string(self) -> None:
        raw = json.loads((DEFAULT_GRAPH_LUA_PATH.parent / "epoch_config.example.json").read_text(encoding="utf-8"))
        self.assertIs(type(raw["hex_denominator_version"]), int)
        self.assertEqual(raw["hex_denominator_version"], 20261201)

        legacy_raw = dict(raw, hex_denominator_version="2026.12.01")
        loaded = EpochConfig.from_dict(legacy_raw)
        self.assertEqual(loaded.hex_denominator_version, 20261201)
        self.assertIs(type(loaded.hex_denominator_version), int)

        with self.assertRaises(EpochConfigError):
            EpochConfig(
                epoch_name="2026-12-01-eu-bicycle-v1",
                osm_snapshot_timestamp="2026-12-01T00:00:00Z",
                osm_snapshot_sha256="a" * 64,
                valhalla_version="3.9.3",
                valhalla_graph_schema_version="3.9",
                h3_library_version="4.5.1",
                hex_denominator_version="2026.12.01",  # type: ignore[arg-type]
            )


if __name__ == "__main__":
    unittest.main()
