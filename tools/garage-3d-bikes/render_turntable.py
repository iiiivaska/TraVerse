"""Studio Cycles Metal renderer for TraVerse Garage 3D Bikes (PoC contact sheets & 48-frame turntables)."""

from __future__ import annotations

import argparse
import json
import math
import os
import subprocess
import sys
import tempfile
import time
from typing import Dict, List, Tuple

import bpy
import numpy as np

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if SCRIPT_DIR not in sys.path:
    sys.path.insert(0, SCRIPT_DIR)

from bike_geometry import BIKE_PROFILES, BikeKeypoints, BikeSpec, compute_keypoints, get_bike_specs
from bike_parts import build_complete_bike
from studio_scene import (
    configure_cycles_metal,
    create_bike_materials,
    reset_scene,
    set_turntable_yaw,
    setup_camera_and_lighting_rig,
    setup_shadow_catcher,
    setup_world_environment,
)
from validate_geometry import project_anchors_for_current_camera


def _build_scene_for_profile(
    profile: str,
    width: int,
    height: int,
    samples: int,
    file_format: str = "PNG",
    quality: int = 84,
) -> Tuple[bpy.types.Scene, BikeSpec, BikeKeypoints, bpy.types.Object, bpy.types.Object]:
    spec = get_bike_specs()[profile]
    kp = compute_keypoints(spec)
    scene = reset_scene()
    configure_cycles_metal(scene, width=width, height=height, samples=samples, file_format=file_format, quality=quality)
    setup_world_environment(scene)
    col = scene.collection
    mats = create_bike_materials(spec)
    _, bike_objs = build_complete_bike(spec, kp, col, mats)
    setup_shadow_catcher(col, spec.wheelbase)
    bpy.context.view_layer.update()
    rig, cam_obj, _, _ = setup_camera_and_lighting_rig(scene, col, bike_objs)
    return scene, spec, kp, rig, cam_obj


def _encode_optimized_webp(
    scene: bpy.types.Scene,
    png_path: str,
    webp_path: str,
    quality: int = 72,
    alpha_quality: int = 100,
    allow_blender_webp: bool = False,
) -> int:
    """Clean <3/255 alpha dust, 3-pass smooth soft shadow-catcher alpha ramp, and encode straight-alpha WebP."""
    import shutil

    cwebp = shutil.which("cwebp")
    if not cwebp and not allow_blender_webp:
        raise RuntimeError(
            "cwebp not found in PATH. Install with 'brew install webp' to meet the <= 5.5 MiB Gate 3 "
            "WebP budget, or pass --allow-blender-webp explicitly."
        )

    img = bpy.data.images.load(png_path)
    w, h = img.size
    pix = np.empty(w * h * 4, dtype=np.float32)
    img.pixels.foreach_get(pix)
    arr = pix.reshape((h, w, 4))
    a = arr[:, :, 3].copy()
    tiny = a < (3.0 / 255.0)
    arr[tiny, :] = 0.0
    a[tiny] = 0.0
    # Limit smoothing to near-black catcher pixels so dark spokes retain their coverage.
    is_shadow = (
        (a >= (3.0 / 255.0))
        & (a < 0.45)
        & (arr[:, :, 0] < 0.002)
        & (arr[:, :, 1] < 0.002)
        & (arr[:, :, 2] < 0.002)
    )
    if np.any(is_shadow):
        sm = a.copy()
        for _ in range(3):
            pad = np.pad(sm, 1, mode="edge")
            sm = (
                pad[:-2, :-2] + pad[:-2, 1:-1] + pad[:-2, 2:]
                + pad[1:-1, :-2] + pad[1:-1, 1:-1] + pad[1:-1, 2:]
                + pad[2:, :-2] + pad[2:, 1:-1] + pad[2:, 2:]
            ) / 9.0
        a[is_shadow] = np.round(sm[is_shadow] * 64.0) / 64.0
        arr[is_shadow, :3] = 0.0
    a[a > (253.0 / 255.0)] = 1.0
    arr[:, :, 3] = a
    img.pixels.foreach_set(arr.ravel())

    if cwebp:
        clean_png = png_path + ".clean.png"
        img.filepath_raw = clean_png
        img.file_format = "PNG"
        img.save()
        bpy.data.images.remove(img)
        try:
            subprocess.run(
                [
                    cwebp,
                    "-quiet",
                    "-q",
                    str(quality),
                    "-m",
                    "5",
                    "-alpha_q",
                    str(alpha_quality),
                    clean_png,
                    "-o",
                    webp_path,
                ],
                check=True,
            )
        finally:
            if os.path.exists(clean_png):
                os.remove(clean_png)
    else:
        # Preserve exact sRGB pixels without double-applying AgX view transform
        img.colorspace_settings.name = "sRGB"
        orig_fmt = scene.render.image_settings.file_format
        orig_q = scene.render.image_settings.quality
        orig_cm = scene.render.image_settings.color_mode
        orig_vt = scene.view_settings.view_transform
        scene.view_settings.view_transform = "Standard"
        scene.render.image_settings.file_format = "WEBP"
        scene.render.image_settings.color_mode = "RGBA"
        scene.render.image_settings.quality = quality
        img.save_render(webp_path, scene=scene)
        bpy.data.images.remove(img)
        scene.view_settings.view_transform = orig_vt
        scene.render.image_settings.file_format = orig_fmt
        scene.render.image_settings.quality = orig_q
        scene.render.image_settings.color_mode = orig_cm
    return os.path.getsize(webp_path)


def _apply_subtle_worn_fresnel(mat: bpy.types.Material, tint_hex: str = "#DC2626", strength: float = 0.85) -> None:
    """Add delicate Fresnel edge-only wear glow to a component material without flat neon fill."""
    from studio_scene import hex_to_linear_rgba

    nt = mat.node_tree
    bsdf = next((n for n in nt.nodes if n.type == "BSDF_PRINCIPLED"), None)
    if bsdf is None:
        return
    lw = nt.nodes.new("ShaderNodeLayerWeight")
    lw.inputs["Blend"].default_value = 0.42
    lw.location = (-360, 220)
    mix_col = nt.nodes.new("ShaderNodeMix")
    mix_col.data_type = "RGBA"
    mix_col.inputs["A"].default_value = (0.0, 0.0, 0.0, 1.0)
    mix_col.inputs["B"].default_value = hex_to_linear_rgba(tint_hex)
    mix_col.location = (-140, 220)
    nt.links.new(lw.outputs["Fresnel"], mix_col.inputs["Factor"])
    if "Emission Color" in bsdf.inputs:
        nt.links.new(mix_col.outputs["Result"], bsdf.inputs["Emission Color"])
    if "Emission Strength" in bsdf.inputs:
        bsdf.inputs["Emission Strength"].default_value = strength


