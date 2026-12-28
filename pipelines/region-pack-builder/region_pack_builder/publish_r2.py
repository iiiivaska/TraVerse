from __future__ import annotations

import base64
import json
import os
import tempfile
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable, Mapping, Protocol

from region_pack_builder.catalog import (
    CATALOG_SCHEMA_VERSION,
    CatalogError,
    _MAX_REMOTE_CATALOG_BYTES,
    build_catalog_entries_with_dirs,
    fetch_remote_catalog,
    merge_catalog_packs,
    validate_catalog_dict,
    validate_relative_path,
    validate_remote_catalog_url,
    write_catalog_json,
)
from region_pack_builder.epoch import sha256_file
from region_pack_builder.manifest import write_manifest_json

IMMUTABLE_CACHE_CONTROL = "public, max-age=31536000, immutable"
DEFAULT_CATALOG_TTL_SECONDS = 300


class R2ConfigError(ValueError):
    pass


class R2PublishError(RuntimeError):
    pass


class S3UploadTransport(Protocol):
    def head_object(self, bucket: str, key: str) -> dict[str, Any] | None: ...

    def get_object(self, bucket: str, key: str) -> bytes | None: ...

    def put_object(
        self,
        bucket: str,
        key: str,
        body_path: Path,
        content_type: str,
        cache_control: str,
        sha256_hex: str,
    ) -> None: ...


@dataclass(frozen=True)
class R2Credentials:
    account_id: str
    bucket: str
    access_key_id: str
    secret_access_key: str
    endpoint_url: str

    def __repr__(self) -> str:
        return (
            f"R2Credentials(account_id={self.account_id!r}, bucket={self.bucket!r}, "
            f"endpoint_url={self.endpoint_url!r}, access_key_id='<redacted>', secret_access_key='<redacted>')"
        )

    @classmethod
    def from_env(
        cls,
        env: Mapping[str, str] | None = None,
        *,
        bucket_override: str | None = None,
    ) -> "R2Credentials":
        source = os.environ if env is None else env
        account_id = (source.get("R2_ACCOUNT_ID") or "").strip()
        bucket = (bucket_override or source.get("R2_BUCKET") or "").strip()
        access_key_id = (source.get("R2_ACCESS_KEY_ID") or "").strip()
        secret_access_key = (source.get("R2_SECRET_ACCESS_KEY") or "").strip()

        missing: list[str] = []
        if not account_id:
            missing.append("R2_ACCOUNT_ID")
        if not bucket:
            missing.append("R2_BUCKET")
        if not access_key_id:
            missing.append("R2_ACCESS_KEY_ID")
        if not secret_access_key:
            missing.append("R2_SECRET_ACCESS_KEY")
        if missing:
            raise R2ConfigError(f"Missing required Cloudflare R2 environment variables: {', '.join(missing)}")

        endpoint_url = (source.get("R2_ENDPOINT_URL") or "").strip() or f"https://{account_id}.r2.cloudflarestorage.com"
        if not endpoint_url.startswith("https://"):
            raise R2ConfigError(f"R2 endpoint URL must use https://, got {endpoint_url!r}")
        return cls(
            account_id=account_id,
            bucket=bucket,
            access_key_id=access_key_id,
            secret_access_key=secret_access_key,
            endpoint_url=endpoint_url,
        )


