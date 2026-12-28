"""Automated fail-fast geometry, clearance, framing, and 3D->2D anchor validator."""

from __future__ import annotations

import math
import os
import sys
import tempfile
from collections import deque
from dataclasses import dataclass
from typing import Dict, List, Sequence, Tuple

import bpy
import numpy as np
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Vector

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if SCRIPT_DIR not in sys.path:
    sys.path.insert(0, SCRIPT_DIR)

from bike_geometry import BIKE_PROFILES, BikeKeypoints, BikeSpec, compute_keypoints, get_bike_specs, get_service_anchors_3d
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


@dataclass
class ValidationReport:
    profile: str
    passed: bool
    checks: Dict[str, Tuple[bool, str]]


def _world_bbox(obj: bpy.types.Object, depsgraph: bpy.types.Depsgraph) -> Tuple[Vector, Vector]:
    eval_obj = obj.evaluated_get(depsgraph)
    mesh = eval_obj.to_mesh()
    mat_w = eval_obj.matrix_world
    xs, ys, zs = [], [], []
    for v in mesh.vertices:
        p = mat_w @ v.co
        xs.append(p.x)
        ys.append(p.y)
        zs.append(p.z)
    eval_obj.to_mesh_clear()
    return Vector((min(xs), min(ys), min(zs))), Vector((max(xs), max(ys), max(zs)))


def _bbox_overlaps(a_min: Vector, a_max: Vector, b_min: Vector, b_max: Vector, tol: float = 0.008) -> bool:
    return (
        a_min.x - tol <= b_max.x
        and a_max.x + tol >= b_min.x
        and a_min.y - tol <= b_max.y
        and a_max.y + tol >= b_min.y
        and a_min.z - tol <= b_max.z
        and a_max.z + tol >= b_min.z
    )


def project_anchors_for_current_camera(
    scene: bpy.types.Scene,
    cam_obj: bpy.types.Object,
    spec: BikeSpec,
    kp: BikeKeypoints,
) -> Dict[str, dict]:
    """Project all 5 Smart Garage 2.2 3D service anchors into normalized [0,1]^2 image space."""
    anchors_3d = get_service_anchors_3d(spec, kp)
    cam_world = cam_obj.matrix_world.translation
    aspect = scene.render.resolution_x / max(1.0, float(scene.render.resolution_y))
    sensor_h = cam_obj.data.sensor_width / aspect
    tan_half_fov_v = sensor_h / (2.0 * cam_obj.data.lens)
    out: Dict[str, dict] = {}
    for key, info in anchors_3d.items():
        pos = Vector(info["position"])
        co_ndc = world_to_camera_view(scene, cam_obj, pos)
        u = float(co_ndc.x)
        v = float(1.0 - co_ndc.y)  # top-down UV matching UIKit / Compose
        depth = float(co_ndc.z)
        # Projected normalized hit radius relative to frame height, clamped to comfortable touch target range
        proj_r = info["hit_radius"] / max(0.25, 2.0 * depth * tan_half_fov_v)
        radius = max(0.055, min(0.110, float(proj_r)))

        to_cam = (cam_world - pos).normalized()
        side = info["preferred_side"]
        if side == "drive":
            # Drive side is -Y
            visible = to_cam.dot(Vector((0.0, -1.0, 0.0))) > -0.18
        elif side == "nondrive":
            # Non-drive side is +Y
            visible = to_cam.dot(Vector((0.0, 1.0, 0.0))) > -0.18
        else:
            visible = True

        out[key] = {
            "u": round(u, 4),
            "v": round(v, 4),
            "radius": round(radius, 4),
            "depth": round(depth, 4),
            "visible": bool(visible),
            "label_ru": info["label_ru"],
        }
    return out


def check_ground_contact(bike_objs: Sequence[bpy.types.Object], depsgraph: bpy.types.Depsgraph) -> Tuple[bool, str]:
    front = next(o for o in bike_objs if o.name == "part_tires_front")
    rear = next(o for o in bike_objs if o.name == "part_tires_rear")
    f_min, _ = _world_bbox(front, depsgraph)
    r_min, _ = _world_bbox(rear, depsgraph)
    ok = abs(f_min.z) < 0.001 and abs(r_min.z) < 0.001
    return ok, f"front.min_z={f_min.z:.5f}m, rear.min_z={r_min.z:.5f}m (tol <0.001m)"


def check_connectivity(bike_objs: Sequence[bpy.types.Object], depsgraph: bpy.types.Depsgraph) -> Tuple[bool, str]:
    """Verify zero floating disconnected parts via bbox contact graph rooted at bike_frame."""
    mesh_objs = [o for o in bike_objs if o.type == "MESH"]
    bboxes = {o.name: _world_bbox(o, depsgraph) for o in mesh_objs}
    names = list(bboxes.keys())

    adj: Dict[str, List[str]] = {n: [] for n in names}
    for i in range(len(names)):
        for j in range(i + 1, len(names)):
            na, nb = names[i], names[j]
            if _bbox_overlaps(bboxes[na][0], bboxes[na][1], bboxes[nb][0], bboxes[nb][1], tol=0.006):
                adj[na].append(nb)
                adj[nb].append(na)

    root_name = "bike_frame"
    visited = {root_name}
    q = deque([root_name])
    while q:
        cur = q.popleft()
        for nxt in adj[cur]:
            if nxt not in visited:
                visited.add(nxt)
                q.append(nxt)

    floating = sorted(set(names) - visited)
    ok = len(floating) == 0
    detail = f"{len(visited)}/{len(names)} parts connected" if ok else f"FLOATING parts: {floating}"
    return ok, detail


