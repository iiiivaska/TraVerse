"""Cycles Metal studio scene, PBR materials, six-light rim rig, Shadow Catcher, and 65mm camera."""

from __future__ import annotations

import math
from typing import Dict, Iterable, Tuple

import bmesh
import bpy
from mathutils import Vector

from bike_geometry import BikeSpec


def hex_to_linear_rgba(hex_str: str, alpha: float = 1.0) -> Tuple[float, float, float, float]:
    s = hex_str.strip().lstrip("#")
    r = int(s[0:2], 16) / 255.0
    g = int(s[2:4], 16) / 255.0
    b = int(s[4:6], 16) / 255.0

    def _srgb_to_lin(c: float) -> float:
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

    return (_srgb_to_lin(r), _srgb_to_lin(g), _srgb_to_lin(b), alpha)


def _set_input(node: bpy.types.Node, names: Iterable[str], value) -> None:
    for n in names:
        if n in node.inputs:
            node.inputs[n].default_value = value
            return


def _make_pbr_material(
    name: str,
    hex_color: str,
    metallic: float = 0.0,
    roughness: float = 0.5,
    coat_weight: float = 0.0,
    coat_roughness: float = 0.15,
    specular_ior: float = 0.5,
    bump_scale: float = 0.0,
    bump_strength: float = 0.0,
    emission_hex: str | None = None,
    emission_strength: float = 0.0,
) -> bpy.types.Material:
    mat = bpy.data.materials.new(name=name)
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputMaterial")
    out.location = (420, 0)

    bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
    bsdf.location = (120, 0)
    _set_input(bsdf, ("Base Color",), hex_to_linear_rgba(hex_color))
    _set_input(bsdf, ("Metallic",), metallic)
    _set_input(bsdf, ("Roughness",), roughness)
    _set_input(bsdf, ("Coat Weight", "Clearcoat"), coat_weight)
    _set_input(bsdf, ("Coat Roughness", "Clearcoat Roughness"), coat_roughness)
    _set_input(bsdf, ("Specular IOR Level", "Specular"), specular_ior)

    if emission_hex is not None and emission_strength > 0.0:
        _set_input(bsdf, ("Emission Color", "Emission"), hex_to_linear_rgba(emission_hex))
        _set_input(bsdf, ("Emission Strength",), emission_strength)

    if bump_scale > 0.0 and bump_strength > 0.0:
        tex_coord = nt.nodes.new("ShaderNodeTexCoord")
        tex_coord.location = (-560, -180)
        noise = nt.nodes.new("ShaderNodeTexNoise")
        noise.location = (-360, -180)
        noise.inputs["Scale"].default_value = bump_scale
        noise.inputs["Detail"].default_value = 6.0
        noise.inputs["Roughness"].default_value = 0.65

        bump = nt.nodes.new("ShaderNodeBump")
        bump.location = (-120, -180)
        bump.inputs["Strength"].default_value = bump_strength
        bump.inputs["Distance"].default_value = 0.0015

        nt.links.new(tex_coord.outputs["Object"], noise.inputs["Vector"])
        nt.links.new(noise.outputs["Fac"], bump.inputs["Height"])
        nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])

    nt.links.new(bsdf.outputs["BSDF"], out.inputs["Surface"])
    return mat


