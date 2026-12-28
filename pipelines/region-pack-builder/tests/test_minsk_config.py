from __future__ import annotations

import json
import math
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

_PIPELINE_ROOT = Path(__file__).resolve().parents[1]
_REPO_ROOT = _PIPELINE_ROOT.parents[1]
if str(_PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_ROOT))

from region_pack_builder.catalog import default_display_name, validate_strict_pack_id
from region_pack_builder.dem import (
    osm_source_cache_path,
    resolve_dem_sources,
    skadi_tile_name,
    srtm_tiles_for_bbox,
)
from region_pack_builder.epoch import BBox
from region_pack_builder.routing_tar import (
    TILE_COLS,
    TILE_SIZES_DEG,
    CanonicalTile,
    owned_l2_tiles_for_bbox,
)


def _load_yaml(path: Path) -> Any:
    try:
        import yaml  # type: ignore[import-untyped]

        with path.open("r", encoding="utf-8") as fh:
            return yaml.safe_load(fh)
    except ModuleNotFoundError:
        ruby = shutil.which("ruby")
        if not ruby:
            raise unittest.SkipTest("Neither PyYAML nor ruby available to parse YAML")
        proc = subprocess.run(
            [
                ruby,
                "-ryaml",
                "-rjson",
                "-e",
                "puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [], aliases: true))",
                str(path),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        return json.loads(proc.stdout)


class TestMinskConfigAndWorkflow(unittest.TestCase):
    def test_minsk_config_schema_pack_id_bbox_and_geofabrik_source(self) -> None:
        cfg_path = _PIPELINE_ROOT / "config/minsk.json"
        self.assertTrue(cfg_path.is_file())
        cfg = json.loads(cfg_path.read_text(encoding="utf-8"))

        spb_cfg = json.loads((_PIPELINE_ROOT / "config/saint-petersburg.json").read_text(encoding="utf-8"))
        self.assertTrue(set(spb_cfg.keys()).issubset(cfg.keys()))
        self.assertEqual(set(cfg.keys()) - set(spb_cfg.keys()), {"allow_sidepath_footways"})
        self.assertIs(cfg["allow_sidepath_footways"], True)

        self.assertEqual(cfg["pack_id"], "by-hm-minsk")
        self.assertEqual(validate_strict_pack_id(cfg["pack_id"]), "by-hm-minsk")
        self.assertEqual(cfg["display_name"], "Минск")
        self.assertEqual(default_display_name("by-hm-minsk"), "Минск")
        self.assertEqual(cfg["epoch_name"], "minsk")
        self.assertEqual(cfg["bbox"], [27.32, 53.80, 27.74, 53.99])

        bbox = BBox.from_values(*cfg["bbox"])
        self.assertEqual(
            bbox.as_dict(),
            {
                "min_lon": 27.32,
                "min_lat": 53.80,
                "max_lon": 27.74,
                "max_lat": 53.99,
            },
        )

        self.assertEqual(cfg["tilejson"], "https://tiles.openfreemap.org/planet")
        self.assertEqual(
            cfg["osm_source"],
            "https://download.geofabrik.de/europe/belarus-latest.osm.pbf",
        )
        self.assertEqual(
            cfg["dem_base_url"],
            "https://s3.amazonaws.com/elevation-tiles-prod/skadi",
        )

    def test_minsk_l2_tiles_owned_equals_intersecting_and_single_dem_tile(self) -> None:
        cfg = json.loads((_PIPELINE_ROOT / "config/minsk.json").read_text(encoding="utf-8"))
        west, south, east, north = cfg["bbox"]

        owned = owned_l2_tiles_for_bbox(cfg["bbox"])
        self.assertEqual(owned, [828829, 828830])

        sz = TILE_SIZES_DEG[2]
        cols = TILE_COLS[2]
        intersecting = [
            row * cols + col
            for row in range(math.floor((south + 90.0) / sz), math.ceil((north + 90.0) / sz))
            for col in range(math.floor((west + 180.0) / sz), math.ceil((east + 180.0) / sz))
        ]
        self.assertEqual(intersecting, owned)

        l1_ancestors = sorted({CanonicalTile(2, tid).ancestor(1).rel_path for tid in owned})
        l0_ancestors = sorted({CanonicalTile(2, tid).ancestor(0).rel_path for tid in owned})
        self.assertEqual(l1_ancestors, ["1/051/687.gph"])
        self.assertEqual(l0_ancestors, ["0/003/201.gph"])

        dem_tiles = [skadi_tile_name(lat, lon) for lat, lon in srtm_tiles_for_bbox(cfg["bbox"])]
        self.assertEqual(dem_tiles, ["N53E027"])
        dem_sources = resolve_dem_sources(cfg)
        self.assertEqual(
            dem_sources,
            [
                (
                    53,
                    27,
                    "https://s3.amazonaws.com/elevation-tiles-prod/skadi/N53/N53E027.hgt.gz",
                    "N53/N53E027.hgt.gz",
                )
            ],
        )

    def test_minsk_checkpoints_inside_bbox_and_osm_cache_isolated(self) -> None:
        cfg = json.loads((_PIPELINE_ROOT / "config/minsk.json").read_text(encoding="utf-8"))
        west, south, east, north = cfg["bbox"]
        checkpoints = cfg["checkpoints_lat_lon"]

        required_landmarks = {
            "nemiga",
            "drozdy",
            "minsk_sea",
            "gorky_park",
            "loshitsa_park",
            "academy_of_sciences",
            "tsnyanskoye",
            "uruchye",
            "kamennaya_gorka",
        }
        self.assertTrue(required_landmarks.issubset(checkpoints.keys()))
        for name, (lat, lon) in checkpoints.items():
            self.assertTrue(
                west < lon < east and south < lat < north,
                f"Checkpoint {name} ({lat}, {lon}) outside bbox {cfg['bbox']}",
            )

        moscow_cfg = json.loads((_PIPELINE_ROOT / "config/moscow.json").read_text(encoding="utf-8"))
        spb_cfg = json.loads((_PIPELINE_ROOT / "config/saint-petersburg.json").read_text(encoding="utf-8"))
        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp)
            p_minsk = osm_source_cache_path(cfg["osm_source"], cache)
            p_mow = osm_source_cache_path(moscow_cfg["osm_source"], cache)
            p_spb = osm_source_cache_path(spb_cfg["osm_source"], cache)
            self.assertEqual(len({p_minsk, p_mow, p_spb}), 3)
            self.assertTrue(p_minsk.name.endswith("belarus-latest.osm.pbf"))

    def test_publish_workflow_includes_minsk_config_option(self) -> None:
        wf_path = _REPO_ROOT / ".github/workflows/region-pack-publish-r2.yml"
        doc = _load_yaml(wf_path)
        on_block = doc.get("on") or doc.get(True) or doc.get("true")
        cfg_input = on_block["workflow_dispatch"]["inputs"]["config_file"]
        self.assertEqual(cfg_input["type"], "string")
        self.assertEqual(cfg_input["default"], "pipelines/region-pack-builder/config/moscow.json")
        for rel in (
            "pipelines/region-pack-builder/config/minsk.json",
            "pipelines/region-pack-builder/config/moscow.json",
            "pipelines/region-pack-builder/config/saint-petersburg.json",
        ):
            self.assertTrue((_REPO_ROOT / rel).is_file())

    def test_clip_roads_sidepath_footways_opt_in_and_safety_exclusions(self) -> None:
        try:
            import osmium
            from region_pack_builder.moscow_live import clip_roads
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live OSM input dependencies unavailable ({exc.name})")

        osm_xml = """<osm version="0.6">
          <node id="1" lat="53.905" lon="27.554"/>
          <node id="2" lat="53.906" lon="27.555"/>
          <way id="10"><nd ref="1"/><nd ref="2"/><tag k="highway" v="footway"/><tag k="footway" v="sidewalk"/></way>
          <way id="11"><nd ref="1"/><nd ref="2"/><tag k="highway" v="footway"/><tag k="footway" v="crossing"/></way>
          <way id="12"><nd ref="1"/><nd ref="2"/><tag k="highway" v="pedestrian"/></way>
          <way id="13"><nd ref="1"/><nd ref="2"/><tag k="highway" v="footway"/><tag k="bicycle" v="no"/></way>
          <way id="14"><nd ref="1"/><nd ref="2"/><tag k="highway" v="footway"/><tag k="access" v="private"/></way>
          <way id="15"><nd ref="1"/><nd ref="2"/><tag k="highway" v="footway"/><tag k="indoor" v="yes"/></way>
          <way id="16"><nd ref="1"/><nd ref="2"/><tag k="highway" v="steps"/></way>
        </osm>"""
        bbox = [27.32, 53.80, 27.74, 53.99]
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "minsk.osm"
            src.write_text(osm_xml, encoding="utf-8")

            # Default (opt-in disabled): footways remain untagged.
            dir_default = Path(tmp) / "default"
            dir_default.mkdir()
            dest_default = dir_default / "roads.osm.pbf"
            clip_roads(src, bbox, dest_default)
            ways_default = {w.id: dict(w.tags) for w in osmium.FileProcessor(dest_default) if w.is_way()}
            self.assertNotIn("bicycle", ways_default[10])
            self.assertNotIn("bicycle", ways_default[11])
            self.assertNotIn("bicycle", ways_default[12])

            # Enabled (Belarus sidepath footways): promotes public outdoor footways/pedestrian only.
            dir_enabled = Path(tmp) / "enabled"
            dir_enabled.mkdir()
            dest_enabled = dir_enabled / "roads.osm.pbf"
            clip_roads(src, bbox, dest_enabled, allow_sidepath_footways=True)
            ways_enabled = {w.id: dict(w.tags) for w in osmium.FileProcessor(dest_enabled) if w.is_way()}
            self.assertEqual(ways_enabled[10].get("bicycle"), "yes")
            self.assertEqual(ways_enabled[11].get("bicycle"), "yes")
            self.assertEqual(ways_enabled[12].get("bicycle"), "yes")
            self.assertEqual(ways_enabled[13].get("bicycle"), "no")
            self.assertNotIn("bicycle", ways_enabled[14])
            self.assertNotIn("bicycle", ways_enabled[15])
            self.assertNotIn("bicycle", ways_enabled[16])


if __name__ == "__main__":
    unittest.main()