def check_tire_clearance(
    spec: BikeSpec,
    kp: BikeKeypoints,
    bike_objs: Sequence[bpy.types.Object],
    depsgraph: bpy.types.Depsgraph,
) -> Tuple[bool, str]:
    """Verify >= 8mm clearance between tires and frame/fork structural surfaces."""
    r_out = spec.tire_outer_radius
    half_tw = spec.tire_width * 0.5
    front_ax = Vector(kp.front_axle)
    rear_ax = Vector(kp.rear_axle)

    def _min_clearance_for_obj(obj_name: str, axle: Vector) -> float:
        obj = next((o for o in bike_objs if o.name == obj_name), None)
        if obj is None:
            return 1.0
        eval_obj = obj.evaluated_get(depsgraph)
        mesh = eval_obj.to_mesh()
        mat_w = eval_obj.matrix_world
        min_clr = 1.0
        for v in mesh.vertices:
            p = mat_w @ v.co
            dx = p.x - axle.x
            dz = p.z - axle.z
            r_xz = math.hypot(dx, dz)
            # Only inspect points inside the tire radial band (outside rim, near outer tire surface)
            if r_xz < spec.rim_outer_radius:
                continue
            # Signed distance to toroidal tire bounding cylinder: radial clearance or lateral clearance
            d_rad = r_xz - r_out
            d_lat = abs(p.y) - half_tw
            if d_rad < 0.0 and d_lat < 0.0:
                clr = max(d_rad, d_lat)  # negative = penetration!
            elif d_rad < 0.0:
                clr = d_lat
            elif d_lat < 0.0:
                clr = d_rad
            else:
                clr = math.hypot(d_rad, d_lat)
            if clr < min_clr:
                min_clr = clr
        eval_obj.to_mesh_clear()
        return min_clr

    clr_frame_rear = _min_clearance_for_obj("bike_frame", rear_ax)
    clr_frame_front = _min_clearance_for_obj("bike_frame", front_ax)
    fork_names = [o.name for o in bike_objs if o.name.startswith("part_fork") or o.name.startswith("fork_")]
    clr_fork = min((_min_clearance_for_obj(fn, front_ax) for fn in fork_names), default=1.0)
    clr_fender = _min_clearance_for_obj("city_fenders", rear_ax) if spec.has_fenders else 1.0

    min_overall = min(clr_frame_rear, clr_frame_front, clr_fork, clr_fender)
    ok = min_overall >= 0.008
    detail = (
        f"min={min_overall*1000:.1f}mm "
        f"(frame_rear={clr_frame_rear*1000:.1f}mm, frame_front={clr_frame_front*1000:.1f}mm, "
        f"fork={clr_fork*1000:.1f}mm"
        + (f", fender={clr_fender*1000:.1f}mm)" if spec.has_fenders else ")")
    )
    return ok, detail


def check_alpha_framing(
    scene: bpy.types.Scene,
    rig: bpy.types.Object,
    test_yaws: Sequence[float] = (0.0, 45.0, 90.0, 150.0, 330.0),
) -> Tuple[bool, str]:
    """Render fast alpha checks across key angles and verify >= 5% empty border on all 4 sides."""
    orig_w, orig_h = scene.render.resolution_x, scene.render.resolution_y
    orig_samples = scene.cycles.samples
    orig_denoise = scene.cycles.use_denoising
    orig_fmt = scene.render.image_settings.file_format

    scene.render.resolution_x = 400
    scene.render.resolution_y = 240
    scene.cycles.samples = 8
    scene.cycles.use_denoising = False
    scene.render.image_settings.file_format = "PNG"

    worst_margin = 1.0
    worst_info = ""
    with tempfile.TemporaryDirectory() as tmpdir:
        for yaw in test_yaws:
            set_turntable_yaw(rig, yaw)
            out_path = os.path.join(tmpdir, f"check_{int(yaw)}.png")
            scene.render.filepath = out_path
            bpy.ops.render.render(write_still=True)

            img = bpy.data.images.load(out_path)
            w, h = img.size
            pix = np.empty(w * h * 4, dtype=np.float32)
            img.pixels.foreach_get(pix)
            bpy.data.images.remove(img)
            alpha = pix.reshape((h, w, 4))[:, :, 3]
            mask = alpha > (15.0 / 255.0)
            if not np.any(mask):
                return False, f"empty render at yaw={yaw}"
            ys, xs = np.where(mask)
            m_left = float(xs.min()) / w
            m_right = float(w - 1 - xs.max()) / w
            m_bot = float(ys.min()) / h
            m_top = float(h - 1 - ys.max()) / h
            m_min = min(m_left, m_right, m_bot, m_top)
            if m_min < worst_margin:
                worst_margin = m_min
                worst_info = f"yaw={yaw:.0f}deg (L={m_left*100:.1f}% R={m_right*100:.1f}% T={m_top*100:.1f}% B={m_bot*100:.1f}%)"

    scene.render.resolution_x = orig_w
    scene.render.resolution_y = orig_h
    scene.cycles.samples = orig_samples
    scene.cycles.use_denoising = orig_denoise
    scene.render.image_settings.file_format = orig_fmt

    ok = worst_margin >= 0.05
    return ok, f"min_border={worst_margin*100:.1f}% at {worst_info} (req >=5.0%)"


