from __future__ import annotations

import hashlib
import json
import struct
import subprocess
import sys
import tempfile
import unittest
import zlib
from pathlib import Path
from unittest import mock

_PIPELINE_ROOT = str(Path(__file__).resolve().parents[1])
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.areas_index import (
    AREAS_INDEX_FILENAME,
    AREAS_INDEX_SCHEMA_VERSION,
    AreaRecord,
    AreasIndexError,
    decode_h3_deltas,
    encode_h3_deltas,
    load_area_records_from_json,
    pack_areas_index,
    validate_areas_index,
)
from region_pack_builder.catalog import (
    CatalogError,
    build_catalog_from_packs_dir,
    download_bytes,
    validate_catalog_dict,
)
from region_pack_builder.codec import CodecError, FALLBACK_MAGIC, compress_bytes, decompress_bytes
import region_pack_builder.codec as codec_mod
import region_pack_builder.hex_index as hex_index_mod
import region_pack_builder.manifest as manifest_mod
from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, DEFAULT_GRAPH_LUA_PATH, EpochConfig
from region_pack_builder.hex_index import (
    HEX_HEADER_SIZE,
    HEX_RECORD_FMT,
    HEX_RECORD_SIZE,
    HexRecord,
    make_synthetic_h3_res10_index,
    read_hex_index_cells,
    validate_hex_index,
)
from region_pack_builder.manifest import ManifestError, validate_region_pack, verify_epoch_packs
from region_pack_builder.pipeline import (
    build_region_pack,
    build_synthetic_region_pack,
    compute_pack_content_version,
)
from region_pack_builder.publish_r2 import IMMUTABLE_CACHE_CONTROL, publish_region_packs_to_r2
from region_pack_builder.routing_tar import tile_for_lat_lon


