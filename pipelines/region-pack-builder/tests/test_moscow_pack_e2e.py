import gzip
import json
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path

from test_offline_routing_core_compat import _build_routing_core_shared_lib

PIPELINE = Path(__file__).resolve().parents[1]
ROOT = PIPELINE.parents[1]
SCRIPT = ROOT / "scripts/build-moscow-region-pack.py"


def varints(data):
    value = shift = 0
    for byte in data:
        value |= (byte & 127) << shift
        if byte < 128:
            yield value
            value = shift = 0
        else:
            shift += 7


class MoscowInputTest(unittest.TestCase):
    def test_owned_tiles_include_interior_and_exclude_upper_boundaries(self):
        from region_pack_builder.routing_tar import owned_l2_tiles_for_bbox

        self.assertEqual(
            owned_l2_tiles_for_bbox((-180, -90, -179.25, -89.25)),
            [0, 1, 2, 1440, 1441, 1442, 2880, 2881, 2882],
        )

    def test_full_moscow_config_owns_all_six_l2_tiles(self):
        from region_pack_builder.routing_tar import owned_l2_tiles_for_bbox

        cfg = json.loads((PIPELINE / "config/moscow.json").read_text(encoding="utf-8"))
        self.assertEqual(cfg["pack_id"], "ru-mow-moscow")
        self.assertEqual(cfg["display_name"], "Москва")
        self.assertEqual(cfg["bbox"], [37.32, 55.57, 37.88, 55.92])
        self.assertEqual(
            owned_l2_tiles_for_bbox(cfg["bbox"]),
            [838949, 838950, 838951, 840389, 840390, 840391],
        )
        # Tight MKAD max_lon=37.85 excludes eastern L2 centers at 37.875 deg.
        self.assertEqual(
            owned_l2_tiles_for_bbox([37.36, 55.57, 37.85, 55.91]),
            [838949, 838950, 840389, 840390],
        )

    def test_offline_fixture_supports_explicit_config_and_rejects_moscow_full(self):
        with tempfile.TemporaryDirectory() as tmp:
            out_ok = Path(tmp) / "center"
            res_ok = subprocess.run(
                [
                    sys.executable,
                    SCRIPT,
                    "--config",
                    PIPELINE / "config/moscow-center.json",
                    "--offline-fixture",
                    "--output-dir",
                    out_ok,
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(res_ok.returncode, 0, res_ok.stderr)
            self.assertEqual(
                json.loads((out_ok / "manifest.json").read_text(encoding="utf-8"))["pack_id"],
                "ru-mow-moscow-center",
            )

            res_bad = subprocess.run(
                [
                    sys.executable,
                    SCRIPT,
                    "--config",
                    PIPELINE / "config/moscow.json",
                    "--offline-fixture",
                    "--output-dir",
                    Path(tmp) / "full",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res_bad.returncode, 0)
            self.assertIn("fixture SHA-256", res_bad.stderr)

    def test_srtm_repairs_voids_and_clamps_coordinates(self):
        from region_pack_builder.hex_index import sample_srtm_elevation

        grid = struct.pack(">9h", 142, *([-32768] * 7), 10000)
        self.assertEqual(sample_srtm_elevation(grid, 3, 55.5, 37.5), 142)
        self.assertEqual(sample_srtm_elevation(grid, 3, 54, 39), 142)
        empty = struct.pack(">9h", *([-32768] * 9))
        self.assertEqual(sample_srtm_elevation(empty, 3, 56, 37), 0)


class MoscowPackTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.work = Path(tmp.name)
        cls.pack = cls.work / "pack"
        subprocess.run(
            [sys.executable, SCRIPT, "--offline-fixture", "--output-dir", cls.pack],
            check=True,
        )

    def test_validate_fixture_and_routing_members(self):
        subprocess.run(
            [sys.executable, PIPELINE / "cli.py", "validate", "--pack-dir", self.pack],
            check=True,
        )
        manifest = json.loads((self.pack / "manifest.json").read_text())
        self.assertEqual(manifest["pack_id"], "ru-mow-moscow-center")
        self.assertEqual(manifest["owned_l2_tile_ids"], [838950, 840390])
        with tarfile.open(self.pack / "routing.tar") as archive:
            members = archive.getmembers()
            self.assertEqual(len(members), 4)
            self.assertEqual(archive.getnames(), sorted(archive.getnames()))
            for member in members:
                self.assertRegex(member.name, r"^[012]/(?:\d{3}/){1,2}\d{3}\.gph$")
                self.assertTrue(member.isfile())
                self.assertEqual((member.uid, member.gid, member.mtime), (0, 0, 0))

    def test_kremlin_xyz_tiles_contain_vector_layers(self):
        data = (self.pack / "basemap.pmtiles").read_bytes()
        header = struct.unpack_from("<7sB11Q6B4iB2i", data)
        self.assertEqual(header[:2], (b"PMTiles", 3))
        self.assertEqual(header[14:19], (2, 2, 1, 0, 14))
        directory = iter(
            varints(gzip.decompress(data[header[2] : header[2] + header[3]]))
        )
        count = next(directory)
        ids = []
        tile_id = 0
        for _ in range(count):
            tile_id += next(directory)
            ids.append(tile_id)
        runs = [next(directory) for _ in ids]
        sizes = [next(directory) for _ in ids]
        pos = 0
        found = set()
        # Independent Hilbert IDs for XYZ 12/2476/1280, 13/4952/2561 and 14/9904/5122.
        targets = {19774383, 79097536, 316390145}
        for start, run, size, offset in zip(ids, runs, sizes, directory):
            if offset:
                pos = offset - 1
            hits = targets.intersection(range(start, start + run))
            if hits:
                tile = gzip.decompress(data[header[8] + pos : header[8] + pos + size])
                self.assertEqual(tile[:1], b"\x1a")
                self.assertIn(b"transportation", tile)
                if 316390145 in hits:
                    self.assertIn(b"building", tile)
                found.update(hits)
            pos += size
        self.assertEqual(found, targets)

    @unittest.skipUnless(
        shutil.which("cmake") and shutil.which("c++"), "CMake/C++ toolchain unavailable"
    )
    def test_cpp_assemble_open_route(self):
        library = _build_routing_core_shared_lib(self.work / "native")
        smoke = self.work / "route-smoke"
        subprocess.run(
            [
                "c++",
                "-std=c++20",
                "-I",
                ROOT / "packages/offline-routing-core/include",
                PIPELINE / "tests/moscow_route_smoke.cpp",
                library,
                f"-Wl,-rpath,{library.parent}",
                "-o",
                smoke,
            ],
            check=True,
        )
        epoch = json.loads((self.pack / "manifest.json").read_text())["graph_epoch_id"]
        subprocess.run(
            [smoke, self.pack / "routing.tar", epoch, self.work / "runtime"], check=True
        )


class MoscowRoadExtractTest(unittest.TestCase):
    def test_parking_gate_retains_gate_type_and_access(self):
        try:
            from region_pack_builder.moscow_live import clip_roads
            import osmium
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live OSM input dependencies unavailable ({exc.name})")
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "entrance.osm"
            dest = Path(tmp) / "roads.osm.pbf"
            source.write_text("""<osm version="0.6">
              <node id="1" lat="55.73" lon="37.64">
                <tag k="barrier" v="gate"/><tag k="amenity" v="parking"/><tag k="access" v="customers"/>
              </node>
              <node id="2" lat="55.731" lon="37.641"><tag k="amenity" v="parking"/></node>
              <way id="1"><nd ref="1"/><nd ref="2"/><tag k="highway" v="service"/></way>
            </osm>""")
            clip_roads(source, [37.52, 55.70, 37.68, 55.79], dest)
            nodes = {
                n.id: dict(n.tags) for n in osmium.FileProcessor(dest) if n.is_node()
            }
            self.assertEqual(nodes[1], {"barrier": "gate", "access": "customers"})
            self.assertEqual(nodes[2], {"amenity": "parking"})
