from __future__ import annotations

import http.client
import json
import os
import re
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable, Mapping, Sequence
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlparse
from urllib.request import HTTPRedirectHandler, Request, build_opener

from region_pack_builder.epoch import BBox, EpochConfigError, parse_hex_denominator_version, sha256_file
from region_pack_builder.manifest import ManifestError, validate_region_pack

CATALOG_SCHEMA_VERSION = 1

_STRICT_PACK_ID_RE = re.compile(r"\A[a-z0-9][a-z0-9_-]{0,95}\Z")
_SAFE_PATH_SEGMENT_RE = re.compile(r"\A[a-zA-Z0-9._-]{1,128}\Z")
_HEX64_RE = re.compile(r"\A[0-9a-f]{64}\Z")

_DEFAULT_DISPLAY_NAMES: dict[str, str] = {
    "by-hm-minsk": "Минск",
    "ru-bel-belgorod": "Белгородская область",
    "ru-bry-bryansk": "Брянская область",
    "ru-iva-ivanovo": "Ивановская область",
    "ru-klu-kaluga": "Калужская область",
    "ru-kos-kostroma": "Костромская область",
    "ru-krs-kursk": "Курская область",
    "ru-lip-lipetsk": "Липецкая область",
    "ru-mos-region": "Московская область",
    "ru-mow-moscow": "Москва",
    "ru-mow-moscow-center": "Moscow Center",
    "ru-orl-oryol": "Орловская область",
    "ru-rya-ryazan": "Рязанская область",
    "ru-smo-smolensk": "Смоленская область",
    "ru-spe-saint-petersburg": "Санкт-Петербург",
    "ru-tam-tambov": "Тамбовская область",
    "ru-tul-tula": "Тульская область",
    "ru-tve-tver": "Тверская область",
    "ru-vla-vladimir": "Владимирская область",
    "ru-vor-voronezh": "Воронежская область",
    "ru-yar-yaroslavl": "Ярославская область",
}

CFO_LEGACY_PACK_MIGRATION: dict[str, tuple[str, ...]] = {
    "ru-mow-moscow-center": ("ru-mow-moscow",),
    "ru-klu-tula-ryazan": ("ru-klu-kaluga", "ru-tul-tula", "ru-rya-ryazan"),
    "ru-bel-kursk-bryansk": ("ru-bel-belgorod", "ru-krs-kursk", "ru-bry-bryansk", "ru-orl-oryol"),
    "ru-tve-smolensk": ("ru-tve-tver", "ru-smo-smolensk"),
    "ru-vla-ivanovo-kostroma": ("ru-vla-vladimir", "ru-iva-ivanovo", "ru-kos-kostroma"),
    "ru-lip-tambov": ("ru-lip-lipetsk", "ru-tam-tambov"),
}
_MAX_REMOTE_CATALOG_BYTES = 10 * 1024 * 1024
_LOOPBACK_HOSTS = frozenset({"localhost", "127.0.0.1", "::1"})


class CatalogError(ValueError):
    pass


def validate_release_seq(value: Any, field: str = "release_seq") -> int:
    seq = _validate_int(value, field, minimum=1)
    if seq > 2**31 - 1:
        raise CatalogError(f"{field} exceeds the signed 32-bit limit")
    return seq


def validate_strict_pack_id(raw: Any, field_name: str = "pack_id") -> str:
    if not isinstance(raw, str) or not _STRICT_PACK_ID_RE.match(raw):
        raise CatalogError(f"Invalid {field_name}: {raw!r} (must match ^[a-z0-9][a-z0-9_-]*$)")
    return raw


def validate_relative_path(raw: Any, field_name: str, *, require_basename: str | None = None) -> str:
    if not isinstance(raw, str) or not raw:
        raise CatalogError(f"Invalid {field_name}: must be a non-empty relative path")
    if raw.startswith("/") or raw.endswith("/") or "\\" in raw or ".." in raw:
        raise CatalogError(f"Unsafe relative path for {field_name}: {raw!r}")
    if any(ch in raw for ch in (":", "?", "#", "\x00")) or any(ch.isspace() for ch in raw):
        raise CatalogError(f"Unsafe characters in {field_name}: {raw!r}")
    segments = raw.split("/")
    for seg in segments:
        if not seg or seg in (".", "..") or not _SAFE_PATH_SEGMENT_RE.match(seg):
            raise CatalogError(f"Unsafe path segment {seg!r} in {field_name}: {raw!r}")
    if require_basename is not None and segments[-1] != require_basename:
        raise CatalogError(f"{field_name} must end with '{require_basename}', got {raw!r}")
    return raw


