#!/usr/bin/env bash
# Reproducible graph build & Region Pack compression benchmark for TraVerse Issue #25.
# Runs entirely inside Docker (ghcr.io/gis-ops/docker-valhalla/valhalla) and writes heavy
# build artifacts strictly outside Git (default: /tmp/valhalla-spike/graphs).
set -euo pipefail

OUT_DIR="${1:-/tmp/valhalla-spike/graphs}"
IMAGE="${VALHALLA_IMAGE:-ghcr.io/gis-ops/docker-valhalla/valhalla:latest}"

mkdir -p "$OUT_DIR/berlin" "$OUT_DIR/georgia"

if [ ! -f "$OUT_DIR/berlin/berlin-latest.osm.pbf" ]; then
  echo "Downloading Berlin OSM PBF..."
  curl -sL "https://download.geofabrik.de/europe/germany/berlin-latest.osm.pbf" \
    -o "$OUT_DIR/berlin/berlin-latest.osm.pbf"
fi

if [ ! -f "$OUT_DIR/georgia/georgia-latest.osm.pbf" ]; then
  echo "Downloading Georgia OSM PBF..."
  curl -sL "https://download.geofabrik.de/europe/georgia-latest.osm.pbf" \
    -o "$OUT_DIR/georgia/georgia-latest.osm.pbf"
fi

run_region() {
  local region="$1"
  local pbf_name="$2"
  docker run --rm --entrypoint /bin/bash -v "$OUT_DIR:/data" "$IMAGE" -c "
    set -euo pipefail
    build_variant() {
      local variant=\$1
      local extra_flags=\$2
      local outdir=/data/${region}/\${variant}
      rm -rf \"\$outdir\" && mkdir -p \"\$outdir/tiles\"
      valhalla_build_config \
        --mjolnir-tile-dir \"\$outdir/tiles\" \
        --mjolnir-tile-extract \"\$outdir/tiles.tar\" \
        --mjolnir-concurrency 8 \
        --mjolnir-admin \"\" \
        --mjolnir-timezone \"\" \
        --mjolnir-landmarks \"\" \
        \$extra_flags > \"\$outdir/valhalla.json\"
      local t0=\$(date +%s)
      valhalla_build_tiles -c \"\$outdir/valhalla.json\" \"/data/${region}/${pbf_name}\" > \"\$outdir/build.log\" 2>&1
      local t1=\$(date +%s)
      valhalla_build_extract -c \"\$outdir/valhalla.json\" -v > \"\$outdir/extract.log\" 2>&1
      local t2=\$(date +%s)
      local raw_bytes=\$(du -sb \"\$outdir/tiles\" | awk '{print \$1}')
      local tar_bytes=\$(stat -c%s \"\$outdir/tiles.tar\")
      local gz_bytes=\$(gzip -c -6 \"\$outdir/tiles.tar\" | wc -c)
      local tile_count=\$(find \"\$outdir/tiles\" -name '*.gph' | wc -l)
      echo \"RESULT ${region} \${variant}: build=\$((t1-t0))s extract=\$((t2-t1))s tiles=\${tile_count} raw_bytes=\${raw_bytes} tar_bytes=\${tar_bytes} gz_bytes=\${gz_bytes}\"
    }
    build_variant multimodal \"\"
    build_variant bicycle \"--mjolnir-include-driving False --mjolnir-include-pedestrian False --mjolnir-include-driveways False --mjolnir-shortcuts False --mjolnir-include-bicycle True\"
  "
}

run_region berlin berlin-latest.osm.pbf
run_region georgia georgia-latest.osm.pbf