class Boto3R2Transport:
    def __init__(self, credentials: R2Credentials) -> None:
        try:
            import boto3  # type: ignore[import-not-found]
            from botocore.exceptions import ClientError  # type: ignore[import-not-found]
        except ImportError as exc:
            raise R2ConfigError(
                "boto3 is required for live Cloudflare R2 uploads (install boto3 or use --dry-run)"
            ) from exc
        self._client_error_cls = ClientError
        self._client = boto3.client(
            "s3",
            endpoint_url=credentials.endpoint_url,
            aws_access_key_id=credentials.access_key_id,
            aws_secret_access_key=credentials.secret_access_key,
            region_name="auto",
        )

    def head_object(self, bucket: str, key: str) -> dict[str, Any] | None:
        try:
            resp = self._client.head_object(Bucket=bucket, Key=key)
        except self._client_error_cls as exc:
            code = str(exc.response.get("Error", {}).get("Code", ""))
            status = exc.response.get("ResponseMetadata", {}).get("HTTPStatusCode")
            if status == 404 or code in ("404", "NoSuchKey", "NotFound"):
                return None
            raise
        metadata = resp.get("Metadata") or {}
        return {
            "content_length": int(resp.get("ContentLength", -1)),
            "sha256": metadata.get("sha256"),
            "cache_control": resp.get("CacheControl"),
        }

    def get_object(self, bucket: str, key: str) -> bytes | None:
        try:
            resp = self._client.get_object(Bucket=bucket, Key=key)
        except self._client_error_cls as exc:
            code = str(exc.response.get("Error", {}).get("Code", ""))
            status = exc.response.get("ResponseMetadata", {}).get("HTTPStatusCode")
            if status == 404 or code in ("404", "NoSuchKey", "NotFound"):
                return None
            raise
        body = resp["Body"].read(_MAX_REMOTE_CATALOG_BYTES + 1)
        if len(body) > _MAX_REMOTE_CATALOG_BYTES:
            raise R2PublishError(
                f"Existing R2 object s3://{bucket}/{key} exceeds max size ({_MAX_REMOTE_CATALOG_BYTES} bytes)"
            )
        return bytes(body)

    def put_object(
        self,
        bucket: str,
        key: str,
        body_path: Path,
        content_type: str,
        cache_control: str,
        sha256_hex: str,
    ) -> None:
        checksum_b64 = base64.b64encode(bytes.fromhex(sha256_hex)).decode("ascii")
        with open(body_path, "rb") as stream:
            self._client.put_object(
                Bucket=bucket,
                Key=key,
                Body=stream,
                ContentType=content_type,
                CacheControl=cache_control,
                Metadata={"sha256": sha256_hex},
                ChecksumSHA256=checksum_b64,
            )


def _content_type_for(filename: str) -> str:
    if filename.endswith(".json"):
        return "application/json; charset=utf-8"
    if filename.endswith(".pmtiles"):
        return "application/vnd.pmtiles"
    if filename.endswith(".tar"):
        return "application/x-tar"
    if filename.endswith(".zst"):
        return "application/zstd"
    return "application/octet-stream"


@dataclass(frozen=True)
class _PlannedUpload:
    phase: str
    key: str
    local_path: Path
    bytes: int
    sha256: str
    content_type: str
    cache_control: str

    def as_dict(self, *, action: str) -> dict[str, Any]:
        return {
            "phase": self.phase,
            "action": action,
            "key": self.key,
            "bytes": self.bytes,
            "sha256": self.sha256,
            "content_type": self.content_type,
            "cache_control": self.cache_control,
        }


