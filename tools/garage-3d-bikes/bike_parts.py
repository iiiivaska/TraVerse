"""Modular studio-grade bpy mesh builders for TraVerse 3D bicycles."""

from __future__ import annotations

import math
from typing import Dict, List, Sequence, Tuple

import bmesh
import bpy
from mathutils import Matrix, Vector

from bike_geometry import BikeKeypoints, BikeSpec, cassette_cog, chain_path

Vec3 = Tuple[float, float, float]


def _v(p: Vec3) -> Vector:
    return Vector((p[0], p[1], p[2]))


def _set_smooth(mesh: bpy.types.Mesh) -> None:
    if len(mesh.polygons) > 0:
        # Keep end caps flat so their normals do not bend the whole length of a tube.
        mesh.polygons.foreach_set("use_smooth", [len(f.vertices) == 4 for f in mesh.polygons])
    mesh.update()


def _create_mesh_obj(
    name: str,
    bm: bmesh.types.BMesh,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    material: bpy.types.Material | Sequence[bpy.types.Material],
    smooth: bool = True,
    subsurf_levels: int = 0,
    bevel_width: float = 0.0,
) -> bpy.types.Object:
    mesh = bpy.data.meshes.new(name)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    if smooth:
        _set_smooth(mesh)

    obj = bpy.data.objects.new(name, mesh)
    collection.objects.link(obj)
    obj.parent = parent

    if isinstance(material, (list, tuple)):
        for mat in material:
            obj.data.materials.append(mat)
    else:
        obj.data.materials.append(material)

    if bevel_width > 0.0:
        bev = obj.modifiers.new(name="Bevel", type="BEVEL")
        bev.width = bevel_width
        bev.segments = 2
        bev.limit_method = "ANGLE"
        bev.angle_limit = math.radians(38.0)

    if subsurf_levels > 0:
        sub = obj.modifiers.new(name="Subsurf", type="SUBSURF")
        sub.levels = subsurf_levels
        sub.render_levels = subsurf_levels

    return obj


def _orthonormal_frame(tangent: Vector, up_hint: Vector | None = None) -> Tuple[Vector, Vector, Vector]:
    t = tangent.normalized()
    if up_hint is None:
        up_hint = Vector((0.0, 0.0, 1.0)) if abs(t.z) < 0.92 else Vector((1.0, 0.0, 0.0))
    b = t.cross(up_hint)
    if b.length < 1e-6:
        alt = Vector((0.0, 1.0, 0.0)) if abs(t.y) < 0.9 else Vector((1.0, 0.0, 0.0))
        b = t.cross(alt)
    b.normalize()
    n = b.cross(t).normalized()
    return t, n, b


def _sample_cubic_bezier(p0: Vector, p1: Vector, p2: Vector, p3: Vector, steps: int) -> List[Vector]:
    pts = []
    for i in range(steps + 1):
        t = i / steps
        u = 1.0 - t
        pt = (u**3) * p0 + 3.0 * (u**2) * t * p1 + 3.0 * u * (t**2) * p2 + (t**3) * p3
        pts.append(pt)
    return pts


def _add_swept_tube(
    bm: bmesh.types.BMesh,
    points: Sequence[Vector],
    radii: Sequence[Tuple[float, float]],
    radial_segs: int = 28,
    cap_ends: bool = True,
    aero_kamm: bool = False,
    up_hint: Vector | None = None,
    mat_index: int = 0,
    bands: Dict[int, int] | None = None,
) -> None:
    """Sweep an elliptical or aero cross-section smoothly along a 3D polyline using parallel transport."""
    n_pts = len(points)
    if n_pts < 2:
        return

    tangents: List[Vector] = []
    for i in range(n_pts):
        if i == 0:
            t = points[1] - points[0]
        elif i == n_pts - 1:
            t = points[-1] - points[-2]
        else:
            t = points[i + 1] - points[i - 1]
        if t.length < 1e-9:
            t = Vector((1.0, 0.0, 0.0))
        tangents.append(t.normalized())

    # Initial frame
    _, n_prev, b_prev = _orthonormal_frame(tangents[0], up_hint)
    rings: List[List[bmesh.types.BMVert]] = []

    for i in range(n_pts):
        t_cur = tangents[i]
        if i > 0:
            # Parallel transport to prevent twisting
            t_prev = tangents[i - 1]
            axis = t_prev.cross(t_cur)
            sin_a = axis.length
            cos_a = max(-1.0, min(1.0, t_prev.dot(t_cur)))
            if sin_a > 1e-6:
                angle = math.atan2(sin_a, cos_a)
                rot = Matrix.Rotation(angle, 3, axis.normalized())
                n_prev = (rot @ n_prev).normalized()
                b_prev = t_cur.cross(n_prev).normalized()
                n_prev = b_prev.cross(t_cur).normalized()

        rn, rb = radii[i]
        ring: List[bmesh.types.BMVert] = []
        for s in range(radial_segs):
            ang = 2.0 * math.pi * s / radial_segs
            cn = math.cos(ang)
            cb = math.sin(ang)
            if aero_kamm:
                # Truncated aero foil: slightly flattened rear edge and tapered nose
                if cn < -0.55:
                    cn = -0.55 + (cn + 0.55) * 0.35
                cb *= 1.0 - 0.14 * max(0.0, cn)
            pos = points[i] + n_prev * (cn * rn) + b_prev * (cb * rb)
            ring.append(bm.verts.new(pos))
        rings.append(ring)

    for i in range(n_pts - 1):
        r0 = rings[i]
        r1 = rings[i + 1]
        for s in range(radial_segs):
            sn = (s + 1) % radial_segs
            f = bm.faces.new((r0[s], r0[sn], r1[sn], r1[s]))
            f.material_index = bands.get(i, mat_index) if bands else mat_index

    if cap_ends:
        f_start = bm.faces.new(list(reversed(rings[0])))
        f_start.material_index = mat_index
        f_end = bm.faces.new(rings[-1])
        f_end.material_index = mat_index


def _add_cylinder_between(
    bm: bmesh.types.BMesh,
    p0: Vector,
    p1: Vector,
    r0: float,
    r1: float | None = None,
    segs: int = 20,
    cap_ends: bool = True,
    mat_index: int = 0,
) -> None:
    if r1 is None:
        r1 = r0
    _add_swept_tube(
        bm,
        [p0, p1],
        [(r0, r0), (r1, r1)],
        radial_segs=segs,
        cap_ends=cap_ends,
        mat_index=mat_index,
    )


def _add_revolved_y(
    bm: bmesh.types.BMesh,
    center: Vector,
    profile_ry: Sequence[Tuple[float, float]],
    major_segs: int = 128,
    closed_profile: bool = True,
    mat_indices: Sequence[int] | None = None,
) -> None:
    """Revolve a 2D (radius, y_offset) profile around the Y axis passing through center."""
    n_prof = len(profile_ry)
    rings: List[List[bmesh.types.BMVert]] = []
    for i in range(major_segs):
        theta = 2.0 * math.pi * i / major_segs
        ct = math.cos(theta)
        st = math.sin(theta)
        ring = []
        for r, y_off in profile_ry:
            pos = Vector((center.x + r * ct, center.y + y_off, center.z + r * st))
            ring.append(bm.verts.new(pos))
        rings.append(ring)

    prof_edges = n_prof if closed_profile else n_prof - 1
    for i in range(major_segs):
        inext = (i + 1) % major_segs
        r0 = rings[i]
        r1 = rings[inext]
        for j in range(prof_edges):
            jn = (j + 1) % n_prof
            f = bm.faces.new((r0[j], r1[j], r1[jn], r0[jn]))
            if mat_indices is not None:
                f.material_index = mat_indices[j % len(mat_indices)]


def _add_box_local(
    bm: bmesh.types.BMesh,
    center: Vector,
    x_axis: Vector,
    y_axis: Vector,
    z_axis: Vector,
    hx: float,
    hy: float,
    hz: float,
    mat_index: int = 0,
    taper_top: float = 1.0,
) -> None:
    """Add an oriented 3D box (optionally tapered on +Z face for tread knobs / sculpted lugs)."""
    corners = [
        (-hx, -hy, -hz),
        (hx, -hy, -hz),
        (hx, hy, -hz),
        (-hx, hy, -hz),
        (-hx * taper_top, -hy * taper_top, hz),
        (hx * taper_top, -hy * taper_top, hz),
        (hx * taper_top, hy * taper_top, hz),
        (-hx * taper_top, hy * taper_top, hz),
    ]
    verts = [
        bm.verts.new(center + x_axis * cx + y_axis * cy + z_axis * cz)
        for cx, cy, cz in corners
    ]
    quads = [
        (0, 3, 2, 1),
        (4, 5, 6, 7),
        (0, 1, 5, 4),
        (1, 2, 6, 5),
        (2, 3, 7, 6),
        (3, 0, 4, 7),
    ]
    for q in quads:
        f = bm.faces.new([verts[idx] for idx in q])
        f.material_index = mat_index