def _validate_non_empty_str(raw: Any, field_name: str) -> str:
    if not isinstance(raw, str) or not raw.strip():
        raise CatalogError(f"Field '{field_name}' must be a non-empty string")
    return raw


def _validate_int(raw: Any, field_name: str, *, minimum: int = 0) -> int:
    if isinstance(raw, bool) or not isinstance(raw, int) or raw < minimum:
        raise CatalogError(f"Field '{field_name}' must be an integer >= {minimum}, got {raw!r}")
    return raw


def _validate_hex64(raw: Any, field_name: str) -> str:
    if not isinstance(raw, str) or not _HEX64_RE.match(raw):
        raise CatalogError(f"Invalid SHA-256 hex digest for '{field_name}': {raw!r}")
    return raw


def default_display_name(pack_id: str) -> str:
    if pack_id in _DEFAULT_DISPLAY_NAMES:
        return _DEFAULT_DISPLAY_NAMES[pack_id]
    parts = [tok for tok in re.split(r"[-_]+", pack_id) if tok]
    if len(parts) > 2 and len(parts[0]) == 2 and len(parts[1]) in (2, 3):
        parts = parts[2:]
    return " ".join(tok.capitalize() for tok in parts) or pack_id


def validate_catalog_dict(raw: Mapping[str, Any]) -> dict[str, Any]:
    if not isinstance(raw, Mapping):
        raise CatalogError("catalog.json root must be a JSON object")
    schema_version = _validate_int(raw.get("schema_version"), "schema_version", minimum=1)
    if schema_version != CATALOG_SCHEMA_VERSION:
        raise CatalogError(f"Unsupported catalog schema_version: {schema_version}")
    generated_at = _validate_non_empty_str(raw.get("generated_at"), "generated_at")
    packs_raw = raw.get("packs")
    if not isinstance(packs_raw, list):
        raise CatalogError("Field 'packs' must be a JSON array")

    seen_ids: set[str] = set()
    validated_packs: list[dict[str, Any]] = []
    for idx, item in enumerate(packs_raw):
        if not isinstance(item, Mapping):
            raise CatalogError(f"packs[{idx}] must be a JSON object")
        pack_id = validate_strict_pack_id(item.get("pack_id"), f"packs[{idx}].pack_id")
        if pack_id in seen_ids:
            raise CatalogError(f"Duplicate pack_id in catalog: {pack_id!r}")
        seen_ids.add(pack_id)

        display_name = _validate_non_empty_str(item.get("display_name"), f"packs[{idx}].display_name")
        try:
            bbox = BBox.from_dict(item.get("bbox"))  # type: ignore[arg-type]
        except EpochConfigError as exc:
            raise CatalogError(f"Invalid bbox for pack '{pack_id}': {exc}") from exc

        total_bytes = _validate_int(item.get("total_bytes"), f"packs[{idx}].total_bytes", minimum=1)
        hex_count = _validate_int(item.get("hex_count"), f"packs[{idx}].hex_count", minimum=0)
        manifest_path = validate_relative_path(
            item.get("manifest_path"),
            f"packs[{idx}].manifest_path",
            require_basename="manifest.json",
        )
        manifest_sha256 = _validate_hex64(item.get("manifest_sha256"), f"packs[{idx}].manifest_sha256")
        epoch = _validate_non_empty_str(item.get("epoch"), f"packs[{idx}].epoch")
        order: dict[str, Any] = {}
        if "hex_denominator_version" in item:
            try:
                order["hex_denominator_version"] = parse_hex_denominator_version(
                    item["hex_denominator_version"], f"packs[{idx}].hex_denominator_version"
                )
            except EpochConfigError as exc:
                raise CatalogError(str(exc)) from exc
        if "release_seq" in item:
            order["release_seq"] = validate_release_seq(item["release_seq"])
        if "rollback_from_seq" in item:
            source = validate_release_seq(item["rollback_from_seq"], "rollback_from_seq")
            if source >= order.get("release_seq", 0):
                raise CatalogError("rollback_from_seq requires a higher release_seq")
            order["rollback_from_seq"] = source
        if "deprecated" in item:
            dep_val = item["deprecated"]
            if not isinstance(dep_val, bool):
                raise CatalogError(f"Field 'packs[{idx}].deprecated' must be a boolean, got {dep_val!r}")
            order["deprecated"] = dep_val
        if "superseded_by" in item:
            raw_sup = item["superseded_by"]
            if not isinstance(raw_sup, list) or not raw_sup:
                raise CatalogError(f"Field 'packs[{idx}].superseded_by' must be a non-empty list of pack_ids")
            sup_ids: list[str] = []
            seen_sup: set[str] = set()
            for s_idx, raw_sid in enumerate(raw_sup):
                sid = validate_strict_pack_id(raw_sid, f"packs[{idx}].superseded_by[{s_idx}]")
                if sid == pack_id:
                    raise CatalogError(f"packs[{idx}].superseded_by must not reference itself ({pack_id!r})")
                if sid in seen_sup:
                    raise CatalogError(f"Duplicate pack_id {sid!r} in packs[{idx}].superseded_by")
                seen_sup.add(sid)
                sup_ids.append(sid)
            if not order.get("deprecated", False):
                raise CatalogError(f"packs[{idx}].superseded_by requires deprecated=true")
            order["superseded_by"] = sup_ids

        validated_packs.append(
            {
                "pack_id": pack_id,
                "display_name": display_name,
                "bbox": bbox.as_dict(),
                "total_bytes": total_bytes,
                "hex_count": hex_count,
                "manifest_path": manifest_path,
                "manifest_sha256": manifest_sha256,
                "epoch": epoch,
                **order,
            }
        )

    return {
        "schema_version": schema_version,
        "generated_at": generated_at,
        "packs": validated_packs,
    }


