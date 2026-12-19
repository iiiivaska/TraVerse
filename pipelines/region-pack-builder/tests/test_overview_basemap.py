from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

_PIPELINE_ROOT = Path(__file__).resolve().parents[1]
_REPO_ROOT = _PIPELINE_ROOT.parents[1]
if str(_PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_ROOT))

from region_pack_builder.overview_basemap import (
    MAX_OVERVIEW_PMTILES_BYTES,
    OVERVIEW_INCLUDED_LAYERS,
    OVERVIEW_TOTAL_TILES,
    OverviewBasemapError,
    verify_world_overview_pmtiles,
    write_offline_fixture_overview_pmtiles,
    zxy_to_tileid,
)

BUILDER_SCRIPT = _REPO_ROOT / "scripts/build-world-overview-pmtiles.py"


class TestWorldOverviewBasemap(unittest.TestCase):
    def test_hilbert_zxy_to_tileid_known_values(self) -> None:
        self.assertEqual(zxy_to_tileid(0, 0, 0), 0)
        self.assertEqual(zxy_to_tileid(1, 0, 0), 1)
        self.assertEqual(zxy_to_tileid(1, 0, 1), 2)
        self.assertEqual(zxy_to_tileid(1, 1, 1), 3)
        self.assertEqual(zxy_to_tileid(1, 1, 0), 4)
        self.assertEqual(zxy_to_tileid(2, 0, 0), 5)
        self.assertEqual(OVERVIEW_TOTAL_TILES, 5461)
        # All 5,461 z0..z6 addresses map bijectively onto [0, 5460]
        seen = {
            zxy_to_tileid(z, x, y)
            for z in range(7)
            for x in range(1 << z)
            for y in range(1 << z)
        }
        self.assertEqual(len(seen), OVERVIEW_TOTAL_TILES)
        self.assertEqual(min(seen), 0)
        self.assertEqual(max(seen), OVERVIEW_TOTAL_TILES - 1)

    def test_offline_fixture_cli_build_and_verify_roundtrip(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "overview.pmtiles"
            build_proc = subprocess.run(
                [sys.executable, str(BUILDER_SCRIPT), "--offline-fixture", "--output", str(out), "--json"],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(build_proc.returncode, 0, build_proc.stderr)
            payload = json.loads(build_proc.stdout)
            self.assertEqual(payload["min_zoom"], 0)
            self.assertEqual(payload["max_zoom"], 6)
            self.assertEqual(payload["num_addressed_tiles"], OVERVIEW_TOTAL_TILES)
            self.assertLessEqual(payload["size_bytes"], MAX_OVERVIEW_PMTILES_BYTES)

            verify_proc = subprocess.run(
                [sys.executable, str(BUILDER_SCRIPT), "--verify", "--output", str(out)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(verify_proc.returncode, 0, verify_proc.stderr)
            self.assertIn("PASS", verify_proc.stdout)

    def test_verifier_rejects_oversized_wrong_zoom_forbidden_layers_and_bad_attribution(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            # 1. Oversized (> 2.5 MiB)
            oversized = root / "oversized.pmtiles"
            write_offline_fixture_overview_pmtiles(
                oversized,
                extra_padding_bytes=MAX_OVERVIEW_PMTILES_BYTES + 1024,
            )
            with self.assertRaises(OverviewBasemapError):
                verify_world_overview_pmtiles(oversized)

            # 2. Wrong max zoom (z0..z5 instead of z0..z6)
            wrong_zoom = root / "wrong_zoom.pmtiles"
            write_offline_fixture_overview_pmtiles(wrong_zoom, max_zoom=5)
            with self.assertRaises(OverviewBasemapError):
                verify_world_overview_pmtiles(wrong_zoom)

            # 3. Forbidden stripped layer (poi / building)
            bad_layer = root / "bad_layer.pmtiles"
            write_offline_fixture_overview_pmtiles(
                bad_layer,
                layer_names=(*OVERVIEW_INCLUDED_LAYERS, "poi"),
            )
            with self.assertRaises(OverviewBasemapError):
                verify_world_overview_pmtiles(bad_layer)

            # 4. Missing OpenStreetMap attribution
            no_attr = root / "no_attr.pmtiles"
            write_offline_fixture_overview_pmtiles(no_attr, attribution="Custom Maps")
            with self.assertRaises(OverviewBasemapError):
                verify_world_overview_pmtiles(no_attr)

            # 5. Non-global regional bounds
            regional = root / "regional.pmtiles"
            write_offline_fixture_overview_pmtiles(regional, bounds=(29.62, 59.78, 30.63, 60.13))
            with self.assertRaises(OverviewBasemapError):
                verify_world_overview_pmtiles(regional)

            # 6. Truncated / corrupt archive rejected cleanly
            good = root / "good.pmtiles"
            write_offline_fixture_overview_pmtiles(good)
            trunc = root / "trunc.pmtiles"
            trunc.write_bytes(good.read_bytes()[:64])
            with self.assertRaises(OverviewBasemapError):
                verify_world_overview_pmtiles(trunc)

    def test_mvt_filter_strips_locale_bloat_forbidden_layers_and_compacts_tables(self) -> None:
        try:
            from mapbox_vector_tile.Mapbox import vector_tile_pb2
        except ModuleNotFoundError:
            self.skipTest("mapbox-vector-tile unavailable in stdlib environment")

        from region_pack_builder.overview_basemap import filter_mvt_tile_for_overview

        tile = vector_tile_pb2.tile()
        # Forbidden layer
        poi = tile.layers.add()
        poi.version = 2
        poi.name = "poi"
        poi.extent = 4096
        pf = poi.features.add()
        pf.type = 1
        pf.geometry.extend([9, 100, 100])

        # Place layer with 60 locale tags + disallowed town feature
        place = tile.layers.add()
        place.version = 2
        place.name = "place"
        place.extent = 4096
        place.keys.extend(["class", "rank", "name", "name:ru", "name:en"] + [f"name:l{i}" for i in range(60)])
        for val in ["city", "town", "Санкт-Петербург", "Saint Petersburg", "Unused"]:
            place.values.add().string_value = val
        place.values.add().int_value = 3  # idx 5
        place.values.add().int_value = 8  # idx 6

        f_city = place.features.add()
        f_city.type = 1
        f_city.geometry.extend([9, 200, 200])
        f_city.tags.extend([0, 0, 1, 5, 2, 2, 3, 2, 4, 3])
        for i in range(60):
            f_city.tags.extend([5 + i, 4])

        f_town = place.features.add()
        f_town.type = 1
        f_town.geometry.extend([9, 300, 300])
        f_town.tags.extend([0, 1, 1, 6, 2, 4])

        filtered_bytes = filter_mvt_tile_for_overview(tile.SerializeToString(), zoom=6)
        out_tile = vector_tile_pb2.tile.FromString(filtered_bytes)
        self.assertEqual([l.name for l in out_tile.layers], ["place"])
        out_place = out_tile.layers[0]
        self.assertEqual(len(out_place.features), 1)
        self.assertLessEqual(len(out_place.keys), 5)
        self.assertNotIn("Unused", [v.string_value for v in out_place.values if v.HasField("string_value")])
        self.assertIn("name:ru", list(out_place.keys))
        self.assertIn("name:en", list(out_place.keys))


if __name__ == "__main__":
    unittest.main()
