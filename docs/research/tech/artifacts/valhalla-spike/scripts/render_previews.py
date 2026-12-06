#!/usr/bin/env python3
"""
Renders high-resolution PNG visualizations of TraVerse Valhalla Quest routes over real
Uber H3 Res 10 hexagonal grids using SVG + headless Chromium (Playwright cache).
"""
import argparse
import glob
import json
import math
import os
import subprocess
from pathlib import Path
from typing import List, Tuple


def find_chromium() -> str:
    home = Path.home()
    patterns = [
        str(home / "Library/Caches/ms-playwright/chromium_headless_shell-*/chrome-headless-shell-mac-arm64/chrome-headless-shell"),
        str(home / "Library/Caches/ms-playwright/chromium-*/chrome-mac-arm64/Google Chrome for Testing.app/Contents/MacOS/Google Chrome for Testing"),
        str(home / "Library/Caches/ms-playwright/chromium-*/chrome-mac/Chromium.app/Contents/MacOS/Chromium"),
        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
    ]
    for pat in patterns:
        matches = sorted(glob.glob(pat), reverse=True)
        if matches:
            return matches[0]
    raise FileNotFoundError("Could not find local Chromium/Chrome binary for headless screenshot")


def build_svg_panel(route: dict, width: int = 1120, height: int = 760) -> str:
    all_pts: List[Tuple[float, float]] = []
    for poly in route["explored_polygons"]:
        all_pts.extend(poly)
    for poly in route["new_hex_polygons"]:
        all_pts.extend(poly)
    all_pts.extend(route["strict_coords"])
    all_pts.extend(route["naive_coords"])

    lats = [p[0] for p in all_pts]
    lons = [p[1] for p in all_pts]
    min_lat, max_lat = min(lats), max(lats)
    min_lon, max_lon = min(lons), max(lons)

    mid_lat = 0.5 * (min_lat + max_lat)
    cos_lat = math.cos(math.radians(mid_lat))

    # Project with aspect-ratio preservation into map box (keep right margin clear of telemetry card)
    pad_l, pad_r, pad_t, pad_b = 44, 344, 118, 86
    map_w = width - pad_l - pad_r
    map_h = height - pad_t - pad_b

    span_x = max((max_lon - min_lon) * cos_lat, 1e-5)
    span_y = max(max_lat - min_lat, 1e-5)
    scale = min(map_w / (span_x * 1.12), map_h / (span_y * 1.12))

    cx = 0.5 * (min_lon + max_lon)
    cy = 0.5 * (min_lat + max_lat)
    mx = pad_l + map_w * 0.5
    my = pad_t + map_h * 0.5

    def proj(lat: float, lon: float) -> Tuple[float, float]:
        x = mx + (lon - cx) * cos_lat * scale
        y = my - (lat - cy) * scale
        return (round(x, 1), round(y, 1))

    def poly_str(pts: List[List[float]]) -> str:
        return " ".join(f"{proj(p[0], p[1])[0]},{proj(p[0], p[1])[1]}" for p in pts)

    def path_d(pts: List[List[float]]) -> str:
        if not pts:
            return ""
        p0 = proj(pts[0][0], pts[0][1])
        parts = [f"M {p0[0]} {p0[1]}"]
        for p in pts[1:]:
            xy = proj(p[0], p[1])
            parts.append(f"L {xy[0]} {xy[1]}")
        return " ".join(parts)

    # Scale bar (~1 km in degrees)
    km1_deg_lon = 1.0 / (111.32 * cos_lat)
    km1_px = km1_deg_lon * cos_lat * scale
    bar_km = 1.0
    if km1_px < 60:
        bar_km = 2.0
    elif km1_px > 200:
        bar_km = 0.5
    bar_px = round(bar_km * km1_px, 1)

    explored_svg = "\n".join(
        f'<polygon points="{poly_str(p)}" fill="#334155" fill-opacity="0.55" stroke="#475569" stroke-width="0.7"/>'
        for p in route["explored_polygons"]
    )
    revisited_svg = "\n".join(
        f'<polygon points="{poly_str(p)}" fill="#38bdf8" fill-opacity="0.32" stroke="#38bdf8" stroke-width="0.8"/>'
        for p in route["revisited_hex_polygons"]
    )
    new_hex_svg = "\n".join(
        f'<polygon points="{poly_str(p)}" fill="#10b981" fill-opacity="0.45" stroke="#34d399" stroke-width="1.1"/>'
        for p in route["new_hex_polygons"]
    )

    naive_d = path_d(route["naive_coords"])
    strict_d = path_d(route["strict_coords"])

    ox, oy = proj(route["origin"][0], route["origin"][1])
    wp_markers = []
    for idx, wp in enumerate(route["waypoints"][1:-1], start=1):
        wx, wy = proj(wp[0], wp[1])
        wp_markers.append(
            f'<circle cx="{wx}" cy="{wy}" r="11" fill="#0f172a" stroke="#fbbf24" stroke-width="2.5"/>'
            f'<text x="{wx}" y="{wy + 4}" text-anchor="middle" fill="#fbbf24" font-size="11" font-weight="700">{idx}</text>'
        )

    pass_badge = "PASS &lt;= 20%" if route["total_problematic_pct"] <= 20.0 else "FAIL &gt; 20%"
    pass_color = "#10b981" if route["total_problematic_pct"] <= 20.0 else "#ef4444"

    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<style>
  * {{ box-sizing: border-box; margin: 0; padding: 0; }}
  body {{
    width: {width}px; height: {height}px; overflow: hidden;
    background: #0b1120; color: #f8fafc;
    font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "Inter", sans-serif;
  }}
  svg {{ display: block; width: {width}px; height: {height}px; }}