def check_anchors_projection(
    scene: bpy.types.Scene,
    rig: bpy.types.Object,
    cam_obj: bpy.types.Object,
    spec: BikeSpec,
    kp: BikeKeypoints,
) -> Tuple[bool, str]:
    """Verify all 5 Smart Garage 2.2 anchors project cleanly inside [0.06, 0.94]^2 with correct side visibility."""
    set_turntable_yaw(rig, 330.0)
    a_drive = project_anchors_for_current_camera(scene, cam_obj, spec, kp)
    set_turntable_yaw(rig, 150.0)
    a_nondrive = project_anchors_for_current_camera(scene, cam_obj, spec, kp)

    expected = {"chain", "brakePads", "tires", "cassette", "forkService"}
    if set(a_drive.keys()) != expected:
        return False, f"missing anchors: {expected - set(a_drive.keys())}"

    for tag, amap in (("330deg", a_drive), ("150deg", a_nondrive)):
        for k, d in amap.items():
            if not (0.06 <= d["u"] <= 0.94 and 0.06 <= d["v"] <= 0.94):
                return False, f"{k} out of frame at {tag}: ({d['u']}, {d['v']})"
            if d["depth"] <= 0.1:
                return False, f"{k} behind camera at {tag}"

    # Verify drive-side visibility flips cleanly between 330deg and 150deg
    if not (a_drive["chain"]["visible"] and a_drive["cassette"]["visible"]):
        return False, "chain/cassette should be visible at 330deg Hero Drive"
    if not a_nondrive["brakePads"]["visible"]:
        return False, "brakePads should be visible at 150deg Non-Drive"
    if a_nondrive["chain"]["visible"]:
        return False, "chain should be occluded/non-drive at 150deg"

    return True, (
        f"5/5 anchors valid in [0.06..0.94]; "
        f"chain@330=({a_drive['chain']['u']:.2f},{a_drive['chain']['v']:.2f}), "
        f"brakes@150=({a_nondrive['brakePads']['u']:.2f},{a_nondrive['brakePads']['v']:.2f})"
    )


def validate_profile(profile: str) -> ValidationReport:
    specs = get_bike_specs()
    spec = specs[profile]
    kp = compute_keypoints(spec)

    scene = reset_scene()
    configure_cycles_metal(scene, width=800, height=480, samples=16)
    setup_world_environment(scene)
    col = scene.collection
    mats = create_bike_materials(spec)
    _, bike_objs = build_complete_bike(spec, kp, col, mats)
    setup_shadow_catcher(col, spec.wheelbase)
    bpy.context.view_layer.update()

    rig, cam_obj, _, _ = setup_camera_and_lighting_rig(scene, col, bike_objs)
    depsgraph = bpy.context.evaluated_depsgraph_get()

    checks: Dict[str, Tuple[bool, str]] = {}
    checks["1_ground_contact"] = check_ground_contact(bike_objs, depsgraph)
    checks["2_zero_floating_parts"] = check_connectivity(bike_objs, depsgraph)
    checks["3_tire_clearance"] = check_tire_clearance(spec, kp, bike_objs, depsgraph)
    checks["4_alpha_framing_margin"] = check_alpha_framing(scene, rig)
    checks["5_anchor_projections"] = check_anchors_projection(scene, rig, cam_obj, spec, kp)

    passed = all(ok for ok, _ in checks.values())
    return ValidationReport(profile=profile, passed=passed, checks=checks)


def main() -> int:
    argv = sys.argv
    if "--" in argv:
        user_args = argv[argv.index("--") + 1 :]
    else:
        user_args = []

    profiles = [a for a in user_args if a in BIKE_PROFILES] or list(BIKE_PROFILES)
    all_passed = True
    print("=" * 78)
    print("TraVerse Garage 3D Bikes — Automated Geometry Validation (5 Invariants)")
    print("=" * 78)
    for prof in profiles:
        rep = validate_profile(prof)
        status = "PASS" if rep.passed else "FAIL"
        print(f"\n[{status}] Profile: {prof}")
        for cname, (ok, msg) in rep.checks.items():
            mark = "OK  " if ok else "FAIL"
            print(f"  - [{mark}] {cname}: {msg}")
        if not rep.passed:
            all_passed = False

    print("\n" + "=" * 78)
    print(f"OVERALL VALIDATION: {'ALL PASSED' if all_passed else 'FAILED'}")
    print("=" * 78)
    return 0 if all_passed else 1


if __name__ == "__main__":
    sys.exit(main())
