#!/usr/bin/env bash
# Prepares /tmp/valhalla-multipack-gate/ for Pre-Code Gate 2 (ADR-002 / Issue #35):
#   1. Reuses /tmp/valhalla-spike/graphs/{berlin,georgia} bicycle-only unified builds if present,
#      otherwise downloads Geofabrik PBFs and builds them via Docker Valhalla.
#   2. Splits Berlin (lat=52.50 +/- 0.03 deg) and Georgia (lon=44.00 +/- 0.05 deg) PBFs into
#      two overlapping halves and runs *independent* valhalla_build_tiles builds for Experiment C2.
#
# All heavy .osm.pbf and .tar/.gph artifacts stay strictly in /tmp/valhalla-multipack-gate/.
set -euo pipefail

OUT_DIR="${1:-/tmp/valhalla-multipack-gate}"
SPIKE_CACHE="${VALHALLA_SPIKE_CACHE:-/tmp/valhalla-spike/graphs}"
IMAGE="${VALHALLA_IMAGE:-ghcr.io/gis-ops/docker-valhalla/valhalla:latest}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

mkdir -p "$OUT_DIR/berlin" "$OUT_DIR/georgia" "$OUT_DIR/c2"

ensure_unified_region() {
  local region="$1"
  local pbf_name="$2"
  local url="$3"

  if [ ! -f "$OUT_DIR/$region/$pbf_name" ]; then
    if [ -f "$SPIKE_CACHE/$region/$pbf_name" ]; then
      echo "Reusing cached $SPIKE_CACHE/$region/$pbf_name..."
      cp -f "$SPIKE_CACHE/$region/$pbf_name" "$OUT_DIR/$region/$pbf_name"
    else
      echo "Downloading $url..."
      curl -sL "$url" -o "$OUT_DIR/$region/$pbf_name"
    fi
  fi

  if [ ! -f "$OUT_DIR/$region/unified/tiles.tar" ]; then
    if [ -f "$SPIKE_CACHE/$region/bicycle/tiles.tar" ] && [ -d "$SPIKE_CACHE/$region/bicycle/tiles" ]; then
      echo "Copying unified bicycle graph from $SPIKE_CACHE/$region/bicycle -> $OUT_DIR/$region/unified..."
      rm -rf "$OUT_DIR/$region/unified"
      mkdir -p "$OUT_DIR/$region/unified"
      cp -R "$SPIKE_CACHE/$region/bicycle/tiles" "$OUT_DIR/$region/unified/tiles"
      cp -f "$SPIKE_CACHE/$region/bicycle/tiles.tar" "$OUT_DIR/$region/unified/tiles.tar"
      cp -f "$SPIKE_CACHE/$region/bicycle/valhalla.json" "$OUT_DIR/$region/unified/valhalla.json"
    else
      echo "Building unified bicycle-only Valhalla graph for $region..."
      docker run --rm --entrypoint /bin/bash -v "$OUT_DIR:/data" "$IMAGE" -c "
        set -euo pipefail
        outdir=/data/${region}/unified
        rm -rf \"\$outdir\" && mkdir -p \"\$outdir/tiles\"
        valhalla_build_config \
          --mjolnir-tile-dir \"\$outdir/tiles\" \
          --mjolnir-tile-extract \"\$outdir/tiles.tar\" \
          --mjolnir-concurrency 8 \
          --mjolnir-admin \"\" \
          --mjolnir-timezone \"\" \
          --mjolnir-landmarks \"\" \
          --mjolnir-include-driving False \
          --mjolnir-include-pedestrian False \
          --mjolnir-include-driveways False \
          --mjolnir-shortcuts False \
          --mjolnir-include-bicycle True > \"\$outdir/valhalla.json\"
        valhalla_build_tiles -c \"\$outdir/valhalla.json\" \"/data/${region}/${pbf_name}\" > \"\$outdir/build.log\" 2>&1
        valhalla_build_extract -c \"\$outdir/valhalla.json\" -v > \"\$outdir/extract.log\" 2>&1
      "
    fi
  fi
}

ensure_unified_region berlin berlin-latest.osm.pbf "https://download.geofabrik.de/europe/germany/berlin-latest.osm.pbf"
ensure_unified_region georgia georgia-latest.osm.pbf "https://download.geofabrik.de/europe/georgia-latest.osm.pbf"

# Experiment C2: Split PBFs with overlap buffer and build independent Valhalla graphs
if [ ! -f "$OUT_DIR/c2/georgia_west_buf.osm.pbf" ] || [ ! -f "$OUT_DIR/c2/georgia_east_buf.osm.pbf" ]; then
  echo "Splitting Georgia PBF along lon=44.0 (+/-0.05 deg) for C2..."
  uv run --with osmium python3 "$SCRIPT_DIR/split_pbf_for_c2.py" \
    --input "$OUT_DIR/georgia/georgia-latest.osm.pbf" \
    --axis lon --seam 44.0 --buffer-deg 0.05 \
    --out-low "$OUT_DIR/c2/georgia_west_buf.osm.pbf" \
    --out-high "$OUT_DIR/c2/georgia_east_buf.osm.pbf"
fi

if [ ! -f "$OUT_DIR/c2/berlin_south_buf.osm.pbf" ] || [ ! -f "$OUT_DIR/c2/berlin_north_buf.osm.pbf" ]; then
  echo "Splitting Berlin PBF along lat=52.50 (+/-0.03 deg) for C2..."
  uv run --with osmium python3 "$SCRIPT_DIR/split_pbf_for_c2.py" \
    --input "$OUT_DIR/berlin/berlin-latest.osm.pbf" \
    --axis lat --seam 52.50 --buffer-deg 0.03 \
    --out-low "$OUT_DIR/c2/berlin_south_buf.osm.pbf" \
    --out-high "$OUT_DIR/c2/berlin_north_buf.osm.pbf"
fi

build_indep() {
  local name="$1"
  local pbf="$2"
  if [ -d "$OUT_DIR/c2/$name/tiles" ] && [ "$(find "$OUT_DIR/c2/$name/tiles" -name '*.gph' | wc -l)" -gt 0 ]; then
    echo "Reusing independent build $OUT_DIR/c2/$name..."
    return
  fi
  echo "Building independent Valhalla graph: $name..."
  docker run --rm --entrypoint /bin/bash -v "$OUT_DIR:/data" "$IMAGE" -c "
    set -euo pipefail
    outdir=/data/c2/${name}
    rm -rf \"\$outdir\" && mkdir -p \"\$outdir/tiles\"
    valhalla_build_config \
      --mjolnir-tile-dir \"\$outdir/tiles\" \
      --mjolnir-tile-extract \"\$outdir/tiles.tar\" \
      --mjolnir-concurrency 8 \
      --mjolnir-admin \"\" \
      --mjolnir-timezone \"\" \
      --mjolnir-landmarks \"\" \
      --mjolnir-include-driving False \
      --mjolnir-include-pedestrian False \
      --mjolnir-include-driveways False \
      --mjolnir-shortcuts False \
      --mjolnir-include-bicycle True > \"\$outdir/valhalla.json\"
    valhalla_build_tiles -c \"\$outdir/valhalla.json\" \"/data/c2/${pbf}\" > \"\$outdir/build.log\" 2>&1
  "
}

build_indep georgia_west georgia_west_buf.osm.pbf
build_indep georgia_east georgia_east_buf.osm.pbf
build_indep berlin_south berlin_south_buf.osm.pbf
build_indep berlin_north berlin_north_buf.osm.pbf

echo "Dataset preparation complete in $OUT_DIR."