def _catalog_object(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    fields = dict(pairs)
    if len(fields) != len(pairs):
        raise CatalogError("Duplicate field in catalog.json")
    return fields


def validate_catalog_file(catalog_path: Path) -> dict[str, Any]:
    if not catalog_path.is_file() or catalog_path.is_symlink():
        raise CatalogError(f"Missing catalog.json at {catalog_path}")
    try:
        raw = json.loads(catalog_path.read_text(encoding="utf-8"), object_pairs_hook=_catalog_object)
    except (OSError, json.JSONDecodeError) as exc:
        raise CatalogError(f"Corrupt catalog.json at {catalog_path}: {exc}") from exc
    validated = validate_catalog_dict(raw)
    return {
        "status": "PASS",
        "schema_version": validated["schema_version"],
        "generated_at": validated["generated_at"],
        "pack_count": len(validated["packs"]),
        "pack_ids": [p["pack_id"] for p in validated["packs"]],
        "catalog_sha256": sha256_file(catalog_path),
    }


def write_catalog_json(catalog: Mapping[str, Any], out_path: Path) -> Path:
    validated = validate_catalog_dict(catalog)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(out_path.suffix + ".tmp")
    text = json.dumps(validated, sort_keys=True, indent=2, ensure_ascii=False) + "\n"
    with open(tmp_path, "wb") as f:
        f.write(text.encode("utf-8"))
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp_path, out_path)
    return out_path


def discover_pack_dirs(packs_dir: Path) -> list[Path]:
    if not packs_dir.is_dir():
        raise CatalogError(f"Packs directory does not exist: {packs_dir}")
    if (packs_dir / "manifest.json").is_file():
        return [packs_dir]
    found: list[Path] = []
    for child in sorted(packs_dir.iterdir(), key=lambda p: p.name):
        if child.name.startswith(".") or child.is_symlink() or not child.is_dir():
            continue
        if (child / "manifest.json").is_file():
            found.append(child)
    if not found:
        raise CatalogError(f"No Region Pack directories with manifest.json found under {packs_dir}")
    return found


def download_bytes(artifacts: Mapping[str, Any], manifest_size: int) -> int:
    """Count client downloads from the validated effective manifest, excluding routing.tar.zst."""
    total = _validate_int(manifest_size, "manifest_size", minimum=0)
    keys = ("basemap_pmtiles", "routing_tar", "hex_index_bin_zst")
    if "routing_tvba" in artifacts:
        keys += ("routing_tvba",)
    if "areas_index_json_zst" in artifacts:
        keys += ("areas_index_json_zst",)
    for key in keys:
        meta = artifacts.get(key)
        if not isinstance(meta, Mapping):
            raise CatalogError(f"Artifact metadata '{key}' must be a mapping")
        total += _validate_int(meta.get("bytes"), f"artifacts.{key}.bytes", minimum=0)
    return total