def create_bike_materials(spec: BikeSpec) -> Dict[str, bpy.types.Material]:
    """Create calibrated PBR materials per bike profile (light & obsidian-dark compatible)."""
    fin = spec.finish
    p = spec.profile
    mats: Dict[str, bpy.types.Material] = {}

    mats["frame"] = _make_pbr_material(
        f"Mat_{p}_Frame",
        fin.frame_hex,
        metallic=fin.frame_metallic,
        roughness=fin.frame_roughness,
        coat_weight=fin.frame_clearcoat,
        coat_roughness=0.14,
        specular_ior=0.58,
    )
    mats["fork"] = _make_pbr_material(
        f"Mat_{p}_Fork",
        fin.fork_hex,
        metallic=fin.fork_metallic,
        roughness=fin.fork_roughness,
        coat_weight=fin.frame_clearcoat * 0.8,
        coat_roughness=0.16,
        specular_ior=0.56,
    )
    mats["rim"] = _make_pbr_material(
        f"Mat_{p}_Rim",
        fin.rim_hex,
        metallic=fin.rim_metallic,
        roughness=fin.rim_roughness,
        coat_weight=0.22 if p == "road" else 0.08,
        coat_roughness=0.18,
        specular_ior=0.60,
    )
    # Tire rubber: deep vulcanized graphite-charcoal that catches crisp studio rim edges on Obsidian!
    mats["tire_rubber"] = _make_pbr_material(
        f"Mat_{p}_TireRubber",
        "#15181E",
        metallic=0.0,
        roughness=0.76,
        specular_ior=0.42,
        bump_scale=420.0,
        bump_strength=0.08,
    )
    if fin.tire_sidewall_hex:
        mats["tire_sidewall"] = _make_pbr_material(
            f"Mat_{p}_TireSidewall",
            fin.tire_sidewall_hex,
            metallic=0.0,
            roughness=0.74,
            specular_ior=0.38,
            bump_scale=280.0,
            bump_strength=0.06,
        )
    mats["saddle"] = _make_pbr_material(
        f"Mat_{p}_Saddle",
        fin.saddle_hex,
        metallic=0.0,
        roughness=fin.saddle_roughness,
        specular_ior=0.42,
        bump_scale=320.0,
        bump_strength=0.06,
    )
    mats["grip"] = _make_pbr_material(
        f"Mat_{p}_Grip",
        fin.grip_hex,
        metallic=0.0,
        roughness=fin.grip_roughness,
        specular_ior=0.38,
        bump_scale=260.0,
        bump_strength=0.12,
    )
    # Dark satin anodized alloy (stems, hubs, crank arms, calipers, derailleur)
    mats["dark_alloy"] = _make_pbr_material(
        f"Mat_{p}_DarkAlloy",
        "#20242C",
        metallic=0.66,
        roughness=0.30,
        coat_weight=0.10,
        specular_ior=0.62,
    )
    # Dark-satin steel spokes that glint cleanly in studio lights without washing out
    mats["spokes"] = _make_pbr_material(
        f"Mat_{p}_Spokes",
        "#3A424E",
        metallic=0.86,
        roughness=0.26,
        specular_ior=0.65,
    )
    # Satin stainless steel (cassette, saddle rails, city bars, fender stays, valves)
    mats["steel_satin"] = _make_pbr_material(
        f"Mat_{p}_SteelSatin",
        "#C4CCD6",
        metallic=0.90,
        roughness=0.24,
        specular_ior=0.70,
    )
    # Bright brushed stainless rotor
    mats["rotor_steel"] = _make_pbr_material(
        f"Mat_{p}_RotorSteel",
        "#CFD6DF",
        metallic=0.92,
        roughness=0.20,
        specular_ior=0.72,
        bump_scale=650.0,
        bump_strength=0.025,
    )
    # Nickel-steel roller chain (high glint contrast!)
    mats["chain_steel"] = _make_pbr_material(
        f"Mat_{p}_ChainSteel",
        "#B8C1CC",
        metallic=0.88,
        roughness=0.25,
        specular_ior=0.68,
    )
    # Kashima Bronze anodized fork stanchions (MTB hero detail!)
    mats["kashima"] = _make_pbr_material(
        f"Mat_{p}_Kashima",
        fin.stanchion_hex or "#BA8A42",
        metallic=0.88,
        roughness=0.16,
        coat_weight=0.28,
        coat_roughness=0.08,
        specular_ior=0.78,
    )
    # Anodized cobalt compression dial on MTB fork crown
    mats["accent_blue"] = _make_pbr_material(
        f"Mat_{p}_AccentBlue",
        "#2E6AE6",
        metallic=0.82,
        roughness=0.22,
    )
    # City front LED lamp glass lens
    mats["lamp_lens"] = _make_pbr_material(
        f"Mat_{p}_LampLens",
        "#FFF8E8",
        metallic=0.0,
        roughness=0.08,
        coat_weight=0.8,
        emission_hex="#FFF2D6",
        emission_strength=1.4,
    )
    mats["reflector"] = _make_pbr_material(f"Mat_{p}_Reflector", "#CBD1C8", metallic=0.45, roughness=0.32)
    mats["tail_lens"] = _make_pbr_material(
        f"Mat_{p}_TailLens", "#990510", roughness=0.18, coat_weight=0.6,
        emission_hex="#FF0710", emission_strength=1.2,
    )
    return mats


