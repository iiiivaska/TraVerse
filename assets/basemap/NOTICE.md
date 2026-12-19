# Bundled Global `z0–z6` Overview Basemap — Attribution & License Notice

Asset: `assets/basemap/world-overview-z0-z6.pmtiles`
Manifest: `assets/basemap/world-overview-z0-z6.manifest.json`
Reproducible builder: `scripts/build-world-overview-pmtiles.py`

## Data Sources & Licenses

- **Map Data:** © OpenStreetMap contributors — licensed under the [Open Database License (ODbL) 1.0](https://www.openstreetmap.org/copyright).
- **Vector Tile Schema:** © OpenMapTiles — schema licensed under [BSD-3-Clause](https://github.com/openmaptiles/openmaptiles/blob/master/LICENSE.md) / design CC-BY-4.0.
- **Planet Tile Distribution:** Built from [OpenFreeMap](https://openfreemap.org/) public vector tiles (`https://tiles.openfreemap.org/planet`), stripped to global `z0–z6` overview layers (`water`, `waterway`, `landcover`, `landuse`, `park`, `boundary`, `transportation`, `place`) and strictly bounded to `<= 2.5 MiB` (`2,621,440` bytes).

## Required Runtime Attribution

Every MapLibre view rendering `world-overview-z0-z6.pmtiles` must display:

> `OpenFreeMap © OpenMapTiles © OpenStreetMap contributors`