def _render_frame(scene: bpy.types.Scene, rig: bpy.types.Object, yaw_deg: float, out_path: str) -> float:
    t0 = time.perf_counter()
    set_turntable_yaw(rig, yaw_deg)
    scene.render.filepath = out_path
    bpy.ops.render.render(write_still=True)
    return time.perf_counter() - t0


# Embedded macOS CoreGraphics/AppKit Swift compositor for crisp SF Pro Cyrillic contact sheets & anchor overlays.
SWIFT_COMPOSITOR = r"""
import AppKit
import CoreGraphics
import Foundation

struct OverlayPin: Decodable {
    let u: Double
    let v: Double
    let label: String
    let color: String
    let visible: Bool
    let pulse: Bool?
    let dx: Double?
    let dy: Double?
}

struct PanelSpec: Decodable {
    let image_path: String
    let x: Double
    let y: Double
    let w: Double
    let h: Double
    let card_bg: String
    let card_border: String
    let title: String
    let subtitle: String?
    let title_color: String
    let subtitle_color: String?
    let badge: String?
    let badge_bg: String?
    let badge_fg: String?
    let pins: [OverlayPin]?
}

struct SheetSpec: Decodable {
    let output_path: String
    let width: Int
    let height: Int
    let bg_color: String
    let header_title: String
    let header_subtitle: String
    let header_color: String
    let header_sub_color: String
    let panels: [PanelSpec]
}

func nsColor(_ hex: String, alpha: CGFloat = 1.0) -> NSColor {
    let clean = hex.trimmingCharacters(in: CharacterSet(charactersIn: "#"))
    var rgb: UInt64 = 0
    Scanner(string: clean).scanHexInt64(&rgb)
    let r = CGFloat((rgb >> 16) & 0xFF) / 255.0
    let g = CGFloat((rgb >> 8) & 0xFF) / 255.0
    let b = CGFloat(rgb & 0xFF) / 255.0
    return NSColor(srgbRed: r, green: g, blue: b, alpha: alpha)
}

let specPath = CommandLine.arguments[1]
let data = try Data(contentsOf: URL(fileURLWithPath: specPath))
let sheet = try JSONDecoder().decode(SheetSpec.self, from: data)

let w = sheet.width
let h = sheet.height
let rep = NSBitmapImageRep(
    bitmapDataPlanes: nil,
    pixelsWide: w,
    pixelsHigh: h,
    bitsPerSample: 8,
    samplesPerPixel: 4,
    hasAlpha: true,
    isPlanar: false,
    colorSpaceName: .calibratedRGB,
    bytesPerRow: 0,
    bitsPerPixel: 0
)!
rep.size = NSSize(width: w, height: h)

NSGraphicsContext.saveGraphicsState()
let ctx = NSGraphicsContext(bitmapImageRep: rep)!
ctx.imageInterpolation = .high
NSGraphicsContext.current = ctx
let cg = ctx.cgContext

// Helper converting top-down layout rect (x, y_top, w, h) to native AppKit bottom-up coordinates (upright text!)
func rectTopDown(_ x: CGFloat, _ yTop: CGFloat, _ rw: CGFloat, _ rh: CGFloat) -> NSRect {
    return NSRect(x: x, y: CGFloat(h) - yTop - rh, width: rw, height: rh)
}

func drawTextTopDown(_ text: String, x: CGFloat, yTop: CGFloat, attrs: [NSAttributedString.Key: Any]) {
    let s = NSString(string: text)
    let sz = s.size(withAttributes: attrs)
    s.draw(at: NSPoint(x: x, y: CGFloat(h) - yTop - sz.height), withAttributes: attrs)
}

// Background
nsColor(sheet.bg_color).setFill()
NSBezierPath(rect: NSRect(x: 0, y: 0, width: w, height: h)).fill()

// Header
let headerFont = NSFont.systemFont(ofSize: 28, weight: .bold)
let subFont = NSFont.systemFont(ofSize: 15, weight: .medium)
let titleAttr: [NSAttributedString.Key: Any] = [
    .font: headerFont,
    .foregroundColor: nsColor(sheet.header_color)
]
let subAttr: [NSAttributedString.Key: Any] = [
    .font: subFont,
    .foregroundColor: nsColor(sheet.header_sub_color)
]
drawTextTopDown(sheet.header_title, x: 40, yTop: 22, attrs: titleAttr)
drawTextTopDown(sheet.header_subtitle, x: 40, yTop: 58, attrs: subAttr)

for panel in sheet.panels {
    let rect = rectTopDown(CGFloat(panel.x), CGFloat(panel.y), CGFloat(panel.w), CGFloat(panel.h))
    let cardPath = NSBezierPath(roundedRect: rect, xRadius: 20, yRadius: 20)
    nsColor(panel.card_bg).setFill()
    cardPath.fill()
    nsColor(panel.card_border).setStroke()
    cardPath.lineWidth = 1.5
    cardPath.stroke()

    // Draw rendered RGBA bike image centered cleanly inside card
    if let img = NSImage(contentsOfFile: panel.image_path) {
        let topPad: CGFloat = panel.title.isEmpty ? 8 : 38
        let botPad: CGFloat = (panel.subtitle != nil && !panel.subtitle!.isEmpty) ? 30 : 10
        let availW = CGFloat(panel.w) - 16
        let availH = CGFloat(panel.h) - topPad - botPad
        let imgAspect = img.size.width / max(1, img.size.height)
        var drawW = availW
        var drawH = drawW / imgAspect
        if drawH > availH {
            drawH = availH
            drawW = drawH * imgAspect
        }
        let drawX = CGFloat(panel.x) + (CGFloat(panel.w) - drawW) * 0.5
        let drawYTop = CGFloat(panel.y) + topPad + (availH - drawH) * 0.5
        let dst = rectTopDown(drawX, drawYTop, drawW, drawH)
        img.draw(in: dst, from: .zero, operation: .sourceOver, fraction: 1.0)

        // Optional 3D-projected Smart Garage 2.2 pins / worn-chain callout preview
        if let pins = panel.pins {
            for pin in pins {
                let px = drawX + CGFloat(pin.u) * drawW
                let pyTop = drawYTop + CGFloat(pin.v) * drawH
                let py = CGFloat(h) - pyTop
                let col = nsColor(pin.color)
                let isPulse = pin.pulse ?? false

                if isPulse {
                    // Subtle soft worn-chain radial Fresnel halo (Designer spec!)
                    col.withAlphaComponent(0.18).setFill()
                    NSBezierPath(ovalIn: NSRect(x: px - 22, y: py - 22, width: 44, height: 44)).fill()
                    col.withAlphaComponent(0.36).setStroke()
                    let ring = NSBezierPath(ovalIn: NSRect(x: px - 14, y: py - 14, width: 28, height: 28))
                    ring.lineWidth = 2.0
                    ring.stroke()
                } else {
                    col.withAlphaComponent(pin.visible ? 0.22 : 0.10).setFill()
                    NSBezierPath(ovalIn: NSRect(x: px - 11, y: py - 11, width: 22, height: 22)).fill()
                }

                // Crisp 8pt dot + white ring
                let dotR: CGFloat = isPulse ? 5.5 : 4.2
                col.withAlphaComponent(pin.visible ? 0.96 : 0.45).setFill()
                NSBezierPath(ovalIn: NSRect(x: px - dotR, y: py - dotR, width: dotR * 2, height: dotR * 2)).fill()
                NSColor.white.withAlphaComponent(pin.visible ? 0.95 : 0.45).setStroke()
                let dotOutline = NSBezierPath(ovalIn: NSRect(x: px - dotR, y: py - dotR, width: dotR * 2, height: dotR * 2))
                dotOutline.lineWidth = 1.6
                dotOutline.stroke()

                // Pill label cleanly offset with non-overlapping smart dx/dy
                let pFont = NSFont.systemFont(ofSize: 11.5, weight: .semibold)
                let pAttr: [NSAttributedString.Key: Any] = [.font: pFont, .foregroundColor: NSColor.white]
                let labelStr = NSString(string: pin.label)
                let lSize = labelStr.size(withAttributes: pAttr)
                let pillW = lSize.width + 14
                let pillH = lSize.height + 6
                let dx = CGFloat(pin.dx ?? 12.0)
                let dy = CGFloat(pin.dy ?? (isPulse ? -30.0 : -22.0))
                let lx = min(max(px + dx, CGFloat(panel.x) + 10), CGFloat(panel.x + panel.w) - pillW - 10)
                let lyTop = min(max(pyTop + dy, CGFloat(panel.y) + 38), CGFloat(panel.y + panel.h) - pillH - 28)
                let pillRect = rectTopDown(lx, lyTop, pillW, pillH)
                let pillBg = isPulse ? col.withAlphaComponent(0.92) : nsColor("#161B26", alpha: pin.visible ? 0.86 : 0.50)
                pillBg.setFill()
                NSBezierPath(roundedRect: pillRect, xRadius: 7, yRadius: 7).fill()
                drawTextTopDown(pin.label, x: lx + 7, yTop: lyTop + 3, attrs: pAttr)
            }
        }
    }

    // Panel title
    if !panel.title.isEmpty {
        let pTitleAttr: [NSAttributedString.Key: Any] = [
            .font: NSFont.systemFont(ofSize: 17.5, weight: .semibold),
            .foregroundColor: nsColor(panel.title_color)
        ]
        drawTextTopDown(panel.title, x: CGFloat(panel.x) + 18, yTop: CGFloat(panel.y) + 12, attrs: pTitleAttr)
    }

    // Optional right badge
    if let badge = panel.badge, !badge.isEmpty {
        let bAttr: [NSAttributedString.Key: Any] = [
            .font: NSFont.systemFont(ofSize: 12, weight: .semibold),
            .foregroundColor: nsColor(panel.badge_fg ?? "#FFFFFF")
        ]
        let bs = NSString(string: badge).size(withAttributes: bAttr)
        let bw = bs.width + 16
        let bh = bs.height + 8
        let bx = CGFloat(panel.x + panel.w) - bw - 16
        let byTop = CGFloat(panel.y) + 11
        nsColor(panel.badge_bg ?? "#2563EB").setFill()
        NSBezierPath(roundedRect: rectTopDown(bx, byTop, bw, bh), xRadius: 8, yRadius: 8).fill()
        drawTextTopDown(badge, x: bx + 8, yTop: byTop + 4, attrs: bAttr)
    }

    // Optional subtitle at bottom
    if let sub = panel.subtitle, !sub.isEmpty {
        let pSubAttr: [NSAttributedString.Key: Any] = [
            .font: NSFont.systemFont(ofSize: 13, weight: .regular),
            .foregroundColor: nsColor(panel.subtitle_color ?? "#6B7280")
        ]
        drawTextTopDown(sub, x: CGFloat(panel.x) + 18, yTop: CGFloat(panel.y + panel.h) - 27, attrs: pSubAttr)
    }
}

NSGraphicsContext.restoreGraphicsState()
let pngData = rep.representation(using: .png, properties: [:])!
try pngData.write(to: URL(fileURLWithPath: sheet.output_path))
"""


