from __future__ import annotations

import gzip
import hashlib
import math
import re
import struct
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Mapping, Sequence
from urllib.parse import urlparse

from region_pack_builder.epoch import BBox
from region_pack_builder.hex_index import MAX_DEM_ELEVATION_M, MIN_DEM_ELEVATION_M

VALID_SRTM_SIDES = (1201, 3601)
_SKADI_NAME_RE = re.compile(r"^([NS])(\d{2})([EW])(\d{3})(?:\.hgt(?:\.gz)?)?$")


class DemError(ValueError):
    pass


def skadi_tile_name(lat_floor: int, lon_floor: int) -> str:
    if isinstance(lat_floor, bool) or not isinstance(lat_floor, int):
        raise DemError(f"lat_floor must be int, got {lat_floor!r}")
    if isinstance(lon_floor, bool) or not isinstance(lon_floor, int):
        raise DemError(f"lon_floor must be int, got {lon_floor!r}")
    if lat_floor < -90 or lat_floor > 89:
        raise DemError(f"lat_floor out of SRTM range [-90, 89]: {lat_floor}")
    if lon_floor < -180 or lon_floor > 179:
        raise DemError(f"lon_floor out of SRTM range [-180, 179]: {lon_floor}")
    ns = "N" if lat_floor >= 0 else "S"
    ew = "E" if lon_floor >= 0 else "W"
    return f"{ns}{abs(lat_floor):02d}{ew}{abs(lon_floor):03d}"


def skadi_tile_rel_path(lat_floor: int, lon_floor: int) -> str:
    name = skadi_tile_name(lat_floor, lon_floor)
    return f"{name[:3]}/{name}.hgt.gz"


def skadi_tile_url(base_url: str, lat_floor: int, lon_floor: int) -> str:
    if not isinstance(base_url, str) or not base_url.strip():
        raise DemError("dem_base_url must be a non-empty string")
    return f"{base_url.rstrip('/')}/{skadi_tile_rel_path(lat_floor, lon_floor)}"


def parse_skadi_tile_name(path_or_url: str) -> tuple[int, int]:
    if not isinstance(path_or_url, str) or not path_or_url.strip():
        raise DemError("SRTM tile path/URL must be a non-empty string")
    parsed = urlparse(path_or_url)
    candidate = Path(parsed.path if parsed.scheme else path_or_url).name
    match = _SKADI_NAME_RE.match(candidate)
    if not match:
        raise DemError(f"Cannot parse SRTM Skadi tile coordinates from {path_or_url!r}")
    ns, lat_digits, ew, lon_digits = match.groups()
    lat_mag = int(lat_digits)
    lon_mag = int(lon_digits)
    if (ns == "S" and lat_mag == 0) or (ew == "W" and lon_mag == 0):
        raise DemError(f"Non-canonical negative-zero SRTM tile name: {candidate!r}")
    lat_floor = lat_mag if ns == "N" else -lat_mag
    lon_floor = lon_mag if ew == "E" else -lon_mag
    # Validate bounds through canonical formatter
    skadi_tile_name(lat_floor, lon_floor)
    return (lat_floor, lon_floor)


def srtm_tiles_for_bbox(bbox: Sequence[float]) -> list[tuple[int, int]]:
    box = BBox.from_values(*bbox)
    lat_lo = max(-90, math.floor(box.min_lat))
    lat_hi = min(90, math.ceil(box.max_lat))
    lon_lo = max(-180, math.floor(box.min_lon))
    lon_hi = min(180, math.ceil(box.max_lon))
    return [
        (lat, lon)
        for lat in range(lat_lo, lat_hi)
        for lon in range(lon_lo, lon_hi)
    ]


def resolve_dem_sources(config: Mapping[str, Any]) -> list[tuple[int, int, str, str]]:
    """Resolve `(origin_lat, origin_lon, url, cache_rel_path)` entries for a pack config."""
    dem_source = config.get("dem_source")
    dem_base_url = config.get("dem_base_url")
    if dem_source:
        if not isinstance(dem_source, str) or not dem_source.strip():
            raise DemError("dem_source must be a non-empty URL string")
        lat_floor, lon_floor = parse_skadi_tile_name(dem_source)
        return [(lat_floor, lon_floor, dem_source, skadi_tile_rel_path(lat_floor, lon_floor))]
    if dem_base_url:
        if "bbox" not in config:
            raise DemError("Pack config with dem_base_url must define bbox")
        tiles = srtm_tiles_for_bbox(config["bbox"])
        return [
            (lat, lon, skadi_tile_url(dem_base_url, lat, lon), skadi_tile_rel_path(lat, lon))
            for lat, lon in tiles
        ]
    raise DemError("Region pack config must define either 'dem_source' or 'dem_base_url'")