class TestAreasIndexCodecAndValidation(unittest.TestCase):
    def _sample_cells(self) -> list[int]:
        return [
            make_synthetic_h3_res10_index(12, 1),
            make_synthetic_h3_res10_index(12, 4),
            make_synthetic_h3_res10_index(12, 9),
            make_synthetic_h3_res10_index(12, 15),
        ]

    def test_h3_deltas_roundtrip_and_strict_rejection(self) -> None:
        cells = self._sample_cells()
        deltas = encode_h3_deltas(list(reversed(cells)))
        self.assertEqual(deltas[0], cells[0])
        self.assertTrue(all(d > 0 for d in deltas[1:]))
        self.assertEqual(decode_h3_deltas(deltas), cells)

        with self.assertRaises(AreasIndexError):
            encode_h3_deltas([])
        with self.assertRaises(AreasIndexError):
            encode_h3_deltas([cells[0], cells[0]])
        with self.assertRaises(AreasIndexError):
            decode_h3_deltas([])
        with self.assertRaises(AreasIndexError):
            decode_h3_deltas([cells[0], 0])
        with self.assertRaises(AreasIndexError):
            decode_h3_deltas([cells[0], -1])
        with self.assertRaises(AreasIndexError):
            decode_h3_deltas([True])
        with self.assertRaises(AreasIndexError):
            decode_h3_deltas([cells[0], True])
        with self.assertRaises(AreasIndexError):
            decode_h3_deltas([12345])

    def test_pack_and_validate_areas_index_supports_overlapping_district_and_park_and_determinism(self) -> None:
        cells = self._sample_cells()
        tvhx_sha = "a" * 64
        park = AreaRecord(
            area_id="ru-mow:park:gorky",
            kind="PARK",
            name_ru="Парк Горького",
            name_en="Gorky Park",
            geometry_version=20270102,
            coverage="COMPLETE",
            h3_indices=(cells[1], cells[2]),
        )
        district = AreaRecord(
            area_id="ru-mow:district:hamovniki",
            kind="DISTRICT",
            name_ru="Хамовники",
            name_en="Khamovniki",
            geometry_version=20270102,
            coverage="PARTIAL",
            h3_indices=(cells[0], cells[1], cells[2]),
        )

        with tempfile.TemporaryDirectory() as tmp:
            out_a = Path(tmp) / "a" / AREAS_INDEX_FILENAME
            out_b = Path(tmp) / "b" / AREAS_INDEX_FILENAME
            sum_a = pack_areas_index(
                [park, district],
                out_a,
                pack_id="ru-mow-moscow",
                hex_denominator_version=20270102,
                tvhx_uncompressed_sha256=tvhx_sha,
                eligible_hex_ids=set(cells),
            )
            sum_b = pack_areas_index(
                [district, park],
                out_b,
                pack_id="ru-mow-moscow",
                hex_denominator_version=20270102,
                tvhx_uncompressed_sha256=tvhx_sha,
                eligible_hex_ids=set(cells),
            )
            self.assertEqual(out_a.read_bytes(), out_b.read_bytes())
            self.assertEqual(sum_a.area_count, 2)
            self.assertEqual(sum_a.total_area_hex_memberships, 5)
            self.assertEqual(sum_a.schema_version, AREAS_INDEX_SCHEMA_VERSION)
            self.assertEqual(sum_a.h3_resolution, 10)
            self.assertEqual(sum_a.hex_denominator_version, 20270102)
            self.assertEqual(sum_a.tvhx_uncompressed_sha256, tvhx_sha)

            validated = validate_areas_index(
                out_a,
                expected_pack_id="ru-mow-moscow",
                expected_hex_denominator_version=20270102,
                expected_tvhx_uncompressed_sha256=tvhx_sha,
                eligible_hex_ids=set(cells),
            )
            self.assertEqual(validated.compressed_sha256, sum_a.compressed_sha256)
            self.assertEqual(validated.uncompressed_sha256, sum_a.uncompressed_sha256)

            with self.assertRaises(AreasIndexError):
                validate_areas_index(out_a, expected_tvhx_uncompressed_sha256="b" * 64)
            with self.assertRaises(AreasIndexError):
                validate_areas_index(out_a, expected_hex_denominator_version=20261201)
            with self.assertRaises(AreasIndexError):
                validate_areas_index(out_a, eligible_hex_ids={cells[0], cells[1]})

    def test_validate_areas_index_rejects_corrupt_schema_unsorted_and_invalid_fields(self) -> None:
        cells = self._sample_cells()
        tvhx_sha = "c" * 64
        base_payload = {
            "schema_version": 1,
            "pack_id": "ru-mow-moscow",
            "h3_resolution": 10,
            "hex_denominator_version": 20270102,
            "tvhx_uncompressed_sha256": tvhx_sha,
            "areas": [
                {
                    "area_id": "ru-mow:district:arbat",
                    "kind": "DISTRICT",
                    "name_ru": "Арбат",
                    "name_en": "Arbat",
                    "geometry_version": 20270102,
                    "coverage": "COMPLETE",
                    "hex_count": 2,
                    "h3_deltas": encode_h3_deltas([cells[0], cells[1]]),
                },
                {
                    "area_id": "ru-mow:park:sokolniki",
                    "kind": "PARK",
                    "name_ru": "Сокольники",
                    "name_en": "Sokolniki",
                    "geometry_version": 20270102,
                    "coverage": "PARTIAL",
                    "hex_count": 1,
                    "h3_deltas": encode_h3_deltas([cells[2]]),
                },
            ],
        }

        def write_payload(tmp_dir: Path, name: str, payload: dict) -> Path:
            raw = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
            comp, _ = compress_bytes(raw)
            out = tmp_dir / name
            out.write_bytes(comp)
            return out

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ok_path = write_payload(root, "ok.json.zst", base_payload)
            self.assertEqual(validate_areas_index(ok_path).area_count, 2)

            mutations = [
                ("bad_schema", {**base_payload, "schema_version": 2}),
                ("bool_schema", {**base_payload, "schema_version": True}),
                ("bad_h3_res", {**base_payload, "h3_resolution": 9}),
                ("string_denom", {**base_payload, "hex_denominator_version": "2027.01.02"}),
                ("bad_tvhx_sha", {**base_payload, "tvhx_uncompressed_sha256": "not-sha"}),
                ("empty_areas", {**base_payload, "areas": []}),
                ("unsorted_areas", {**base_payload, "areas": list(reversed(base_payload["areas"]))}),
                ("dup_area_id", {**base_payload, "areas": [base_payload["areas"][0], base_payload["areas"][0]]}),
                ("bad_area_id", {**base_payload, "areas": [{**base_payload["areas"][0], "area_id": "Bad/Id"}]}),
                ("bad_kind", {**base_payload, "areas": [{**base_payload["areas"][0], "kind": "CITY"}]}),
                ("empty_name_ru", {**base_payload, "areas": [{**base_payload["areas"][0], "name_ru": "  "}]}),
                ("empty_name_en", {**base_payload, "areas": [{**base_payload["areas"][0], "name_en": ""}]}),
                ("bad_coverage", {**base_payload, "areas": [{**base_payload["areas"][0], "coverage": "FULL"}]}),
                ("bad_hex_count", {**base_payload, "areas": [{**base_payload["areas"][0], "hex_count": 99}]}),
                ("bad_geom_ver", {**base_payload, "areas": [{**base_payload["areas"][0], "geometry_version": 1}]}),
            ]
            for label, mutated in mutations:
                with self.subTest(case=label):
                    p = write_payload(root, f"{label}.json.zst", mutated)
                    with self.assertRaises(AreasIndexError):
                        validate_areas_index(p)

    def test_load_area_records_from_json_supports_h3_indices_input(self) -> None:
        cells = self._sample_cells()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "areas_input.json"
            src.write_text(
                json.dumps(
                    {
                        "areas": [
                            {
                                "area_id": "ru-mow:district:hamovniki",
                                "kind": "DISTRICT",
                                "name_ru": "Хамовники",
                                "name_en": "Khamovniki",
                                "geometry_version": "2027.01.02",
                                "coverage": "COMPLETE",
                                "h3_indices": [hex(cells[1]), cells[0]],
                            }
                        ]
                    }
                ),
                encoding="utf-8",
            )
            loaded = load_area_records_from_json(src)
            self.assertEqual(len(loaded), 1)
            self.assertEqual(loaded[0].geometry_version, 20270102)
            self.assertEqual(loaded[0].h3_indices, (cells[0], cells[1]))