def _compose_sheet(spec: dict, swift_bin: str) -> None:
    with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as tf:
        json.dump(spec, tf, ensure_ascii=False, indent=2)
        json_path = tf.name
    try:
        subprocess.run([swift_bin, json_path], check=True)
    finally:
        if os.path.exists(json_path):
            os.remove(json_path)


def _compile_swift_compositor(work_dir: str) -> str:
    src = os.path.join(work_dir, "compose_sheet.swift")
    bin_path = os.path.join(work_dir, "compose_sheet")
    with open(src, "w", encoding="utf-8") as f:
        f.write(SWIFT_COMPOSITOR)
    subprocess.run(["swiftc", "-O", src, "-o", bin_path], check=True)
    return bin_path


def render_poc_sheets(output_dir: str, samples: int = 128) -> dict:
    """Render all 5 studio PoC inspection PNGs + measure sample 800x480 WebP q84 byte size."""
    os.makedirs(output_dir, exist_ok=True)
    timings: Dict[str, float] = {}
    t_total_start = time.perf_counter()

    with tempfile.TemporaryDirectory() as work_dir:
        swift_bin = _compile_swift_compositor(work_dir)
        raw_dir = os.path.join(work_dir, "raw")
        os.makedirs(raw_dir, exist_ok=True)

        # 1. Render Hero 3/4 Drive-Side (yaw 330 deg) for all 4 bikes at 1200x720 (super crisp PoC!)
        hero_paths: Dict[str, str] = {}
        specs = get_bike_specs()

        # Also keep gravel 4-angle + 8-angle strip, road/mtb close-up, and city high-res renders
        gravel_4angles: Dict[str, Tuple[str, Dict[str, dict]]] = {}
        gravel_strip: List[Tuple[float, str]] = []
        webp_sample_bytes = 0

        for prof in BIKE_PROFILES:
            scene, spec, kp, rig, cam_obj = _build_scene_for_profile(
                prof, width=1200, height=720, samples=samples, file_format="PNG"
            )
            hero_p = os.path.join(raw_dir, f"{prof}_hero330.png")
            dt = _render_frame(scene, rig, 330.0, hero_p)
            hero_paths[prof] = hero_p
            timings[f"{prof}_hero330_1200x720"] = round(dt, 2)
            print(f"[PoC] Rendered {prof} Hero 3/4 (1200x720, {samples} spp): {dt:.2f}s")

            if prof == "gravel":
                # Capture projected anchors at Hero 3/4
                anchors_330 = project_anchors_for_current_camera(scene, cam_obj, spec, kp)
                # Render additional 3 clean angles for poc-03
                for yaw, tag in ((0.0, "0"), (150.0, "150"), (300.0, "300")):
                    p_ang = os.path.join(raw_dir, f"gravel_yaw{tag}.png")
                    dt_a = _render_frame(scene, rig, yaw, p_ang)
                    timings[f"gravel_yaw{tag}"] = round(dt_a, 2)
                    gravel_4angles[tag] = (p_ang, project_anchors_for_current_camera(scene, cam_obj, spec, kp))
                    print(f"[PoC] Rendered gravel yaw={tag}deg: {dt_a:.2f}s")

                # Render 8-angle 360 strip (45 deg step) at production 800x480 resolution (clean showroom state!)
                scene.render.resolution_x = 800
                scene.render.resolution_y = 480
                for step_i in range(8):
                    yaw = float(step_i * 45)
                    p_st = os.path.join(raw_dir, f"gravel_strip_{int(yaw)}.png")
                    dt_s = _render_frame(scene, rig, yaw, p_st)
                    gravel_strip.append((yaw, p_st))
                    timings[f"gravel_strip_{int(yaw)}"] = round(dt_s, 2)

                # Measure exact single-frame 800x480 WebP quality 84 byte size (optimized straight-alpha libwebp!)
                png_800_path = os.path.join(raw_dir, "sample_gravel_800x480.png")
                dt_w = _render_frame(scene, rig, 330.0, png_800_path)
                webp_opt_path = os.path.join(raw_dir, "sample_gravel_800x480_q84_opt.webp")
                webp_sample_bytes = _encode_optimized_webp(scene, png_800_path, webp_opt_path, quality=84)
                timings["sample_webp_800x480_q84"] = round(dt_w, 2)
                print(
                    f"[Gate 3] Sample 800x480 WebP q84: {webp_sample_bytes:,} bytes "
                    f"({webp_sample_bytes/1024:.1f} KiB) -> 192 frames est: {webp_sample_bytes*192/(1024*1024):.2f} MiB"
                )

                # Render worn-chain (0%) subtle Fresnel preview at 1200x720 for poc-03 panel 1
                chain_obj = bpy.data.objects.get("part_chain")
                if chain_obj and chain_obj.data.materials:
                    _apply_subtle_worn_fresnel(chain_obj.data.materials[0], tint_hex="#DC2626", strength=1.15)
                scene.render.resolution_x = 1200
                scene.render.resolution_y = 720
                p_worn = os.path.join(raw_dir, "gravel_hero330_worn_chain.png")
                dt_worn = _render_frame(scene, rig, 330.0, p_worn)
                timings["gravel_worn_chain_preview"] = round(dt_worn, 2)
                gravel_4angles["330"] = (p_worn, anchors_330)

            elif prof in ("road", "mtb"):
                # Render crisp 1600x960 close-up detail shot for poc-04 (also non-drive 210 deg? Hero 330 + tighter framing!)
                scene.render.resolution_x = 1600
                scene.render.resolution_y = 960
                scene.cycles.samples = max(samples, 160)
                p_hi = os.path.join(raw_dir, f"{prof}_closeup_drive.png")
                dt_h = _render_frame(scene, rig, 330.0, p_hi)
                timings[f"{prof}_closeup_1600x960_drive"] = round(dt_h, 2)
                p_nd = os.path.join(raw_dir, f"{prof}_closeup_nondrive.png")
                dt_nd = _render_frame(scene, rig, 210.0, p_nd)
                timings[f"{prof}_closeup_1600x960_nondrive"] = round(dt_nd, 2)
                print(f"[PoC] Rendered {prof} 1600x960 closeups: drive={dt_h:.2f}s, non-drive={dt_nd:.2f}s")

            elif prof == "city":
                # Render 1600x960 hero + non-drive for poc-05
                scene.render.resolution_x = 1600
                scene.render.resolution_y = 960
                scene.cycles.samples = max(samples, 160)
                p_city_hi = os.path.join(raw_dir, "city_hi_330.png")
                dt_ch = _render_frame(scene, rig, 330.0, p_city_hi)
                timings["city_hi_1600x960"] = round(dt_ch, 2)
                print(f"[PoC] Rendered city 1600x960 hero: {dt_ch:.2f}s")

        # --- Compose all 5 PoC Contact Sheets ---
        def _hero_grid_spec(out_name: str, is_dark: bool) -> dict:
            bg = "#0C1018" if is_dark else "#F3F5F8"
            card_bg = "#141926" if is_dark else "#FFFFFF"
            border = "#263044" if is_dark else "#E2E8F0"
            t_col = "#F4F7FB" if is_dark else "#111827"
            s_col = "#94A3B8" if is_dark else "#526071"
            sub_map = {
                "gravel": "Flared 21° drop • 44mm tan-wall • 1×12 • Fjord Teal #08655F",
                "road": "45mm aero carbon rims • 28mm slicks • 2× • Vermilion Pearl #BB201C",
                "city": "Step-through • Fenders + rack + LED lamp • Celadon #619D92 + Cognac #744327",
                "mtb": "66° trail • Kashima Bronze fork #BA8A42 • 2.35\" knobs • 180mm rotor • 1×12",
            }
            coords = [(40, 102), (1000, 102), (40, 686), (1000, 686)]
            panels = []
            for idx, prof in enumerate(BIKE_PROFILES):
                x, y = coords[idx]
                panels.append({
                    "image_path": hero_paths[prof],
                    "x": x,
                    "y": y,
                    "w": 920,
                    "h": 556,
                    "card_bg": card_bg,
                    "card_border": border,
                    "title": f"{specs[prof].display_name_ru} ({prof.upper()})",
                    "subtitle": sub_map[prof],
                    "title_color": t_col,
                    "subtitle_color": s_col,
                    "badge": "Hero 3/4 • 330°",
                    "badge_bg": "#24324A" if is_dark else "#EDF2F7",
                    "badge_fg": "#BBD6FF" if is_dark else "#334155",
                })
            theme_lbl = "Obsidian Dark (#141926)" if is_dark else "Alabaster Light (#FFFFFF)"
            return {
                "output_path": os.path.join(output_dir, out_name),
                "width": 1960,
                "height": 1282,
                "bg_color": bg,
                "header_title": f"TraVerse Smart Garage 3D — 4 Шоурум-модели ({theme_lbl})",
                "header_subtitle": f"Blender 5.2 Cycles Metal GPU • AgX • 65mm telephoto • 12° elevation • {samples} spp + OIDN • transparent RGBA",
                "header_color": t_col,
                "header_sub_color": s_col,
                "panels": panels,
            }

        # Sheet 1 & Sheet 2: Light & Obsidian 2x2 Showcases
        _compose_sheet(_hero_grid_spec("poc-01-hero-4bikes-light.png", is_dark=False), swift_bin)
        _compose_sheet(_hero_grid_spec("poc-02-hero-4bikes-obsidian.png", is_dark=True), swift_bin)

        # Sheet 3: Gravel 4 angles + 3D-projected Smart Garage 2.2 anchors + worn-chain (0%) preview
        pin_colors = {
            "chain": "#DC2626",       # Overdue 0% demo callout!
            "brakePads": "#2563EB",
            "tires": "#0F766E",
            "cassette": "#6366F1",
            "forkService": "#D97706",
        }
        p3_defs = [
            ("330", 40, 102, "Hero 3/4 Drive (330°) — Износ цепи 0% (Превью)", "Деликатный Fresnel-ореол + пин в проекции 3D-якоря цепи (0 зелёного шума)", True),
            ("0", 1000, 102, "Side Drive (0°) — Все 5 якорей Smart Garage 2.2", "Точная 3D→2D проекция: Цепь, Кассета, Покрышки, Вилка, Колодки", False),
            ("150", 40, 686, "3/4 Non-Drive (150°) — Тормоза (Колодки и Роторы)", "Сторона роторов 160мм и калиперов (+Y) — цепь/кассета корректно скрыты", False),
            ("300", 1000, 686, "Front 3/4 (300°) — Кокпит, Флейр 16° и Вилка", "Контроль геометрии руля, STI-пистолетов, зазора вилки и tan-wall", False),
        ]
        p3_panels = []
        for tag, x, y, title, sub, worn_demo in p3_defs:
            img_p, anchors = gravel_4angles[tag]
            pins = []
            if worn_demo:
                # Show clean showroom bike with ONLY the single worn-chain 0% subtle callout!
                a = anchors["chain"]
                pins.append({
                    "u": a["u"],
                    "v": a["v"],
                    "label": "Цепь • 0% (Замена)",
                    "color": "#DC2626",
                    "visible": True,
                    "pulse": True,
                })
            elif tag == "0":
                offsets_0 = {
                    "chain": (14.0, -34.0),
                    "cassette": (-108.0, 14.0),
                    "brakePads": (-18.0, 16.0),
                    "tires": (14.0, -14.0),
                    "forkService": (14.0, -32.0),
                }
                for k, a in anchors.items():
                    dx, dy = offsets_0[k]
                    pins.append({
                        "u": a["u"],
                        "v": a["v"],
                        "label": f"{a['label_ru']} ({'vis' if a['visible'] else 'back'})",
                        "color": pin_colors[k],
                        "visible": a["visible"],
                        "pulse": False,
                        "dx": dx,
                        "dy": dy,
                    })
            elif tag == "150":
                offsets_150 = {
                    "brakePads": (-16.0, 16.0),
                    "tires": (-90.0, -28.0),
                    "forkService": (14.0, -28.0),
                }
                for k in ("brakePads", "tires", "forkService"):
                    a = anchors[k]
                    dx, dy = offsets_150[k]
                    pins.append({
                        "u": a["u"],
                        "v": a["v"],
                        "label": a["label_ru"],
                        "color": pin_colors[k],
                        "visible": a["visible"],
                        "pulse": False,
                        "dx": dx,
                        "dy": dy,
                    })
            p3_panels.append({
                "image_path": img_p,
                "x": x,
                "y": y,
                "w": 920,
                "h": 556,
                "card_bg": "#FFFFFF" if tag in ("330", "0") else "#141926",
                "card_border": "#E2E8F0" if tag in ("330", "0") else "#263044",
                "title": title,
                "subtitle": sub,
                "title_color": "#111827" if tag in ("330", "0") else "#F4F7FB",
                "subtitle_color": "#526071" if tag in ("330", "0") else "#94A3B8",
                "pins": pins,
            })

        _compose_sheet(
            {
                "output_path": os.path.join(output_dir, "poc-03-gravel-4angles-and-anchors.png"),
                "width": 1960,
                "height": 1282,
                "bg_color": "#EEF1F6",
                "header_title": "Гравел — 4 ракурса, 3D-якоря Smart Garage 2.2 и превью износа цепи (0%)",
                "header_subtitle": "Верхний ряд: Alabaster Light (#FFFFFF) • Нижний ряд: Obsidian Dark (#141926)",
                "header_color": "#111827",
                "header_sub_color": "#475569",
                "panels": p3_panels,
            },
            swift_bin,
        )

        # Sheet 4: High-res Road & MTB side-by-side detail renders (Drive + Non-Drive)
        _compose_sheet(
            {
                "output_path": os.path.join(output_dir, "poc-04-road-and-mtb-closeup.png"),
                "width": 2040,
                "height": 1340,
                "bg_color": "#0E131D",
                "header_title": "Шоссе & МТБ — Детальный аудит геометрии (1600×960, 160 spp)",
                "header_subtitle": "Проверка 128-сегм. SubD колёс (0 граней), 45мм аэро-ободов, 2× системы, Kashima-вилки, 180мм ротора и 1×12 кассеты",
                "header_color": "#F8FAFC",
                "header_sub_color": "#94A3B8",
                "panels": [
                    {
                        "image_path": os.path.join(raw_dir, "road_closeup_drive.png"),
                        "x": 40,
                        "y": 102,
                        "w": 960,
                        "h": 584,
                        "card_bg": "#FFFFFF",
                        "card_border": "#E2E8F0",
                        "title": "Шоссе — Drive-Side (45mm Aero • 2× • STI • Dropped Stays)",
                        "subtitle": "Vermilion Pearl #BB201C • 28mm slicks • 24 tangential 2-cross spokes",
                        "title_color": "#111827",
                        "subtitle_color": "#526071",
                    },
                    {
                        "image_path": os.path.join(raw_dir, "mtb_closeup_drive.png"),
                        "x": 1040,
                        "y": 102,
                        "w": 960,
                        "h": 584,
                        "card_bg": "#FFFFFF",
                        "card_border": "#E2E8F0",
                        "title": "МТБ — Drive-Side (Kashima Bronze • 2.35\" Knobs • 1×12 52T)",
                        "subtitle": "Solar Ochre #DE660D • 66° head angle • 780mm riser bar",
                        "title_color": "#111827",
                        "subtitle_color": "#526071",
                    },
                    {
                        "image_path": os.path.join(raw_dir, "road_closeup_nondrive.png"),
                        "x": 40,
                        "y": 716,
                        "w": 960,
                        "h": 584,
                        "card_bg": "#141926",
                        "card_border": "#263044",
                        "title": "Шоссе — Non-Drive (Obsidian #141926 • 160mm Rotors & Calipers)",
                        "subtitle": "Контровой рим-свет чётко отделяет карбоновую раму и шины от тёмной карточки",
                        "title_color": "#F4F7FB",
                        "subtitle_color": "#94A3B8",
                    },
                    {
                        "image_path": os.path.join(raw_dir, "mtb_closeup_nondrive.png"),
                        "x": 1040,
                        "y": 716,
                        "w": 960,
                        "h": 584,
                        "card_bg": "#141926",
                        "card_border": "#263044",
                        "title": "МТБ — Non-Drive (Obsidian #141926 • 180mm Front Rotor + Fork Arch)",
                        "subtitle": "Амортизационная вилка с гориллой, зазор протектора и тормозные калиперы",
                        "title_color": "#F4F7FB",
                        "subtitle_color": "#94A3B8",
                    },
                ],
            },
            swift_bin,
        )

        # Sheet 5: High-res City (Light + Obsidian) + 8-angle 360 turntable strip of Gravel
        p5_panels = [
            {
                "image_path": os.path.join(raw_dir, "city_hi_330.png"),
                "x": 40,
                "y": 102,
                "w": 920,
                "h": 540,
                "card_bg": "#FFFFFF",
                "card_border": "#E2E8F0",
                "title": "Город — Alabaster Light (Крылья, Коньяк, Багажник, LED-фара)",
                "subtitle": "Celadon #619D92 • Cognac Leather #744327 • Step-through urban frame • Chain guard",
                "title_color": "#111827",
                "subtitle_color": "#526071",
            },
            {
                "image_path": os.path.join(raw_dir, "city_hi_330.png"),
                "x": 1000,
                "y": 102,
                "w": 920,
                "h": 540,
                "card_bg": "#141926",
                "card_border": "#263044",
                "title": "Город — Obsidian Dark (#141926)",
                "subtitle": "Бесшовный прозрачный альфа-канал • Мягкая контактная тень без обрезки",
                "title_color": "#F4F7FB",
                "subtitle_color": "#94A3B8",
            },
        ]
        # 2 rows x 4 columns of 45-deg turntable frames of Gravel (0, 45, 90, 135 / 180, 225, 270, 315)
        for idx, (yaw, st_path) in enumerate(gravel_strip):
            col_i = idx % 4
            row_i = idx // 4
            cx = 40 + col_i * 475
            cy = 672 + row_i * 295
            is_dark_tile = (row_i == 1)
            p5_panels.append({
                "image_path": st_path,
                "x": cx,
                "y": cy,
                "w": 455,
                "h": 278,
                "card_bg": "#141926" if is_dark_tile else "#FFFFFF",
                "card_border": "#263044" if is_dark_tile else "#E2E8F0",
                "title": f"Гравел • {int(yaw)}°",
                "subtitle": "",
                "title_color": "#F4F7FB" if is_dark_tile else "#111827",
            })

        _compose_sheet(
            {
                "output_path": os.path.join(output_dir, "poc-05-city-and-turntable-strip.png"),
                "width": 1960,
                "height": 1280,
                "bg_color": "#EEF1F6",
                "header_title": "Город (High-Res Light & Obsidian) + 360° Turntable-лента Гравел (шаг 45°)",
                "header_subtitle": "Проверка 0% обрезки на всех углах 0°..315° • Идеально круглые колёса • Бесшовный Shadow Catcher",
                "header_color": "#111827",
                "header_sub_color": "#475569",
                "panels": p5_panels,
            },
            swift_bin,
        )

    total_time = round(time.perf_counter() - t_total_start, 2)
    summary = {
        "total_seconds": total_time,
        "samples": samples,
        "sample_webp_800x480_q84_bytes": webp_sample_bytes,
        "estimated_192_frames_mib": round(webp_sample_bytes * 192 / (1024 * 1024), 2),
        "timings_seconds": timings,
        "outputs": [
            os.path.join(output_dir, "poc-01-hero-4bikes-light.png"),
            os.path.join(output_dir, "poc-02-hero-4bikes-obsidian.png"),
            os.path.join(output_dir, "poc-03-gravel-4angles-and-anchors.png"),
            os.path.join(output_dir, "poc-04-road-and-mtb-closeup.png"),
            os.path.join(output_dir, "poc-05-city-and-turntable-strip.png"),
        ],
    }
    summary_path = os.path.join(output_dir, "poc-render-metrics.json")
    with open(summary_path, "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)
    print(f"\n[DONE] All 5 PoC PNGs rendered in {total_time:.2f}s -> {output_dir}")
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    return summary


def build_all_turntables(
    output_dir: str,
    frame_count: int = 48,
    samples: int = 32,
    quality: int = 72,
    alpha_quality: int = 100,
    allow_blender_webp: bool = False,
) -> dict:
    """Render full 4x48 production 800x480 RGBA WebP turntables + manifest.json with 3D->2D anchors."""
    import shutil

    if not shutil.which("cwebp") and not allow_blender_webp:
        raise RuntimeError(
            "cwebp not found in PATH. Install with 'brew install webp' to meet the <= 5.5 MiB Gate 3 "
            "WebP budget, or pass --allow-blender-webp explicitly."
        )

    os.makedirs(output_dir, exist_ok=True)
    t_start = time.perf_counter()
    manifest: dict = {
        "version": 1,
        "frameCount": frame_count,
        "width": 800,
        "height": 480,
        "defaultHeroFrame": int(round((330.0 / 360.0) * frame_count)) % frame_count,
        "profiles": {},
    }
    total_bytes = 0
    profile_stats: Dict[str, dict] = {}

    for prof in BIKE_PROFILES:
        prof_dir = os.path.join(output_dir, prof)
        os.makedirs(prof_dir, exist_ok=True)
        t_prof = time.perf_counter()
        scene, spec, kp, rig, cam_obj = _build_scene_for_profile(
            prof, width=800, height=480, samples=samples, file_format="PNG", quality=quality
        )
        frames_anchors = []
        prof_bytes = 0
        min_b, max_b = 10**9, 0
        with tempfile.TemporaryDirectory() as tmp_raw:
            for fi in range(frame_count):
                yaw = (360.0 * fi) / frame_count
                tmp_png = os.path.join(tmp_raw, f"frame_{fi:02d}.png")
                out_file = os.path.join(prof_dir, f"frame_{fi:02d}.webp")
                _render_frame(scene, rig, yaw, tmp_png)
                sz = _encode_optimized_webp(
                    scene,
                    tmp_png,
                    out_file,
                    quality=quality,
                    alpha_quality=alpha_quality,
                    allow_blender_webp=allow_blender_webp,
                )
                prof_bytes += sz
                min_b = min(min_b, sz)
                max_b = max(max_b, sz)
                raw_anchors = project_anchors_for_current_camera(scene, cam_obj, spec, kp)
                # Keep compact production manifest schema: (u, v, radius, visible) per service zone
                frames_anchors.append(
                    {
                        k: {
                            "u": a["u"],
                            "v": a["v"],
                            "radius": a["radius"],
                            "visible": a["visible"],
                        }
                        for k, a in raw_anchors.items()
                    }
                )
        total_bytes += prof_bytes
        dt_prof = round(time.perf_counter() - t_prof, 2)
        profile_stats[prof] = {
            "bytes": prof_bytes,
            "mib": round(prof_bytes / (1024 * 1024), 3),
            "avg_frame_bytes": int(round(prof_bytes / frame_count)),
            "min_frame_bytes": min_b,
            "max_frame_bytes": max_b,
            "seconds": dt_prof,
        }
        manifest["profiles"][prof] = {
            "displayNameRu": spec.display_name_ru,
            "frames": frames_anchors,
        }
        print(
            f"[BuildAll] Completed {prof}: {frame_count} frames in {dt_prof:.1f}s | "
            f"{prof_bytes / (1024 * 1024):.3f} MiB (avg {prof_bytes / frame_count / 1024:.1f} KiB/frame)"
        )

    manifest_path = os.path.join(output_dir, "manifest.json")
    with open(manifest_path, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, separators=(",", ":"))
    manifest_bytes = os.path.getsize(manifest_path)
    total_bytes += manifest_bytes
    total_sec = round(time.perf_counter() - t_start, 2)
    stats = {
        "total_seconds": total_sec,
        "total_bytes": total_bytes,
        "total_mib": round(total_bytes / (1024 * 1024), 3),
        "manifest_bytes": manifest_bytes,
        "profiles": profile_stats,
    }
    print(f"[BuildAll] Total pack size: {total_bytes:,} B ({total_bytes / (1024 * 1024):.3f} MiB) in {total_sec:.1f}s")
    print(json.dumps(stats, indent=2, ensure_ascii=False))
    return stats


def verify_asset_pack(output_dir: str, max_mib: float = 5.5) -> int:
    """Verify all 192 RGBA WebP frames decode cleanly, pass >=5% alpha margins, match manifest, and fit <= max_mib."""
    manifest_path = os.path.join(output_dir, "manifest.json")
    if not os.path.exists(manifest_path):
        print(f"[FAIL] Missing manifest.json at {manifest_path}")
        return 1
    with open(manifest_path, "r", encoding="utf-8") as f:
        manifest = json.load(f)

    assert manifest["version"] == 1
    assert manifest["frameCount"] == 48
    assert manifest["width"] == 800
    assert manifest["height"] == 480
    assert manifest["defaultHeroFrame"] == 44

    expected_zones = {"chain", "brakePads", "tires", "cassette", "forkService"}
    assert set(manifest["profiles"]) == set(BIKE_PROFILES)
    expected_files = {"manifest.json"} | {
        os.path.join(prof, f"frame_{i:02d}.webp") for prof in BIKE_PROFILES for i in range(48)
    }
    actual_files = {
        os.path.relpath(os.path.join(root, name), output_dir)
        for root, _, files in os.walk(output_dir) for name in files
    }
    if actual_files != expected_files:
        print(f"[FAIL] Unexpected or missing pack files: {actual_files ^ expected_files}")
        return 1
    total_bytes = os.path.getsize(manifest_path)
    worst_margin = 1.0
    worst_desc = ""
    checked = 0
    total_anchors = 0
    center_hits = 0
    visible_anchors = 0
    visible_hits = 0

    for prof in BIKE_PROFILES:
        p_entry = manifest["profiles"][prof]
        assert len(p_entry["frames"]) == 48, f"{prof}: expected 48 frames in manifest"
        for fi in range(48):
            anchors = p_entry["frames"][fi]
            assert set(anchors.keys()) == expected_zones, f"{prof} f{fi}: bad anchors {anchors.keys()}"
            for zk, za in anchors.items():
                assert set(za) == {"u", "v", "visible", "radius"}
                assert math.isfinite(za["u"]) and math.isfinite(za["v"]) and math.isfinite(za["radius"])
                assert 0.04 <= za["u"] <= 0.96 and 0.04 <= za["v"] <= 0.96, f"{prof} f{fi} {zk} out of bounds"
                assert za["radius"] > 0.0 and isinstance(za["visible"], bool)
                total_anchors += 1

            fpath = os.path.join(output_dir, prof, f"frame_{fi:02d}.webp")
            if not os.path.exists(fpath):
                print(f"[FAIL] Missing {fpath}")
                return 1
            total_bytes += os.path.getsize(fpath)

            img = bpy.data.images.load(fpath)
            w, h = img.size
            if (w, h) != (800, 480) or img.channels != 4:
                print(f"[FAIL] {fpath}: unexpected dimensions {w}x{h} ch={img.channels}")
                bpy.data.images.remove(img)
                return 1
            pix = np.empty(w * h * 4, dtype=np.float32)
            img.pixels.foreach_get(pix)
            bpy.data.images.remove(img)
            rgba = pix.reshape((h, w, 4))
            alpha = rgba[:, :, 3]
            opaque = rgba[alpha > 0.9]
            # A failed Metal shader can turn an entire tire black while preserving valid alpha.
            if not len(opaque) or np.mean(opaque[:, :3].max(axis=1) < 0.0015) > 0.02:
                print(f"[FAIL] Missing opaque surface or crushed black material in {fpath}")
                return 1
            mask = alpha > (15.0 / 255.0)
            if not np.any(mask):
                print(f"[FAIL] {fpath}: empty alpha channel")
                return 1
            ys, xs = np.where(mask)
            m_left = float(xs.min()) / w
            m_right = float(w - 1 - xs.max()) / w
            m_bot = float(ys.min()) / h
            m_top = float(h - 1 - ys.max()) / h
            m_min = min(m_left, m_right, m_bot, m_top)
            if m_min < worst_margin:
                worst_margin = m_min
                worst_desc = f"{prof}/frame_{fi:02d}.webp (L={m_left*100:.1f}% R={m_right*100:.1f}% T={m_top*100:.1f}% B={m_bot*100:.1f}%)"
            if m_min < 0.05:
                print(f"[FAIL] Alpha edge clipping in {fpath}: min_border={m_min*100:.2f}% (<5%)")
                return 1

            for zk, za in anchors.items():
                px = int(za["u"] * w)
                py_bl = h - 1 - int(za["v"] * h)
                hit = alpha[py_bl, px] > 0.25
                center_hits += int(hit)
                if not hit:
                    print(f"[FAIL] Anchor misses geometry at {prof}/{fi:02d}/{zk}")
                if za["visible"]:
                    visible_anchors += 1
                    visible_hits += int(hit)
            checked += 1

    total_mib = total_bytes / (1024 * 1024)
    print(f"[VerifyPack] Checked {checked}/192 RGBA WebP frames (800x480)")
    print(f"[VerifyPack] Anchors: {total_anchors}/960 finite in [0.04..0.96]; visible pixel hits: {visible_hits}/{visible_anchors}")
    print(f"[VerifyPack] Worst alpha border margin: {worst_margin*100:.2f}% at {worst_desc} (req >= 5.0%)")
    print(f"[VerifyPack] Exact total pack size: {total_bytes:,} bytes ({total_mib:.3f} MiB, limit <= {max_mib:.2f} MiB)")
    print(f"[VerifyPack] Center pixel hits: {center_hits}/{total_anchors}")
    if center_hits != total_anchors:
        return 1
    if visible_hits != visible_anchors:
        print(f"[FAIL] Missed visible anchor pixel hits: {visible_hits}/{visible_anchors}")
        return 1
    if total_mib > max_mib:
        print(f"[FAIL] Pack size {total_mib:.3f} MiB exceeds Gate 3 budget {max_mib:.2f} MiB")
        return 1
    print("[VerifyPack] ALL CHECKS PASSED")
    return 0


def main() -> int:
    argv = sys.argv
    user_args = argv[argv.index("--") + 1 :] if "--" in argv else []
    parser = argparse.ArgumentParser(description="TraVerse Garage 3D Bikes Studio Renderer")
    parser.add_argument("--poc-sheets", action="store_true", help="Render 5 PoC inspection contact sheets")
    parser.add_argument("--build-all", action="store_true", help="Render full 4x48 production WebP turntables")
    parser.add_argument("--verify-pack", action="store_true", help="Verify generated 192-frame WebP pack + manifest")
    parser.add_argument("--output-dir", required=True, help="Destination output directory")
    parser.add_argument("--samples", type=int, help="Cycles samples per pixel (32 production, 128 PoC)")
    parser.add_argument("--frames", type=int, default=48, help="Turntable frame count for --build-all")
    parser.add_argument("--quality", type=int, default=72, help="WebP quality (0..100)")
    parser.add_argument("--alpha-quality", type=int, default=100, help="WebP alpha quality (100 is lossless)")
    parser.add_argument(
        "--allow-blender-webp",
        action="store_true",
        help="Allow fallback to Blender built-in lossless-alpha WebP when cwebp is missing",
    )
    args = parser.parse_args(user_args)

    if args.poc_sheets:
        render_poc_sheets(args.output_dir, samples=args.samples or 128)
    elif args.build_all:
        build_all_turntables(
            args.output_dir,
            frame_count=args.frames,
            samples=args.samples or 32,
            quality=args.quality,
            alpha_quality=args.alpha_quality,
            allow_blender_webp=args.allow_blender_webp,
        )
    elif args.verify_pack:
        return verify_asset_pack(args.output_dir)
    else:
        parser.error("Specify --poc-sheets, --build-all, or --verify-pack")
    return 0


if __name__ == "__main__":
    sys.exit(main())