def reset_scene() -> bpy.types.Scene:
    """Clear all objects/data blocks and start with a clean scene."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    return scene


def configure_cycles_metal(
    scene: bpy.types.Scene,
    width: int = 800,
    height: int = 480,
    samples: int = 128,
    file_format: str = "PNG",
    quality: int = 84,
) -> None:
    """Configure Blender 5.2 Cycles Metal GPU, AgX, OpenImageDenoise, and transparent film."""
    scene.render.engine = "CYCLES"
    prefs = bpy.context.preferences.addons["cycles"].preferences
    prefs.compute_device_type = "METAL"
    # Asynchronous shader specialization can switch the tire BSDF mid-turn on Metal.
    prefs.kernel_optimization_level = "OFF"
    prefs.get_devices()
    has_gpu = False
    for dev in prefs.devices:
        if dev.type == "METAL":
            dev.use = True
            has_gpu = True
        else:
            dev.use = False
    if not has_gpu:
        raise RuntimeError("The studio renderer requires a Cycles Metal device")
    print("[Cycles] METAL:", ", ".join(d.name for d in prefs.devices if d.use))
    scene.cycles.device = "GPU"
    scene.cycles.seed = 59
    scene.cycles.use_animated_seed = False
    scene.render.dither_intensity = 0.0
    scene.render.use_persistent_data = True
    scene.cycles.samples = samples
    scene.cycles.use_adaptive_sampling = samples > 32
    scene.cycles.adaptive_threshold = 0.012
    scene.cycles.use_denoising = True
    scene.cycles.denoiser = "OPENIMAGEDENOISE"
    scene.cycles.denoising_input_passes = "RGB_ALBEDO_NORMAL"
    scene.cycles.max_bounces = 8
    scene.cycles.diffuse_bounces = 4
    scene.cycles.glossy_bounces = 4
    scene.cycles.transmission_bounces = 4
    scene.cycles.transparent_max_bounces = 8

    scene.render.resolution_x = width
    scene.render.resolution_y = height
    scene.render.resolution_percentage = 100
    scene.render.film_transparent = True
    scene.cycles.pixel_filter_type = "BLACKMAN_HARRIS"
    scene.cycles.filter_width = 1.08

    scene.render.image_settings.file_format = file_format
    scene.render.image_settings.color_mode = "RGBA"
    if file_format == "PNG":
        scene.render.image_settings.color_depth = "8"
        scene.render.image_settings.compression = 15
    elif file_format == "WEBP":
        scene.render.image_settings.quality = quality

    # AgX color management — Punchy dark-studio contrast like Apple Product Studio / Canyon Showroom
    scene.view_settings.view_transform = "AgX"
    for look_candidate in ("AgX - Punchy", "AgX - Medium High Contrast", "None"):
        try:
            scene.view_settings.look = look_candidate
            break
        except TypeError:
            continue
    scene.view_settings.exposure = -0.45
    scene.view_settings.gamma = 1.0


def setup_world_environment(scene: bpy.types.Scene) -> None:
    """Create subtle procedural studio IBL dome for smooth metallic reflections without background wash."""
    world = bpy.data.worlds.new("TraVerseStudioWorld")
    scene.world = world
    world.use_nodes = True
    nt = world.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputWorld")
    out.location = (520, 0)
    bg = nt.nodes.new("ShaderNodeBackground")
    bg.location = (300, 0)
    bg.inputs["Strength"].default_value = 0.18

    # Smooth vertical studio gradient (cool bright ceiling -> slate horizon -> darker floor bounce)
    tex_coord = nt.nodes.new("ShaderNodeTexCoord")
    tex_coord.location = (-520, 0)
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    sep.location = (-320, 0)
    map_r = nt.nodes.new("ShaderNodeMapRange")
    map_r.location = (-140, 0)
    map_r.inputs["From Min"].default_value = -0.35
    map_r.inputs["From Max"].default_value = 0.85

    ramp = nt.nodes.new("ShaderNodeValToRGB")
    ramp.location = (40, 0)
    cr = ramp.color_ramp
    cr.elements[0].position = 0.0
    cr.elements[0].color = hex_to_linear_rgba("#181D27")
    cr.elements[1].position = 0.45
    cr.elements[1].color = hex_to_linear_rgba("#384354")
    e2 = cr.elements.new(0.82)
    e2.color = hex_to_linear_rgba("#C8D6EA")
    e3 = cr.elements.new(1.0)
    e3.color = hex_to_linear_rgba("#F2F6FC")

    nt.links.new(tex_coord.outputs["Generated"], sep.inputs["Vector"])
    nt.links.new(sep.outputs["Z"], map_r.inputs["Value"])
    nt.links.new(map_r.outputs["Result"], ramp.inputs["Fac"])
    nt.links.new(ramp.outputs["Color"], bg.inputs["Color"])
    nt.links.new(bg.outputs["Background"], out.inputs["Surface"])


def setup_shadow_catcher(
    collection: bpy.types.Collection,
    wheelbase: float,
) -> bpy.types.Object:
    """Create a z=0 Cycles Shadow Catcher with smooth radial alpha falloff so shadows never clip edges."""
    bm = bmesh.new()
    rx = wheelbase * 0.5 + 0.34
    ry = 0.235
    bmesh.ops.create_grid(bm, x_segments=16, y_segments=16, size=1.0)
    for v in bm.verts:
        v.co.x *= rx
        v.co.y *= ry
        v.co.z = 0.0
    mesh = bpy.data.meshes.new("StudioShadowCatcherMesh")
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new("StudioShadowCatcher", mesh)
    collection.objects.link(obj)
    obj.is_shadow_catcher = True

    # Soft elliptical shadow catcher shader: fades to pure Transparent BSDF before edge -> zero hard cut!
    mat = bpy.data.materials.new("Mat_ShadowCatcher")
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()

    out = nt.nodes.new("ShaderNodeOutputMaterial")
    out.location = (620, 0)
    mix = nt.nodes.new("ShaderNodeMixShader")
    mix.location = (420, 0)
    diff = nt.nodes.new("ShaderNodeBsdfDiffuse")
    diff.location = (180, 90)
    diff.inputs["Color"].default_value = (0.32, 0.34, 0.38, 1.0)
    transp = nt.nodes.new("ShaderNodeBsdfTransparent")
    transp.location = (180, -80)

    # Distance in normalized ellipse coordinates: (x/rx)^2 + (y/ry)^2
    tc = nt.nodes.new("ShaderNodeTexCoord")
    tc.location = (-680, -100)
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    sep.location = (-500, -100)

    div_x = nt.nodes.new("ShaderNodeMath")
    div_x.operation = "DIVIDE"
    div_x.inputs[1].default_value = rx
    div_x.location = (-320, -20)
    mul_x = nt.nodes.new("ShaderNodeMath")
    mul_x.operation = "MULTIPLY"
    mul_x.location = (-160, -20)

    div_y = nt.nodes.new("ShaderNodeMath")
    div_y.operation = "DIVIDE"
    div_y.inputs[1].default_value = ry
    div_y.location = (-320, -180)
    mul_y = nt.nodes.new("ShaderNodeMath")
    mul_y.operation = "MULTIPLY"
    mul_y.location = (-160, -180)

    add_r2 = nt.nodes.new("ShaderNodeMath")
    add_r2.operation = "ADD"
    add_r2.location = (0, -100)

    # Smooth falloff: strong crisp contact occlusion directly under tires -> exact 0.0 alpha well before card edge!
    map_f = nt.nodes.new("ShaderNodeMapRange")
    map_f.interpolation_type = "SMOOTHSTEP"
    map_f.clamp = True
    map_f.location = (180, -220)
    map_f.inputs["From Min"].default_value = 0.14
    map_f.inputs["From Max"].default_value = 0.78
    map_f.inputs["To Min"].default_value = 0.08
    map_f.inputs["To Max"].default_value = 1.00

    nt.links.new(tc.outputs["Object"], sep.inputs["Vector"])
    nt.links.new(sep.outputs["X"], div_x.inputs[0])
    nt.links.new(div_x.outputs["Value"], mul_x.inputs[0])
    nt.links.new(div_x.outputs["Value"], mul_x.inputs[1])
    nt.links.new(sep.outputs["Y"], div_y.inputs[0])
    nt.links.new(div_y.outputs["Value"], mul_y.inputs[0])
    nt.links.new(div_y.outputs["Value"], mul_y.inputs[1])
    nt.links.new(mul_x.outputs["Value"], add_r2.inputs[0])
    nt.links.new(mul_y.outputs["Value"], add_r2.inputs[1])
    nt.links.new(add_r2.outputs["Value"], map_f.inputs["Value"])

    nt.links.new(map_f.outputs["Result"], mix.inputs["Fac"])
    nt.links.new(diff.outputs["BSDF"], mix.inputs[1])
    nt.links.new(transp.outputs["BSDF"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])

    obj.data.materials.append(mat)
    return obj


def _aim_object_at(obj: bpy.types.Object, target: Vector) -> None:
    direction = target - obj.location
    rot_quat = direction.to_track_quat("-Z", "Y")
    obj.rotation_euler = rot_quat.to_euler()


def _add_area_light(
    name: str,
    collection: bpy.types.Collection,
    parent: bpy.types.Object,
    location: Tuple[float, float, float],
    target: Vector,
    energy: float,
    color_hex: str,
    size_x: float,
    size_y: float,
    spread_deg: float = 110.0,
) -> bpy.types.Object:
    ldata = bpy.data.lights.new(name=name, type="AREA")
    ldata.shape = "RECTANGLE"
    ldata.size = size_x
    ldata.size_y = size_y
    ldata.energy = energy
    rgba = hex_to_linear_rgba(color_hex)
    ldata.color = (rgba[0], rgba[1], rgba[2])
    ldata.spread = math.radians(spread_deg)

    lobj = bpy.data.objects.new(name, ldata)
    collection.objects.link(lobj)
    lobj.parent = parent
    lobj.location = Vector(location)
    _aim_object_at(lobj, target)
    return lobj


def setup_camera_and_lighting_rig(
    scene: bpy.types.Scene,
    collection: bpy.types.Collection,
    bike_objs: Iterable[bpy.types.Object],
    elevation_deg: float = 12.0,
    focal_mm: float = 65.0,
    margin_ratio: float = 0.068,
) -> Tuple[bpy.types.Object, bpy.types.Object, Vector, float]:
    """Create a 360-degree rotating StudioRig holding the 65mm camera + six-light rim studio rig."""
    # Compute exact 360-degree bounding cylinder across all bike meshes
    depsgraph = bpy.context.evaluated_depsgraph_get()
    max_r_xy = 0.0
    max_z = 0.0
    min_z = 999.0

    for obj in bike_objs:
        if obj.type != "MESH":
            continue
        eval_obj = obj.evaluated_get(depsgraph)
        mesh = eval_obj.to_mesh()
        mat_w = eval_obj.matrix_world
        for v in mesh.vertices:
            pw = mat_w @ v.co
            r_xy = math.hypot(pw.x, pw.y)
            if r_xy > max_r_xy:
                max_r_xy = r_xy
            if pw.z > max_z:
                max_z = pw.z
            if pw.z < min_z:
                min_z = pw.z
        eval_obj.to_mesh_clear()

    # Target slightly below vertical center so shadow catcher has clean bottom breathing room
    target = Vector((0.0, 0.0, max_z * 0.465))
    half_h_world = max(target.z + 0.065, max_z - target.z)

    # 65mm studio telephoto lens on 36mm full-frame sensor
    sensor_w = 36.0
    aspect = scene.render.resolution_x / max(1.0, float(scene.render.resolution_y))
    sensor_h = sensor_w / aspect
    fov_h = 2.0 * math.atan(sensor_w / (2.0 * focal_mm))
    fov_v = 2.0 * math.atan(sensor_h / (2.0 * focal_mm))

    elev = math.radians(elevation_deg)
    # Distance needed so bounding cylinder fits cleanly with >= margin_ratio on EVERY side at ALL 360 deg!
    usable = 1.0 - 2.0 * margin_ratio
    # Account for perspective depth of closest point on cylinder (distance - max_r_xy)
    d_horiz = (max_r_xy / (math.tan(fov_h * 0.5) * usable)) + max_r_xy * 0.35
    d_vert = ((half_h_world * math.cos(elev) + max_r_xy * math.sin(elev) * 0.65) / (math.tan(fov_v * 0.5) * usable)) + max_r_xy * 0.25
    cam_dist = max(d_horiz, d_vert) * 1.02

    # Rotating rig pivot at world origin (yaw=0 -> camera at (0, -d*cos, target.z + d*sin), drive-side profile)
    rig = bpy.data.objects.new("StudioRig", None)
    collection.objects.link(rig)
    rig.location = (0.0, 0.0, 0.0)

    cam_data = bpy.data.cameras.new("StudioCamera")
    cam_data.lens = focal_mm
    cam_data.sensor_width = sensor_w
    cam_data.clip_start = 0.1
    cam_data.clip_end = 50.0
    cam_obj = bpy.data.objects.new("StudioCamera", cam_data)
    collection.objects.link(cam_obj)
    cam_obj.parent = rig
    cam_obj.location = Vector((0.0, -cam_dist * math.cos(elev), target.z + cam_dist * math.sin(elev)))
    _aim_object_at(cam_obj, target)
    scene.camera = cam_obj

    # 5-Light Apple Product Studio x Canyon Showroom Lighting Rig (orbits with camera -> consistent 360 rim lights!)
    # 1. Overhead Key Softbox (5600K warm-neutral, carves clean tube gradients & glossy metallic ribbons + crisp contact shadow!)
    _add_area_light(
        "Key_OverheadSoftbox",
        collection,
        rig,
        location=(-1.05, -1.70, 2.45),
        target=target + Vector((0.0, 0.0, 0.05)),
        energy=165.0,
        color_hex="#FFFBF4",
        size_x=2.30,
        size_y=0.68,
        spread_deg=82.0,
    )
    # 2. Front-Right Soft Fill (controlled fill so dark rubber & carbon keep rich velvety contrast)
    _add_area_light(
        "Fill_FrontRight",
        collection,
        rig,
        location=(1.85, -2.10, 0.95),
        target=target,
        energy=72.0,
        color_hex="#F0F5FF",
        size_x=2.10,
        size_y=1.35,
        spread_deg=105.0,
    )
    # 3. Left-Rear Rim Strip-Light (crisp ice-blue silhouette edge along rear tire, saddle, carbon frame!)
    _add_area_light(
        "Rim_RearLeft",
        collection,
        rig,
        location=(-1.95, 1.40, 1.25),
        target=target + Vector((-0.35, 0.0, 0.0)),
        energy=126.0,
        color_hex="#C4DCFF",
        size_x=0.22,
        size_y=1.80,
        spread_deg=65.0,
    )
    # 4. Right-Rear Rim Strip-Light (crisp cool-white edge along front tire, fork, head tube, bars!)
    _add_area_light(
        "Rim_RearRight",
        collection,
        rig,
        location=(1.95, 1.40, 1.25),
        target=target + Vector((0.35, 0.0, 0.0)),
        energy=126.0,
        color_hex="#D8E9FF",
        size_x=0.22,
        size_y=1.80,
        spread_deg=65.0,
    )
    # 5. Top-Back Hair/Silhouette Strip (separates dark carbon top tube & tire crowns sharply on #141926 Obsidian!)
    _add_area_light(
        "Rim_TopBackStrip",
        collection,
        rig,
        location=(0.0, 1.60, 2.05),
        target=target + Vector((0.0, 0.0, 0.25)),
        energy=95.0,
        color_hex="#EFF6FF",
        size_x=2.35,
        size_y=0.28,
        spread_deg=62.0,
    )
    # 6. Subtle Low Front Tire-Rim Kicker (gentle cool edge so lower tire arc separates cleanly on Obsidian!)
    _add_area_light(
        "Fill_LowTireKicker",
        collection,
        rig,
        location=(0.0, -2.30, 0.28),
        target=Vector((0.0, 0.0, 0.26)),
        energy=16.0,
        color_hex="#C8DCFF",
        size_x=2.00,
        size_y=0.28,
        spread_deg=78.0,
    )

    return rig, cam_obj, target, cam_dist


def set_turntable_yaw(rig: bpy.types.Object, yaw_deg: float) -> None:
    """Rotate StudioRig around Z so yaw=0 is drive-side profile and yaw=330 (-30) is Hero 3/4 Drive-Side."""
    # Positive yaw rotates camera CCW around Z: at yaw=330 (-30), camera moves from (0, -d) to (+d*sin30, -d*cos30)
    # which places front wheel (+X) closer to viewer while showing full drive-side (-Y)!
    rig.rotation_euler = (0.0, 0.0, math.radians(-yaw_deg))
    bpy.context.view_layer.update()