def build_wheel(
    spec: BikeSpec,
    axle_pos: Vec3,
    is_front: bool,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build ultra-smooth 128-segment wheel: sculpted tire + tread, aero/box rim, valve, hub, 2-cross spokes."""
    side_tag = "front" if is_front else "rear"
    c = _v(axle_pos)
    objs: List[bpy.types.Object] = []

    r_rim_out = spec.rim_outer_radius
    r_rim_in = r_rim_out - spec.rim_depth
    r_carcass = r_rim_out + spec.tire_height
    half_tw = spec.tire_width * 0.5
    half_rw = spec.rim_width * 0.5

    # 1. Tire carcass (128 major x 28 profile points, separate sidewall material for tan-wall gravel!)
    bm_tire = bmesh.new()
    n_prof = 28
    prof_pts: List[Tuple[float, float]] = []
    prof_mats: List[int] = []

    bead_r = r_rim_out - 0.0025
    bead_y = half_rw * 0.78
    tire_mid_r = r_rim_out + spec.tire_height * 0.46
    rad_r = r_carcass - tire_mid_r

    # Trace smoothly from right bead -> right sidewall -> crown -> left sidewall -> left bead -> inner rim seat
    for k in range(n_prof):
        # Angle from -pi*0.72 (right bead) around top (0) to +pi*0.72 (left bead)
        if k < 24:
            u = k / 23.0  # 0..1 from right bead over top to left bead
            ang = -math.pi * 0.68 + u * (math.pi * 1.36)
            # Round bulbous tire cross-section
            r_val = tire_mid_r + rad_r * math.cos(ang)
            y_val = half_tw * math.sin(ang)
            if abs(ang) > math.pi * 0.52:
                # Pinch inward gently into rim bead hook
                pinch = (abs(ang) - math.pi * 0.52) / (math.pi * 0.16)
                y_val = y_val * (1.0 - pinch) + (math.copysign(bead_y, y_val)) * pinch
                r_val = r_val * (1.0 - pinch) + bead_r * pinch
            prof_pts.append((r_val, y_val))
            # Tan-wall on sidewalls (0.18..0.34 and 0.66..0.82 along arc)
            is_sidewall = 1 <= k <= 6 or 16 <= k <= 21
            stripe = spec.profile == "city" and k in (2, 20)
            prof_mats.append(int(stripe or (is_sidewall and bool(spec.finish.tire_sidewall_hex))))
        else:
            # Close inside rim bed smoothly
            u_in = (k - 24) / 3.0
            y_val = bead_y * (1.0 - 2.0 * u_in)
            r_val = bead_r - 0.003 * math.sin(math.pi * u_in)
            prof_pts.append((r_val, y_val))
            prof_mats.append(0)

    _add_revolved_y(bm_tire, c, prof_pts, major_segs=128, closed_profile=True, mat_indices=prof_mats)

    # 3D molded tread knobs for Gravel and MTB (guaranteed bottom knob touches z = 0.000!)
    if spec.tread_style in ("gravel", "mtb") and spec.knob_height > 0.0:
        n_lugs = 76 if spec.tread_style == "mtb" else 132
        # Start at -pi/2 so lug #0 sits directly at the bottom ground contact point!
        for i in range(n_lugs):
            theta = -math.pi * 0.5 + 2.0 * math.pi * i / n_lugs
            radial = Vector((math.cos(theta), 0.0, math.sin(theta)))
            tang = Vector((-math.sin(theta), 0.0, math.cos(theta)))
            lat = Vector((0.0, 1.0, 0.0))

            if spec.tread_style == "mtb":
                # Alternating aggressive center ramp blocks + angled shoulder lugs
                embed = 0.0020
                kh = spec.knob_height + embed
                # Center lugs (alternating wide block and twin split blocks)
                if i % 2 == 0:
                    lug_c = c + radial * (r_carcass + spec.knob_height - kh * 0.5)
                    _add_box_local(bm_tire, lug_c, tang, lat, radial, 0.0075, 0.0105, kh * 0.5, 0, taper_top=0.72)
                else:
                    for sgn in (-1.0, 1.0):
                        y_off = sgn * 0.0085
                        r_loc = r_carcass - 0.0012
                        lug_c = c + radial * (r_loc + spec.knob_height - kh * 0.5) + lat * y_off
                        _add_box_local(bm_tire, lug_c, tang, lat, radial, 0.0075, 0.0052, kh * 0.5, 0, taper_top=0.72)

                # Aggressive shoulder cornering lugs (angled outward ~28 deg)
                sh_ang = math.radians(42.0 if i % 2 else 32.0)
                for sgn in (-1.0, 1.0):
                    sh_dir = (radial * math.cos(sh_ang) + lat * (sgn * math.sin(sh_ang))).normalized()
                    sh_lat = (lat * math.cos(sh_ang) - radial * (sgn * math.sin(sh_ang))).normalized()
                    r_sh = tire_mid_r + rad_r * math.cos(sh_ang) - 0.001
                    y_sh = sgn * half_tw * math.sin(sh_ang) * 0.92
                    base_pt = c + radial * r_sh + lat * y_sh
                    lug_c = base_pt + sh_dir * (spec.knob_height * 0.42)
                    _add_box_local(
                        bm_tire,
                        lug_c,
                        tang,
                        sh_lat,
                        sh_dir,
                        0.0090 if i % 2 == 0 else 0.0075,
                        0.0046,
                        (spec.knob_height + 0.0018) * 0.5,
                        0,
                        taper_top=0.68,
                    )
            else:
                # Gravel: fine fast-rolling center blocks + distinct side shoulder knobs
                embed = 0.0012
                kh = spec.knob_height + embed
                lug_c = c + radial * (r_carcass + spec.knob_height - kh * 0.5)
                _add_box_local(bm_tire, lug_c, tang, lat, radial, 0.0036, 0.0045, kh * 0.5, 0, taper_top=0.76)

                if i % 2 == 0:
                    sh_ang = math.radians(26.0)
                    for sgn in (-1.0, 1.0):
                        sh_dir = (radial * math.cos(sh_ang) + lat * (sgn * math.sin(sh_ang))).normalized()
                        sh_lat = (lat * math.cos(sh_ang) - radial * (sgn * math.sin(sh_ang))).normalized()
                        r_sh = tire_mid_r + rad_r * math.cos(sh_ang) - 0.0005
                        y_sh = sgn * half_tw * math.sin(sh_ang) * 0.90
                        lug_c = c + radial * r_sh + lat * y_sh + sh_dir * (spec.knob_height * 0.35)
                        _add_box_local(bm_tire, lug_c, tang, sh_lat, sh_dir, 0.0042, 0.0034, kh * 0.46, 0, taper_top=0.70)

    tire_mats = [mats["tire_rubber"], mats["tire_sidewall"]] if spec.finish.tire_sidewall_hex else [mats["tire_rubber"]]
    if spec.profile == "city":
        tire_mats.append(mats["reflector"])
    objs.append(_create_mesh_obj(f"part_tires_{side_tag}", bm_tire, collection, parent, tire_mats, smooth=True))

    # 2. Sculpted Rim (128 major segments, toroidal 52mm deep aero on Road!)
    bm_rim = bmesh.new()
    r_lip = r_rim_out + 0.0022
    if spec.profile == "road":
        # Bulbous 52mm deep U-shaped carbon aero rim profile
        rim_prof = [
            (r_lip, -half_rw * 0.92),
            (r_rim_out - 0.004, -half_rw * 1.00),
            (r_rim_out - spec.rim_depth * 0.35, -half_rw * 1.08),
            (r_rim_out - spec.rim_depth * 0.70, -half_rw * 0.92),
            (r_rim_in + 0.006, -half_rw * 0.54),
            (r_rim_in, -half_rw * 0.16),
            (r_rim_in, half_rw * 0.16),
            (r_rim_in + 0.006, half_rw * 0.54),
            (r_rim_out - spec.rim_depth * 0.70, half_rw * 0.92),
            (r_rim_out - spec.rim_depth * 0.35, half_rw * 1.08),
            (r_rim_out - 0.004, half_rw * 1.00),
            (r_lip, half_rw * 0.92),
            (r_rim_out - 0.005, half_rw * 0.74),
            (r_rim_out - 0.005, -half_rw * 0.74),
        ]
    else:
        rim_prof = [
            (r_lip, -half_rw * 0.95),
            (r_rim_out - spec.rim_depth * 0.30, -half_rw * 1.00),
            (r_rim_out - spec.rim_depth * 0.72, -half_rw * 0.78),
            (r_rim_in + 0.003, -half_rw * 0.42),
            (r_rim_in, 0.0),
            (r_rim_in + 0.003, half_rw * 0.42),
            (r_rim_out - spec.rim_depth * 0.72, half_rw * 0.78),
            (r_rim_out - spec.rim_depth * 0.30, half_rw * 1.00),
            (r_lip, half_rw * 0.95),
            (r_rim_out - 0.004, half_rw * 0.74),
            (r_rim_out - 0.004, -half_rw * 0.74),
        ]
    _add_revolved_y(bm_rim, c, rim_prof, major_segs=128, closed_profile=True)
    objs.append(_create_mesh_obj(f"wheel_rim_{side_tag}", bm_rim, collection, parent, mats["rim"], smooth=True))

    # Subtle machined valve stem at bottom-front (70 deg)
    bm_valve = bmesh.new()
    v_ang = math.radians(-110.0) if is_front else math.radians(-70.0)
    v_dir = Vector((math.cos(v_ang), 0.0, math.sin(v_ang)))
    _add_cylinder_between(
        bm_valve,
        c + v_dir * (r_rim_in + 0.005),
        c + v_dir * (r_rim_in - 0.036),
        0.0030,
        0.0026,
        segs=14,
    )
    _add_cylinder_between(
        bm_valve,
        c + v_dir * (r_rim_in - 0.035),
        c + v_dir * (r_rim_in - 0.044),
        0.0022,
        0.0018,
        segs=12,
    )
    objs.append(_create_mesh_obj(f"wheel_valve_{side_tag}", bm_valve, collection, parent, mats["steel_satin"], smooth=True))

    # 3. CNC Machined Hub + Flanges + Axle
    bm_hub = bmesh.new()
    hub_half_w = (0.056 if spec.profile == "mtb" else 0.052) if is_front else (0.076 if spec.profile == "mtb" else 0.070)
    flange_y = 0.028 if is_front else 0.030
    flange_r = 0.028 if is_front else 0.030
    hub_body_r = 0.0155
    axle_r = 0.0085
    hub_prof = [
        (0.0005, -hub_half_w),
        (axle_r, -hub_half_w),
        (axle_r, -flange_y - 0.010),
        (hub_body_r, -flange_y - 0.006),
        (flange_r, -flange_y - 0.003),
        (flange_r, -flange_y + 0.003),
        (hub_body_r * 0.92, -flange_y + 0.007),
        (hub_body_r * 0.85, 0.0),
        (hub_body_r * 0.92, flange_y - 0.007),
        (flange_r, flange_y - 0.003),
        (flange_r, flange_y + 0.003),
        (hub_body_r, flange_y + 0.006),
        (axle_r, flange_y + 0.010),
        (axle_r, hub_half_w),
        (0.0005, hub_half_w),
    ]
    _add_revolved_y(bm_hub, c, hub_prof, major_segs=48, closed_profile=False)
    objs.append(_create_mesh_obj(f"wheel_hub_{side_tag}", bm_hub, collection, parent, mats["dark_alloy"], smooth=True))

    # 4. 24-28 Tangential 2-Cross Spokes + Nipples (NEVER radial!)
    bm_spokes = bmesh.new()
    n_per_side = spec.spoke_count // 2
    tangent_shift = 2 * math.tau / n_per_side
    spoke_r = 0.00115  # 2.3mm studio diameter for clean specular capture without aliasing

    for side in (-1.0, 1.0):
        y_flange_base = side * flange_y
        phase = 0.5 * (2.0 * math.pi / n_per_side) if side > 0 else 0.0
        for idx in range(n_per_side):
            a_hub = phase + 2.0 * math.pi * idx / n_per_side
            leading = 1.0 if (idx % 2 == 0) else -1.0
            y_exit = y_flange_base + leading * 0.0018
            a_rim = a_hub + leading * tangent_shift
            p_hub = c + Vector(((flange_r - 0.003) * math.cos(a_hub), y_exit, (flange_r - 0.003) * math.sin(a_hub)))
            p_rim = c + Vector(((r_rim_in + 0.003) * math.cos(a_rim), side * 0.0022, (r_rim_in + 0.003) * math.sin(a_rim)))
            _add_cylinder_between(bm_spokes, p_hub, p_rim, spoke_r, spoke_r, segs=8, cap_ends=False)
            # Spoke nipple at rim bed
            p_nip = p_rim.lerp(p_hub, 0.042)
            _add_cylinder_between(bm_spokes, p_rim, p_nip, 0.0021, 0.0019, segs=8, cap_ends=True)

    objs.append(_create_mesh_obj(f"wheel_spokes_{side_tag}", bm_spokes, collection, parent, mats["spokes"], smooth=True))
    return objs


def _add_rear_suspension(
    objs: List[bpy.types.Object], collection: bpy.types.Collection, parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material], pivot: Vector, bb: Vector, mount: Vector,
) -> None:
    bm = bmesh.new()
    lateral = Vector((0, 1, 0))
    eye = pivot + Vector((0.058, 0, -0.064))
    foot = mount + Vector((-0.022, 0, 0.026))
    axis = (foot - eye).normalized()
    for side in (-1, 1):
        offset = lateral * side * 0.024
        _add_swept_tube(bm, [pivot + offset, eye + offset], [(0.022, 0.005), (0.013, 0.005)],
                        up_hint=Vector((0, 0, 1)))
        _add_cylinder_between(bm, foot + offset, mount + offset * 0.6, 0.010, 0.014)
    for pin in (pivot, eye, foot, bb + Vector((-0.020, 0, 0.014))):
        _add_cylinder_between(bm, pin - lateral * 0.032, pin + lateral * 0.032, 0.013)
        _add_cylinder_between(bm, pin - lateral * 0.034, pin + lateral * 0.034, 0.007, mat_index=1)
    seal = eye.lerp(foot, 0.63)
    _add_cylinder_between(bm, eye, seal, 0.023, 0.021)
    _add_cylinder_between(bm, seal - axis * 0.008, seal + axis * 0.004, 0.024)
    _add_cylinder_between(bm, seal, foot, 0.013, mat_index=2)
    _add_cylinder_between(bm, eye + axis * 0.024, eye + axis * 0.030, 0.0235, mat_index=2)
    objs.append(_create_mesh_obj("rear_air_shock", bm, collection, parent,
                                 [mats["dark_alloy"], mats["steel_satin"], mats["kashima"]]))


def build_frame(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build hydroformed / carbon bicycle frame with tapered tubes, BB shell, curved stays, and dropouts."""
    objs: List[bpy.types.Object] = []
    s = spec.frame_tube_scale
    aero = spec.aero_tubes

    bb = _v(kp.bb)
    st_top = _v(kp.seat_tube_top)
    tt_rear = _v(kp.top_tube_rear)
    ss_junc = _v(kp.seatstay_junction)
    ht_bot = _v(kp.ht_bot)
    ht_top = _v(kp.ht_top)
    tt_front = _v(kp.top_tube_front)
    dt_front = _v(kp.down_tube_front)
    rear_axle = _v(kp.rear_axle)
    steer_up = _v(kp.steer_axis_up)

    bm = bmesh.new()

    # 1. Tapered Head Tube (smooth hourglass)
    ht_pts = [ht_bot.lerp(ht_top, t) for t in (0.0, 0.2, 0.5, 0.8, 1.0)]
    ht_rads = [
        (0.0275 * s, 0.0270 * s),
        (0.0245 * s, 0.0240 * s),
        (0.0225 * s, 0.0220 * s),
        (0.0235 * s, 0.0230 * s),
        (0.0245 * s, 0.0240 * s),
    ]
    if aero:
        ht_rads = [(depth * 1.42, width) for depth, width in ht_rads]
    _add_swept_tube(bm, ht_pts, ht_rads, radial_segs=36, aero_kamm=aero, up_hint=Vector((1, 0, 0)))

    trail = spec.profile == "mtb"
    step_through = spec.profile == "city"
    if step_through:
        dt_pts = _sample_cubic_bezier(dt_front, dt_front + Vector((-0.15, 0, -0.10)),
                                      bb + Vector((0.19, 0, -0.045)), bb, 28)
    else:
        dt_pts = _sample_cubic_bezier(dt_front, dt_front.lerp(bb, 0.24),
                                      dt_front.lerp(bb, 0.74) + Vector((0, 0, -0.032 if trail else -0.010)), bb, 18)
    depth = {"road": 0.040, "mtb": 0.036, "gravel": 0.027, "city": 0.030}[spec.profile]
    dt_rads = []
    for i in range(len(dt_pts)):
        t = i / (len(dt_pts) - 1)
        dt_rads.append((depth * (1.13 - 0.21 * math.sin(math.pi * t)), (0.020 + 0.010 * t) * s))
    bands = {"gravel": {3: 1}, "road": {15: 2, 16: 2, 17: 2}, "mtb": {16: 2, 17: 2}}
    _add_swept_tube(bm, dt_pts, dt_rads, radial_segs=36, aero_kamm=aero,
                    up_hint=Vector((1, 0, 0)), bands=bands.get(spec.profile))

    if step_through:
        tt_front = ht_bot.lerp(ht_top, 0.66)
        tt_pts = _sample_cubic_bezier(tt_front, tt_front + Vector((-0.16, 0, -0.12)),
                                      tt_rear + Vector((0.21, 0, -0.030)), tt_rear, 28)
    else:
        bend = -0.057 if trail else 0.004
        tt_pts = _sample_cubic_bezier(tt_front, tt_front.lerp(tt_rear, 0.36),
                                      tt_front.lerp(tt_rear, 0.76) + Vector((0, 0, bend)), tt_rear, 18)
    tt_rads = []
    for i in range(len(tt_pts)):
        t = i / (len(tt_pts) - 1)
        width = (0.023 - 0.008 * t) * s
        height = (0.023 - 0.012 * t) * s
        tt_rads.append((width, height * (0.72 if aero else 1.0)))
    _add_swept_tube(bm, tt_pts, tt_rads, radial_segs=32, up_hint=Vector((0, 1, 0)))

    st_pts = []
    st_rads = []
    for i in range(17):
        t = i / 16
        pt = bb.lerp(st_top, t)
        bulge = math.sin(math.pi * t)
        if aero:
            pt.x += 0.013 * bulge
        st_pts.append(pt)
        st_rads.append(((0.024 + 0.012 * bulge if aero else 0.0175 + 0.008 * (1 - t)**4) * s,
                        (0.016 + 0.010 * (1 - t)**3) * s))
    _add_swept_tube(bm, st_pts, st_rads, radial_segs=32, aero_kamm=aero, up_hint=Vector((1, 0, 0)))

    bb_half_w = 0.039 if trail else 0.036
    shell = [(0.017, -bb_half_w), (0.028, -bb_half_w), (0.030, -bb_half_w + 0.003),
             (0.033, 0), (0.030, bb_half_w - 0.003), (0.028, bb_half_w), (0.017, bb_half_w)]
    _add_revolved_y(bm, bb, shell, major_segs=48)

    dropout_y = 0.074 if spec.profile == "mtb" else 0.068
    tire_clear_y = spec.tire_width * 0.5 + (0.038 if spec.profile == "mtb" else 0.032)
    ss_curves: Dict[float, List[Vector]] = {}
    for side in (-1.0, 1.0):
        # Chainstay yoke flares quickly past rear tire then tapers cleanly to rear dropout
        cs_p0 = bb + Vector((-0.008, side * 0.026, -0.004))
        cs_p1 = bb.lerp(rear_axle, 0.16) + Vector((0.0, side * (tire_clear_y + 0.006), -0.010))
        cs_p2 = bb.lerp(rear_axle, 0.58) + Vector((0.0, side * max(tire_clear_y, dropout_y - 0.002), -0.008))
        cs_p3 = rear_axle + Vector((0.010, side * dropout_y, -0.004))
        cs_pts = _sample_cubic_bezier(cs_p0, cs_p1, cs_p2, cs_p3, 14)
        cs_rads = []
        for i in range(len(cs_pts)):
            t = i / (len(cs_pts) - 1)
            rn = (0.0145 * (1.0 - t) + 0.0085 * t) * s
            rb = (0.0092 * (1.0 - t) + 0.0065 * t) * s
            cs_rads.append((rb, rn * (1.35 if trail else 1.0)))
        _add_swept_tube(bm, cs_pts, cs_rads, radial_segs=20, up_hint=Vector((0.0, 1.0, 0.0)),
                        mat_index=2 if trail else 0)

        # Seatstay graceful curve arching cleanly around rear tire shoulders
        ss_p0 = ss_junc + Vector((-0.006, side * 0.014, 0.0))
        ss_p1 = ss_junc.lerp(rear_axle, 0.18) + Vector((0.016, side * (tire_clear_y + 0.004), 0.024))
        ss_p2 = ss_junc.lerp(rear_axle, 0.62) + Vector((0.010, side * max(tire_clear_y, dropout_y - 0.002), 0.014))
        ss_p3 = rear_axle + Vector((0.006, side * dropout_y, 0.008))
        ss_pts = _sample_cubic_bezier(ss_p0, ss_p1, ss_p2, ss_p3, 14)
        ss_curves[side] = ss_pts
        ss_rads = []
        for i in range(len(ss_pts)):
            t = i / (len(ss_pts) - 1)
            rn = (0.0085 * (1.0 - t) + 0.0066 * t) * s
            rb = (0.0068 * (1.0 - t) + 0.0058 * t) * s
            ss_rads.append((rb, rn * (1.62 if trail else 1.0)))
        _add_swept_tube(bm, ss_pts, ss_rads, radial_segs=18, up_hint=Vector((0.0, 1.0, 0.0)))

        # Sculpted Rear Dropout boss enclosing axle end
        _add_cylinder_between(
            bm,
            rear_axle + Vector((0.0, side * (dropout_y - 0.006), 0.0)),
            rear_axle + Vector((0.0, side * (dropout_y + 0.007), 0.0)),
            0.0175,
            0.0160,
            segs=20,
        )
        # Sculpted triangular dropout plate connecting CS + SS + axle
        plate_c = rear_axle + Vector((0.006, side * dropout_y, 0.002))
        _add_box_local(
            bm,
            plate_c,
            Vector((1.0, 0.0, 0.0)),
            Vector((0.0, 1.0, 0.0)),
            Vector((0.0, 0.0, 1.0)),
            0.018,
            0.0065,
            0.016,
        )

    # Fender-mount seatstay bridge ONLY on city bike, strictly anchored between exact points on left/right seatstays
    if trail:
        _add_rear_suspension(objs, collection, parent, mats, ss_junc, bb, dt_pts[9])
    if spec.has_fenders:
        min_bridge_r = spec.tire_outer_radius + 0.028  # clears tire + rear fender (>= 12mm radial clearance)
        chosen_idx = None
        for idx in range(2, len(ss_curves[1.0]) - 2):
            pt = ss_curves[1.0][idx]
            if math.hypot(pt.x - rear_axle.x, pt.z - rear_axle.z) >= min_bridge_r:
                chosen_idx = idx
        if chosen_idx is not None:
            _add_cylinder_between(
                bm,
                ss_curves[-1.0][chosen_idx],
                ss_curves[1.0][chosen_idx],
                0.0058,
                0.0058,
                segs=14,
            )

    objs.append(_create_mesh_obj("bike_frame", bm, collection, parent,
                                 [mats["frame"], mats["kashima"], mats["dark_alloy"]]))

    # 7. Frame hardware: Headset cups, BB external bearing cups, Seatpost clamp, Derailleur hanger
    bm_hw = bmesh.new()
    # Upper & lower headset cups
    _add_cylinder_between(bm_hw, ht_top - steer_up * 0.002, ht_top + steer_up * 0.012, 0.0252 * s, 0.0225 * s, segs=28)
    _add_cylinder_between(bm_hw, ht_bot + steer_up * 0.002, ht_bot - steer_up * 0.010, 0.0282 * s, 0.0272 * s, segs=28)
    if spec.profile in ("gravel", "road"):
        for i in (9, 11):
            normal = Vector((0, 1, 0)).cross(dt_pts[i + 1] - dt_pts[i - 1]).normalized()
            pos = dt_pts[i] + normal * dt_rads[i][0] * (0.72 if aero else 1.0)
            _add_cylinder_between(bm_hw, pos - normal * 0.005, pos + normal * 0.003, 0.005)

    # BB bearing cups
    for side in (-1.0, 1.0):
        _add_cylinder_between(
            bm_hw,
            bb + Vector((0.0, side * bb_half_w, 0.0)),
            bb + Vector((0.0, side * (bb_half_w + 0.009), 0.0)),
            0.0225,
            0.0215,
            segs=24,
        )
    # Seatpost clamp collar
    st_dir = (st_top - bb).normalized()
    _add_cylinder_between(
        bm_hw,
        st_top - st_dir * 0.010,
        st_top + st_dir * 0.010,
        0.0205 * s,
        0.0205 * s,
        segs=28,
    )
    # Rear derailleur hanger (drive-side -Y)
    _add_box_local(
        bm_hw,
        rear_axle + Vector((0.006, -dropout_y - 0.003, -0.018)),
        Vector((1.0, 0.0, 0.0)),
        Vector((0.0, 1.0, 0.0)),
        Vector((0.0, 0.0, 1.0)),
        0.010,
        0.0045,
        0.020,
    )
    objs.append(_create_mesh_obj("frame_hardware", bm_hw, collection, parent, mats["dark_alloy"], smooth=True))

    return objs


def build_fork(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build rigid carbon / aero / city fork OR authentic MTB suspension fork with Kashima bronze stanchions."""
    objs: List[bpy.types.Object] = []
    front_axle = _v(kp.front_axle)
    crown = _v(kp.fork_crown)
    ht_bot = _v(kp.ht_bot)
    steer_up = _v(kp.steer_axis_up)
    steer_fwd = _v(kp.steer_axis_fwd)

    if spec.fork_style == "suspension":
        # MTB Suspension Fork: Forged Black Crown + Kashima Bronze Stanchions + Dust Seals + Thick Lowers + Fork Arch!
        leg_y = 0.065
        axle_y = 0.056
        # Axis from crown down parallel to steering axis, with forward offset at lowers
        stanchion_len = 0.165
        stanchion_r = 0.0170  # 34mm stanchions!
        lower_r_top = 0.0220  # 44mm lowers!
        lower_r_bot = 0.0175

        # 1. Forged Black Crown + Steerer entry
        bm_crown = bmesh.new()
        _add_cylinder_between(bm_crown, crown - steer_up * 0.010, ht_bot + steer_up * 0.005, 0.024, 0.025, segs=24)
        crown_bar_pts = [
            crown + Vector((0.0, -leg_y, 0.0)),
            crown + Vector((0.006, -leg_y * 0.45, 0.008)),
            crown + Vector((0.008, 0.0, 0.010)),
            crown + Vector((0.006, leg_y * 0.45, 0.008)),
            crown + Vector((0.0, leg_y, 0.0)),
        ]
        crown_rads = [(0.021, 0.021), (0.019, 0.020), (0.022, 0.022), (0.019, 0.020), (0.021, 0.021)]
        _add_swept_tube(bm_crown, crown_bar_pts, crown_rads, radial_segs=24)
        for side in (-1.0, 1.0):
            top_c = crown + Vector((0.0, side * leg_y, 0.0))
            _add_cylinder_between(bm_crown, top_c - steer_up * 0.020, top_c + steer_up * 0.018, 0.0225, 0.0215, segs=24)
        objs.append(_create_mesh_obj("fork_crown_mtb", bm_crown, collection, parent, mats["fork"], smooth=True))

        # Anodized blue compression dial on right crown cap
        bm_dial = bmesh.new()
        r_cap = crown + Vector((0.0, -leg_y, 0.0)) + steer_up * 0.017
        _add_cylinder_between(bm_dial, r_cap, r_cap + steer_up * 0.012, 0.014, 0.013, segs=20)
        objs.append(_create_mesh_obj("fork_dial_mtb", bm_dial, collection, parent, mats["accent_blue"], smooth=True))

        # 2. Kashima Bronze Stanchions (signature MTB visual hero!)
        bm_stan = bmesh.new()
        wiper_pts: List[Vector] = []
        for side in (-1.0, 1.0):
            p_top = crown + Vector((0.0, side * leg_y, 0.0)) - steer_up * 0.015
            # Compute lower entry point along steering axis toward front axle
            p_bot = p_top - steer_up * stanchion_len
            wiper_pts.append(p_bot)
            _add_cylinder_between(bm_stan, p_top, p_bot - steer_up * 0.020, stanchion_r, stanchion_r, segs=28)
        objs.append(_create_mesh_obj("part_fork_stanchions", bm_stan, collection, parent, mats["kashima"], smooth=True))

        # 3. Black Lower Legs + Sculpted U-Shaped Fork Arch/Bridge + Dust Wiper Seals
        bm_low = bmesh.new()
        for idx, side in enumerate((-1.0, 1.0)):
            p_wiper = wiper_pts[idx]
            p_axle = front_axle + Vector((0.0, side * axle_y, 0.0))
            # Dust wiper seal collar
            _add_cylinder_between(bm_low, p_wiper + steer_up * 0.012, p_wiper - steer_up * 0.008, 0.0205, 0.0228, segs=24)
            # Thick lower casting smoothly shifting forward to axle offset
            low_pts = [
                p_wiper - steer_up * 0.004,
                p_wiper.lerp(p_axle, 0.35) - steer_fwd * 0.006,
                p_wiper.lerp(p_axle, 0.78) - steer_fwd * 0.003,
                p_axle,
                p_axle - steer_up * 0.016,
            ]
            low_rads = [
                (lower_r_top, lower_r_top),
                (lower_r_top * 0.96, lower_r_top * 0.94),
                (lower_r_bot * 1.06, lower_r_bot * 1.04),
                (lower_r_bot, lower_r_bot),
                (lower_r_bot * 0.80, lower_r_bot * 0.80),
            ]
            _add_swept_tube(bm_low, low_pts, low_rads, radial_segs=26)

        # Sculpted Fork Arch ("горилла") clearing the 2.35" MTB tire by >= 28 mm!
        arch_z_clear = front_axle.z + spec.tire_outer_radius + 0.004
        p_w_l = wiper_pts[1] - steer_up * 0.016 + steer_fwd * 0.012
        p_w_r = wiper_pts[0] - steer_up * 0.016 + steer_fwd * 0.012
        arch_pts = _sample_cubic_bezier(
            p_w_r,
            p_w_r + Vector((0.014, 0.015, 0.036)),
            p_w_l + Vector((0.014, -0.015, 0.036)),
            p_w_l,
            14,
        )
        # Lift middle of arch cleanly to arch_apex z if needed
        for i, pt in enumerate(arch_pts):
            w = math.sin(math.pi * i / (len(arch_pts) - 1))
            if pt.z < arch_z_clear:
                arch_pts[i] = Vector((pt.x, pt.y, pt.z + (arch_z_clear - pt.z) * w + 0.008 * w))
        arch_rads = [(0.0125, 0.0110) for _ in arch_pts]
        _add_swept_tube(bm_low, arch_pts, arch_rads, radial_segs=18)

        objs.append(_create_mesh_obj("part_fork_lowers", bm_low, collection, parent, mats["fork"], smooth=True))
        return objs

    # Rigid Carbon / Aero / City Curved Fork
    bm = bmesh.new()
    leg_clear_y = spec.tire_width * 0.5 + 0.028
    axle_y = 0.052
    aero = spec.aero_tubes

    # Smooth tapered crown seamlessly meeting head tube bottom (with >= 16mm vertical tire clearance)
    _add_cylinder_between(bm, crown - steer_up * 0.004, ht_bot + steer_up * 0.010, 0.0255, 0.0265, segs=28)
    crown_bridge = [
        crown + Vector((0.004, -leg_clear_y * 0.94, 0.002)),
        crown + Vector((0.004, 0.0, 0.008)),
        crown + Vector((0.004, leg_clear_y * 0.94, 0.002)),
    ]
    _add_swept_tube(bm, crown_bridge, [(0.0165, 0.0155), (0.0195, 0.0180), (0.0165, 0.0155)], radial_segs=24)

    for side in (-1.0, 1.0):
        p0 = crown + Vector((0.004, side * (leg_clear_y * 0.88), 0.002))
        if spec.fork_style == "city_curved":
            # Graceful classic curved commuter fork rake
            p1 = crown.lerp(front_axle, 0.24) + Vector((-0.010, side * (leg_clear_y + 0.004), 0.008))
            p2 = crown.lerp(front_axle, 0.72) + Vector((-0.016, side * max(leg_clear_y * 0.96, axle_y), -0.008))
        else:
            # Modern straight/aero carbon fork blades with generous tire clearance
            p1 = crown.lerp(front_axle, 0.22) + Vector((0.002, side * (leg_clear_y + 0.005), 0.010))
            p2 = crown.lerp(front_axle, 0.70) + Vector((0.004, side * max(leg_clear_y * 0.96, axle_y), 0.0))
        p3 = front_axle + Vector((0.0, side * axle_y, 0.0))
        pts = _sample_cubic_bezier(p0, p1, p2, p3, 14)

        rads = []
        for i in range(len(pts)):
            t = i / (len(pts) - 1)
            rn = (0.021 if aero else 0.0175) * (1.0 - t) + (0.0130 if aero else 0.0110) * t
            rb = (0.0088 if aero else 0.0100) * (1.0 - t) + (0.0072 if aero else 0.0078) * t
            rads.append((rn * (1.34 if aero else 1.05), rb))
        _add_swept_tube(bm, pts, rads, radial_segs=28, aero_kamm=aero, up_hint=Vector((1, 0, 0)))

        # Front dropout boss overlapping hub endcap
        _add_cylinder_between(
            bm,
            front_axle + Vector((0.0, side * (axle_y - 0.006), 0.0)),
            front_axle + Vector((0.0, side * (axle_y + 0.006), 0.0)),
            0.0145,
            0.0135,
            segs=18,
        )

    objs.append(_create_mesh_obj("part_fork", bm, collection, parent, mats["fork"], smooth=True))
    return objs


def build_saddle_and_seatpost(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build seatpost, twin-bolt rail clamp, twin steel rails, and anatomical sculpted 3D saddle."""
    objs: List[bpy.types.Object] = []
    bb = _v(kp.bb)
    st_top = _v(kp.seat_tube_top)
    s_clamp = _v(kp.saddle_clamp)
    s_center = _v(kp.saddle_center)
    st_dir = (st_top - bb).normalized()

    # 1. Seatpost + Clamp Head
    bm_post = bmesh.new()
    post_r = 0.0142 if spec.profile != "mtb" else 0.0155
    _add_swept_tube(
        bm_post,
        [st_top - st_dir * 0.025, s_clamp],
        [(post_r, post_r * (1.64 if spec.aero_tubes else 1.0)), (post_r, post_r * (1.64 if spec.aero_tubes else 1.0))],
        radial_segs=24,
        aero_kamm=spec.aero_tubes,
        up_hint=Vector((0.0, 1.0, 0.0)),
    )
    if spec.profile == "mtb":
        # Dropper post collar midway
        mid_drop = st_top.lerp(s_clamp, 0.42)
        _add_cylinder_between(bm_post, mid_drop - st_dir * 0.012, mid_drop + st_dir * 0.012, 0.0182, 0.0175, segs=24)

    # Sculpted twin-bolt saddle rail clamp head
    _add_box_local(
        bm_post,
        s_clamp + Vector((0.002, 0.0, 0.014)),
        Vector((1.0, 0.0, 0.0)),
        Vector((0.0, 1.0, 0.0)),
        Vector((0.0, 0.0, 1.0)),
        0.020,
        0.022,
        0.014,
    )
    objs.append(_create_mesh_obj("seatpost", bm_post, collection, parent, mats["dark_alloy"], smooth=True))

    # 2. Twin Steel Saddle Rails (connect nose underside -> clamp -> rear tail underside!)
    bm_rails = bmesh.new()
    half_len = spec.saddle_len * 0.5
    rail_y = 0.0215  # standard 43mm rail spacing!
    clamp_z = s_clamp.z + 0.014
    for side in (-1.0, 1.0):
        pts = [
            Vector((s_center.x + half_len * 0.72, side * 0.008, s_center.z - 0.004)),
            Vector((s_center.x + half_len * 0.35, side * rail_y, clamp_z)),
            Vector((s_clamp.x, side * rail_y, clamp_z)),
            Vector((s_center.x - half_len * 0.42, side * rail_y, clamp_z + 0.004)),
            Vector((s_center.x - half_len * 0.78, side * (spec.saddle_width * 0.28), s_center.z + 0.002)),
        ]
        rads = [(0.0036, 0.0036) for _ in pts]
        _add_swept_tube(bm_rails, pts, rads, radial_segs=12)
    objs.append(_create_mesh_obj("saddle_rails", bm_rails, collection, parent, mats["steel_satin"], smooth=True))

    # 3. Anatomical Sculpted 3D Saddle Shell (lofted ergonomic profile + SubSurf L2)
    bm_sad = bmesh.new()
    # Normalized stations from tail (u=0) to nose (u=1): (u, width_frac, z_top_offset, thickness)
    stations = [
        (0.00, 0.22, 0.014, 0.012),
        (0.06, 0.72, 0.017, 0.018),
        (0.16, 0.98, 0.016, 0.022),
        (0.28, 1.00, 0.011, 0.023),
        (0.42, 0.78, 0.004, 0.022),
        (0.56, 0.46, 0.001, 0.020),
        (0.72, 0.32, 0.002, 0.018),
        (0.86, 0.27, 0.001, 0.017),
        (0.96, 0.21, -0.003, 0.014),
        (1.00, 0.09, -0.007, 0.008),
    ]
    half_w = spec.saddle_width * 0.5
    thick_scale = 1.65 if spec.profile == "city" else 1.12
    n_cross = 32
    rings: List[List[bmesh.types.BMVert]] = []
    for u, wf, z_off, thick in stations:
        x = s_center.x - half_len + u * spec.saddle_len
        w = half_w * wf
        ring = []
        for s_idx in range(n_cross):
            ang = 2.0 * math.pi * s_idx / n_cross
            # ang=0 -> right edge, pi/2 -> top center, pi -> left edge, 3pi/2 -> bottom
            cy = math.cos(ang)
            cz = math.sin(ang)
            y = w * cy
            # Subtle ergonomic center relief dip on top surface
            relief = -0.0080 * math.exp(-((cy / 0.35) ** 2)) if (cz > 0.2 and 0.15 < u < 0.78) else 0.0
            if cz >= 0.0:
                z = s_center.z + z_off + (thick * thick_scale * 0.55) * (cz ** 0.75) + relief
            else:
                # Curved lower shell skirt
                z = s_center.z + z_off - (thick * thick_scale * 0.45) * ((-cz) ** 0.85)
            ring.append(bm_sad.verts.new(Vector((x, y, z))))
        rings.append(ring)

    for i in range(len(rings) - 1):
        r0 = rings[i]
        r1 = rings[i + 1]
        for s_idx in range(n_cross):
            sn = (s_idx + 1) % n_cross
            bm_sad.faces.new((r0[s_idx], r0[sn], r1[sn], r1[s_idx]))
    bm_sad.faces.new(list(reversed(rings[0])))
    bm_sad.faces.new(rings[-1])

    objs.append(_create_mesh_obj("bike_saddle", bm_sad, collection, parent, mats["saddle"], smooth=True, subsurf_levels=2))
    return objs


def build_cockpit(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build headset spacers, sculpted stem, profile-specific handlebars, grips/tape, and brake levers/STI hoods."""
    objs: List[bpy.types.Object] = []
    ht_top = _v(kp.ht_top)
    steer_up = _v(kp.steer_axis_up)
    stem_base = _v(kp.stem_base)
    stem_clamp = _v(kp.stem_clamp)

    # 1. Headset spacers + Steerer cap + Sculpted Stem
    bm_stem = bmesh.new()
    # Steerer tube & spacer stack
    _add_cylinder_between(bm_stem, ht_top, stem_base + steer_up * 0.022, 0.0172, 0.0170, segs=24)
    # Top cap
    _add_cylinder_between(bm_stem, stem_base + steer_up * 0.020, stem_base + steer_up * 0.026, 0.0185, 0.0160, segs=24)
    # Stem clamp around steerer
    _add_cylinder_between(bm_stem, stem_base - steer_up * 0.018, stem_base + steer_up * 0.020, 0.0215, 0.0215, segs=24)
    # Sculpted stem body
    stem_pts = [stem_base.lerp(stem_clamp, t) for t in (0.0, 0.3, 0.7, 1.0)]
    stem_rads = [(0.0185, 0.0165), (0.0170, 0.0155), (0.0180, 0.0170), (0.0210, 0.0220)]
    _add_swept_tube(bm_stem, stem_pts, stem_rads, radial_segs=22, up_hint=Vector((0.0, 1.0, 0.0)))
    # Handlebar clamp faceplate cylinder
    _add_cylinder_between(
        bm_stem,
        stem_clamp + Vector((0.0, -0.022, 0.0)),
        stem_clamp + Vector((0.0, 0.022, 0.0)),
        0.0215,
        0.0215,
        segs=24,
    )
    objs.append(_create_mesh_obj("cockpit_stem", bm_stem, collection, parent, mats["dark_alloy"], smooth=True))

    # 2. Handlebars + Grips/Bar-Tape + Levers/STI Hoods
    bm_bar = bmesh.new()
    bm_grip = bmesh.new()
    bm_lever = bmesh.new()
    half_w = spec.bar_width * 0.5

    if spec.bar_style in ("flared_drop", "aero_drop"):
        flare_rad = math.radians(spec.bar_flare_deg)
        reach = 0.076 if spec.bar_style == "flared_drop" else 0.082
        drop = 0.122 if spec.bar_style == "flared_drop" else 0.128

        # Central aero/round bar tops
        top_pts = [stem_clamp + Vector((0.0, -half_w * 0.55, 0.0)), stem_clamp, stem_clamp + Vector((0.0, half_w * 0.55, 0.0))]
        top_r = (0.0115, 0.0195) if spec.bar_style == "aero_drop" else (0.0155, 0.0155)
        _add_swept_tube(bm_bar, top_pts, [top_r, (0.0160, 0.0160), top_r], radial_segs=24)

        for side in (-1.0, 1.0):
            # Left/right top-to-hood-to-drop smooth 3D spline (wrapped in bar tape!)
            p_start = stem_clamp + Vector((0.0, side * (half_w * 0.42), 0.0))
            p_corner = stem_clamp + Vector((0.008, side * (half_w * 0.90), 0.0))
            p_hood = stem_clamp + Vector((reach, side * half_w, -0.006))
            p_mid_drop = stem_clamp + Vector((reach + 0.026, side * (half_w + math.sin(flare_rad) * drop * 0.55), -drop * 0.58))
            p_bot_drop = stem_clamp + Vector((reach - 0.018, side * (half_w + math.sin(flare_rad) * drop * 0.95), -drop))
            p_tail = stem_clamp + Vector((reach - 0.104, side * (half_w + math.sin(flare_rad) * drop * 1.10), -drop + 0.006))

            seg1 = _sample_cubic_bezier(
                p_start,
                p_start + Vector((0.0, side * 0.045, 0.0)),
                p_corner + Vector((-0.012, -side * 0.015, 0.0)),
                p_hood,
                10,
            )
            seg2 = _sample_cubic_bezier(
                p_hood,
                p_hood + Vector((0.045, side * math.sin(flare_rad) * 0.025, -0.010)),
                p_mid_drop + Vector((0.032, side * math.sin(flare_rad) * 0.020, -0.046)),
                p_bot_drop,
                12,
            )
            seg3 = _sample_cubic_bezier(
                p_bot_drop,
                p_bot_drop + Vector((-0.028, side * math.sin(flare_rad) * 0.012, -0.004)),
                p_tail + Vector((0.025, 0.0, -0.002)),
                p_tail,
                8,
            )
            full_pts = seg1[:-1] + seg2[:-1] + seg3
            bar_rads = [(0.0142, 0.0142) for _ in full_pts]
            for a, b in zip(full_pts, full_pts[1:]):
                normal = (b - a).normalized()
                _add_cylinder_between(bm_grip, a, a + normal * 0.002, 0.0149, 0.0142, segs=20)
            _add_swept_tube(bm_grip, full_pts, bar_rads, radial_segs=20)

            # Sculpted 3D STI Hood (ergonomic top horn!)
            hood_pts = [
                p_hood + Vector((-0.006, 0.0, 0.002)),
                p_hood + Vector((0.022, side * 0.002, 0.014)),
                p_hood + Vector((0.044, side * 0.004, 0.034)),
                p_hood + Vector((0.048, side * 0.005, 0.053)),
                p_hood + Vector((0.049, side * 0.005, 0.060)),
            ]
            hood_rads = [(0.0165, 0.0155), (0.021, 0.018), (0.021, 0.017), (0.015, 0.014), (0.007, 0.009)]
            _add_swept_tube(bm_grip, hood_pts, hood_rads, radial_segs=18)

            # Curved Brake / Shift Lever Blade hanging below STI hood
            lev_pts = _sample_cubic_bezier(
                p_hood + Vector((0.036, side * 0.004, 0.012)),
                p_hood + Vector((0.084, side * 0.006, -0.028)),
                p_hood + Vector((0.068, side * (0.008 + math.sin(flare_rad) * 0.018), -0.072)),
                p_hood + Vector((0.049, side * (0.012 + math.sin(flare_rad) * 0.028), -0.104)),
                10,
            )
            lev_rads = [(0.0095 * (1.0 - 0.35 * (i / 10.0)), 0.0038) for i in range(len(lev_pts))]
            _add_swept_tube(bm_lever, lev_pts, lev_rads, radial_segs=12)

    elif spec.bar_style == "swept_city":
        # Graceful 22-deg backswept comfort city handlebar + warm cognac leather grips
        rise = 0.049
        sweep = 0.155
        for side in (-1.0, 1.0):
            p0 = stem_clamp
            p1 = stem_clamp + Vector((0.008, side * (half_w * 0.35), rise * 0.55))
            p2 = stem_clamp + Vector((-sweep * 0.38, side * (half_w * 0.68), rise))
            p3 = stem_clamp + Vector((-sweep, side * half_w, rise - 0.004))
            pts = _sample_cubic_bezier(p0, p1, p2, p3, 14)
            # Alloy inner bar (first 55%)
            bar_pts = pts[:9]
            bar_rads = [(0.0158 if i == 0 else 0.0115, 0.0158 if i == 0 else 0.0115) for i in range(len(bar_pts))]
            _add_swept_tube(bm_bar, bar_pts, bar_rads, radial_segs=20)
            # Cognac leather ergonomic grips (outer 45%)
            grip_pts = pts[8:]
            end = grip_pts[-1]
            direction = (end - grip_pts[-2]).normalized()
            _add_cylinder_between(bm_lever, end - direction * 0.005, end + direction * 0.002, 0.017)
            grip_rads = [(0.0160, 0.0160) for _ in grip_pts]
            _add_swept_tube(bm_grip, grip_pts, grip_rads, radial_segs=22)

            # City brake lever clamp + silver curved lever blade
            cl_pt = pts[7]
            _add_cylinder_between(bm_lever, cl_pt + Vector((0.0, -side * 0.012, 0.0)), cl_pt + Vector((0.0, side * 0.012, 0.0)), 0.015, 0.015, segs=14)
            l_pts = [
                cl_pt + Vector((0.011, 0.0, -0.004)),
                cl_pt + Vector((0.036, side * 0.042, -0.012)),
                cl_pt + Vector((0.020, side * 0.088, -0.018)),
            ]
            _add_swept_tube(bm_lever, l_pts, [(0.0055, 0.0038), (0.0050, 0.0034), (0.0042, 0.0030)], radial_segs=10)

    else:
        # Wide 780mm MTB Riser Bar (25mm rise, 7 deg backsweep) + lock-on grips + hydraulic levers
        rise = 0.028
        sweep = 0.048
        for side in (-1.0, 1.0):
            p0 = stem_clamp
            p1 = stem_clamp + Vector((0.002, side * (half_w * 0.25), rise * 0.25))
            p2 = stem_clamp + Vector((-sweep * 0.35, side * (half_w * 0.52), rise))
            p3 = stem_clamp + Vector((-sweep, side * half_w, rise + 0.008))
            pts = _sample_cubic_bezier(p0, p1, p2, p3, 14)
            bar_pts = pts[:10]
            bar_rads = [
                (0.0175 * (1.0 - t) + 0.0115 * t, 0.0175 * (1.0 - t) + 0.0115 * t)
                for t in [i / 9.0 for i in range(10)]
            ]
            _add_swept_tube(bm_bar, bar_pts, bar_rads, radial_segs=20)
            # Lock-on trail grips
            grip_pts = pts[9:]
            end = grip_pts[-1]
            direction = (end - grip_pts[-2]).normalized()
            _add_cylinder_between(bm_lever, end - direction * 0.005, end + direction * 0.002, 0.017)
            _add_swept_tube(bm_grip, grip_pts, [(0.0162, 0.0162) for _ in grip_pts], radial_segs=20)
            # Hydraulic master cylinder + 2-finger brake lever
            cl_pt = pts[8]
            _add_box_local(
                bm_lever,
                cl_pt + Vector((0.022, -side * 0.004, -0.004)),
                Vector((1.0, 0.0, 0.0)),
                Vector((0.0, 1.0, 0.0)),
                Vector((0.0, 0.0, 1.0)),
                0.022,
                0.011,
                0.010,
            )
            l_pts = [
                cl_pt + Vector((0.036, 0.0, -0.006)),
                cl_pt + Vector((0.044, side * 0.036, -0.012)),
                cl_pt + Vector((0.026, side * 0.068, -0.016)),
            ]
            _add_swept_tube(bm_lever, l_pts, [(0.0052, 0.0036), (0.0048, 0.0032), (0.0040, 0.0028)], radial_segs=10)

    bar_mat = mats["steel_satin"] if spec.profile == "city" else mats["dark_alloy"]
    lever_mat = mats["steel_satin"] if spec.profile == "city" else mats["dark_alloy"]
    if len(bm_bar.verts) > 0:
        objs.append(_create_mesh_obj("cockpit_bar", bm_bar, collection, parent, bar_mat, smooth=True))
    else:
        bm_bar.free()
    objs.append(_create_mesh_obj("cockpit_grips", bm_grip, collection, parent, mats["grip"], smooth=True))
    objs.append(_create_mesh_obj("cockpit_levers", bm_lever, collection, parent, lever_mat, smooth=True))
    return objs


def _add_toothed_ring_y(
    bm: bmesh.types.BMesh,
    center: Vector,
    outer_r: float,
    inner_r: float,
    half_thick: float,
    n_teeth: int,
    tooth_h: float = 0.0042,
    mat_index: int = 0,
) -> None:
    """Create a solid 3D toothed gear ring centered on Y axis."""
    steps = n_teeth * 2
    r_root = outer_r - tooth_h
    ring_out_l = []
    ring_out_r = []
    ring_in_l = []
    ring_in_r = []
    for i in range(steps):
        ang = 2.0 * math.pi * i / steps
        r = outer_r if (i % 2 == 0) else r_root
        ct = math.cos(ang)
        st = math.sin(ang)
        ring_out_r.append(bm.verts.new(Vector((center.x + r * ct, center.y - half_thick, center.z + r * st))))
        ring_out_l.append(bm.verts.new(Vector((center.x + r * ct, center.y + half_thick, center.z + r * st))))
        ring_in_r.append(bm.verts.new(Vector((center.x + inner_r * ct, center.y - half_thick, center.z + inner_r * st))))
        ring_in_l.append(bm.verts.new(Vector((center.x + inner_r * ct, center.y + half_thick, center.z + inner_r * st))))

    for i in range(steps):
        inext = (i + 1) % steps
        for quad in (
            (ring_out_r[i], ring_out_r[inext], ring_out_l[inext], ring_out_l[i]),
            (ring_in_l[i], ring_in_l[inext], ring_in_r[inext], ring_in_r[i]),
            (ring_in_r[i], ring_in_r[inext], ring_out_r[inext], ring_out_r[i]),
            (ring_out_l[i], ring_out_l[inext], ring_in_l[inext], ring_in_l[i]),
        ):
            f = bm.faces.new(quad)
            f.material_index = mat_index


def build_drivetrain(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build crankset + pedals, toothed chainring(s), stepped multi-cog cassette, rear derailleur, and linked roller chain."""
    objs: List[bpy.types.Object] = []
    bb = _v(kp.bb)
    rear_axle = _v(kp.rear_axle)
    chain_y = kp.chain_drive_y

    # 1. Crankset & Pedals
    bm_crank = bmesh.new()
    # BB spindle connecting left and right cranks cleanly through BB shell
    crank_y_d = chain_y - 0.016
    crank_y_nd = -crank_y_d
    _add_cylinder_between(
        bm_crank,
        bb + Vector((0.0, crank_y_d - 0.008, 0.0)),
        bb + Vector((0.0, crank_y_nd + 0.008, 0.0)),
        0.014,
        0.014,
        segs=20,
    )

    # Classic showroom crank angle: drive arm slightly forward-down (-8 deg), non-drive opposite (+172 deg)
    crank_ang = math.radians(-27.0)
    x, y, z = Vector((1, 0, 0)), Vector((0, 1, 0)), Vector((0, 0, 1))
    for is_drive in (True, False):
        ang = crank_ang if is_drive else (crank_ang + math.pi)
        cy = crank_y_d if is_drive else crank_y_nd
        c_dir = Vector((math.cos(ang), 0.0, math.sin(ang)))
        p0 = bb + Vector((0.0, cy, 0.0))
        p1 = p0 + c_dir * spec.crank_len
        # Sculpted tapered crank arm
        arm_pts = [p0.lerp(p1, t) for t in (0.0, 0.25, 0.75, 1.0)]
        arm_rads = [(0.009, 0.021), (0.008, 0.018), (0.007, 0.014), (0.008, 0.014)]
        _add_swept_tube(bm_crank, arm_pts, arm_rads, radial_segs=16, up_hint=Vector((0.0, 1.0, 0.0)))

        # Pedal spindle + 3D pedal platform
        side_out = -1.0 if is_drive else 1.0
        ped_in = p1 + Vector((0.0, side_out * 0.006, 0.0))
        ped_out = p1 + Vector((0.0, side_out * 0.088, 0.0))
        _add_cylinder_between(bm_crank, ped_in, ped_out, 0.0052, 0.0046, segs=12)
        ped_c = p1 + Vector((0.0, side_out * 0.056, 0.0))
        if spec.pedal_style == "clipless":
            _add_swept_tube(bm_crank, [ped_c + x * dx for dx in (-0.038, -0.018, 0, 0.032)],
                            [(0.007, 0.019), (0.010, 0.025), (0.007, 0.030), (0.004, 0.016)])
            for dx in (-0.026, 0.024):
                _add_box_local(bm_crank, ped_c + x * dx + z * 0.007, x, y, z, 0.006, 0.016, 0.006, 1)
        else:
            width = 0.045 if spec.pedal_style == "mtb_flat" else 0.037
            for sign in (-1, 1):
                _add_box_local(bm_crank, ped_c + x * (sign * 0.046), x, y, z, 0.006, width, 0.009)
                _add_box_local(bm_crank, ped_c + y * (sign * width), x, y, z, 0.050, 0.005, 0.008)
                for pin in (-1, 0, 1):
                    pos = ped_c + x * (sign * 0.046) + y * width * pin
                    _add_cylinder_between(bm_crank, pos - z * 0.012, pos + z * 0.012, 0.002, segs=8, mat_index=1)

    # 4-Arm sculpted chainring spider on drive side
    cr_center = bb + Vector((0.0, chain_y, 0.0))
    for k in range(4):
        sa = crank_ang + 0.65 + k * (math.pi * 0.5)
        s_dir = Vector((math.cos(sa), 0.0, math.sin(sa)))
        _add_swept_tube(
            bm_crank,
            [bb + Vector((0.0, crank_y_d + 0.005, 0.0)), cr_center + s_dir * (spec.chainring_outer_radius * 0.80)],
            [(0.007, 0.022), (0.005, 0.011)],
            radial_segs=10,
            up_hint=Vector((0.0, 1.0, 0.0)),
        )
        bolt = cr_center + s_dir * (spec.chainring_outer_radius * 0.78)
        _add_cylinder_between(bm_crank, bolt - y * 0.007, bolt + y * 0.004, 0.0045, mat_index=1)
        if spec.chainring_count == 2:
            boss = cr_center + s_dir * (spec.chainring_inner_radius * 0.84)
            _add_cylinder_between(bm_crank, boss - y * 0.006, boss + y * 0.009, 0.006)
    objs.append(_create_mesh_obj("drivetrain_crankset", bm_crank, collection, parent,
                                 [mats["dark_alloy"], mats["steel_satin"]], bevel_width=0.001))

    # 2. Toothed Chainring(s) (1x or 2x on Road!)
    bm_ring = bmesh.new()
    n_teeth_out = max(32, int(round(spec.chainring_outer_radius * 490)))
    _add_toothed_ring_y(
        bm_ring,
        cr_center,
        spec.chainring_outer_radius,
        spec.chainring_outer_radius * 0.76,
        0.0022,
        n_teeth_out,
        tooth_h=0.0040,
    )
    if spec.chainring_count == 2 and spec.chainring_inner_radius > 0.0:
        inner_c = bb + Vector((0.0, chain_y + 0.0075, 0.0))
        n_teeth_in = max(28, int(round(spec.chainring_inner_radius * 490)))
        _add_toothed_ring_y(
            bm_ring,
            inner_c,
            spec.chainring_inner_radius,
            spec.chainring_inner_radius * 0.72,
            0.0020,
            n_teeth_in,
            tooth_h=0.0038,
        )
    ring_mat = mats["dark_alloy"]
    objs.append(_create_mesh_obj("drivetrain_chainring", bm_ring, collection, parent, ring_mat, smooth=False, bevel_width=0.0005))

    # 3. Stepped Multi-Cog Cassette (`part_cassette`)
    bm_cas = bmesh.new()
    cas_y_in = cassette_cog(spec, 0)[1]
    cas_y_out = cassette_cog(spec, spec.cassette_cogs - 1)[1]
    for i in range(spec.cassette_cogs):
        r_cog, y_cog = cassette_cog(spec, i)
        center = Vector((rear_axle.x, y_cog, rear_axle.z))
        inner = max(0.015, r_cog - 0.009)
        _add_toothed_ring_y(bm_cas, center, r_cog, inner, 0.0011, max(11, round(r_cog * 490)),
                            tooth_h=0.0032, mat_index=int(i % 3 == 0))
        if inner > 0.017:
            for j in range(6):
                a = j * math.tau / 6
                start = center + Vector((0.016 * math.cos(a), 0, 0.016 * math.sin(a)))
                tip = center + Vector(((inner + 0.002) * math.cos(a + 0.28), 0, (inner + 0.002) * math.sin(a + 0.28)))
                _add_swept_tube(bm_cas, [start, tip], [(0.0011, 0.006), (0.0011, 0.004)],
                                up_hint=Vector((0, 1, 0)), radial_segs=8, mat_index=1)

    # Freehub spacer core & lockring
    _add_cylinder_between(
        bm_cas,
        Vector((rear_axle.x, cas_y_in, rear_axle.z)),
        Vector((rear_axle.x, cas_y_out - 0.004, rear_axle.z)),
        0.0185,
        0.0170,
        segs=20,
        mat_index=0,
    )
    cas_mats = [mats["steel_satin"], mats["dark_alloy"]]
    objs.append(_create_mesh_obj("part_cassette", bm_cas, collection, parent, cas_mats, smooth=False))

    # 4. Rear Derailleur + Two Jockey Wheels (anchored cleanly to drive-side rear dropout hanger!)
    bm_rd = bmesh.new()
    hanger_bot = rear_axle + Vector((0.006, -0.071, -0.032))
    loop, _, guide, tension = chain_path(spec, kp)
    upper_pulley, lower_pulley = _v(guide), _v(tension)

    # B-knuckle + Parallelogram body from hanger to upper pulley
    _add_swept_tube(
        bm_rd,
        [hanger_bot, hanger_bot.lerp(upper_pulley, 0.55) + Vector((0.008, -0.008, 0.0)), upper_pulley + Vector((0.0, -0.008, 0.0))],
        [(0.010, 0.008), (0.011, 0.009), (0.009, 0.008)],
        radial_segs=14,
    )
    # Outer & inner derailleur cage plates linking upper and lower jockey wheels
    for y_off in (-0.007, 0.007):
        _add_swept_tube(
            bm_rd,
            [upper_pulley + Vector((0.0, y_off, 0.0)), lower_pulley + Vector((0.0, y_off, 0.0))],
            [(0.011, 0.0025), (0.010, 0.0025)],
            radial_segs=10,
        )
    # Two toothed jockey pulleys + solid pivot axle pins connecting outer & inner cage plates
    r_pulley_u = 0.020
    r_pulley_l = 0.022
    _add_toothed_ring_y(bm_rd, upper_pulley, r_pulley_u, 0.004, 0.0025, 11, tooth_h=0.0028)
    _add_toothed_ring_y(bm_rd, lower_pulley, r_pulley_l, 0.004, 0.0025, 13, tooth_h=0.0028)
    for pulley_c in (upper_pulley, lower_pulley):
        _add_cylinder_between(
            bm_rd,
            pulley_c + Vector((0.0, -0.0095, 0.0)),
            pulley_c + Vector((0.0, 0.0095, 0.0)),
            0.0052,
            0.0052,
            segs=12,
        )
    objs.append(_create_mesh_obj("drivetrain_derailleur", bm_rd, collection, parent, mats["dark_alloy"], smooth=True))

    chain_pts = [_v(point) for point in loop]
    seg_lens = []
    total_len = 0.0
    n_c = len(chain_pts)
    for i in range(n_c):
        d = (chain_pts[(i + 1) % n_c] - chain_pts[i]).length
        seg_lens.append(d)
        total_len += d

    pitch = 0.0127
    n_links = 2 * round(total_len / (2 * pitch))
    actual_pitch = total_len / n_links

    def _sample_loop(dist: float) -> Tuple[Vector, Vector]:
        d_rem = dist % total_len
        for idx in range(n_c):
            sl = seg_lens[idx]
            if d_rem <= sl or idx == n_c - 1:
                t = d_rem / max(1e-7, sl)
                p_a = chain_pts[idx]
                p_b = chain_pts[(idx + 1) % n_c]
                return p_a.lerp(p_b, t), (p_b - p_a).normalized()
            d_rem -= sl
        return chain_pts[0], Vector((1.0, 0.0, 0.0))

    bm_chain = bmesh.new()
    y_axis = Vector((0.0, 1.0, 0.0))
    for i in range(n_links):
        p_pin, _ = _sample_loop(i * actual_pitch)
        next_pin, _ = _sample_loop((i + 1) * actual_pitch)
        p_mid = p_pin.lerp(next_pin, 0.5)
        tang = (next_pin - p_pin).normalized()
        norm = tang.cross(y_axis).normalized()
        is_outer = (i % 2 == 0)
        plate_y_off = 0.0030 if is_outer else 0.0020
        plate_h = 0.0040 if is_outer else 0.0033
        # Two side link plates
        for sgn in (-1.0, 1.0):
            _add_box_local(
                bm_chain,
                p_mid + y_axis * (sgn * plate_y_off),
                tang,
                y_axis,
                norm,
                actual_pitch * 0.54,
                0.00075,
                plate_h,
            )
        # Steel cylindrical roller pin at link joint
        _add_cylinder_between(
            bm_chain,
            p_pin - y_axis * 0.0032,
            p_pin + y_axis * 0.0032,
            0.0026,
            0.0026,
            segs=8,
        )

    objs.append(_create_mesh_obj("part_chain", bm_chain, collection, parent, mats["chain_steel"], smooth=True))
    return objs


def _vented_track(bm: bmesh.types.BMesh, center: Vector, radius: float) -> None:
    # Shared webs close the steel track between through-slots without boolean cutters.
    rows = []
    for i in range(120):
        angle = math.tau * i / 120
        radial = Vector((math.cos(angle), 0, math.sin(angle)))
        rows.append([[bm.verts.new(center + radial * (radius - inset) + Vector((0, y, 0)))
                      for y in (-0.001, 0.001)] for inset in (0, 0.004, 0.010, 0.015)])
    for i, start in enumerate(rows):
        end = rows[(i + 1) % len(rows)]
        for band in range(3):
            if band == 1 and i % 4 < 2:
                continue
            for face in (0, 1):
                bm.faces.new((start[band][face], end[band][face], end[band + 1][face], start[band + 1][face]))
        for line in ((0, 1, 2, 3) if i % 4 < 2 else (0, 3)):
            bm.faces.new((*start[line], *reversed(end[line])))
        if i % 2 == 0:
            bm.faces.new((*start[1], *reversed(start[2])))


def build_disc_brakes(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build ventilated disc rotors (160mm/180mm) with 6-arm spider + twin-piston calipers on non-drive side."""
    objs: List[bpy.types.Object] = []
    ry = kp.rotor_nondrive_y

    for side_tag, axle_p, rotor_r, cal_p, mount_target in (
        ("front", _v(kp.front_axle), spec.front_rotor_radius, _v(kp.front_caliper), _v(kp.front_axle) + Vector((-0.020, ry + 0.010, 0.055))),
        ("rear", _v(kp.rear_axle), spec.rear_rotor_radius, _v(kp.rear_caliper), _v(kp.rear_axle) + Vector((0.055, ry + 0.020, 0.005))),
    ):
        # 1. Ventilated stainless rotor + dark anodized 6-arm centerlock spider
        bm_rot = bmesh.new()
        rc = Vector((axle_p.x, ry, axle_p.z))
        # Outer stainless braking ring (with slight wavy outer margin)
        _vented_track(bm_rot, rc, rotor_r)
        # Dark anodized centerlock hub carrier + 6 sculpted spider arms
        _add_cylinder_between(
            bm_rot,
            rc + Vector((0.0, -0.014, 0.0)),
            rc + Vector((0.0, 0.004, 0.0)),
            0.024,
            0.024,
            segs=24,
            mat_index=1,
        )
        for k in range(6):
            a0 = 2.0 * math.pi * k / 6.0
            a1 = a0 + 0.34  # swept braking-torque spider arms!
            p0 = rc + Vector((0.020 * math.cos(a0), 0.0, 0.020 * math.sin(a0)))
            p1 = rc + Vector(((rotor_r - 0.011) * math.cos(a1), 0.0, (rotor_r - 0.011) * math.sin(a1)))
            _add_swept_tube(bm_rot, [p0, p1], [(0.0018, 0.0062), (0.0016, 0.0045)], radial_segs=8, up_hint=Vector((0, 1, 0)), mat_index=1)

        objs.append(
            _create_mesh_obj(
                f"part_brakes_rotor_{side_tag}",
                bm_rot,
                collection,
                parent,
                [mats["rotor_steel"], mats["dark_alloy"]],
                smooth=False,
            )
        )

        # 2. Twin-piston Brake Caliper straddling rotor + solid mount bracket to fork/stay
        bm_cal = bmesh.new()
        radial = (cal_p - rc)
        radial.y = 0.0
        radial.normalize()
        tang = Vector((-radial.z, 0.0, radial.x))
        y_ax = Vector((0.0, 1.0, 0.0))

        # Main twin-piston caliper body
        _add_box_local(bm_cal, cal_p, tang, y_ax, radial, 0.024, 0.016, 0.014)
        # Piston caps on outer & inner caliper faces
        _add_cylinder_between(bm_cal, cal_p - y_ax * 0.018, cal_p + y_ax * 0.018, 0.0105, 0.0105, segs=16)
        # Solid mounting adapter strut connecting caliper cleanly to fork leg / chainstay
        _add_swept_tube(bm_cal, [cal_p + y_ax * 0.008, mount_target], [(0.009, 0.008), (0.008, 0.007)], radial_segs=10)
        objs.append(
            _create_mesh_obj(
                f"part_brakes_caliper_{side_tag}",
                bm_cal,
                collection,
                parent,
                mats["dark_alloy"],
                smooth=True,
                bevel_width=0.002,
            )
        )

    return objs


def build_city_accessories(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    mats: Dict[str, bpy.types.Material],
) -> List[bpy.types.Object]:
    """Build minimalist color-matched fenders, chain guard, compact rear rack, and front LED lamp for City bike."""
    if not (spec.has_fenders or spec.has_chain_guard or spec.has_rear_rack or spec.has_front_lamp):
        return []

    objs: List[bpy.types.Object] = []
    front_axle = _v(kp.front_axle)
    rear_axle = _v(kp.rear_axle)
    bb = _v(kp.bb)
    crown = _v(kp.fork_crown)
    ss_junc = _v(kp.seatstay_junction)

    r_fender = spec.tire_outer_radius + 0.018  # Clean >=11mm clearance above city tire across full arc!
    fender_half_w = spec.tire_width * 0.68

    def _add_fender_arc(bm: bmesh.types.BMesh, center: Vector, a_start: float, a_end: float, steps: int = 44) -> None:
        # Curved U-section mudguard shell
        prof_n = 11
        rings = []
        for i in range(steps + 1):
            ang = a_start + (a_end - a_start) * (i / steps)
            rad = Vector((math.cos(ang), 0.0, math.sin(ang)))
            lat = Vector((0.0, 1.0, 0.0))
            ring_out = []
            ring_in = []
            for j in range(prof_n):
                u = -1.0 + 2.0 * j / (prof_n - 1)  # -1..+1 across width
                y_off = u * fender_half_w
                r_off = r_fender - 0.007 * (u * u)
                ring_out.append(bm.verts.new(center + rad * (r_off + 0.0018) + lat * y_off))
                ring_in.append(bm.verts.new(center + rad * r_off + lat * y_off))
            rings.append((ring_out, ring_in))

        for i in range(steps):
            o0, i0 = rings[i]
            o1, i1 = rings[i + 1]
            for j in range(prof_n - 1):
                bm.faces.new((o0[j], o0[j + 1], o1[j + 1], o1[j]))
                bm.faces.new((i0[j + 1], i0[j], i1[j], i1[j + 1]))
            # Side edges
            bm.faces.new((i0[0], o0[0], o1[0], i1[0]))
            bm.faces.new((o0[-1], i0[-1], i1[-1], o1[-1]))

    # 1. Color-matched Minimalist Fenders + Stainless Stays
    if spec.has_fenders:
        bm_fend = bmesh.new()
        # Front fender: from lower-rear behind fork (215 deg) over top to sleek front tip (48 deg)
        _add_fender_arc(bm_fend, front_axle, math.radians(48.0), math.radians(215.0), steps=46)
        # Rear fender: from near BB (-25 deg) up over top to rear tail (+188 deg)
        _add_fender_arc(bm_fend, rear_axle, math.radians(-18.0), math.radians(188.0), steps=56)
        objs.append(_create_mesh_obj("city_fenders", bm_fend, collection, parent, mats["frame"], smooth=True))

        # Slim polished stainless fender stays bolted cleanly to axles
        bm_stays = bmesh.new()
        for center, stay_angles, axle_y in (
            (front_axle, (math.radians(185.0),), 0.052),
            (rear_axle, (math.radians(160.0),), 0.068),
        ):
            for ang in stay_angles:
                for side in (-1.0, 1.0):
                    p_ax = center + Vector((0.0, side * axle_y, -0.004))
                    p_fend = center + Vector((r_fender * math.cos(ang), side * (fender_half_w * 0.92), r_fender * math.sin(ang)))
                    _add_cylinder_between(bm_stays, p_ax, p_fend, 0.0024, 0.0024, segs=8)
        objs.append(_create_mesh_obj("city_fender_stays", bm_stays, collection, parent, mats["steel_satin"], smooth=True))

    # 2. Sleek Minimalist Aluminum Chain Guard (covering front chainring + upper chain)
    if spec.has_chain_guard:
        bm_cg = bmesh.new()
        cy = kp.chain_drive_y - 0.006
        r_cg = spec.chainring_outer_radius + 0.011
        # Smooth curved outer ribbon hugging top of chainring and upper chain run
        cg_pts = []
        for k in range(12):
            a = math.radians(-20.0 + 115.0 * (k / 11.0))
            cg_pts.append(Vector((bb.x + r_cg * math.cos(a), cy, bb.z + r_cg * math.sin(a))))
        cg_pts.append(Vector((rear_axle.x + 0.12, cy + 0.004, rear_axle.z + 0.058)))
        _add_swept_tube(bm_cg, cg_pts, [(0.0085, 0.0045) for _ in cg_pts], radial_segs=12)
        seat_mount = bb.lerp(_v(kp.seat_tube_top), 0.23)
        guard_mount = cg_pts[-2].lerp(cg_pts[-1], 0.075)
        _add_cylinder_between(bm_cg, seat_mount, guard_mount, 0.007, 0.005, segs=14)
        objs.append(_create_mesh_obj("city_chain_guard", bm_cg, collection, parent, mats["frame"], smooth=True))

    # 3. Minimalist Rear Alloy Rack (tubular rails + stays to dropouts & seatstays)
    if spec.has_rear_rack:
        bm_rack = bmesh.new()
        rack_z = rear_axle.z + r_fender + 0.028
        rack_x_rear = rear_axle.x - 0.22
        rack_x_front = rear_axle.x + 0.14
        rack_hw = 0.062
        tube_r = 0.0052

        # Perimeter top loop
        loop_pts = [
            Vector((rack_x_front, -rack_hw, rack_z)),
            Vector((rack_x_rear, -rack_hw, rack_z)),
            Vector((rack_x_rear - 0.018, 0.0, rack_z)),
            Vector((rack_x_rear, rack_hw, rack_z)),
            Vector((rack_x_front, rack_hw, rack_z)),
            Vector((rack_x_front, -rack_hw, rack_z)),
        ]
        _add_swept_tube(bm_rack, loop_pts, [(tube_r, tube_r) for _ in loop_pts], radial_segs=12)
        # Cross slats
        for x_slat in (rack_x_rear + 0.05, rear_axle.x - 0.04, rack_x_front - 0.05):
            _add_cylinder_between(bm_rack, Vector((x_slat, -rack_hw, rack_z)), Vector((x_slat, rack_hw, rack_z)), 0.0038, 0.0038, segs=10)

        for side in (-1.0, 1.0):
            # Vertical-angled support legs to rear dropout
            p_drop = rear_axle + Vector((0.004, side * 0.070, 0.008))
            _add_cylinder_between(bm_rack, p_drop, Vector((rack_x_rear + 0.05, side * rack_hw, rack_z)), tube_r, tube_r, segs=12)
            _add_cylinder_between(bm_rack, p_drop, Vector((rack_x_front - 0.04, side * rack_hw, rack_z)), tube_r * 0.9, tube_r * 0.9, segs=12)
            # Forward tie struts bolted cleanly to upper seatstay
            p_ss = ss_junc.lerp(rear_axle, 0.34) + Vector((0.0, side * 0.045, 0.0))
            _add_cylinder_between(bm_rack, Vector((rack_x_front, side * rack_hw, rack_z)), p_ss, 0.0040, 0.0040, segs=10)

        objs.append(_create_mesh_obj("city_rear_rack", bm_rack, collection, parent, mats["dark_alloy"], smooth=True))

    # 4. Compact Front LED Lamp mounted on fork crown
        tail = Vector((rack_x_rear - 0.012, 0, rack_z - 0.010))
        bm_tail = bmesh.new()
        x, y, z = Vector((1, 0, 0)), Vector((0, 1, 0)), Vector((0, 0, 1))
        _add_box_local(bm_tail, tail, x, y, z, 0.012, 0.046, 0.012)
        _add_box_local(bm_tail, tail - x * 0.012, x, y, z, 0.005, 0.041, 0.008, 1)
        objs.append(_create_mesh_obj("city_tail_lamp", bm_tail, collection, parent,
                                     [mats["dark_alloy"], mats["tail_lens"]], bevel_width=0.003))

    if spec.has_front_lamp:
        bm_lamp = bmesh.new()
        lamp_c = crown + Vector((0.056, 0.0, 0.024))
        # Forged L-bracket from fork crown to lamp body
        _add_swept_tube(
            bm_lamp,
            [crown + Vector((0.012, 0.0, 0.0)), crown + Vector((0.036, 0.0, 0.004)), lamp_c],
            [(0.0045, 0.006), (0.0042, 0.005), (0.0045, 0.005)],
            radial_segs=10,
            mat_index=0,
        )
        # Sleek cylindrical housing
        _add_cylinder_between(bm_lamp, lamp_c - Vector((0.024, 0.0, 0.0)), lamp_c + Vector((0.022, 0.0, 0.0)), 0.020, 0.022, segs=24, mat_index=0)
        # Glowing glass lens face
        _add_cylinder_between(bm_lamp, lamp_c + Vector((0.021, 0.0, 0.0)), lamp_c + Vector((0.025, 0.0, 0.0)), 0.0165, 0.0155, segs=24, mat_index=1)
        objs.append(_create_mesh_obj("city_front_lamp", bm_lamp, collection, parent, [mats["dark_alloy"], mats["lamp_lens"]], smooth=True))

    return objs


def build_complete_bike(
    spec: BikeSpec,
    kp: BikeKeypoints,
    collection: bpy.types.Collection,
    mats: Dict[str, bpy.types.Material],
) -> Tuple[bpy.types.Object, List[bpy.types.Object]]:
    """Assemble a complete studio-grade bicycle under a single root Empty at world origin."""
    root = bpy.data.objects.new(f"BikeRoot_{spec.profile}", None)
    collection.objects.link(root)
    root.location = (0.0, 0.0, 0.0)

    all_objs: List[bpy.types.Object] = []
    all_objs.extend(build_wheel(spec, kp.front_axle, is_front=True, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_wheel(spec, kp.rear_axle, is_front=False, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_frame(spec, kp, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_fork(spec, kp, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_saddle_and_seatpost(spec, kp, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_cockpit(spec, kp, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_drivetrain(spec, kp, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_disc_brakes(spec, kp, collection=collection, parent=root, mats=mats))
    all_objs.extend(build_city_accessories(spec, kp, collection=collection, parent=root, mats=mats))
    return root, all_objs