</style>
</head>
<body>
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}">
  <defs>
    <radialGradient id="fogBg" cx="50%" cy="50%" r="70%">
      <stop offset="0%" stop-color="#111c33"/>
      <stop offset="100%" stop-color="#070b14"/>
    </radialGradient>
    <filter id="glow" x="-20%" y="-20%" width="140%" height="140%">
      <feGaussianBlur stdDeviation="3" result="blur"/>
      <feMerge><feMergeNode in="blur"/><feMergeNode in="SourceGraphic"/></feMerge>
    </filter>
  </defs>

  <!-- Map canvas -->
  <rect x="0" y="0" width="{width}" height="{height}" fill="url(#fogBg)"/>

  <!-- Subtle cartographic grid -->
  <g stroke="#1e293b" stroke-width="1" stroke-dasharray="4 6" opacity="0.55">
    <line x1="0" y1="{height*0.33:.0f}" x2="{width}" y2="{height*0.33:.0f}"/>
    <line x1="0" y1="{height*0.66:.0f}" x2="{width}" y2="{height*0.66:.0f}"/>
    <line x1="{width*0.25:.0f}" y1="90" x2="{width*0.25:.0f}" y2="{height-70}"/>
    <line x1="{width*0.50:.0f}" y1="90" x2="{width*0.50:.0f}" y2="{height-70}"/>
    <line x1="{width*0.75:.0f}" y1="90" x2="{width*0.75:.0f}" y2="{height-70}"/>
  </g>

  <!-- H3 Res 10 Hexes -->
  <g>{explored_svg}</g>
  <g>{revisited_svg}</g>
  <g>{new_hex_svg}</g>

  <!-- Naive default control route (dashed) -->
  <path d="{naive_d}" fill="none" stroke="#94a3b8" stroke-width="2.4" stroke-dasharray="7 6" opacity="0.72" stroke-linecap="round" stroke-linejoin="round"/>

  <!-- Strict TraVerse route (glow + crisp stroke) -->
  <path d="{strict_d}" fill="none" stroke="#f97316" stroke-width="7.5" opacity="0.28" stroke-linecap="round" stroke-linejoin="round" filter="url(#glow)"/>
  <path d="{strict_d}" fill="none" stroke="#fb923c" stroke-width="3.6" stroke-linecap="round" stroke-linejoin="round"/>

  <!-- Frontier waypoints -->
  {"".join(wp_markers)}

  <!-- Origin Home Marker -->
  <circle cx="{ox}" cy="{oy}" r="14" fill="#f97316" fill-opacity="0.22"/>
  <circle cx="{ox}" cy="{oy}" r="8" fill="#ffffff" stroke="#f97316" stroke-width="3.5"/>

  <!-- Header Bar -->
  <rect x="0" y="0" width="{width}" height="96" fill="#0f172a" fill-opacity="0.94"/>
  <line x1="0" y1="96" x2="{width}" y2="96" stroke="#1e293b" stroke-width="1.5"/>

  <text x="32" y="34" fill="#38bdf8" font-size="13" font-weight="700" letter-spacing="1.2">
    TRAVERSE VALHALLA SPIKE (#25) · {route["region"].upper()} · PROFILE: {route["profile"].upper()} · H3 RES 10
  </text>
  <text x="32" y="68" fill="#f8fafc" font-size="22" font-weight="700">
    {route["title"]}
  </text>

  <!-- Pass/Fail Pill -->
  <rect x="{width - 178}" y="26" width="146" height="40" rx="20" fill="{pass_color}" fill-opacity="0.18" stroke="{pass_color}" stroke-width="1.8"/>
  <text x="{width - 105}" y="51" text-anchor="middle" fill="{pass_color}" font-size="14" font-weight="700">{pass_badge}</text>

  <!-- Telemetry Cards (Top-Right over map) -->
  <g transform="translate({width - 324}, 114)">
    <rect x="0" y="0" width="296" height="252" rx="14" fill="#0f172a" fill-opacity="0.92" stroke="#334155" stroke-width="1.2"/>
    <text x="18" y="26" fill="#94a3b8" font-size="11" font-weight="700" letter-spacing="0.8">QUEST &amp; SAFETY TELEMETRY</text>

    <text x="18" y="54" fill="#cbd5e1" font-size="13">Distance / ETA</text>
    <text x="278" y="54" text-anchor="end" fill="#f8fafc" font-size="13.5" font-weight="700">{route["distance_km"]} km · {route["duration_min"]} min</text>

    <text x="18" y="82" fill="#cbd5e1" font-size="13">New H3 Res 10 Hexes</text>
    <text x="278" y="82" text-anchor="end" fill="#34d399" font-size="13.5" font-weight="700">+{route["new_hexes_count"]} / {route["total_hexes_count"]}</text>

    <text x="18" y="110" fill="#cbd5e1" font-size="13">Hard Hazard (hw/steps)</text>
    <text x="278" y="110" text-anchor="end" fill="#10b981" font-size="13.5" font-weight="700">{route["hard_hazard_pct"]:.2f}%</text>

    <text x="18" y="138" fill="#cbd5e1" font-size="13">Backtrack / Dead-End</text>
    <text x="278" y="138" text-anchor="end" fill="#fbbf24" font-size="13.5" font-weight="700">{route.get("backtrack_pct", 0.0):.2f}%</text>

    <text x="18" y="166" fill="#cbd5e1" font-size="13">Problematic (Strict)</text>
    <text x="278" y="166" text-anchor="end" fill="{pass_color}" font-size="13.5" font-weight="700">{route["total_problematic_pct"]:.2f}%</text>

    <text x="18" y="194" fill="#cbd5e1" font-size="13">Problematic (Naive ctrl)</text>
    <text x="278" y="194" text-anchor="end" fill="#94a3b8" font-size="13.5" font-weight="700">{route["naive_problematic_pct"]:.2f}%</text>

    <text x="18" y="222" fill="#cbd5e1" font-size="13">Cycle-friendly infra</text>
    <text x="278" y="222" text-anchor="end" fill="#38bdf8" font-size="13.5" font-weight="700">{route["cycle_infra_pct"]:.1f}%</text>
  </g>

  <!-- Scale bar -->
  <g transform="translate(32, {height - 96})">
    <line x1="0" y1="0" x2="{bar_px}" y2="0" stroke="#e2e8f0" stroke-width="2.5"/>
    <line x1="0" y1="-5" x2="0" y2="5" stroke="#e2e8f0" stroke-width="2.5"/>
    <line x1="{bar_px}" y1="-5" x2="{bar_px}" y2="5" stroke="#e2e8f0" stroke-width="2.5"/>
    <text x="{bar_px/2:.1f}" y="-9" text-anchor="middle" fill="#e2e8f0" font-size="12" font-weight="600">{bar_km:g} km</text>
  </g>

  <!-- Footer Legend Bar -->
  <rect x="0" y="{height - 64}" width="{width}" height="64" fill="#0f172a" fill-opacity="0.94"/>
  <line x1="0" y1="{height - 64}" x2="{width}" y2="{height - 64}" stroke="#1e293b" stroke-width="1.5"/>

  <g transform="translate(32, {height - 32})" font-size="13" fill="#cbd5e1">
    <rect x="0" y="-8" width="16" height="16" rx="3" fill="#334155" stroke="#475569"/>
    <text x="24" y="5">Explored Donut (H3 Res 10)</text>

    <rect x="220" y="-8" width="16" height="16" rx="3" fill="#10b981" fill-opacity="0.5" stroke="#34d399"/>
    <text x="244" y="5">Newly Unlocked Fog Hexes</text>

    <line x1="444" y1="0" x2="474" y2="0" stroke="#fb923c" stroke-width="4" stroke-linecap="round"/>
    <text x="484" y="5">Strict TraVerse Quest Route</text>

    <line x1="690" y1="0" x2="720" y2="0" stroke="#94a3b8" stroke-width="2.5" stroke-dasharray="6 5"/>
    <text x="730" y="5">Naive Default Control</text>

    <circle cx="905" cy="0" r="6" fill="#ffffff" stroke="#f97316" stroke-width="2.5"/>
    <text x="920" y="5">Home Origin / Frontier WP</text>
  </g>
</svg>
</body>
</html>"""


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--preview-json", required=True)
    parser.add_argument("--out-dir", required=True)
    args = parser.parse_args()

    chromium = find_chromium()
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    with open(args.preview_json, "r", encoding="utf-8") as f:
        routes = json.load(f)

    for route in routes:
        html_path = out_dir / f"{route['id']}.html"
        png_path = out_dir / f"{route['id']}.png"
        html_path.write_text(build_svg_panel(route), encoding="utf-8")
        subprocess.run(
            [
                chromium,
                "--headless=new",
                "--disable-gpu",
                "--hide-scrollbars",
                "--window-size=1120,760",
                "--force-device-scale-factor=2",
                f"--screenshot={png_path}",
                f"file://{html_path}",
            ],
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        print(f"Rendered {png_path} ({png_path.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
