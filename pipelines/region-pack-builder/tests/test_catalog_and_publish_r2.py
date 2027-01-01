from __future__ import annotations

import hashlib
import http.server
import json
import os
import socket
import subprocess
import sys
import tempfile
import threading
import unittest
import urllib.request
from pathlib import Path
from typing import Any, Callable

_PIPELINE_ROOT = Path(__file__).resolve().parents[1]
if str(_PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_ROOT))

from region_pack_builder.catalog import (
    CATALOG_SCHEMA_VERSION,
    CatalogError,
    _ValidatedRedirectHandler,
    build_catalog_from_packs_dir,
    default_display_name,
    download_bytes,
    fetch_remote_catalog,
    validate_catalog_dict,
    validate_catalog_file,
    validate_remote_catalog_url,
    write_catalog_json,
)
from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, DEFAULT_GRAPH_LUA_PATH, EpochConfig
from region_pack_builder.pipeline import build_synthetic_region_pack
from region_pack_builder.publish_r2 import (
    IMMUTABLE_CACHE_CONTROL,
    R2ConfigError,
    R2Credentials,
    R2PublishError,
    publish_region_packs_to_r2,
)

CLI_SCRIPT = _PIPELINE_ROOT / "cli.py"


def _run_cli(*args: str, env: dict[str, str] | None = None) -> subprocess.CompletedProcess[str]:
    merged_env = os.environ.copy()
    if env is not None:
        merged_env.update(env)
    return subprocess.run(
        [sys.executable, str(CLI_SCRIPT), *args],
        capture_output=True,
        text=True,
        check=False,
        env=merged_env,
    )


class _RecordingS3Transport:
    def __init__(
        self,
        *,
        fail_on_key_suffix: str | None = None,
        on_put: Callable[[str, str, "_RecordingS3Transport"], None] | None = None,
    ) -> None:
        self.fail_on_key_suffix = fail_on_key_suffix
        self.on_put = on_put
        self.calls: list[dict[str, Any]] = []
        self.events: list[tuple[str, str]] = []
        self.objects: dict[str, dict[str, Any]] = {}

    def head_object(self, bucket: str, key: str) -> dict[str, Any] | None:
        self.events.append(("head", key))
        entry = self.objects.get(f"{bucket}/{key}")
        if entry is None:
            return None
        return {
            "content_length": len(entry["bytes"]),
            "sha256": entry["sha256"],
            "cache_control": entry["cache_control"],
        }

    def get_object(self, bucket: str, key: str) -> bytes | None:
        self.events.append(("get", key))
        entry = self.objects.get(f"{bucket}/{key}")
        if entry is None:
            return None
        return bytes(entry["bytes"])

    def put_object(
        self,
        bucket: str,
        key: str,
        body_path: Path,
        content_type: str,
        cache_control: str,
        sha256_hex: str,
    ) -> None:
        if self.fail_on_key_suffix and key.endswith(self.fail_on_key_suffix):
            raise RuntimeError(f"Simulated R2 upload failure on {key}")
        raw = body_path.read_bytes()
        actual_sha = hashlib.sha256(raw).hexdigest()
        if actual_sha != sha256_hex:
            raise AssertionError(f"SHA mismatch passed to transport for {key}")
        self.events.append(("put", key))
        self.calls.append(
            {
                "bucket": bucket,
                "key": key,
                "bytes": len(raw),
                "content_type": content_type,
                "cache_control": cache_control,
                "sha256": sha256_hex,
            }
        )
        self.objects[f"{bucket}/{key}"] = {
            "bytes": raw,
            "content_type": content_type,
            "cache_control": cache_control,
            "sha256": sha256_hex,
        }
        if self.on_put is not None:
            self.on_put(bucket, key, self)


