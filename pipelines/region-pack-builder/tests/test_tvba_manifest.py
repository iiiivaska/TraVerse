import importlib.util
import tempfile
import unittest
from dataclasses import replace
from pathlib import Path

from region_pack_builder.catalog import build_catalog_entries_with_dirs
from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, EpochConfig, sha256_file
from region_pack_builder.hex_index import HexRecord, make_synthetic_h3_res10_index
from region_pack_builder.manifest import ManifestError, validate_region_pack, write_manifest_json
from region_pack_builder.pipeline import build_region_pack
from region_pack_builder.routing_tar import tile_for_lat_lon


class TVBAManifestTest(unittest.TestCase):
    @unittest.skipUnless(importlib.util.find_spec("osmium"), "requires osmium")
    def test_equal_tiles_do_not_transfer_access_between_snapshots(self):
        import osmium

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            tiles = root / "tiles"
            tile = tiles / tile_for_lat_lon(52.4, 13.4, 2).rel_path
            tile.parent.mkdir(parents=True)
            tile.write_bytes(b"TVTILEv1:identical synthetic tile")
            cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)

            def build(name, source, config):
                pack = root / name
                build_region_pack(
                    pack_id="eu-de-test", pack_version="1", bbox=BBox.from_values(13, 52, 14, 53),
                    output_dir=pack, epoch_config=config, tiles_dir=tiles, synthetic_basemap=True,
                    hex_records=[HexRecord(make_synthetic_h3_res10_index(base_cell=3, seq=1), 35, 1, 3)],
                    bicycle_source_pbf=source,
                )
                return pack

            entries = []
            for name in ("clean", "wet"):
                osm = root / (name + ".osm")
                condition = '<tag k="access:conditional" v="no @ (wet)"/>' if name == "wet" else ""
                osm.write_text(
                    '<osm version="0.6"><node id="1" lat="52.4" lon="13.4"/>'
                    '<node id="2" lat="52.4" lon="13.41"/><way id="3"><nd ref="1"/><nd ref="2"/>'
                    '<tag k="highway" v="residential"/><tag k="surface" v="asphalt"/>'
                    + condition + '</way></osm>', encoding="utf-8",
                )
                pbf = root / (name + ".osm.pbf")
                with osmium.SimpleWriter(str(pbf)) as writer:
                    for record in osmium.FileProcessor(str(osm)):
                        writer.add(record)
                config = replace(cfg, osm_snapshot_sha256=sha256_file(pbf))
                pack = build(name, pbf, config)
                (entry, _, manifest), = build_catalog_entries_with_dirs(pack)
                self.assertEqual(entry["manifest_sha256"], sha256_file(pack / "manifest.json"))
                self.assertEqual(manifest["artifacts"]["routing_tvba"]["sha256"], sha256_file(pack / "routing.tar.tvba"))
                entries.append((entry, manifest))
                if name == "clean":
                    clean_config = config

            (old, clean), (new, wet) = entries
            self.assertEqual(clean["artifacts"]["routing_tar"], wet["artifacts"]["routing_tar"])
            self.assertNotEqual(clean["epoch_fingerprint_sha256"], wet["epoch_fingerprint_sha256"])
            self.assertNotEqual(clean["artifacts"]["routing_tvba"]["sha256"], wet["artifacts"]["routing_tvba"]["sha256"])
            self.assertNotEqual(old["manifest_sha256"], new["manifest_sha256"])
            with self.assertRaisesRegex(ValueError, "snapshot"):
                build("wrong-source", pbf, clean_config)
            index = pack / "routing.tar.tvba"
            index.write_bytes((root / "clean" / index.name).read_bytes())
            with self.assertRaises(ManifestError):
                validate_region_pack(pack)
            swapped = dict(wet, artifacts=dict(wet["artifacts"], routing_tvba=clean["artifacts"]["routing_tvba"]))
            write_manifest_json(swapped, pack / "manifest.json")
            with self.assertRaisesRegex(ManifestError, "epoch mismatch"):
                validate_region_pack(pack)
            write_manifest_json(wet, pack / "manifest.json")
            index.unlink()
            with self.assertRaises(ManifestError):
                validate_region_pack(pack)
            legacy = build("legacy", None, clean_config)
            (legacy / index.name).write_bytes((root / "clean" / index.name).read_bytes())
            self.assertNotIn("routing_tvba", validate_region_pack(legacy)["manifest"]["artifacts"])