def build_catalog_entries_with_dirs(
    packs_dir: Path,
    *,
    path_prefix: str = "packs",
    display_names: Mapping[str, str] | None = None,
) -> list[tuple[dict[str, Any], Path, dict[str, Any]]]:
    normalized_prefix = path_prefix.strip("/") if path_prefix else ""
    if normalized_prefix:
        validate_relative_path(normalized_prefix, "path_prefix")

    pack_dirs = discover_pack_dirs(packs_dir)
    name_overrides = dict(display_names or {})
    results: list[tuple[dict[str, Any], Path, dict[str, Any]]] = []
    seen_ids: set[str] = set()

    for pack_dir in pack_dirs:
        try:
            report = validate_region_pack(pack_dir)
        except ManifestError as exc:
            raise CatalogError(f"Region Pack validation failed for {pack_dir}: {exc}") from exc
        manifest = report["manifest"]
        pack_id = validate_strict_pack_id(manifest["pack_id"])
        if pack_id in seen_ids:
            raise CatalogError(f"Duplicate pack_id discovered in {packs_dir}: {pack_id!r}")
        seen_ids.add(pack_id)

        pack_version = str(manifest["pack_version"])
        manifest_file = pack_dir / "manifest.json"
        manifest_sha256 = sha256_file(manifest_file)
        artifacts = manifest["artifacts"]
        required_bytes = download_bytes(artifacts, manifest_file.stat().st_size)
        prefix_parts = [normalized_prefix, pack_id, pack_version, "manifest.json"] if normalized_prefix else [pack_id, pack_version, "manifest.json"]
        manifest_rel = validate_relative_path("/".join(prefix_parts), "manifest_path", require_basename="manifest.json")

        entry = {
            "pack_id": pack_id,
            "display_name": name_overrides.get(pack_id, default_display_name(pack_id)),
            "bbox": manifest["bbox"],
            "total_bytes": required_bytes,
            "hex_count": int(artifacts["hex_index_bin_zst"]["hex_count"]),
            "manifest_path": manifest_rel,
            "manifest_sha256": manifest_sha256,
            "epoch": str(manifest["graph_epoch_id"]),
            "hex_denominator_version": report["hex_denominator_version"],
        }
        results.append((entry, pack_dir, manifest))

    results.sort(key=lambda item: item[0]["pack_id"])
    return results


def validate_remote_catalog_url(raw_url: str) -> str:
    if not isinstance(raw_url, str) or not raw_url.strip():
        raise CatalogError("Remote catalog URL must be a non-empty string")
    url = raw_url.strip()
    parsed = urlparse(url)
    if parsed.username or parsed.password:
        raise CatalogError("Remote catalog URL must not embed credentials")
    host = (parsed.hostname or "").lower()
    if not host:
        raise CatalogError(f"Remote catalog URL is missing host: {url!r}")
    if parsed.scheme == "https":
        return url
    if parsed.scheme == "http" and host in _LOOPBACK_HOSTS:
        return url
    raise CatalogError(
        f"Remote catalog URL must use https:// (or http:// on loopback), got {url!r}"
    )


class _ValidatedRedirectHandler(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):  # type: ignore[override]
        resolved = urljoin(req.full_url, newurl)
        validate_remote_catalog_url(resolved)
        orig_scheme = urlparse(req.full_url).scheme.lower()
        new_scheme = urlparse(resolved).scheme.lower()
        if orig_scheme == "https" and new_scheme != "https":
            raise CatalogError(
                f"Refusing insecure redirect downgrade from {req.full_url!r} to {resolved!r}"
            )
        return super().redirect_request(req, fp, code, msg, headers, resolved)