@dataclass(frozen=True)
class SrtmTile:
    origin_lat: int
    origin_lon: int
    side: int
    grid: bytes

    def __post_init__(self) -> None:
        skadi_tile_name(self.origin_lat, self.origin_lon)
        if self.side < 2:
            raise DemError(f"SRTM grid side must be >= 2, got {self.side}")
        expected_bytes = self.side * self.side * 2
        if len(self.grid) != expected_bytes:
            raise DemError(
                f"SRTM tile {self.name} byte size {len(self.grid)} != {expected_bytes} ({self.side}x{self.side})"
            )

    @property
    def name(self) -> str:
        return skadi_tile_name(self.origin_lat, self.origin_lon)

    def elevation_at(self, row: int, col: int) -> int:
        return struct.unpack_from(">h", self.grid, 2 * (row * self.side + col))[0]

    @classmethod
    def from_bytes(
        cls,
        origin_lat: int,
        origin_lon: int,
        raw_bytes: bytes,
        *,
        allow_custom_side: bool = False,
    ) -> "SrtmTile":
        grid = gzip.decompress(raw_bytes) if raw_bytes.startswith(b"\x1f\x8b") else raw_bytes
        if len(grid) < 8 or (len(grid) % 2) != 0:
            raise DemError(f"Invalid SRTM grid payload size: {len(grid)} bytes")
        side = math.isqrt(len(grid) // 2)
        if side * side * 2 != len(grid):
            raise DemError(f"SRTM grid is not square: {len(grid)} bytes")
        if not allow_custom_side and side not in VALID_SRTM_SIDES:
            raise DemError(
                f"Invalid SRTM grid side {side} for {skadi_tile_name(origin_lat, origin_lon)} "
                f"(expected one of {VALID_SRTM_SIDES})"
            )
        return cls(origin_lat=origin_lat, origin_lon=origin_lon, side=side, grid=grid)

    @classmethod
    def from_file(
        cls,
        path: Path,
        *,
        origin_lat: int | None = None,
        origin_lon: int | None = None,
        allow_custom_side: bool = False,
    ) -> "SrtmTile":
        if origin_lat is None or origin_lon is None:
            parsed_lat, parsed_lon = parse_skadi_tile_name(path.name)
            origin_lat = parsed_lat if origin_lat is None else origin_lat
            origin_lon = parsed_lon if origin_lon is None else origin_lon
        return cls.from_bytes(
            origin_lat,
            origin_lon,
            path.read_bytes(),
            allow_custom_side=allow_custom_side,
        )


class SrtmDemMosaic:
    """Multi-tile 1°×1° SRTM HGT elevation mosaic with cross-seam void repair."""

    def __init__(self, tiles: Sequence[SrtmTile]) -> None:
        if not tiles:
            raise DemError("SrtmDemMosaic requires at least one SrtmTile")
        self._tiles: dict[tuple[int, int], SrtmTile] = {}
        for tile in tiles:
            key = (tile.origin_lat, tile.origin_lon)
            if key in self._tiles:
                raise DemError(f"Duplicate SRTM tile in mosaic: {tile.name}")
            self._tiles[key] = tile

    @property
    def tile_keys(self) -> list[tuple[int, int]]:
        return sorted(self._tiles.keys())

    @property
    def tile_names(self) -> list[str]:
        return [skadi_tile_name(lat, lon) for lat, lon in self.tile_keys]

    def resolve_tile(self, lat: float, lon: float) -> SrtmTile:
        if not math.isfinite(lat) or not math.isfinite(lon):
            raise DemError(f"Non-finite coordinates: ({lat!r}, {lon!r})")
        if lat < -90.0 or lat > 90.0 or lon < -180.0 or lon > 180.0:
            raise DemError(f"Coordinates out of WGS84 bounds: ({lat}, {lon})")
        lat_floor = math.floor(lat)
        lon_floor = math.floor(lon)
        tile = self._tiles.get((lat_floor, lon_floor))
        if tile is not None:
            return tile
        # SRTM 1°×1° tiles include their upper degree seam (row 0 = origin_lat + 1, col last = origin_lon + 1).
        on_lat_seam = lat == float(lat_floor)
        on_lon_seam = lon == float(lon_floor)
        if on_lat_seam and (lat_floor - 1, lon_floor) in self._tiles:
            return self._tiles[(lat_floor - 1, lon_floor)]
        if on_lon_seam and (lat_floor, lon_floor - 1) in self._tiles:
            return self._tiles[(lat_floor, lon_floor - 1)]
        if on_lat_seam and on_lon_seam and (lat_floor - 1, lon_floor - 1) in self._tiles:
            return self._tiles[(lat_floor - 1, lon_floor - 1)]
        raise DemError(
            f"No SRTM tile loaded covering ({lat}, {lon}); loaded={self.tile_names}"
        )

    def _elevation_for_coord(self, lat: float, lon: float) -> int | None:
        if lat < -90.0 or lat > 90.0 or lon < -180.0 or lon > 180.0:
            return None
        try:
            tile = self.resolve_tile(lat, lon)
        except DemError:
            return None
        last = tile.side - 1
        row = min(last, max(0, round((tile.origin_lat + 1 - lat) * last)))
        col = min(last, max(0, round((lon - tile.origin_lon) * last)))
        return tile.elevation_at(row, col)

    def sample(self, lat: float, lon: float, *, void_search_radius: int = 5) -> int:
        tile = self.resolve_tile(lat, lon)
        last = tile.side - 1
        row = min(last, max(0, round((tile.origin_lat + 1 - lat) * last)))
        col = min(last, max(0, round((lon - tile.origin_lon) * last)))

        height = tile.elevation_at(row, col)
        if MIN_DEM_ELEVATION_M <= height <= MAX_DEM_ELEVATION_M:
            return height

        step_deg = 1.0 / last
        base_lat = tile.origin_lat + 1 - row * step_deg
        base_lon = tile.origin_lon + col * step_deg

        candidates: list[tuple[int, int, int, int]] = []
        for dr in range(-void_search_radius, void_search_radius + 1):
            for dc in range(-void_search_radius, void_search_radius + 1):
                if dr == 0 and dc == 0:
                    continue
                nr = row + dr
                nc = col + dc
                if 0 <= nr <= last and 0 <= nc <= last:
                    val: int | None = tile.elevation_at(nr, nc)
                else:
                    val = self._elevation_for_coord(
                        base_lat - dr * step_deg,
                        base_lon + dc * step_deg,
                    )
                if val is not None and MIN_DEM_ELEVATION_M <= val <= MAX_DEM_ELEVATION_M:
                    candidates.append((dr * dr + dc * dc, nr, nc, val))

        if not candidates:
            return 0
        return min(candidates)[3]


def osm_source_cache_path(osm_source_url: str, cache_dir: Path) -> Path:
    """Return a collision-free cache path for an OSM PBF URL while reusing legacy Moscow.osm.pbf."""
    if not isinstance(osm_source_url, str) or not osm_source_url.strip():
        raise DemError("osm_source must be a non-empty URL string")
    basename = Path(urlparse(osm_source_url).path).name or "source.osm.pbf"
    if basename == "Moscow.osm.pbf" and (cache_dir / basename).is_file():
        return cache_dir / basename
    digest = hashlib.sha256(osm_source_url.encode("utf-8")).hexdigest()[:12]
    return cache_dir / "osm" / f"{digest}-{basename}"


def load_skadi_dem_mosaic(
    config: Mapping[str, Any],
    cache_dir: Path,
    downloader: Callable[[str, Path], Path],
    *,
    allow_custom_side: bool = False,
) -> SrtmDemMosaic:
    sources = resolve_dem_sources(config)
    tiles: list[SrtmTile] = []
    for origin_lat, origin_lon, url, rel_path in sources:
        dest = cache_dir / "skadi" / rel_path
        downloaded = downloader(url, dest)
        tiles.append(
            SrtmTile.from_file(
                downloaded,
                origin_lat=origin_lat,
                origin_lon=origin_lon,
                allow_custom_side=allow_custom_side,
            )
        )
    return SrtmDemMosaic(tiles)
