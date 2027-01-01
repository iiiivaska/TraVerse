from __future__ import annotations

import json
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from contextlib import closing
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from region_pack_builder.catalog import (
    CatalogError, build_catalog_from_packs_dir, merge_catalog_packs,
    validate_catalog_dict, validate_catalog_file, write_catalog_json,
)
from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, EpochConfig, sha256_file
from region_pack_builder.local_release import initialize_local_publisher, publish_local_release, remove_local_release
from region_pack_builder.pipeline import build_synthetic_region_pack


class LocalReleaseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.output = self.root / "catalog.json"
        self.state = self.root / "private"
        self.scope = dict(state_path=self.state, origin="https://qa.invalid", channel="test")
        initialize_local_publisher(**self.scope)
        self.a = self.pack("city", "a")
        self.b = self.pack("city", "b")
        self.pin = sha256_file(self.a / "manifest.json")

    def pack(self, pack_id, version):
        path = self.root / f"{pack_id}-{version}"
        build_synthetic_region_pack(
            pack_id=pack_id, pack_version=version, output_dir=path,
            bbox=BBox.from_values(13, 52, 13.25, 52.25),
            epoch_config=EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH),
            codec_prefer="zlib-fallback",
        )
        return path

    def publish(self, pack, seq, **kwargs):
        return publish_local_release(pack, release_seq=seq, **dict(self.scope, output_path=self.output, **kwargs))

    def bind(self, seq=10):
        return self.publish(self.a, seq, initial_sha256=self.pin)

    def test_wire_round_trip_legacy_and_strict_integer_types(self):
        doc = build_catalog_from_packs_dir(self.a)
        write_catalog_json(doc, self.output)
        self.assertNotIn("release_seq", json.loads(self.output.read_text())["packs"][0])
        entry = doc["packs"][0]
        entry.update(release_seq=12, rollback_from_seq=11)
        write_catalog_json(doc, self.output)
        self.assertEqual(doc, json.loads(self.output.read_text()))
        for key in ("release_seq", "rollback_from_seq"):
            for value in ("null", "true", "false", '"10"', "1.0", "1e1", "0", "-1", "2147483648"):
                with self.subTest(key=key, value=value):
                    wire = json.dumps(doc).replace(f'"{key}": {entry[key]}', f'"{key}": {value}')
                    self.output.write_text(wire)
                    with self.assertRaises(CatalogError):
                        validate_catalog_file(self.output)
        for source in (12, 13):
            entry["rollback_from_seq"] = source
            with self.assertRaises(CatalogError):
                validate_catalog_dict(doc)
        del entry["release_seq"]
        with self.assertRaises(CatalogError):
            validate_catalog_dict(doc)

    def test_initial_binding_retries_scope_and_exhaustion(self):
        with self.assertRaises(CatalogError):
            self.publish(self.a, 10)
        with self.assertRaises(CatalogError):
            self.publish(self.b, 10, initial_sha256=self.pin)
        self.assertFalse(self.output.exists())
        high = 2**31 - 1
        self.bind(high)
        pinned = self.output.read_bytes()
        self.bind(high)
        for kwargs in ({"origin": "https://other.invalid"}, {"channel": "other"}):
            with self.assertRaises(CatalogError):
                self.publish(self.b, high, **kwargs)
        for seq in (high + 1, high, 1, 0):
            with self.assertRaises(CatalogError):
                self.publish(self.b, seq)
        self.assertEqual(self.output.read_bytes(), pinned)

    def test_bad_origin_and_duplicate_release_fields_are_rejected(self):
        for i, origin in enumerate(("http://qa.invalid", "https://qa.invalid/path", "https://x@y",
                                    "https://bad host", "https://qa.invalid:0", "https://qa.invalid:")):
            with self.subTest(origin=origin), self.assertRaises(CatalogError):
                initialize_local_publisher(self.root / f"bad{i}", origin=origin, channel="test")
        self.bind()
        self.output.write_text(self.output.read_text().replace('"release_seq": 10', '"release_seq": 9, "release_seq": 10'))
        with self.assertRaises(CatalogError):
            validate_catalog_file(self.output)

    def test_rollback_requires_exact_source_and_verified_old_binding(self):
        self.bind()
        self.publish(self.b, 11)
        before = self.output.read_bytes()
        for pack, seq, opts in (
            (self.a, 10, {}), (self.a, 11, {}), (self.a, 12, {}), (self.a, 12, {"rollback_from_seq": 10}),
            (self.a, 12, {"rollback_from_seq": 11, "path_prefix": "different"}),
            (self.pack("city", "c"), 12, {"rollback_from_seq": 11}), (self.b, 12, {"rollback_from_seq": 11}),
            (self.b, 11, {"rollback_from_seq": 10}), (self.b, 11, {"path_prefix": "other"}),
        ):
            with self.subTest(seq=seq, opts=opts), self.assertRaises(CatalogError):
                self.publish(pack, seq, **opts)
            self.assertEqual(self.output.read_bytes(), before)
        rolled = self.publish(self.a, 12, rollback_from_seq=11)
        self.assertEqual(rolled["packs"][0]["manifest_sha256"], self.pin)
        self.assertEqual(rolled, self.publish(self.a, 12, rollback_from_seq=11))
        with self.assertRaises(CatalogError):
            self.publish(self.a, 12)
        with self.assertRaises(CatalogError):
            self.publish(self.b, 11)

    def test_withdrawn_rollback_cannot_be_reissued_as_an_ordinary_update(self):
        self.bind()
        other = self.pack("other", "x")
        foreign = self.publish(other, 1, initial_sha256=sha256_file(other / "manifest.json"))["packs"][1]
        self.publish(self.b, 11)
        stale = self.output.read_bytes()
        rolled = self.publish(self.a, 12, rollback_from_seq=11)
        self.assertEqual(self.publish(self.a, 12, rollback_from_seq=11), rolled)
        withdrawn = remove_local_release("city", output_path=self.output, expected_seq=12, **self.scope)
        self.assertEqual(withdrawn["packs"], [foreign])
        ledger = self.state / "releases.sqlite"
        before = ledger.read_bytes()
        for output in (self.output.read_bytes(), stale):
            self.output.write_bytes(output)
            for seq, opts in ((13, {}), (12, {"rollback_from_seq": 11}), (13, {"rollback_from_seq": 12})):
                with self.assertRaises(CatalogError):
                    self.publish(self.a, seq, **opts)
                self.assertEqual(self.output.read_bytes(), output)
                self.assertEqual(ledger.read_bytes(), before)
        fresh = self.publish(self.pack("city", "c"), 13)
        self.assertEqual(fresh["packs"][0]["release_seq"], 13)
        self.assertEqual(fresh["packs"][1], foreign)

    def test_removal_keeps_high_water_and_other_pack_across_cache_replay(self):
        self.bind()
        stale = self.output.read_bytes()
        other = self.pack("other", "x")
        snapshot = self.publish(other, 1, initial_sha256=sha256_file(other / "manifest.json"))["packs"][1]
        self.publish(self.b, 11)
        self.output.write_bytes(stale)
        with self.assertRaises(CatalogError):
            self.bind()
        self.assertEqual(self.publish(self.b, 11)["packs"][1], snapshot)
        with self.assertRaises(CatalogError):
            remove_local_release("city", output_path=self.output, expected_seq=10, **self.scope)
        self.assertEqual(remove_local_release("city", output_path=self.output, expected_seq=11, **self.scope)["packs"], [snapshot])
        self.output.unlink()
        for pack, seq in ((self.a, 10), (self.b, 11), (self.a, 12)):
            with self.assertRaises(CatalogError):
                self.publish(pack, seq)
        with self.assertRaises(CatalogError):
            self.bind(12)
        readded = self.publish(self.b, 12)
        self.assertEqual(readded["packs"][0]["release_seq"], 12)
        self.assertEqual(readded["packs"][1], snapshot)
        self.assertEqual(self.publish(self.b, 12), readded)

    def test_lost_or_empty_ledger_never_reseeds_from_catalog(self):
        self.bind()
        self.publish(self.b, 11)
        state = self.state / "releases.sqlite"
        state.unlink()
        with self.assertRaises(CatalogError):
            initialize_local_publisher(**self.scope)
        for cache in (True, False):
            if not cache:
                self.output.unlink()
            with self.assertRaises(CatalogError):
                self.bind()
            self.assertFalse(state.exists())
        for data in (b"", b"bad ledger"):
            state.write_bytes(data)
            with self.assertRaises(CatalogError):
                self.bind()
            self.assertFalse(self.output.exists())

    def test_foreign_masked_rollback_blocks_catalog_until_explicit_removal(self):
        self.bind(1)
        self.publish(self.b, 2)
        rollback = self.publish(self.a, 3, rollback_from_seq=2)["packs"][0]
        remove_local_release("city", output_path=self.output, expected_seq=3, **self.scope)
        ledger = self.state / "releases.sqlite"
        # Older publishers could leave a withdrawn rollback active as an ordinary publication.
        inherited = dict(rollback, release_seq=4)
        del inherited["rollback_from_seq"]
        with closing(sqlite3.connect(ledger)) as db, db:
            db.execute(
                "INSERT INTO releases VALUES ('city', 4, ?, ?, 'publish', NULL, ?, 1)",
                (inherited["manifest_path"], self.pin, json.dumps(inherited)),
            )
        other = self.pack("other", "x")
        pin = sha256_file(other / "manifest.json")
        before = ledger.read_bytes()
        catalog = self.output.read_bytes()
        with self.assertRaises(CatalogError):
            self.publish(other, 1, initial_sha256=pin)
        self.assertEqual(self.output.read_bytes(), catalog)
        self.output.unlink()
        with self.assertRaises(CatalogError):
            self.publish(other, 1, initial_sha256=pin)
        self.assertFalse(self.output.exists())
        self.assertEqual(ledger.read_bytes(), before)
        removed = remove_local_release("city", output_path=self.output, expected_seq=4, **self.scope)
        self.assertEqual(removed["packs"], [])
        self.assertEqual([p["pack_id"] for p in self.publish(other, 1, initial_sha256=pin)["packs"]], ["other"])

    def test_rejects_changed_sha_at_same_path_and_damaged_target(self):
        self.bind()
        before = self.output.read_bytes()
        manifest = self.a / "manifest.json"
        manifest.write_bytes(manifest.read_bytes() + b"\n")
        for seq in (10, 11):
            with self.assertRaises(CatalogError):
                self.publish(self.a, seq)
        (self.b / "basemap.pmtiles").write_bytes(b"truncated")
        with self.assertRaises(CatalogError):
            self.publish(self.b, 11)
        self.assertEqual(before, self.output.read_bytes())

    def test_failed_replace_allows_only_the_exact_pending_operation(self):
        self.bind()
        before = self.output.read_bytes()
        with patch("region_pack_builder.local_release.write_catalog_json", side_effect=OSError("disk full")):
            with self.assertRaises(OSError):
                self.publish(self.b, 11)
        self.assertEqual(before, self.output.read_bytes())
        with self.assertRaises(CatalogError):
            self.publish(self.a, 12, rollback_from_seq=11)
        with self.assertRaises(CatalogError):
            self.publish(self.pack("city", "c"), 11)
        self.assertEqual(11, self.publish(self.b, 11)["packs"][0]["release_seq"])

    def test_merge_preserves_foreign_order_and_rejects_conflict_or_downgrade(self):
        self.bind()
        self.publish(self.b, 11)
        rolled = self.publish(self.a, 12, rollback_from_seq=11)
        local = build_catalog_from_packs_dir(self.pack("other", "x"))["packs"]
        merged, kept = merge_catalog_packs(local, rolled)
        self.assertEqual(kept, ["city"])
        self.assertEqual(merged[0], rolled["packs"][0])
        self.assertNotIn("release_seq", merged[1])
        for item in (build_catalog_from_packs_dir(self.b)["packs"][0],
                     dict(merged[0], release_seq=10, rollback_from_seq=9),
                     dict(merged[0], manifest_sha256="b" * 64),
                     dict(merged[0], rollback_from_seq=9)):
            with self.assertRaises(CatalogError):
                merge_catalog_packs([item], rolled)

    def test_cli_restart_reserves_binding_after_catalog_is_deleted(self):
        cmd = [sys.executable, str(ROOT / "cli.py"), "local-release", "--state-dir", str(self.state),
               "--origin", self.scope["origin"], "--channel", "test", "publish", "--output", str(self.output)]
        def run(pack, seq, *flags):
            return subprocess.run(cmd + ["--pack-dir", str(pack), "--release-seq", seq, *flags],
                                  capture_output=True, text=True)
        self.assertEqual(run(self.a, "10", "--initial-sha256", self.pin).returncode, 0)
        self.output.unlink()
        self.assertEqual(run(self.b, "11").returncode, 0)
        prior = self.output.read_bytes()
        for seq in ("10", "12", "1e1", "12.0", "true", "null", "2147483648"):
            self.assertNotEqual(run(self.a, seq).returncode, 0)
        self.assertEqual(prior, self.output.read_bytes())
        self.assertEqual(run(self.a, "12", "--rollback-from-seq", "11").returncode, 0)
        self.assertEqual(json.loads(self.output.read_text())["packs"][0]["rollback_from_seq"], 11)