class TestPackManifestAndCatalogAdr0008Contract(unittest.TestCase):
    def _build_pack_with_optional_areas(
        self,
        tmp_root: Path,
        *,
        with_areas: bool,
        pack_id: str = "eu-de-berlin-south",
        denom_version: int = 20270102,
    ) -> tuple[Path, list[int]]:
        cfg = EpochConfig(
            epoch_name="2027-01-02-eu-bicycle-v1",
            osm_snapshot_timestamp="2027-01-02T00:00:00Z",
            osm_snapshot_sha256="a" * 64,
            valhalla_version="3.9.3",
            valhalla_graph_schema_version="3.9",
            h3_library_version="4.5.1",
            hex_denominator_version=denom_version,
        )
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        l2 = tile_for_lat_lon(52.35, 13.15, 2)
        tiles_dir = tmp_root / f"tiles_{pack_id}"
        for ct in (l2, l2.ancestor(1), l2.ancestor(0)):
            fp = tiles_dir / ct.rel_path
            fp.parent.mkdir(parents=True, exist_ok=True)
            fp.write_bytes(f"TVTILEv1:{ct.rel_path}".encode("ascii") * 16)

        cells = [make_synthetic_h3_res10_index(15, i + 1) for i in range(4)]
        hex_records = [HexRecord(cell, 40 + i) for i, cell in enumerate(cells)]
        area_records = None
        if with_areas:
            area_records = [
                AreaRecord(
                    area_id="eu-de-be:district:mitte",
                    kind="DISTRICT",
                    name_ru="Митте",
                    name_en="Mitte",
                    geometry_version=denom_version,
                    coverage="COMPLETE",
                    h3_indices=(cells[0], cells[1], cells[2]),
                ),
                AreaRecord(
                    area_id="eu-de-be:park:tiergarten",
                    kind="PARK",
                    name_ru="Тиргартен",
                    name_en="Tiergarten",
                    geometry_version=denom_version,
                    coverage="COMPLETE",
                    h3_indices=(cells[1], cells[2]),
                ),
            ]
        pack_dir = tmp_root / pack_id
        build_region_pack(
            pack_id=pack_id,
            pack_version="2027.01.02",
            bbox=bbox,
            output_dir=pack_dir,
            epoch_config=cfg,
            tiles_dir=tiles_dir,
            graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
            hex_records=hex_records,
            area_records=area_records,
            synthetic_basemap=True,
        )
        return pack_dir, cells

    def test_pack_with_areas_index_validates_preserves_tvhx_v1_and_integrates_with_catalog_and_r2(self) -> None:
        self.assertEqual(HEX_RECORD_FMT, "<QhBB")
        self.assertEqual(HEX_RECORD_SIZE, 12)
        self.assertEqual(HEX_HEADER_SIZE, 24)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            packs_dir = root / "packs"
            pack_dir, cells = self._build_pack_with_optional_areas(packs_dir, with_areas=True)

            manifest = json.loads((pack_dir / "manifest.json").read_text(encoding="utf-8"))
            self.assertIs(type(manifest["hex_denominator_version"]), int)
            self.assertEqual(manifest["hex_denominator_version"], 20270102)
            self.assertIn("areas_index_json_zst", manifest["artifacts"])
            ai_meta = manifest["artifacts"]["areas_index_json_zst"]
            self.assertEqual(ai_meta["filename"], AREAS_INDEX_FILENAME)
            self.assertEqual(ai_meta["schema_version"], 1)
            self.assertEqual(ai_meta["h3_resolution"], 10)
            self.assertEqual(ai_meta["hex_denominator_version"], 20270102)
            self.assertEqual(
                ai_meta["tvhx_uncompressed_sha256"],
                manifest["artifacts"]["hex_index_bin_zst"]["uncompressed_sha256"],
            )
            self.assertEqual(ai_meta["area_count"], 2)

            hx_summary = validate_hex_index(pack_dir / "hex_index.bin.zst")
            self.assertEqual(hx_summary.format_version, 1)
            self.assertEqual(read_hex_index_cells(pack_dir / "hex_index.bin.zst"), set(cells))

            report = validate_region_pack(pack_dir)
            self.assertEqual(report["status"], "PASS")
            self.assertEqual(report["hex_denominator_version"], 20270102)
            self.assertEqual(report["area_count"], 2)

            catalog = build_catalog_from_packs_dir(packs_dir, generated_at="2027-01-02T12:00:00Z")
            entry = catalog["packs"][0]
            self.assertEqual(entry["hex_denominator_version"], 20270102)
            self.assertIs(type(entry["hex_denominator_version"]), int)
            self.assertEqual(
                entry["total_bytes"],
                download_bytes(manifest["artifacts"], (pack_dir / "manifest.json").stat().st_size),
            )

            dry = publish_region_packs_to_r2(
                packs_dir=packs_dir,
                bucket="traverse-test",
                dry_run=True,
                generated_at="2027-01-02T12:00:00Z",
            )
            areas_plan = [item for item in dry["plan"] if item["key"].endswith(AREAS_INDEX_FILENAME)]
            self.assertEqual(len(areas_plan), 1)
            self.assertEqual(areas_plan[0]["phase"], "artifact")
            self.assertEqual(areas_plan[0]["content_type"], "application/zstd")
            self.assertEqual(areas_plan[0]["cache_control"], IMMUTABLE_CACHE_CONTROL)

    def test_pack_without_areas_index_and_legacy_r2_string_manifest_remain_valid(self) -> None:
        cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        with tempfile.TemporaryDirectory() as tmp:
            pack_a = Path(tmp) / "pack_a"
            pack_b = Path(tmp) / "pack_b"
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-south",
                pack_version="2026.12.01",
                bbox=BBox.from_values(13.0, 52.25, 13.75, 52.5),
                output_dir=pack_a,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-north",
                pack_version="2026.12.01",
                bbox=BBox.from_values(13.0, 52.5, 13.75, 52.75),
                output_dir=pack_b,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="north",
            )

            # Pack without optional areas_index_json_zst is 100% valid
            report_a = validate_region_pack(pack_a)
            self.assertEqual(report_a["status"], "PASS")
            self.assertNotIn("areas_index_json_zst", report_a["manifest"]["artifacts"])
            self.assertNotIn("area_count", report_a)
            self.assertEqual(report_a["hex_denominator_version"], 20261201)

            # Simulate existing published R2 manifest with legacy string "2026.12.01"
            manifest_b_path = pack_b / "manifest.json"
            manifest_b = json.loads(manifest_b_path.read_text(encoding="utf-8"))
            manifest_b["hex_denominator_version"] = "2026.12.01"
            manifest_b_path.write_text(json.dumps(manifest_b, sort_keys=True, indent=2) + "\n", encoding="utf-8")

            report_b = validate_region_pack(pack_b)
            self.assertEqual(report_b["status"], "PASS")
            self.assertEqual(report_b["hex_denominator_version"], 20261201)

            # verify_epoch_packs matches normalized denominator version across canonical int & legacy string
            epoch_ok = verify_epoch_packs([pack_a, pack_b])
            self.assertEqual(epoch_ok["status"], "PASS")

            # Different denominator version fails verify_epoch_packs
            manifest_b["hex_denominator_version"] = 20270102
            manifest_b_path.write_text(json.dumps(manifest_b, sort_keys=True, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(ManifestError) as ctx:
                verify_epoch_packs([pack_a, pack_b])
            self.assertIn("hex_denominator_version", str(ctx.exception))

            # Invalid legacy values in manifest fail validation
            for bad_ver in ("1", "garbage", 1, 20260230, True):
                manifest_b["hex_denominator_version"] = bad_ver
                manifest_b_path.write_text(json.dumps(manifest_b, sort_keys=True, indent=2) + "\n", encoding="utf-8")
                with self.assertRaises(ManifestError):
                    validate_region_pack(pack_b)

    def test_validate_region_pack_rejects_mismatched_tvhx_sha_and_unowned_area_hexes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            pack_dir, cells = self._build_pack_with_optional_areas(root, with_areas=True)
            manifest_path = pack_dir / "manifest.json"
            original_manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

            # Case 1: manifest tvhx_uncompressed_sha256 mismatch
            bad_m = json.loads(json.dumps(original_manifest))
            bad_m["artifacts"]["areas_index_json_zst"]["tvhx_uncompressed_sha256"] = "0" * 64
            manifest_path.write_text(json.dumps(bad_m, sort_keys=True, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(ManifestError) as ctx1:
                validate_region_pack(pack_dir)
            self.assertIn("tvhx_uncompressed_sha256", str(ctx1.exception))

            # Case 2: areas_index.json.zst references an H3 cell NOT in pack's TVHX universe
            foreign_cell = make_synthetic_h3_res10_index(99, 777)
            self.assertNotIn(foreign_cell, cells)
            tvhx_sha = original_manifest["artifacts"]["hex_index_bin_zst"]["uncompressed_sha256"]
            foreign_area = AreaRecord(
                area_id="eu-de-be:district:foreign",
                kind="DISTRICT",
                name_ru="Чужой",
                name_en="Foreign",
                geometry_version=20270102,
                coverage="PARTIAL",
                h3_indices=(cells[0], foreign_cell),
            )
            tampered_summary = pack_areas_index(
                [foreign_area],
                pack_dir / AREAS_INDEX_FILENAME,
                pack_id="eu-de-berlin-south",
                hex_denominator_version=20270102,
                tvhx_uncompressed_sha256=tvhx_sha,
            )
            tampered_manifest = json.loads(json.dumps(original_manifest))
            tampered_manifest["artifacts"]["areas_index_json_zst"] = tampered_summary.to_manifest_artifact_dict()
            manifest_path.write_text(json.dumps(tampered_manifest, sort_keys=True, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(ManifestError) as ctx2:
                validate_region_pack(pack_dir)
            self.assertIn("TVHX universe", str(ctx2.exception))

    def test_catalog_validator_accepts_optional_and_rejects_invalid_hex_denominator_version(self) -> None:
        base_entry = {
            "pack_id": "ru-mow-moscow",
            "display_name": "Москва",
            "bbox": {"min_lon": 37.32, "min_lat": 55.57, "max_lon": 37.88, "max_lat": 55.92},
            "total_bytes": 4096,
            "hex_count": 100,
            "manifest_path": "packs/ru-mow-moscow/2027.01.02/manifest.json",
            "manifest_sha256": "a" * 64,
            "epoch": "epoch-2027-01",
        }
        # Legacy catalog without hex_denominator_version remains valid
        validated_legacy = validate_catalog_dict(
            {"schema_version": 1, "generated_at": "2027-01-02T00:00:00Z", "packs": [base_entry]}
        )
        self.assertNotIn("hex_denominator_version", validated_legacy["packs"][0])

        # Catalog with legacy string normalizes to canonical int
        validated_str = validate_catalog_dict(
            {
                "schema_version": 1,
                "generated_at": "2027-01-02T00:00:00Z",
                "packs": [{**base_entry, "hex_denominator_version": "2026.12.01"}],
            }
        )
        self.assertEqual(validated_str["packs"][0]["hex_denominator_version"], 20261201)

        # Invalid hex_denominator_version fails catalog validation
        with self.assertRaises(CatalogError):
            validate_catalog_dict(
                {
                    "schema_version": 1,
                    "generated_at": "2027-01-02T00:00:00Z",
                    "packs": [{**base_entry, "hex_denominator_version": 1}],
                }
            )

    def test_qa01_decompression_bomb_limit_across_zstd_cli_and_zlib_and_pre_decompress_sha_check(self) -> None:
        # 256 KiB of zeros compresses to a few bytes; enforce 4 KiB cap across all codec paths
        bomb_raw = b"\x00" * (256 * 1024)
        zstd_bomb, codec_name = compress_bytes(bomb_raw, prefer="zstd")
        self.assertEqual(codec_name, "zstd")

        # Default zstd path (python zstandard if installed, else CLI)
        with self.assertRaises(CodecError):
            decompress_bytes(zstd_bomb, max_uncompressed_bytes=4096)

        # Force zstd CLI fallback path explicitly
        with mock.patch.object(codec_mod, "_try_import_zstandard", return_value=None):
            with self.assertRaises(CodecError):
                decompress_bytes(zstd_bomb, max_uncompressed_bytes=4096)

        # zlib-fallback path (normal + forged expected_len header)
        zlib_bomb, fb_codec = compress_bytes(bomb_raw, prefer="zlib-fallback")
        self.assertEqual(fb_codec, "zlib-fallback")
        with self.assertRaises(CodecError):
            decompress_bytes(zlib_bomb, max_uncompressed_bytes=4096)
        forged_zlib = FALLBACK_MAGIC + struct.pack("<I", 128) + zlib.compress(bomb_raw, level=9)
        with self.assertRaises(CodecError):
            decompress_bytes(forged_zlib, max_uncompressed_bytes=4096)

        # validate_areas_index enforces max_uncompressed_bytes
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bomb_path = root / AREAS_INDEX_FILENAME
            bomb_path.write_bytes(zstd_bomb)
            with self.assertRaises(AreasIndexError):
                validate_areas_index(bomb_path, max_uncompressed_bytes=4096)

            # manifest.py checks compressed bytes/sha256 BEFORE decompressing areas_index.json.zst
            pack_dir, _cells = self._build_pack_with_optional_areas(root, with_areas=True)
            ai_path = pack_dir / AREAS_INDEX_FILENAME
            ai_bytes = bytearray(ai_path.read_bytes())
            ai_bytes[-1] ^= 0xFF
            ai_path.write_bytes(bytes(ai_bytes))

            with mock.patch.object(manifest_mod, "validate_areas_index") as mock_val:
                with self.assertRaises(ManifestError) as ctx:
                    validate_region_pack(pack_dir)
                self.assertIn("compressed digest/size mismatch", str(ctx.exception))
                mock_val.assert_not_called()

    def test_qa02_download_bytes_rejects_non_int_bool_float_negative_and_string(self) -> None:
        valid_artifacts = {
            "basemap_pmtiles": {"bytes": 10},
            "routing_tar": {"bytes": 20},
            "hex_index_bin_zst": {"bytes": 30},
            "areas_index_json_zst": {"bytes": 40},
        }
        self.assertEqual(download_bytes(valid_artifacts, 100), 200)

        for bad_val in (True, False, -1, 12.5, "10", None):
            with self.subTest(manifest_size=bad_val):
                with self.assertRaises(CatalogError):
                    download_bytes(valid_artifacts, bad_val)  # type: ignore[arg-type]
            with self.subTest(artifact_bytes=bad_val):
                bad_arts = {**valid_artifacts, "areas_index_json_zst": {"bytes": bad_val}}
                with self.assertRaises(CatalogError):
                    download_bytes(bad_arts, 100)

    def test_qa04_validate_region_pack_decompresses_hex_index_only_once_with_areas_index(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pack_dir, _cells = self._build_pack_with_optional_areas(Path(tmp), with_areas=True)
            with mock.patch.object(
                hex_index_mod,
                "decompress_bytes",
                wraps=hex_index_mod.decompress_bytes,
            ) as spy_decompress:
                report = validate_region_pack(pack_dir)
                self.assertEqual(report["status"], "PASS")
                self.assertEqual(report["area_count"], 2)
                self.assertEqual(spy_decompress.call_count, 1)

    def test_pr418_content_version_and_moscow_build_script_bind_denominator_and_areas_index(self) -> None:
        common = dict(
            graph_digest="1" * 64,
            basemap_sha256="2" * 64,
            hex_input_sha256="3" * 64,
            osm_snapshot_sha256="4" * 64,
            graph_lua_sha256="5" * 64,
        )
        v_int = compute_pack_content_version(**common, hex_denominator_version=20261205)
        v_str = compute_pack_content_version(**common, hex_denominator_version="2026.12.05")
        v_bumped = compute_pack_content_version(**common, hex_denominator_version=2026120501)
        v_areas_1 = compute_pack_content_version(
            **common, hex_denominator_version=20261205, areas_input_sha256="a" * 64
        )
        v_areas_2 = compute_pack_content_version(
            **common, hex_denominator_version=20261205, areas_input_sha256="b" * 64
        )

        self.assertEqual(v_int, v_str)
        self.assertNotEqual(v_int, v_bumped)
        self.assertNotEqual(v_int, v_areas_1)
        self.assertNotEqual(v_areas_1, v_areas_2)

        pipeline_dir = Path(_PIPELINE_ROOT)
        repo_root = pipeline_dir.parents[1]
        script_path = repo_root / "scripts" / "build-moscow-region-pack.py"
        base_cfg = json.loads((pipeline_dir / "config" / "moscow-center.json").read_text(encoding="utf-8"))

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            def run_build(name: str, denom: object, areas_json: Path | None = None) -> dict:
                cfg_path = root / f"{name}.json"
                cfg_path.write_text(
                    json.dumps({**base_cfg, "hex_denominator_version": denom}),
                    encoding="utf-8",
                )
                out_dir = root / f"out_{name}"
                cmd = [
                    sys.executable,
                    str(script_path),
                    "--config",
                    str(cfg_path),
                    "--offline-fixture",
                    "--output-dir",
                    str(out_dir),
                ]
                if areas_json is not None:
                    cmd.extend(["--areas-input-json", str(areas_json)])
                res = subprocess.run(cmd, capture_output=True, text=True, check=False)
                self.assertEqual(res.returncode, 0, f"{name} failed:\n{res.stdout}\n{res.stderr}")
                return json.loads((out_dir / "manifest.json").read_text(encoding="utf-8"))

            m_int = run_build("int", 20261205)
            m_str = run_build("str", "2026.12.05")
            m_bumped = run_build("bumped", 2026120501)

            self.assertEqual(m_int["pack_version"], m_str["pack_version"])
            self.assertEqual(m_int, m_str)
            self.assertNotEqual(m_int["pack_version"], m_bumped["pack_version"])
            self.assertEqual(m_bumped["hex_denominator_version"], 2026120501)

            fixture_cells = sorted(read_hex_index_cells(root / "out_int" / "hex_index.bin.zst"))
            areas_v1 = root / "areas_v1.json"
            areas_v1.write_text(
                json.dumps(
                    {
                        "areas": [
                            {
                                "area_id": "ru-mow:district:tverskoy",
                                "kind": "DISTRICT",
                                "name_ru": "Тверской",
                                "name_en": "Tverskoy",
                                "geometry_version": 20261205,
                                "coverage": "PARTIAL",
                                "h3_indices": fixture_cells[:2],
                            }
                        ]
                    }
                ),
                encoding="utf-8",
            )
            areas_v2 = root / "areas_v2.json"
            areas_v2.write_text(
                json.dumps(
                    {
                        "areas": [
                            {
                                "area_id": "ru-mow:district:tverskoy",
                                "kind": "DISTRICT",
                                "name_ru": "Тверской",
                                "name_en": "Tverskoy",
                                "geometry_version": 20261205,
                                "coverage": "PARTIAL",
                                "h3_indices": fixture_cells[:3],
                            }
                        ]
                    }
                ),
                encoding="utf-8",
            )

            m_areas_1 = run_build("areas1", 20261205, areas_json=areas_v1)
            m_areas_2 = run_build("areas2", 20261205, areas_json=areas_v2)

            self.assertIn("areas_index_json_zst", m_areas_1["artifacts"])
            self.assertIn("areas_index_json_zst", m_areas_2["artifacts"])
            self.assertNotEqual(m_int["pack_version"], m_areas_1["pack_version"])
            self.assertNotEqual(m_areas_1["pack_version"], m_areas_2["pack_version"])


if __name__ == "__main__":
    unittest.main()
