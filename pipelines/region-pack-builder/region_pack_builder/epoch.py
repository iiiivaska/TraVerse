from __future__ import annotations

import hashlib
import json
import math
import re
from dataclasses import dataclass, field
from datetime import date
from pathlib import Path
from typing import Any, Mapping

PIPELINE_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_GRAPH_LUA_PATH = PIPELINE_ROOT / "config" / "graph.lua"
DEFAULT_EPOCH_CONFIG_PATH = PIPELINE_ROOT / "config" / "epoch_config.example.json"

_SAFE_TOKEN_RE = re.compile(r"^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$")
_HEX64_RE = re.compile(r"^[0-9a-f]{64}$")
_LEGACY_HEX_DENOM_DATE_RE = re.compile(r"\A(\d{4})([.-])(\d{2})\2(\d{2})(?:\2(\d{2}))?\Z", re.ASCII)

MIN_HEX_DENOMINATOR_VERSION = 2
MAX_HEX_DENOMINATOR_VERSION = 9_007_199_254_740_991
_MIN_DENOMINATOR_YEAR = 1970
_MAX_DENOMINATOR_YEAR = 9999

DEFAULT_BUILD_PARAMS: dict[str, Any] = {
    "include_bicycle": True,
    "include_driving": False,
    "include_pedestrian": False,
    "include_driveways": False,
    "shortcuts": False,
    "use_elevation": True,
    "search_cutoff_m": 500,
    "steps_factor": 50.0,
}

CYCLING_COSTING_PROFILES: dict[str, dict[str, Any]] = {
    "city": {
        "bicycle_type": "hybrid",
        "cycling_speed": 17.0,
        "use_roads": 0.10,
        "use_hills": 0.25,
        "avoid_bad_surfaces": 0.65,
        "use_ferry": 0.0,
        "use_living_streets": 0.85,
        "private_access_penalty": 4500.0,
        "gate_penalty": 1800.0,
        "alley_penalty": 600.0,
        "maneuver_penalty": 15.0,
        "steps_factor": 50.0,
    },
    "road": {
        "bicycle_type": "road",
        "cycling_speed": 25.0,
        "use_roads": 0.35,
        "use_hills": 0.45,
        "avoid_bad_surfaces": 1.0,
        "use_ferry": 0.0,
        "use_living_streets": 0.40,
        "private_access_penalty": 4500.0,
        "gate_penalty": 1800.0,
        "alley_penalty": 900.0,
        "maneuver_penalty": 20.0,
        "steps_factor": 50.0,
    },
    "gravel": {
        "bicycle_type": "cross",
        "cycling_speed": 20.0,
        "use_roads": 0.08,
        "use_hills": 0.55,
        "avoid_bad_surfaces": 0.15,
        "use_ferry": 0.0,
        "use_living_streets": 0.70,
        "private_access_penalty": 4500.0,
        "gate_penalty": 1200.0,
        "alley_penalty": 300.0,
        "maneuver_penalty": 15.0,
        "steps_factor": 50.0,
    },
}


class EpochConfigError(ValueError):
    pass


def _validate_calendar_ymd(year: int, month: int, day: int, field_name: str, raw: Any) -> None:
    if not (_MIN_DENOMINATOR_YEAR <= year <= _MAX_DENOMINATOR_YEAR):
        raise EpochConfigError(
            f"Invalid {field_name} year {year} in {raw!r}: expected [{_MIN_DENOMINATOR_YEAR}, {_MAX_DENOMINATOR_YEAR}]"
        )
    try:
        date(year, month, day)
    except ValueError as exc:
        raise EpochConfigError(f"Invalid calendar date in {field_name}: {raw!r}") from exc