def _read_bucket_catalog(
    transport: S3UploadTransport,
    bucket: str,
    catalog_key: str,
) -> dict[str, Any] | None:
    getter = getattr(transport, "get_object", None)
    if getter is None:
        return None
    try:
        raw_bytes = getter(bucket, catalog_key)
    except Exception as exc:
        raise R2PublishError(
            f"GET failed while reading existing catalog '{catalog_key}' from R2 bucket '{bucket}': {exc}"
        ) from exc
    if raw_bytes is None:
        return None
    try:
        parsed = json.loads(raw_bytes.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise CatalogError(
            f"Existing R2 catalog s3://{bucket}/{catalog_key} is not valid UTF-8 JSON: {exc}"
        ) from exc
    return validate_catalog_dict(parsed)


def _upload_item(
    transport: S3UploadTransport,
    bucket: str,
    item: _PlannedUpload,
) -> tuple[str, dict[str, Any]]:
    try:
        existing = transport.head_object(bucket, item.key)
    except Exception as exc:
        raise R2PublishError(f"HEAD failed during {item.phase} phase for '{item.key}': {exc}") from exc

    unchanged = (
        existing is not None
        and existing.get("sha256") == item.sha256
        and int(existing.get("content_length", -1)) == item.bytes
        and (item.phase != "catalog" or existing.get("cache_control") == item.cache_control)
    )
    if unchanged:
        return "skipped", item.as_dict(action="skipped")

    if existing is not None and item.phase in ("artifact", "manifest"):
        # INVARIANT (N-02 / immutable CDN): never overwrite a published immutable artifact or
        # manifest.json in place when sha256/content_length differs; bump pack_version instead.
        raise R2PublishError(
            f"Refusing to overwrite immutable {item.phase} key '{item.key}' "
            f"(remote sha256={existing.get('sha256')!r}, bytes={existing.get('content_length')!r} "
            f"!= local sha256={item.sha256!r}, bytes={item.bytes}); "
            "bump pack_version before re-publishing changed artifacts or manifest"
        )

    try:
        transport.put_object(
            bucket=bucket,
            key=item.key,
            body_path=item.local_path,
            content_type=item.content_type,
            cache_control=item.cache_control,
            sha256_hex=item.sha256,
        )
    except Exception as exc:
        raise R2PublishError(
            f"PUT failed during {item.phase} phase for '{item.key}' (aborting before later phases): {exc}"
        ) from exc

    return "uploaded", item.as_dict(action="uploaded")


def publish_region_packs_to_r2(
    *,
    packs_dir: Path,
    bucket: str | None = None,
    transport: S3UploadTransport | None = None,
    dry_run: bool = False,
    path_prefix: str = "packs",
    catalog_key: str = "catalog.json",
    catalog_out: Path | None = None,
    display_names: Mapping[str, str] | None = None,
    generated_at: str | None = None,
    catalog_ttl_seconds: int = DEFAULT_CATALOG_TTL_SECONDS,
    merge_remote_catalog_url: str | None = None,
    remote_catalog_fetcher: Callable[[str], Mapping[str, Any]] | None = None,
    skip_routing_zst: bool = False,
    env: Mapping[str, str] | None = None,
) -> dict[str, Any]:
    if isinstance(catalog_ttl_seconds, bool) or catalog_ttl_seconds < 0:
        raise R2ConfigError(f"catalog_ttl_seconds must be an integer >= 0, got {catalog_ttl_seconds!r}")
    safe_catalog_key = validate_relative_path(catalog_key, "catalog_key", require_basename="catalog.json")

    entries_with_dirs = build_catalog_entries_with_dirs(
        packs_dir,
        path_prefix=path_prefix,
        display_names=display_names,
    )
    local_entries = [entry for entry, _pack_dir, _manifest in entries_with_dirs]

    resolved_transport: S3UploadTransport | None = transport
    if dry_run:
        source_env = os.environ if env is None else env
        resolved_bucket = (bucket or source_env.get("R2_BUCKET") or "<dry-run-bucket>").strip()
    elif resolved_transport is None:
        creds = R2Credentials.from_env(env, bucket_override=bucket)
        resolved_bucket = creds.bucket
        resolved_transport = Boto3R2Transport(creds)
    else:
        source_env = os.environ if env is None else env
        resolved_bucket = (bucket or source_env.get("R2_BUCKET") or "").strip()
        if not resolved_bucket:
            raise R2ConfigError("Bucket name is required (pass --bucket or set R2_BUCKET)")

    preflight_remote_catalog: Mapping[str, Any] | None = None
    if merge_remote_catalog_url is not None:
        validated_merge_url = validate_remote_catalog_url(merge_remote_catalog_url)
        if remote_catalog_fetcher is not None:
            preflight_remote_catalog = remote_catalog_fetcher(validated_merge_url)
            merge_catalog_packs(local_entries, preflight_remote_catalog, require_non_empty_remote=True)
        elif not dry_run and resolved_transport is not None:
            # Prefer strongly consistent S3 bucket read over CDN URL to avoid stale 5-min r2.dev cache.
            bucket_catalog = _read_bucket_catalog(resolved_transport, resolved_bucket, safe_catalog_key)
            if bucket_catalog is not None:
                merge_catalog_packs(local_entries, bucket_catalog, require_non_empty_remote=True)
                preflight_remote_catalog = bucket_catalog
            else:
                preflight_remote_catalog = fetch_remote_catalog(validated_merge_url, require_non_empty=True)
        else:
            preflight_remote_catalog = fetch_remote_catalog(validated_merge_url, require_non_empty=True)
    elif not dry_run and resolved_transport is not None:
        preflight_remote_catalog = _read_bucket_catalog(resolved_transport, resolved_bucket, safe_catalog_key)

    timestamp = generated_at or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    with tempfile.TemporaryDirectory(prefix="rpb-r2-") as tmp_dir:
        staged_catalog = catalog_out if catalog_out is not None else Path(tmp_dir) / "catalog.json"

        # INVARIANT (#135): upload artifacts first, then manifest.json, and catalog.json strictly LAST for atomic client cutover.
        artifact_uploads: list[_PlannedUpload] = []
        manifest_uploads: list[_PlannedUpload] = []
        effective_local_entries: list[dict[str, Any]] = []

        for entry, pack_dir, manifest in entries_with_dirs:
            manifest_key = entry["manifest_path"]
            pack_key_dir = manifest_key.rsplit("/", 1)[0]
            artifacts_map = manifest["artifacts"]
            resolved_pack_dir = pack_dir.resolve()
            seen_filenames: set[str] = set()
            for art_key_name, art_meta in sorted(artifacts_map.items(), key=lambda kv: str(kv[1].get("filename", ""))):
                if skip_routing_zst and art_key_name == "routing_tar_zst":
                    continue
                if not isinstance(art_meta, Mapping):
                    raise R2PublishError(f"Invalid artifact metadata for '{art_key_name}'")
                raw_filename = art_meta.get("filename")
                if not isinstance(raw_filename, str) or "/" in raw_filename:
                    raise R2PublishError(f"Unsafe artifact filename for '{art_key_name}': {raw_filename!r}")
                filename = validate_relative_path(raw_filename, f"artifacts.{art_key_name}.filename")
                if filename in seen_filenames:
                    continue
                seen_filenames.add(filename)
                art_key = validate_relative_path(f"{pack_key_dir}/{filename}", "artifact_key")
                art_path = pack_dir / filename
                if art_path.is_symlink() or not art_path.is_file():
                    raise R2PublishError(f"Refusing to publish non-regular or symlink artifact '{art_key}'")
                if art_path.resolve().parent != resolved_pack_dir:
                    raise R2PublishError(f"Refusing to publish artifact escaping pack directory: '{art_key}'")
                actual_sha = sha256_file(art_path)
                expected_sha = str(art_meta.get("sha256", ""))
                if actual_sha != expected_sha:
                    raise R2PublishError(
                        f"Refusing to publish {art_key}: local SHA-256 {actual_sha[:12]} != manifest {expected_sha[:12]}"
                    )
                artifact_uploads.append(
                    _PlannedUpload(
                        phase="artifact",
                        key=art_key,
                        local_path=art_path,
                        bytes=art_path.stat().st_size,
                        sha256=actual_sha,
                        content_type=_content_type_for(filename),
                        cache_control=IMMUTABLE_CACHE_CONTROL,
                    )
                )

            effective_entry = dict(entry)
            if skip_routing_zst and "routing_tar_zst" in artifacts_map:
                # INVARIANT (D-05): when routing.tar.zst is omitted from R2 upload, publish a
                # consistent manifest.json without artifacts.routing_tar_zst and update catalog digests/bytes.
                sanitized_manifest = dict(manifest)
                sanitized_artifacts = dict(artifacts_map)
                sanitized_artifacts.pop("routing_tar_zst", None)
                sanitized_manifest["artifacts"] = sanitized_artifacts
                manifest_file = write_manifest_json(
                    sanitized_manifest,
                    Path(tmp_dir) / "manifests" / entry["pack_id"] / "manifest.json",
                )
                manifest_sha = sha256_file(manifest_file)
                manifest_size = manifest_file.stat().st_size
                effective_entry["manifest_sha256"] = manifest_sha
                effective_entry["total_bytes"] = (
                    int(sanitized_artifacts["basemap_pmtiles"]["bytes"])
                    + int(sanitized_artifacts["routing_tar"]["bytes"])
                    + int(sanitized_artifacts["hex_index_bin_zst"]["bytes"])
                    + manifest_size
                )
            else:
                manifest_file = pack_dir / "manifest.json"
                manifest_sha = entry["manifest_sha256"]
                manifest_size = manifest_file.stat().st_size

            effective_local_entries.append(effective_entry)
            manifest_uploads.append(
                _PlannedUpload(
                    phase="manifest",
                    key=manifest_key,
                    local_path=manifest_file,
                    bytes=manifest_size,
                    sha256=manifest_sha,
                    content_type=_content_type_for("manifest.json"),
                    cache_control=IMMUTABLE_CACHE_CONTROL,
                )
            )

        def _stage_catalog(remote_source: Mapping[str, Any] | None) -> tuple[dict[str, Any], list[str], _PlannedUpload]:
            if remote_source is not None:
                catalog_packs, preserved_ids = merge_catalog_packs(
                    effective_local_entries,
                    remote_source,
                    require_non_empty_remote=(merge_remote_catalog_url is not None),
                )
            else:
                catalog_packs, preserved_ids = effective_local_entries, []
            built_catalog = validate_catalog_dict(
                {
                    "schema_version": CATALOG_SCHEMA_VERSION,
                    "generated_at": timestamp,
                    "packs": catalog_packs,
                }
            )
            write_catalog_json(built_catalog, staged_catalog)
            cat_sha256 = sha256_file(staged_catalog)
            cat_bytes = staged_catalog.stat().st_size
            cat_upload = _PlannedUpload(
                phase="catalog",
                key=safe_catalog_key,
                local_path=staged_catalog,
                bytes=cat_bytes,
                sha256=cat_sha256,
                content_type=_content_type_for("catalog.json"),
                cache_control=f"public, max-age={catalog_ttl_seconds}",
            )
            return built_catalog, preserved_ids, cat_upload

        if dry_run:
            catalog_dict, preserved_remote_pack_ids, catalog_upload = _stage_catalog(preflight_remote_catalog)
            ordered_plan = [*artifact_uploads, *manifest_uploads, catalog_upload]
            return {
                "status": "DRY_RUN",
                "dry_run": True,
                "skip_routing_zst": skip_routing_zst,
                "bucket": resolved_bucket,
                "pack_count": len(catalog_dict["packs"]),
                "local_pack_count": len(entries_with_dirs),
                "preserved_remote_pack_ids": preserved_remote_pack_ids,
                "catalog_key": safe_catalog_key,
                "catalog_sha256": catalog_upload.sha256,
                "uploaded_count": 0,
                "skipped_count": 0,
                "plan": [item.as_dict(action="would_upload") for item in ordered_plan],
            }

        assert resolved_transport is not None
        # INVARIANT (N-05): pre-check existing immutable manifests BEFORE uploading any phase-1
        # artifact so a rejected re-publish with changed content never uploads orphan artifacts.
        for manifest_item in manifest_uploads:
            try:
                existing_manifest = resolved_transport.head_object(resolved_bucket, manifest_item.key)
            except Exception as exc:
                raise R2PublishError(
                    f"HEAD failed during manifest pre-check for '{manifest_item.key}': {exc}"
                ) from exc
            if existing_manifest is not None and not (
                existing_manifest.get("sha256") == manifest_item.sha256
                and int(existing_manifest.get("content_length", -1)) == manifest_item.bytes
            ):
                raise R2PublishError(
                    f"Refusing to overwrite immutable manifest key '{manifest_item.key}' "
                    f"(remote sha256={existing_manifest.get('sha256')!r}, bytes={existing_manifest.get('content_length')!r} "
                    f"!= local sha256={manifest_item.sha256!r}, bytes={manifest_item.bytes}); "
                    "bump pack_version before re-publishing changed artifacts or manifest"
                )

        uploaded_count = 0
        skipped_count = 0
        executed_plan: list[dict[str, Any]] = []

        for item in [*artifact_uploads, *manifest_uploads]:
            outcome, record = _upload_item(resolved_transport, resolved_bucket, item)
            if outcome == "uploaded":
                uploaded_count += 1
            else:
                skipped_count += 1
            executed_plan.append(record)

        # Read and merge existing R2 catalog immediately before catalog PUT to minimize race window.
        if remote_catalog_fetcher is not None:
            fresh_remote: Mapping[str, Any] | None = preflight_remote_catalog
        else:
            bucket_catalog = _read_bucket_catalog(resolved_transport, resolved_bucket, safe_catalog_key)
            fresh_remote = bucket_catalog if bucket_catalog is not None else preflight_remote_catalog

        catalog_dict, preserved_remote_pack_ids, catalog_upload = _stage_catalog(fresh_remote)
        outcome, record = _upload_item(resolved_transport, resolved_bucket, catalog_upload)
        if outcome == "uploaded":
            uploaded_count += 1
        else:
            skipped_count += 1
        executed_plan.append(record)

        return {
            "status": "PUBLISHED",
            "dry_run": False,
            "skip_routing_zst": skip_routing_zst,
            "bucket": resolved_bucket,
            "pack_count": len(catalog_dict["packs"]),
            "local_pack_count": len(entries_with_dirs),
            "preserved_remote_pack_ids": preserved_remote_pack_ids,
            "catalog_key": safe_catalog_key,
            "catalog_sha256": catalog_upload.sha256,
            "uploaded_count": uploaded_count,
            "skipped_count": skipped_count,
            "plan": executed_plan,
        }