def fetch_remote_catalog(
    url: str,
    *,
    timeout: float = 30.0,
    require_non_empty: bool = True,
) -> dict[str, Any]:
    validated_url = validate_remote_catalog_url(url)
    request = Request(
        validated_url,
        headers={
            "User-Agent": "TraVerse-RegionPackBuilder/1 (github.com/iiiivaska/TraVerse)",
            "Accept": "application/json",
            "Cache-Control": "no-cache",
            "Pragma": "no-cache",
        },
    )
    opener = build_opener(_ValidatedRedirectHandler())
    try:
        with opener.open(request, timeout=timeout) as response:
            raw_bytes = response.read(_MAX_REMOTE_CATALOG_BYTES + 1)
    except HTTPError as exc:
        raise CatalogError(
            f"Failed to fetch remote catalog {validated_url}: HTTP {exc.code}"
        ) from exc
    except (URLError, TimeoutError, http.client.HTTPException, OSError) as exc:
        raise CatalogError(
            f"Failed to fetch remote catalog {validated_url}: {exc}"
        ) from exc

    if len(raw_bytes) > _MAX_REMOTE_CATALOG_BYTES:
        raise CatalogError(
            f"Remote catalog {validated_url} exceeds max size ({_MAX_REMOTE_CATALOG_BYTES} bytes)"
        )
    try:
        parsed = json.loads(raw_bytes.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise CatalogError(
            f"Remote catalog {validated_url} is not valid UTF-8 JSON: {exc}"
        ) from exc
    validated = validate_catalog_dict(parsed)
    if require_non_empty and not validated["packs"]:
        raise CatalogError(
            f"Remote catalog {validated_url} contains an empty 'packs' list; refusing to merge"
        )
    return validated


def merge_catalog_packs(
    local_packs: Sequence[Mapping[str, Any]],
    remote_catalog: Mapping[str, Any],
    *,
    require_non_empty_remote: bool = False,
) -> tuple[list[dict[str, Any]], list[str]]:
    validated_remote = validate_catalog_dict(remote_catalog)
    if require_non_empty_remote and not validated_remote["packs"]:
        raise CatalogError("Remote catalog contains an empty 'packs' list; refusing to merge")
    merged: dict[str, dict[str, Any]] = {
        entry["pack_id"]: dict(entry) for entry in validated_remote["packs"]
    }
    local_ids: set[str] = set()
    validated_local = validate_catalog_dict({**validated_remote, "packs": list(local_packs)})
    for entry in validated_local["packs"]:
        pack_id = entry["pack_id"]
        prior = merged.get(pack_id)
        if prior and "release_seq" in prior:
            # A stateless merge cannot authorize a different release or silently drop a verified sequence.
            binding = ("release_seq", "manifest_path", "manifest_sha256", "rollback_from_seq")
            if any(entry.get(key) != prior.get(key) for key in binding):
                raise CatalogError(f"Ordered replacement of {pack_id!r} requires the publisher ledger")
        local_ids.add(pack_id)
        merged[pack_id] = dict(entry)

    preserved_remote_ids = sorted(
        entry["pack_id"]
        for entry in validated_remote["packs"]
        if entry["pack_id"] not in local_ids
    )
    ordered = [merged[pid] for pid in sorted(merged)]
    return ordered, preserved_remote_ids


def build_catalog_from_packs_dir(
    packs_dir: Path,
    *,
    output_path: Path | None = None,
    path_prefix: str = "packs",
    display_names: Mapping[str, str] | None = None,
    generated_at: str | None = None,
    merge_remote_catalog_url: str | None = None,
    remote_catalog_fetcher: Callable[[str], Mapping[str, Any]] | None = None,
) -> dict[str, Any]:
    entries_with_dirs = build_catalog_entries_with_dirs(
        packs_dir,
        path_prefix=path_prefix,
        display_names=display_names,
    )
    packs = [entry for entry, _pack_dir, _manifest in entries_with_dirs]
    if merge_remote_catalog_url is not None:
        validated_url = validate_remote_catalog_url(merge_remote_catalog_url)
        fetcher = remote_catalog_fetcher or fetch_remote_catalog
        remote_catalog = fetcher(validated_url)
        packs, _preserved = merge_catalog_packs(
            packs, remote_catalog, require_non_empty_remote=True
        )

    timestamp = generated_at or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    catalog = validate_catalog_dict(
        {
            "schema_version": CATALOG_SCHEMA_VERSION,
            "generated_at": timestamp,
            "packs": packs,
        }
    )
    if output_path is not None:
        write_catalog_json(catalog, output_path)
    return catalog


def parse_display_name_args(raw_pairs: Sequence[str]) -> dict[str, str]:
    parsed: dict[str, str] = {}
    for pair in raw_pairs:
        if "=" not in pair:
            raise CatalogError(f"Invalid --display-name entry (expected pack_id=Display Name): {pair!r}")
        pid, label = pair.split("=", 1)
        pid = validate_strict_pack_id(pid.strip(), "display_name pack_id")
        label = _validate_non_empty_str(label.strip(), f"display_name[{pid}]")
        parsed[pid] = label
    return parsed