def validate_hex_denominator_version_int(raw: Any, field_name: str = "hex_denominator_version") -> int:
    # INVARIANT (ADR-0008 §3.1): canonical hex_denominator_version is int >= 2 formatted as YYYYMMDD or YYYYMMDDNN <= 2^53-1
    if isinstance(raw, bool) or not isinstance(raw, int):
        raise EpochConfigError(
            f"Invalid {field_name}: expected canonical integer YYYYMMDD (>= {MIN_HEX_DENOMINATOR_VERSION}), "
            f"got {type(raw).__name__} ({raw!r})"
        )
    if raw < MIN_HEX_DENOMINATOR_VERSION or raw > MAX_HEX_DENOMINATOR_VERSION:
        raise EpochConfigError(
            f"Invalid {field_name}: {raw} out of range [{MIN_HEX_DENOMINATOR_VERSION}, {MAX_HEX_DENOMINATOR_VERSION}]"
        )
    if 10_000_101 <= raw <= 99_991_231:
        year, rem = divmod(raw, 10000)
        month, day = divmod(rem, 100)
        _validate_calendar_ymd(year, month, day, field_name, raw)
        return raw
    if 1_000_010_100 <= raw <= 9_999_123_199:
        ymd, _rev = divmod(raw, 100)
        year, rem = divmod(ymd, 10000)
        month, day = divmod(rem, 100)
        _validate_calendar_ymd(year, month, day, field_name, raw)
        return raw
    raise EpochConfigError(
        f"Invalid {field_name}: {raw!r} must be formatted as YYYYMMDD (8 digits) or YYYYMMDDNN (10 digits)"
    )


def parse_hex_denominator_version(raw: Any, field_name: str = "hex_denominator_version") -> int:
    if isinstance(raw, bool):
        raise EpochConfigError(f"Invalid {field_name}: boolean is not allowed ({raw!r})")
    if isinstance(raw, int):
        return validate_hex_denominator_version_int(raw, field_name)
    if isinstance(raw, str):
        match = _LEGACY_HEX_DENOM_DATE_RE.match(raw)
        if not match:
            raise EpochConfigError(
                f"Invalid legacy {field_name} string {raw!r}: expected 'YYYY.MM.DD', 'YYYY-MM-DD', "
                f"'YYYY.MM.DD.NN', or 'YYYY-MM-DD-NN'"
            )
        year, _sep, month, day, rev = match.groups()
        _validate_calendar_ymd(int(year), int(month), int(day), field_name, raw)
        normalized = int(f"{year}{month}{day}{rev or ''}")
        return validate_hex_denominator_version_int(normalized, field_name)
    raise EpochConfigError(
        f"Invalid {field_name}: expected canonical integer YYYYMMDD or legacy date string, "
        f"got {type(raw).__name__} ({raw!r})"
    )


def _as_finite_float(value: Any, name: str) -> float:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise EpochConfigError(f"Invalid coordinate {name}: expected number, got {type(value).__name__}")
    f = float(value)
    if not math.isfinite(f):
        raise EpochConfigError(f"Invalid coordinate {name}: must be finite")
    return f


@dataclass(frozen=True)
class BBox:
    min_lon: float
    min_lat: float
    max_lon: float
    max_lat: float

    def __post_init__(self) -> None:
        min_lon = _as_finite_float(self.min_lon, "min_lon")
        min_lat = _as_finite_float(self.min_lat, "min_lat")
        max_lon = _as_finite_float(self.max_lon, "max_lon")
        max_lat = _as_finite_float(self.max_lat, "max_lat")
        if min_lon < -180.0 or max_lon > 180.0:
            raise EpochConfigError(f"Longitude out of [-180, 180]: [{min_lon}, {max_lon}]")
        if min_lat < -90.0 or max_lat > 90.0:
            raise EpochConfigError(f"Latitude out of [-90, 90]: [{min_lat}, {max_lat}]")
        if min_lon >= max_lon:
            raise EpochConfigError(f"Empty or inverted longitude bbox: min_lon={min_lon} >= max_lon={max_lon}")
        if min_lat >= max_lat:
            raise EpochConfigError(f"Empty or inverted latitude bbox: min_lat={min_lat} >= max_lat={max_lat}")

    @classmethod
    def from_values(cls, min_lon: float, min_lat: float, max_lon: float, max_lat: float) -> "BBox":
        return cls(
            min_lon=_as_finite_float(min_lon, "min_lon"),
            min_lat=_as_finite_float(min_lat, "min_lat"),
            max_lon=_as_finite_float(max_lon, "max_lon"),
            max_lat=_as_finite_float(max_lat, "max_lat"),
        )

    @classmethod
    def from_dict(cls, raw: Mapping[str, Any]) -> "BBox":
        if not isinstance(raw, Mapping):
            raise EpochConfigError("bbox must be an object")
        for key in ("min_lon", "min_lat", "max_lon", "max_lat"):
            if key not in raw:
                raise EpochConfigError(f"bbox missing required key '{key}'")
        return cls.from_values(raw["min_lon"], raw["min_lat"], raw["max_lon"], raw["max_lat"])

    @classmethod
    def parse_csv(cls, raw: str) -> "BBox":
        parts = [p.strip() for p in raw.split(",")]
        if len(parts) != 4:
            raise EpochConfigError(f"Expected bbox 'min_lon,min_lat,max_lon,max_lat', got '{raw}'")
        try:
            vals = [float(p) for p in parts]
        except ValueError as exc:
            raise EpochConfigError(f"Non-numeric bbox value in '{raw}'") from exc
        return cls.from_values(vals[0], vals[1], vals[2], vals[3])

    def as_dict(self) -> dict[str, float]:
        return {
            "min_lon": self.min_lon,
            "min_lat": self.min_lat,
            "max_lon": self.max_lon,
            "max_lat": self.max_lat,
        }

    def as_csv(self) -> str:
        return f"{self.min_lon},{self.min_lat},{self.max_lon},{self.max_lat}"

    def intersects(self, other: "BBox") -> bool:
        return not (
            self.max_lon <= other.min_lon
            or other.max_lon <= self.min_lon
            or self.max_lat <= other.min_lat
            or other.max_lat <= self.min_lat
        )