class TestCatalogAndPublishR2(unittest.TestCase):
    def test_total_bytes_tracks_only_installed_artifacts_in_the_effective_manifest(self) -> None:
        legacy = {
            "basemap_pmtiles": {"bytes": 11},
            "routing_tar": {"bytes": 23},
            "hex_index_bin_zst": {"bytes": 37},
            "routing_tar_zst": {"bytes": 17},
        }
        indexed = dict(legacy, routing_tvba={"bytes": 216})
        self.assertEqual(download_bytes(legacy, 1000), 1071)
        self.assertEqual(download_bytes(indexed, 1250), 1537)
        del indexed["routing_tar_zst"]
        self.assertEqual(download_bytes(indexed, 1100), 1387)
        del indexed["routing_tvba"]
        self.assertEqual(download_bytes(indexed, 900), 971)

    def _build_two_packs(self, root: Path) -> tuple[Path, Path]:
        cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        pack_a = root / "ru-mow-moscow-center"
        pack_b = root / "eu-de-berlin-south"
        build_synthetic_region_pack(
            pack_id="ru-mow-moscow-center",
            pack_version="2026.12.01",
            bbox=BBox.from_values(37.5, 55.5, 37.75, 55.75),
            output_dir=pack_a,
            epoch_config=cfg,
            graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
            seam_side="full",
        )
        build_synthetic_region_pack(
            pack_id="eu-de-berlin-south",
            pack_version="2026.12.01",
            bbox=BBox.from_values(13.0, 52.25, 13.75, 52.5),
            output_dir=pack_b,
            epoch_config=cfg,
            graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
            seam_side="south",
        )
        return pack_a, pack_b

    def test_build_and_validate_catalog_schema_and_determinism(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs_dir = Path(tmp) / "packs"
            self._build_two_packs(packs_dir)
            out_path = Path(tmp) / "catalog.json"

            catalog = build_catalog_from_packs_dir(
                packs_dir,
                output_path=out_path,
                display_names={"ru-mow-moscow-center": "Москва · Центр"},
                generated_at="2026-12-08T19:00:00Z",
            )
            self.assertEqual(catalog["schema_version"], CATALOG_SCHEMA_VERSION)
            self.assertEqual(catalog["generated_at"], "2026-12-08T19:00:00Z")
            self.assertEqual([p["pack_id"] for p in catalog["packs"]], ["eu-de-berlin-south", "ru-mow-moscow-center"])

            moscow = next(p for p in catalog["packs"] if p["pack_id"] == "ru-mow-moscow-center")
            self.assertEqual(moscow["display_name"], "Москва · Центр")
            self.assertEqual(moscow["manifest_path"], "packs/ru-mow-moscow-center/2026.12.01/manifest.json")
            self.assertEqual(
                moscow["manifest_sha256"],
                hashlib.sha256((packs_dir / "ru-mow-moscow-center" / "manifest.json").read_bytes()).hexdigest(),
            )
            self.assertGreater(moscow["total_bytes"], 0)
            self.assertEqual(moscow["hex_count"], 16)
            self.assertTrue(moscow["epoch"])
            self.assertEqual(moscow["bbox"], {"min_lon": 37.5, "min_lat": 55.5, "max_lon": 37.75, "max_lat": 55.75})

            validated = validate_catalog_file(out_path)
            self.assertEqual(validated["pack_count"], 2)

    def test_catalog_validator_rejects_path_traversal_bad_pack_id_and_duplicates(self) -> None:
        base_entry = {
            "pack_id": "ru-mow-moscow-center",
            "display_name": "Moscow Center",
            "bbox": {"min_lon": 37.5, "min_lat": 55.5, "max_lon": 37.75, "max_lat": 55.75},
            "total_bytes": 1024,
            "hex_count": 10,
            "manifest_path": "packs/ru-mow-moscow-center/2026.12.01/manifest.json",
            "manifest_sha256": "a" * 64,
            "epoch": "epoch-2026-12",
        }
        valid_catalog = {"schema_version": 1, "generated_at": "2026-12-08T19:00:00Z", "packs": [base_entry]}
        validate_catalog_dict(valid_catalog)

        bad_pack_ids = ["../main.sqlite", "ru.mow", "/abs", "Moscow", "-leading-dash", "", "ru-mow-moscow-center\n"]
        for bad_id in bad_pack_ids:
            mutated = {**valid_catalog, "packs": [{**base_entry, "pack_id": bad_id}]}
            with self.assertRaises(CatalogError, msg=f"Accepted bad pack_id={bad_id!r}"):
                validate_catalog_dict(mutated)

        with self.assertRaises(CatalogError, msg="Accepted trailing newline in manifest_sha256"):
            validate_catalog_dict({**valid_catalog, "packs": [{**base_entry, "manifest_sha256": ("a" * 64) + "\n"}]})

        bad_paths = [
            "/packs/ru-mow-moscow-center/manifest.json",
            "packs/../secret/manifest.json",
            "packs/./ru-mow/manifest.json",
            "packs\\ru-mow\\manifest.json",
            "packs//ru-mow/manifest.json",
            "https://evil.example/manifest.json",
            "packs/ru-mow/not-manifest.json",
            "packs/ru-mow/manifest.json\n",
        ]
        for bad_path in bad_paths:
            mutated = {**valid_catalog, "packs": [{**base_entry, "manifest_path": bad_path}]}
            with self.assertRaises(CatalogError, msg=f"Accepted bad manifest_path={bad_path!r}"):
                validate_catalog_dict(mutated)

        dup_catalog = {**valid_catalog, "packs": [base_entry, dict(base_entry)]}
        with self.assertRaises(CatalogError):
            validate_catalog_dict(dup_catalog)

    def test_publish_r2_enforces_strict_atomic_order_cache_control_and_idempotency(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs_dir = Path(tmp) / "packs"
            self._build_two_packs(packs_dir)
            transport = _RecordingS3Transport()

            report = publish_region_packs_to_r2(
                packs_dir=packs_dir,
                bucket="traverse-region-packs",
                transport=transport,
                generated_at="2026-12-08T19:00:00Z",
                catalog_ttl_seconds=180,
            )
            self.assertEqual(report["status"], "PUBLISHED")
            self.assertFalse(report["dry_run"])

            keys = [c["key"] for c in transport.calls]
            self.assertGreaterEqual(len(keys), 9)

            # Bug Hypothesis #4: artifacts MUST upload before manifest.json, and catalog.json MUST be uploaded LAST.
            artifact_indices = [
                i for i, k in enumerate(keys) if not k.endswith("/manifest.json") and k != "catalog.json"
            ]
            manifest_indices = [i for i, k in enumerate(keys) if k.endswith("/manifest.json")]
            catalog_indices = [i for i, k in enumerate(keys) if k == "catalog.json"]

            self.assertEqual(catalog_indices, [len(keys) - 1])
            self.assertEqual(len(manifest_indices), 2)
            self.assertLess(max(artifact_indices), min(manifest_indices))
            self.assertLess(max(manifest_indices), catalog_indices[0])

            for call in transport.calls:
                if call["key"] == "catalog.json":
                    self.assertEqual(call["cache_control"], "public, max-age=180")
                else:
                    self.assertEqual(call["cache_control"], IMMUTABLE_CACHE_CONTROL)

            # Second publish is idempotent: skips all unchanged objects
            transport.calls.clear()
            second = publish_region_packs_to_r2(
                packs_dir=packs_dir,
                bucket="traverse-region-packs",
                transport=transport,
                generated_at="2026-12-08T19:00:00Z",
                catalog_ttl_seconds=180,
            )
            self.assertEqual(len(transport.calls), 0)
            self.assertEqual(second["uploaded_count"], 0)
            self.assertGreaterEqual(second["skipped_count"], 9)

    def test_publish_r2_aborts_before_manifest_and_catalog_on_artifact_failure(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs_dir = Path(tmp) / "packs"
            self._build_two_packs(packs_dir)
            transport = _RecordingS3Transport(fail_on_key_suffix="routing.tar")

            with self.assertRaises(R2PublishError):
                publish_region_packs_to_r2(
                    packs_dir=packs_dir,
                    bucket="traverse-region-packs",
                    transport=transport,
                    generated_at="2026-12-08T19:00:00Z",
                )

            uploaded_keys = [c["key"] for c in transport.calls]
            self.assertNotIn("catalog.json", uploaded_keys)
            self.assertFalse(any(k.endswith("/manifest.json") for k in uploaded_keys))

    def test_publish_r2_rejects_extra_symlink_or_nested_artifact_entry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs_dir = Path(tmp) / "packs"
            pack_a, _ = self._build_two_packs(packs_dir)
            secret_file = Path(tmp) / "outside_secret.txt"
            secret_file.write_bytes(b"top-secret-data")
            symlink_path = pack_a / "extra_link.bin"
            os.symlink(secret_file, symlink_path)

            manifest_file = pack_a / "manifest.json"
            manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
            original_manifest_text = manifest_file.read_text(encoding="utf-8")

            # Case 1: extra artifact pointing to a symlink
            manifest["artifacts"]["extra_symlink"] = {
                "filename": "extra_link.bin",
                "bytes": secret_file.stat().st_size,
                "sha256": hashlib.sha256(secret_file.read_bytes()).hexdigest(),
            }
            manifest_file.write_text(json.dumps(manifest, sort_keys=True, indent=2) + "\n", encoding="utf-8")
            transport = _RecordingS3Transport()
            with self.assertRaises(R2PublishError):
                publish_region_packs_to_r2(packs_dir=packs_dir, bucket="traverse-region-packs", transport=transport)
            self.assertEqual(len(transport.calls), 0)

            # Case 2: extra artifact with slash / traversal filename
            manifest = json.loads(original_manifest_text)
            manifest["artifacts"]["extra_nested"] = {
                "filename": "../outside_secret.txt",
                "bytes": secret_file.stat().st_size,
                "sha256": hashlib.sha256(secret_file.read_bytes()).hexdigest(),
            }
            manifest_file.write_text(json.dumps(manifest, sort_keys=True, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(R2PublishError):
                publish_region_packs_to_r2(packs_dir=packs_dir, bucket="traverse-region-packs", transport=transport)
            self.assertEqual(len(transport.calls), 0)

    def test_publish_r2_aborts_before_catalog_on_manifest_failure(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs_dir = Path(tmp) / "packs"
            self._build_two_packs(packs_dir)
            transport = _RecordingS3Transport(fail_on_key_suffix="manifest.json")

            with self.assertRaises(R2PublishError):
                publish_region_packs_to_r2(
                    packs_dir=packs_dir,
                    bucket="traverse-region-packs",
                    transport=transport,
                    generated_at="2026-12-08T19:00:00Z",
                )

            uploaded_keys = [c["key"] for c in transport.calls]
            self.assertNotIn("catalog.json", uploaded_keys)

    def test_r2_credentials_from_env_rejects_missing_and_never_leaks_secrets(self) -> None:
        with self.assertRaises(R2ConfigError) as ctx:
            R2Credentials.from_env({"R2_ACCOUNT_ID": "acct123", "R2_BUCKET": "bucket1"})
        self.assertIn("R2_ACCESS_KEY_ID", str(ctx.exception))
        self.assertIn("R2_SECRET_ACCESS_KEY", str(ctx.exception))

        secret_value = "super-secret-value-never-log"
        creds = R2Credentials.from_env(
            {
                "R2_ACCOUNT_ID": "acct123",
                "R2_BUCKET": "bucket1",
                "R2_ACCESS_KEY_ID": "keyid999",
                "R2_SECRET_ACCESS_KEY": secret_value,
            }
        )
        self.assertEqual(creds.endpoint_url, "https://acct123.r2.cloudflarestorage.com")
        self.assertNotIn(secret_value, repr(creds))
        self.assertNotIn("keyid999", repr(creds))

    def test_cli_catalog_and_publish_r2_dry_run_and_local_http_serving_e2e(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs_dir = Path(tmp) / "packs"
            self._build_two_packs(packs_dir)
            catalog_file = Path(tmp) / "catalog.json"

            r_cat = _run_cli(
                "catalog",
                "--packs-dir",
                str(packs_dir),
                "--output",
                str(catalog_file),
                "--generated-at",
                "2026-12-08T19:00:00Z",
            )
            self.assertEqual(r_cat.returncode, 0, r_cat.stderr)
            self.assertTrue(catalog_file.is_file())

            r_val = _run_cli("catalog", "--validate-only", str(catalog_file))
            self.assertEqual(r_val.returncode, 0, r_val.stderr)
            self.assertEqual(json.loads(r_val.stdout)["status"], "PASS")

            # Dry run works without R2 credentials in env
            clean_env = {
                "R2_ACCOUNT_ID": "",
                "R2_BUCKET": "",
                "R2_ACCESS_KEY_ID": "",
                "R2_SECRET_ACCESS_KEY": "",
            }
            r_dry = _run_cli(
                "publish-r2",
                "--packs-dir",
                str(packs_dir),
                "--dry-run",
                "--bucket",
                "traverse-staging",
                "--generated-at",
                "2026-12-08T19:00:00Z",
                env=clean_env,
            )
            self.assertEqual(r_dry.returncode, 0, r_dry.stderr)
            dry_report = json.loads(r_dry.stdout)
            self.assertTrue(dry_report["dry_run"])
            self.assertEqual(dry_report["plan"][-1]["key"], "catalog.json")
            self.assertEqual(dry_report["plan"][-1]["phase"], "catalog")

            # Serve published bucket over local HTTP and verify full client download flow
            transport = _RecordingS3Transport()
            publish_region_packs_to_r2(
                packs_dir=packs_dir,
                bucket="local-cdn",
                transport=transport,
                generated_at="2026-12-08T19:00:00Z",
            )

            class _Handler(http.server.BaseHTTPRequestHandler):
                def do_GET(self) -> None:  # noqa: N802
                    key = self.path.lstrip("/")
                    obj = transport.objects.get(f"local-cdn/{key}")
                    if obj is None:
                        self.send_response(404)
                        self.end_headers()
                        return
                    body = obj["bytes"]
                    self.send_response(200)
                    self.send_header("Content-Type", obj["content_type"])
                    self.send_header("Cache-Control", obj["cache_control"])
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

                def log_message(self, format: str, *args: Any) -> None:
                    return

            server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                base_url = f"http://127.0.0.1:{server.server_port}"
                with urllib.request.urlopen(f"{base_url}/catalog.json") as resp:
                    served_catalog = json.loads(resp.read().decode("utf-8"))
                validate_catalog_dict(served_catalog)
                moscow_entry = next(p for p in served_catalog["packs"] if p["pack_id"] == "ru-mow-moscow-center")
                with urllib.request.urlopen(f"{base_url}/{moscow_entry['manifest_path']}") as resp:
                    manifest_bytes = resp.read()
                self.assertEqual(hashlib.sha256(manifest_bytes).hexdigest(), moscow_entry["manifest_sha256"])
                manifest = json.loads(manifest_bytes.decode("utf-8"))
                pack_base = moscow_entry["manifest_path"].rsplit("/", 1)[0]
                for art_key in ("basemap_pmtiles", "routing_tar", "hex_index_bin_zst"):
                    art = manifest["artifacts"][art_key]
                    with urllib.request.urlopen(f"{base_url}/{pack_base}/{art['filename']}") as resp:
                        raw = resp.read()
                    self.assertEqual(len(raw), art["bytes"])
                    self.assertEqual(hashlib.sha256(raw).hexdigest(), art["sha256"])
            finally:
                server.shutdown()
                server.server_close()

    def test_default_display_name_includes_full_moscow(self) -> None:
        self.assertEqual(default_display_name("ru-mow-moscow"), "Москва")
        self.assertEqual(default_display_name("ru-mow-moscow-center"), "Moscow Center")

    def test_merge_remote_catalog_preserves_existing_packs_and_updates_local(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
            local_packs = Path(tmp) / "local"
            build_synthetic_region_pack(
                pack_id="ru-mow-moscow",
                pack_version="2026.12.19",
                bbox=BBox.from_values(37.25, 55.5, 38.0, 56.0),
                output_dir=local_packs / "ru-mow-moscow",
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="full",
            )
            remote_catalog = {
                "schema_version": 1,
                "generated_at": "2026-12-13T19:08:23Z",
                "packs": [
                    {
                        "pack_id": "ru-mow-moscow-center",
                        "display_name": "Moscow Center",
                        "bbox": {"min_lon": 37.52, "min_lat": 55.7, "max_lon": 37.68, "max_lat": 55.79},
                        "total_bytes": 21271447,
                        "hex_count": 6730,
                        "manifest_path": "packs/ru-mow-moscow-center/2026-12-05.live.2f4fc333a562/manifest.json",
                        "manifest_sha256": "0" * 64,
                        "epoch": "moscow-center-live-7b6b6c6cf661",
                    },
                    {
                        "pack_id": "ru-mow-moscow",
                        "display_name": "Old Moscow",
                        "bbox": {"min_lon": 37.32, "min_lat": 55.57, "max_lon": 37.88, "max_lat": 55.92},
                        "total_bytes": 100,
                        "hex_count": 1,
                        "manifest_path": "packs/ru-mow-moscow/old/manifest.json",
                        "manifest_sha256": "1" * 64,
                        "epoch": "old-epoch",
                    },
                ],
            }

            transport = _RecordingS3Transport()
            catalog_out = Path(tmp) / "merged-catalog.json"
            report = publish_region_packs_to_r2(
                packs_dir=local_packs,
                bucket="traverse-region-packs",
                transport=transport,
                catalog_out=catalog_out,
                generated_at="2026-12-19T14:00:00Z",
                merge_remote_catalog_url="https://cdn.example/catalog.json",
                remote_catalog_fetcher=lambda _url: remote_catalog,
            )
            self.assertEqual(report["status"], "PUBLISHED")
            self.assertEqual(report["pack_count"], 2)
            self.assertEqual(report["local_pack_count"], 1)
            self.assertEqual(report["preserved_remote_pack_ids"], ["ru-mow-moscow-center"])

            # Only local pack artifacts + manifest + merged catalog.json are uploaded.
            uploaded_keys = [c["key"] for c in transport.calls]
            self.assertFalse(any("ru-mow-moscow-center" in k for k in uploaded_keys))
            self.assertEqual(uploaded_keys[-1], "catalog.json")

            merged = json.loads(catalog_out.read_text(encoding="utf-8"))
            self.assertEqual([p["pack_id"] for p in merged["packs"]], ["ru-mow-moscow", "ru-mow-moscow-center"])
            self.assertEqual(merged["packs"][0]["display_name"], "Москва")
            self.assertEqual(merged["packs"][0]["manifest_path"], "packs/ru-mow-moscow/2026.12.19/manifest.json")
            self.assertEqual(merged["packs"][1]["manifest_sha256"], "0" * 64)

    def test_merge_remote_catalog_cli_http_e2e_and_error_guards(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
            local_pack = Path(tmp) / "ru-mow-moscow"
            build_synthetic_region_pack(
                pack_id="ru-mow-moscow",
                pack_version="2026.12.19",
                bbox=BBox.from_values(37.25, 55.5, 38.0, 56.0),
                output_dir=local_pack,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="full",
            )

            valid_remote_body = json.dumps(
                {
                    "schema_version": 1,
                    "generated_at": "2026-12-13T19:08:23Z",
                    "packs": [
                        {
                            "pack_id": "ru-mow-moscow-center",
                            "display_name": "Moscow Center",
                            "bbox": {"min_lon": 37.52, "min_lat": 55.7, "max_lon": 37.68, "max_lat": 55.79},
                            "total_bytes": 21271447,
                            "hex_count": 6730,
                            "manifest_path": "packs/ru-mow-moscow-center/2026-12-05.live.2f4fc333a562/manifest.json",
                            "manifest_sha256": "a" * 64,
                            "epoch": "moscow-center-live-7b6b6c6cf661",
                        }
                    ],
                }
            ).encode("utf-8")
            bad_traversal_body = json.dumps(
                {
                    "schema_version": 1,
                    "generated_at": "2026-12-13T19:08:23Z",
                    "packs": [
                        {
                            "pack_id": "ru-mow-moscow-center",
                            "display_name": "Evil",
                            "bbox": {"min_lon": 37.52, "min_lat": 55.7, "max_lon": 37.68, "max_lat": 55.79},
                            "total_bytes": 100,
                            "hex_count": 1,
                            "manifest_path": "packs/../escape/manifest.json",
                            "manifest_sha256": "a" * 64,
                            "epoch": "e1",
                        }
                    ],
                }
            ).encode("utf-8")

            class _RemoteCatalogHandler(http.server.BaseHTTPRequestHandler):
                def do_GET(self) -> None:  # noqa: N802
                    if self.path == "/catalog.json":
                        body = valid_remote_body
                    elif self.path == "/bad-catalog.json":
                        body = bad_traversal_body
                    else:
                        self.send_response(500)
                        self.end_headers()
                        return
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

                def log_message(self, format: str, *args: Any) -> None:
                    return

            server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _RemoteCatalogHandler)
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                base_url = f"http://127.0.0.1:{server.server_port}"
                out_cat = Path(tmp) / "cli-merged.json"
                r_dry = _run_cli(
                    "publish-r2",
                    "--packs-dir",
                    str(local_pack),
                    "--merge-remote-catalog-url",
                    f"{base_url}/catalog.json",
                    "--catalog-out",
                    str(out_cat),
                    "--dry-run",
                )
                self.assertEqual(r_dry.returncode, 0, r_dry.stderr)
                dry_report = json.loads(r_dry.stdout)
                self.assertEqual(dry_report["pack_count"], 2)
                self.assertEqual(dry_report["local_pack_count"], 1)
                self.assertEqual(dry_report["preserved_remote_pack_ids"], ["ru-mow-moscow-center"])
                merged_cat = json.loads(out_cat.read_text(encoding="utf-8"))
                self.assertEqual(
                    [p["pack_id"] for p in merged_cat["packs"]],
                    ["ru-mow-moscow", "ru-mow-moscow-center"],
                )

                # HTTP 500 must fail loudly before any upload occurs
                transport = _RecordingS3Transport()
                with self.assertRaises(CatalogError):
                    publish_region_packs_to_r2(
                        packs_dir=local_pack,
                        bucket="b",
                        transport=transport,
                        merge_remote_catalog_url=f"{base_url}/error.json",
                    )
                self.assertEqual(len(transport.calls), 0)

                # Malformed / traversal remote catalog must be rejected before upload
                with self.assertRaises(CatalogError):
                    publish_region_packs_to_r2(
                        packs_dir=local_pack,
                        bucket="b",
                        transport=transport,
                        merge_remote_catalog_url=f"{base_url}/bad-catalog.json",
                    )
                self.assertEqual(len(transport.calls), 0)
            finally:
                server.shutdown()
                server.server_close()

            for bad_url in (
                "file:///etc/passwd",
                "http://example.com/catalog.json",
                "https://user:pass@example.com/catalog.json",
                "",
            ):
                with self.assertRaises(CatalogError, msg=f"Accepted unsafe URL: {bad_url!r}"):
                    validate_remote_catalog_url(bad_url)

    def test_publish_r2_direct_bucket_catalog_merge_avoids_stale_cdn_and_races(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
            local_pack = Path(tmp) / "ru-mow-moscow"
            build_synthetic_region_pack(
                pack_id="ru-mow-moscow",
                pack_version="2026.12.19",
                bbox=BBox.from_values(37.25, 55.5, 38.0, 56.0),
                output_dir=local_pack,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="full",
            )

            center_entry = {
                "pack_id": "ru-mow-moscow-center",
                "display_name": "Moscow Center",
                "bbox": {"min_lon": 37.52, "min_lat": 55.7, "max_lon": 37.68, "max_lat": 55.79},
                "total_bytes": 21271447,
                "hex_count": 6730,
                "manifest_path": "packs/ru-mow-moscow-center/2026-12-05.live.2f4fc333a562/manifest.json",
                "manifest_sha256": "a" * 64,
                "epoch": "moscow-center-live-7b6b6c6cf661",
            }
            berlin_entry = {
                "pack_id": "eu-de-berlin-south",
                "display_name": "Berlin South",
                "bbox": {"min_lon": 13.0, "min_lat": 52.25, "max_lon": 13.75, "max_lat": 52.5},
                "total_bytes": 1000000,
                "hex_count": 100,
                "manifest_path": "packs/eu-de-berlin-south/2026.12.19/manifest.json",
                "manifest_sha256": "b" * 64,
                "epoch": "berlin-live-1",
            }
            initial_catalog = json.dumps(
                {
                    "schema_version": 1,
                    "generated_at": "2026-12-19T10:00:00Z",
                    "packs": [center_entry],
                }
            ).encode("utf-8")

            concurrent_injected = False

            def _inject_concurrent_publish(bucket: str, key: str, tr: _RecordingS3Transport) -> None:
                nonlocal concurrent_injected
                if not concurrent_injected and key.endswith("/manifest.json"):
                    concurrent_injected = True
                    updated = json.dumps(
                        {
                            "schema_version": 1,
                            "generated_at": "2026-12-19T12:00:00Z",
                            "packs": [berlin_entry, center_entry],
                        }
                    ).encode("utf-8")
                    tr.objects[f"{bucket}/catalog.json"] = {
                        "bytes": updated,
                        "content_type": "application/json; charset=utf-8",
                        "cache_control": "public, max-age=300",
                        "sha256": hashlib.sha256(updated).hexdigest(),
                    }

            transport = _RecordingS3Transport(on_put=_inject_concurrent_publish)
            transport.objects["traverse-region-packs/catalog.json"] = {
                "bytes": initial_catalog,
                "content_type": "application/json; charset=utf-8",
                "cache_control": "public, max-age=300",
                "sha256": hashlib.sha256(initial_catalog).hexdigest(),
            }

            catalog_out = Path(tmp) / "final-catalog.json"
            # Pass an unreachable CDN URL to prove live publish reads directly from the R2 bucket via S3 GET.
            report = publish_region_packs_to_r2(
                packs_dir=local_pack,
                bucket="traverse-region-packs",
                transport=transport,
                catalog_out=catalog_out,
                generated_at="2026-12-19T15:00:00Z",
                merge_remote_catalog_url="https://127.0.0.1:1/stale-cdn/catalog.json",
            )
            self.assertEqual(report["status"], "PUBLISHED")
            self.assertEqual(report["pack_count"], 3)
            self.assertEqual(
                report["preserved_remote_pack_ids"],
                ["eu-de-berlin-south", "ru-mow-moscow-center"],
            )

            published = json.loads(catalog_out.read_text(encoding="utf-8"))
            self.assertEqual(
                [p["pack_id"] for p in published["packs"]],
                ["eu-de-berlin-south", "ru-mow-moscow", "ru-mow-moscow-center"],
            )
            # Verify fresh bucket GET ran after manifest upload and right before catalog PUT.
            manifest_put_idx = max(i for i, (op, k) in enumerate(transport.events) if op == "put" and k.endswith("/manifest.json"))
            catalog_get_indices = [i for i, (op, k) in enumerate(transport.events) if op == "get" and k == "catalog.json"]
            catalog_put_idx = max(i for i, (op, k) in enumerate(transport.events) if op == "put" and k == "catalog.json")
            self.assertTrue(any(manifest_put_idx < gi < catalog_put_idx for gi in catalog_get_indices))

    def test_remote_catalog_merge_rejects_empty_url_empty_packs_http_exception_and_unsafe_redirects(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
            local_pack = Path(tmp) / "ru-mow-moscow"
            build_synthetic_region_pack(
                pack_id="ru-mow-moscow",
                pack_version="2026.12.19",
                bbox=BBox.from_values(37.25, 55.5, 38.0, 56.0),
                output_dir=local_pack,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="full",
            )

            # 1. Explicit empty string "" MUST fail loudly (never silently skip merge)
            transport = _RecordingS3Transport()
            with self.assertRaises(CatalogError):
                build_catalog_from_packs_dir(local_pack, merge_remote_catalog_url="")
            with self.assertRaises(CatalogError):
                publish_region_packs_to_r2(
                    packs_dir=local_pack,
                    bucket="traverse-region-packs",
                    transport=transport,
                    merge_remote_catalog_url="",
                )
            self.assertEqual(len(transport.calls), 0)

            r_empty_cli = _run_cli(
                "publish-r2",
                "--packs-dir",
                str(local_pack),
                "--merge-remote-catalog-url",
                "",
                "--dry-run",
            )
            self.assertNotEqual(r_empty_cli.returncode, 0)
            self.assertIn("non-empty", r_empty_cli.stderr)

            # 2. Empty remote packs: [] MUST be rejected when merging from an explicit remote catalog URL
            empty_remote = {"schema_version": 1, "generated_at": "2026-12-19T10:00:00Z", "packs": []}
            with self.assertRaises(CatalogError):
                build_catalog_from_packs_dir(
                    local_pack,
                    merge_remote_catalog_url="https://cdn.example/catalog.json",
                    remote_catalog_fetcher=lambda _url: empty_remote,
                )
            with self.assertRaises(CatalogError):
                publish_region_packs_to_r2(
                    packs_dir=local_pack,
                    bucket="traverse-region-packs",
                    transport=transport,
                    merge_remote_catalog_url="https://cdn.example/catalog.json",
                    remote_catalog_fetcher=lambda _url: empty_remote,
                )
            self.assertEqual(len(transport.calls), 0)

            # 3. Redirect downgrade https:// -> http:// (even onto loopback) MUST be blocked
            handler = _ValidatedRedirectHandler()
            https_req = urllib.request.Request("https://cdn.example/catalog.json")
            with self.assertRaises(CatalogError) as downgrade_ctx:
                handler.redirect_request(https_req, None, 302, "Found", {}, "http://127.0.0.1:8080/catalog.json")
            self.assertIn("downgrade", str(downgrade_ctx.exception).lower())

            # 4. Live local HTTP server tests: empty packs, unsafe redirects, cache headers, and HTTPException
            observed_headers: dict[str, str] = {}
            valid_remote_body = json.dumps(
                {
                    "schema_version": 1,
                    "generated_at": "2026-12-13T19:08:23Z",
                    "packs": [
                        {
                            "pack_id": "ru-mow-moscow-center",
                            "display_name": "Moscow Center",
                            "bbox": {"min_lon": 37.52, "min_lat": 55.7, "max_lon": 37.68, "max_lat": 55.79},
                            "total_bytes": 21271447,
                            "hex_count": 6730,
                            "manifest_path": "packs/ru-mow-moscow-center/2026-12-05.live.2f4fc333a562/manifest.json",
                            "manifest_sha256": "a" * 64,
                            "epoch": "moscow-center-live-7b6b6c6cf661",
                        }
                    ],
                }
            ).encode("utf-8")
            empty_packs_body = json.dumps(empty_remote).encode("utf-8")

            class _EdgeCaseHandler(http.server.BaseHTTPRequestHandler):
                def do_GET(self) -> None:  # noqa: N802
                    if self.path == "/valid.json":
                        observed_headers["cache-control"] = self.headers.get("Cache-Control", "")
                        observed_headers["pragma"] = self.headers.get("Pragma", "")
                        body = valid_remote_body
                        self.send_response(200)
                        self.send_header("Content-Type", "application/json")
                        self.send_header("Content-Length", str(len(body)))
                        self.end_headers()
                        self.wfile.write(body)
                    elif self.path == "/empty.json":
                        self.send_response(200)
                        self.send_header("Content-Type", "application/json")
                        self.send_header("Content-Length", str(len(empty_packs_body)))
                        self.end_headers()
                        self.wfile.write(empty_packs_body)
                    elif self.path == "/redirect-http-evil":
                        self.send_response(302)
                        self.send_header("Location", "http://evil.example/catalog.json")
                        self.end_headers()
                    elif self.path == "/redirect-file":
                        self.send_response(302)
                        self.send_header("Location", "file:///etc/passwd")
                        self.end_headers()
                    elif self.path == "/bad-http":
                        # Close without a valid HTTP status line -> http.client.RemoteDisconnected (HTTPException)
                        self.connection.shutdown(socket.SHUT_RDWR)
                    else:
                        self.send_response(404)
                        self.end_headers()

                def log_message(self, format: str, *args: Any) -> None:
                    return

            server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _EdgeCaseHandler)
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                base_url = f"http://127.0.0.1:{server.server_port}"
                fetched = fetch_remote_catalog(f"{base_url}/valid.json")
                self.assertEqual(len(fetched["packs"]), 1)
                self.assertEqual(observed_headers.get("cache-control"), "no-cache")
                self.assertEqual(observed_headers.get("pragma"), "no-cache")

                for path in ("/empty.json", "/redirect-http-evil", "/redirect-file", "/bad-http"):
                    with self.assertRaises(CatalogError, msg=f"Expected CatalogError for {path}"):
                        fetch_remote_catalog(f"{base_url}{path}")
            finally:
                server.shutdown()
                server.server_close()


if __name__ == "__main__":
    unittest.main()
