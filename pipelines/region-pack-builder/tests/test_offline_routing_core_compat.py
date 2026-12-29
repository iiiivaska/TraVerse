from __future__ import annotations

import ctypes
import json
import platform
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

_PIPELINE_ROOT = Path(__file__).resolve().parents[1]
_REPO_ROOT = _PIPELINE_ROOT.parents[1]
_ROUTING_CORE_DIR = _REPO_ROOT / "packages" / "offline-routing-core"
if str(_PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_ROOT))

from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, DEFAULT_GRAPH_LUA_PATH, EpochConfig
from region_pack_builder.pipeline import build_synthetic_region_pack
from region_pack_builder.routing_tar import tile_for_lat_lon

TV_ROUTE_OK = 0
TV_ROUTE_ERR_EPOCH_MISMATCH = 5


class TvRoutePackInput(ctypes.Structure):
    _fields_ = [
        ("tar_path", ctypes.c_char_p),
        ("graph_epoch_id", ctypes.c_char_p),
    ]


class TvRouteAssemblyResult(ctypes.Structure):
    _fields_ = [
        ("combined_tar_path", ctypes.c_char * 512),
        ("active_filename", ctypes.c_char * 64),
        ("version_tag", ctypes.c_char * 16),
        ("tile_count", ctypes.c_uint32),
        ("dedup_shared_tiles", ctypes.c_uint32),
        ("l0_tile_count", ctypes.c_uint32),
        ("l1_tile_count", ctypes.c_uint32),
        ("l2_tile_count", ctypes.c_uint32),
        ("tar_bytes", ctypes.c_uint64),
    ]