@dataclass(frozen=True)
class EpochConfig:
    epoch_name: str
    osm_snapshot_timestamp: str
    osm_snapshot_sha256: str
    valhalla_version: str
    valhalla_graph_schema_version: str
    h3_library_version: str
    hex_denominator_version: int
    min_compatible_abi_version: int = 1
    build_params: dict[str, Any] = field(default_factory=lambda: dict(DEFAULT_BUILD_PARAMS))

    def __post_init__(self) -> None:
        if not _SAFE_TOKEN_RE.match(self.epoch_name):
            raise EpochConfigError(f"Invalid epoch_name: {self.epoch_name!r}")
        if not self.osm_snapshot_timestamp or not isinstance(self.osm_snapshot_timestamp, str):
            raise EpochConfigError("osm_snapshot_timestamp must be a non-empty string")
        if self.osm_snapshot_sha256 and not _HEX64_RE.match(self.osm_snapshot_sha256):
            raise EpochConfigError("osm_snapshot_sha256 must be 64 lowercase hex chars")
        for attr in ("valhalla_version", "valhalla_graph_schema_version", "h3_library_version"):
            val = getattr(self, attr)
            if not isinstance(val, str) or not val.strip():
                raise EpochConfigError(f"{attr} must be a non-empty string")
        validate_hex_denominator_version_int(self.hex_denominator_version, "hex_denominator_version")
        if isinstance(self.min_compatible_abi_version, bool) or not isinstance(self.min_compatible_abi_version, int) or self.min_compatible_abi_version < 1:
            raise EpochConfigError("min_compatible_abi_version must be an integer >= 1")
        if not isinstance(self.build_params, Mapping):
            raise EpochConfigError("build_params must be a mapping")

    @classmethod
    def from_dict(cls, raw: Mapping[str, Any]) -> "EpochConfig":
        if not isinstance(raw, Mapping):
            raise EpochConfigError("Epoch config must be a JSON object")
        merged_params = dict(DEFAULT_BUILD_PARAMS)
        if "build_params" in raw:
            if not isinstance(raw["build_params"], Mapping):
                raise EpochConfigError("build_params must be a JSON object")
            merged_params.update(raw["build_params"])
        required = (
            "epoch_name",
            "osm_snapshot_timestamp",
            "valhalla_version",
            "valhalla_graph_schema_version",
            "h3_library_version",
            "hex_denominator_version",
        )
        for key in required:
            if key not in raw:
                raise EpochConfigError(f"Epoch config missing required key '{key}'")
        raw_abi = raw.get("min_compatible_abi_version", 1)
        if isinstance(raw_abi, bool) or not isinstance(raw_abi, int):
            raise EpochConfigError(f"min_compatible_abi_version must be an integer >= 1, got {raw_abi!r}")
        hex_denom_ver = parse_hex_denominator_version(raw["hex_denominator_version"], "hex_denominator_version")
        return cls(
            epoch_name=str(raw["epoch_name"]),
            osm_snapshot_timestamp=str(raw["osm_snapshot_timestamp"]),
            osm_snapshot_sha256=str(raw.get("osm_snapshot_sha256", "")),
            valhalla_version=str(raw["valhalla_version"]),
            valhalla_graph_schema_version=str(raw["valhalla_graph_schema_version"]),
            h3_library_version=str(raw["h3_library_version"]),
            hex_denominator_version=hex_denom_ver,
            min_compatible_abi_version=raw_abi,
            build_params=merged_params,
        )

    @classmethod
    def from_json_file(cls, path: Path) -> "EpochConfig":
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise EpochConfigError(f"Failed to load epoch config from {path}: {exc}") from exc
        return cls.from_dict(data)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(256 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def compute_graph_epoch_id(
    config: EpochConfig,
    graph_lua_path: Path = DEFAULT_GRAPH_LUA_PATH,
) -> tuple[str, str, str]:
    if not graph_lua_path.is_file():
        raise EpochConfigError(f"Missing graph.lua at {graph_lua_path}")
    graph_lua_sha256 = sha256_file(graph_lua_path)

    # INVARIANT (#35): epoch fingerprint binds OSM snapshot, Valhalla build version, graph.lua, and build flags
    canonical_payload = {
        "epoch_name": config.epoch_name,
        "osm_snapshot_timestamp": config.osm_snapshot_timestamp,
        "osm_snapshot_sha256": config.osm_snapshot_sha256,
        "valhalla_version": config.valhalla_version,
        "valhalla_graph_schema_version": config.valhalla_graph_schema_version,
        "graph_lua_sha256": graph_lua_sha256,
        "build_params": dict(config.build_params),
    }
    encoded = json.dumps(canonical_payload, sort_keys=True, separators=(",", ":"), ensure_ascii=True).encode("utf-8")
    fingerprint_sha256 = hashlib.sha256(encoded).hexdigest()
    graph_epoch_id = f"{config.epoch_name}-{fingerprint_sha256[:12]}"
    return graph_epoch_id, fingerprint_sha256, graph_lua_sha256


def generate_valhalla_config(
    *,
    tile_dir: str,
    tile_extract: str,
    graph_lua_path: Path = DEFAULT_GRAPH_LUA_PATH,
    concurrency: int = 8,
    elevation_dir: str = "",
) -> dict[str, Any]:
    if not graph_lua_path.is_file():
        raise EpochConfigError(f"Missing graph.lua at {graph_lua_path}")
    if concurrency < 1:
        raise EpochConfigError("concurrency must be >= 1")
    graph_lua_sha256 = sha256_file(graph_lua_path)
    return {
        "mjolnir": {
            "tile_dir": tile_dir,
            "tile_extract": tile_extract,
            "concurrency": concurrency,
            "admin": "",
            "timezone": "",
            "landmarks": "",
            "global_synchronized_cache": False,
            "use_lru_mem_cache": False,
            "include_bicycle": True,
            "include_driving": False,
            "include_pedestrian": False,
            "include_driveways": False,
            "shortcuts": False,
            "graph_lua_name": str(graph_lua_path.resolve()),
            "elevation": elevation_dir,
        },
        "loki": {
            "use_connectivity": True,
            "actions": ["locate", "route", "trace_route", "trace_attributes", "height"],
        },
        "thor": {
            "max_reserved_labels_count_astar": 2000000,
        },
        "service_limits": {
            "bicycle": {
                "max_distance": 500000.0,
                "max_locations": 50,
            },
            "trace": {
                "max_distance": 200000.0,
                "max_shape": 16000,
            },
        },
        "traverse": {
            "search_cutoff_m": 500,
            "steps_factor": 50.0,
            "graph_lua_sha256": graph_lua_sha256,
            "costing_profiles": CYCLING_COSTING_PROFILES,
        },
    }