def _build_routing_core_shared_lib(build_dir: Path) -> Path:
    cmake = shutil.which("cmake")
    if not cmake:
        raise unittest.SkipTest("cmake not available in PATH")
    cfg = subprocess.run(
        [
            cmake,
            "-S",
            str(_ROUTING_CORE_DIR),
            "-B",
            str(build_dir),
            "-DTRAVERSE_UNIFIED_BUILD=OFF",
            "-DTV_ROUTE_BUILD_DEMO=OFF",
            "-DTV_ROUTE_BUILD_TESTS=OFF",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    if cfg.returncode != 0:
        raise RuntimeError(f"CMake configure failed:\n{cfg.stdout}\n{cfg.stderr}")
    bld = subprocess.run(
        [cmake, "--build", str(build_dir), "--target", "traverse_offline_routing_core"],
        capture_output=True,
        text=True,
        check=False,
    )
    if bld.returncode != 0:
        raise RuntimeError(f"CMake build failed:\n{bld.stdout}\n{bld.stderr}")

    ext = ".dylib" if platform.system() == "Darwin" else ".so"
    lib_path = build_dir / f"libtraverse_offline_routing_core{ext}"
    if not lib_path.is_file():
        raise FileNotFoundError(f"Expected built shared library at {lib_path}")
    return lib_path


class TestOfflineRoutingCoreCompatibility(unittest.TestCase):
    _tmp_ctx: tempfile.TemporaryDirectory[str]
    _lib: ctypes.CDLL

    @classmethod
    def setUpClass(cls) -> None:
        if not _ROUTING_CORE_DIR.is_dir():
            raise unittest.SkipTest("packages/offline-routing-core not found")
        cls._tmp_ctx = tempfile.TemporaryDirectory(prefix="rpb-cpp-compat-")
        lib_path = _build_routing_core_shared_lib(Path(cls._tmp_ctx.name) / "build")
        lib = ctypes.CDLL(str(lib_path))

        lib.tv_route_abi_version.argtypes = []
        lib.tv_route_abi_version.restype = ctypes.c_uint32

        lib.tv_route_tile_id_for_lat_lon.argtypes = [
            ctypes.c_double,
            ctypes.c_double,
            ctypes.c_uint8,
            ctypes.POINTER(ctypes.c_uint32),
            ctypes.POINTER(ctypes.c_uint32),
        ]
        lib.tv_route_tile_id_for_lat_lon.restype = ctypes.c_int

        lib.tv_route_assemble_packs.argtypes = [
            ctypes.POINTER(TvRoutePackInput),
            ctypes.c_size_t,
            ctypes.c_char_p,
            ctypes.c_uint64,
            ctypes.c_uint64,
            ctypes.POINTER(TvRouteAssemblyResult),
        ]
        lib.tv_route_assemble_packs.restype = ctypes.c_int

        lib.tv_route_read_active_version.argtypes = [
            ctypes.c_char_p,
            ctypes.c_char_p,
            ctypes.c_size_t,
            ctypes.POINTER(ctypes.c_size_t),
        ]
        lib.tv_route_read_active_version.restype = ctypes.c_int

        lib.tv_route_actor_open.argtypes = [ctypes.c_char_p, ctypes.POINTER(ctypes.c_void_p)]
        lib.tv_route_actor_open.restype = ctypes.c_int

        lib.tv_route_actor_tile_count.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_uint32)]
        lib.tv_route_actor_tile_count.restype = ctypes.c_int

        lib.tv_route_actor_close.argtypes = [ctypes.c_void_p]
        lib.tv_route_actor_close.restype = None

        cls._lib = lib

    @classmethod
    def tearDownClass(cls) -> None:
        if hasattr(cls, "_tmp_ctx"):
            cls._tmp_ctx.cleanup()

    def test_tile_id_parity_between_python_builder_and_cpp_core(self) -> None:
        self.assertEqual(self._lib.tv_route_abi_version(), 1)
        probes = [
            (52.35, 13.35),
            (52.62, 13.60),
            (41.72, 44.78),
            (-33.86, 151.20),
            (37.77, -122.41),
        ]
        for lat, lon in probes:
            for level in (0, 1, 2):
                py_tile = tile_for_lat_lon(lat, lon, level)
                c_idx = ctypes.c_uint32(0)
                c_packed = ctypes.c_uint32(0)
                st = self._lib.tv_route_tile_id_for_lat_lon(
                    lat, lon, level, ctypes.byref(c_idx), ctypes.byref(c_packed)
                )
                self.assertEqual(st, TV_ROUTE_OK)
                self.assertEqual(c_idx.value, py_tile.tile_id)
                self.assertEqual(c_packed.value, py_tile.packed_graph_id)

    def test_generated_routing_tars_assemble_and_mount_in_real_cpp_routing_core(self) -> None:
        cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        bbox_a = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        bbox_b = BBox.from_values(13.0, 52.5, 13.75, 52.75)

        with tempfile.TemporaryDirectory() as tmp:
            pack_a = Path(tmp) / "pack_a"
            pack_b = Path(tmp) / "pack_b"
            pack_b_bad_l1 = Path(tmp) / "pack_b_bad_l1"
            runtime_dir = Path(tmp) / "runtime"

            res_a = build_synthetic_region_pack(
                pack_id="eu-de-berlin-south",
                pack_version="2026.12.01",
                bbox=bbox_a,
                output_dir=pack_a,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )
            res_b = build_synthetic_region_pack(
                pack_id="eu-de-berlin-north",
                pack_version="2026.12.01",
                bbox=bbox_b,
                output_dir=pack_b,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="north",
            )
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-north",
                pack_version="2026.12.01",
                bbox=bbox_b,
                output_dir=pack_b_bad_l1,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="north",
                mutate_shared_l1_byte=True,
            )

            epoch_id = res_a["graph_epoch_id"].encode("utf-8")
            self.assertEqual(res_a["graph_epoch_id"], res_b["graph_epoch_id"])

            manifest_a = json.loads((pack_a / "manifest.json").read_text(encoding="utf-8"))
            manifest_b = json.loads((pack_b / "manifest.json").read_text(encoding="utf-8"))
            expected_l2 = len(set(manifest_a["owned_l2_tile_ids"]) | set(manifest_b["owned_l2_tile_ids"]))

            inputs = (TvRoutePackInput * 2)(
                TvRoutePackInput(str(pack_a / "routing.tar").encode("utf-8"), epoch_id),
                TvRoutePackInput(str(pack_b / "routing.tar").encode("utf-8"), epoch_id),
            )
            out_res = TvRouteAssemblyResult()
            st = self._lib.tv_route_assemble_packs(
                inputs,
                2,
                str(runtime_dir).encode("utf-8"),
                1024,
                512 * 1024 * 1024,
                ctypes.byref(out_res),
            )
            self.assertEqual(st, TV_ROUTE_OK)
            self.assertEqual(out_res.l2_tile_count, expected_l2)
            self.assertGreaterEqual(out_res.dedup_shared_tiles, 2)
            self.assertEqual(out_res.tar_bytes % 512, 0)
            self.assertEqual(
                out_res.tile_count,
                out_res.l0_tile_count + out_res.l1_tile_count + out_res.l2_tile_count,
            )

            active_buf = ctypes.create_string_buffer(128)
            active_len = ctypes.c_size_t(0)
            st_ptr = self._lib.tv_route_read_active_version(
                str(runtime_dir).encode("utf-8"),
                active_buf,
                len(active_buf),
                ctypes.byref(active_len),
            )
            self.assertEqual(st_ptr, TV_ROUTE_OK)
            self.assertEqual(active_buf.value, out_res.active_filename)

            actor = ctypes.c_void_p()
            st_open = self._lib.tv_route_actor_open(out_res.combined_tar_path, ctypes.byref(actor))
            self.assertEqual(st_open, TV_ROUTE_OK)
            try:
                loaded_tiles = ctypes.c_uint32(0)
                self.assertEqual(
                    self._lib.tv_route_actor_tile_count(actor, ctypes.byref(loaded_tiles)),
                    TV_ROUTE_OK,
                )
                self.assertEqual(loaded_tiles.value, out_res.tile_count)
            finally:
                self._lib.tv_route_actor_close(actor)

            bad_epoch_inputs = (TvRoutePackInput * 2)(
                TvRoutePackInput(str(pack_a / "routing.tar").encode("utf-8"), epoch_id),
                TvRoutePackInput(str(pack_b / "routing.tar").encode("utf-8"), b"other-epoch-000000000000"),
            )
            out_bad1 = TvRouteAssemblyResult()
            self.assertEqual(
                self._lib.tv_route_assemble_packs(
                    bad_epoch_inputs,
                    2,
                    str(Path(tmp) / "runtime_bad1").encode("utf-8"),
                    1024,
                    512 * 1024 * 1024,
                    ctypes.byref(out_bad1),
                ),
                TV_ROUTE_ERR_EPOCH_MISMATCH,
            )

            bad_l1_inputs = (TvRoutePackInput * 2)(
                TvRoutePackInput(str(pack_a / "routing.tar").encode("utf-8"), epoch_id),
                TvRoutePackInput(str(pack_b_bad_l1 / "routing.tar").encode("utf-8"), epoch_id),
            )
            out_bad2 = TvRouteAssemblyResult()
            self.assertEqual(
                self._lib.tv_route_assemble_packs(
                    bad_l1_inputs,
                    2,
                    str(Path(tmp) / "runtime_bad2").encode("utf-8"),
                    1024,
                    512 * 1024 * 1024,
                    ctypes.byref(out_bad2),
                ),
                TV_ROUTE_ERR_EPOCH_MISMATCH,
            )

    def test_sparse_missing_l0_ancestor_pack_assembles_and_routes_in_cpp_core(self) -> None:
        from region_pack_builder.hex_index import HexRecord, make_synthetic_h3_res10_index
        from region_pack_builder.pipeline import build_region_pack
        from region_pack_builder.routing_tar import CanonicalTile

        cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        yar_bbox = BBox.from_values(38.0, 56.75, 40.25, 58.5)
        l2_west = CanonicalTile.from_rel_path("2/000/853/359.gph")
        l2_east = CanonicalTile.from_rel_path("2/000/853/360.gph")
        self.assertEqual(l2_east.ancestor(0).rel_path, "0/003/385.gph")

        with tempfile.TemporaryDirectory() as tmp:
            tiles_dir = Path(tmp) / "tiles"
            for ct in (l2_west, l2_west.ancestor(1), l2_west.ancestor(0), l2_east, l2_east.ancestor(1)):
                fp = tiles_dir / ct.rel_path
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_bytes(b"TVTILEv1" + ct.rel_path.encode("ascii") * 32)

            pack_dir = Path(tmp) / "ru-yar-yaroslavl"
            res = build_region_pack(
                pack_id="ru-yar-yaroslavl",
                pack_version="2026.12.29",
                bbox=yar_bbox,
                output_dir=pack_dir,
                epoch_config=cfg,
                tiles_dir=tiles_dir,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                owned_l2_tile_ids=[l2_west.tile_id, l2_east.tile_id],
                hex_records=[HexRecord(make_synthetic_h3_res10_index(20, 1), 110)],
                synthetic_basemap=True,
            )

            inputs = (TvRoutePackInput * 1)(
                TvRoutePackInput(
                    str(pack_dir / "routing.tar").encode("utf-8"),
                    res["graph_epoch_id"].encode("utf-8"),
                ),
            )
            out_res = TvRouteAssemblyResult()
            runtime_dir = Path(tmp) / "runtime_yar"
            st = self._lib.tv_route_assemble_packs(
                inputs,
                1,
                str(runtime_dir).encode("utf-8"),
                1024,
                512 * 1024 * 1024,
                ctypes.byref(out_res),
            )
            self.assertEqual(st, TV_ROUTE_OK)
            self.assertEqual(out_res.l0_tile_count, 1)
            self.assertEqual(out_res.l1_tile_count, 2)
            self.assertEqual(out_res.l2_tile_count, 2)

            if shutil.which("c++"):
                smoke = Path(tmp) / "route-smoke"
                lib_dir = Path(self._tmp_ctx.name) / "build"
                ext = ".dylib" if platform.system() == "Darwin" else ".so"
                lib_file = lib_dir / f"libtraverse_offline_routing_core{ext}"
                subprocess.run(
                    [
                        "c++",
                        "-std=c++20",
                        "-I",
                        str(_ROUTING_CORE_DIR / "include"),
                        str(_PIPELINE_ROOT / "tests/moscow_route_smoke.cpp"),
                        str(lib_file),
                        f"-Wl,-rpath,{lib_dir}",
                        "-o",
                        str(smoke),
                    ],
                    check=True,
                )
                w_lat, w_lon = l2_west.center
                e_lat, e_lon = l2_east.center
                proc = subprocess.run(
                    [
                        str(smoke),
                        str(pack_dir / "routing.tar"),
                        res["graph_epoch_id"],
                        str(Path(tmp) / "runtime_smoke"),
                        f"{w_lat:.4f}",
                        f"{w_lon:.4f}",
                        f"{e_lat:.4f}",
                        f"{e_lon:.4f}",
                    ],
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
                self.assertIn("status=0", proc.stdout)


if __name__ == "__main__":
    unittest.main()
