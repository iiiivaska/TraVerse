"""Parametric geometry definitions and Smart Garage 2.2 3D anchors for TraVerse bikes."""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Dict, Tuple

Vec3 = Tuple[float, float, float]

BIKE_PROFILES = ("gravel", "road", "city", "mtb")


def _add(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] + b[0], a[1] + b[1], a[2] + b[2])


def _sub(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def _scale(a: Vec3, s: float) -> Vec3:
    return (a[0] * s, a[1] * s, a[2] * s)


def _lerp(a: Vec3, b: Vec3, t: float) -> Vec3:
    return (
        a[0] + (b[0] - a[0]) * t,
        a[1] + (b[1] - a[1]) * t,
        a[2] + (b[2] - a[2]) * t,
    )


def _norm(a: Vec3) -> Vec3:
    mag = math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
    if mag < 1e-9:
        return (0.0, 0.0, 1.0)
    return (a[0] / mag, a[1] / mag, a[2] / mag)


@dataclass(frozen=True)
class FrameFinish:
    name: str
    frame_hex: str
    frame_metallic: float
    frame_roughness: float
    frame_clearcoat: float
    fork_hex: str
    fork_metallic: float
    fork_roughness: float
    rim_hex: str
    rim_metallic: float
    rim_roughness: float
    tire_sidewall_hex: str | None  # None = same dark rubber as tread
    saddle_hex: str
    saddle_roughness: float
    grip_hex: str
    grip_roughness: float
    stanchion_hex: str | None = None


@dataclass(frozen=True)
class BikeSpec:
    profile: str
    display_name_ru: str
    # Wheels & tires (all meters)
    rim_bsd: float  # 0.622 for 700c / 29er
    rim_depth: float
    rim_width: float
    tire_width: float
    tire_height: float
    knob_height: float
    tread_style: str  # "gravel", "slick", "city", "mtb"
    spoke_count: int
    # Frame geometry
    wheelbase: float
    bb_drop: float
    chainstay_len: float
    seat_tube_deg: float
    seat_tube_len: float
    head_tube_deg: float
    head_tube_len: float
    fork_offset: float
    fork_a2c: float
    fork_style: str  # "rigid_carbon", "aero_carbon", "city_curved", "suspension"
    top_tube_seat_ratio: float  # where top tube joins seat tube (0..1)
    seatstay_seat_ratio: float  # where seatstays join seat tube (dropped stays on road!)
    frame_tube_scale: float
    aero_tubes: bool
    # Cockpit & seating
    stem_len: float
    stem_angle_deg: float
    spacer_height: float
    bar_style: str  # "flared_drop", "aero_drop", "swept_city", "mtb_riser"
    bar_width: float
    bar_flare_deg: float
    seatpost_exposed: float
    saddle_len: float
    saddle_width: float
    # Drivetrain & brakes
    chainring_count: int  # 1 or 2
    chainring_outer_radius: float
    chainring_inner_radius: float
    crank_len: float
    cassette_cogs: int
    cassette_max_radius: float
    cassette_min_radius: float
    front_rotor_radius: float
    rear_rotor_radius: float
    pedal_style: str  # "clipless", "city_flat", "mtb_flat"
    # Commuter accessories
    has_fenders: bool
    has_chain_guard: bool
    has_rear_rack: bool
    has_front_lamp: bool
    # Visual finish
    finish: FrameFinish

    @property
    def rim_outer_radius(self) -> float:
        return self.rim_bsd * 0.5

    @property
    def tire_outer_radius(self) -> float:
        return self.rim_outer_radius + self.tire_height + self.knob_height


@dataclass(frozen=True)
class BikeKeypoints:
    rear_axle: Vec3
    front_axle: Vec3
    bb: Vec3
    seat_tube_top: Vec3
    top_tube_rear: Vec3
    seatstay_junction: Vec3
    ht_bot: Vec3
    ht_top: Vec3
    top_tube_front: Vec3
    down_tube_front: Vec3
    steer_axis_up: Vec3
    steer_axis_fwd: Vec3
    fork_crown: Vec3
    stem_base: Vec3
    stem_clamp: Vec3
    saddle_clamp: Vec3
    saddle_center: Vec3
    rear_derailleur: Vec3
    rear_caliper: Vec3
    front_caliper: Vec3
    chain_drive_y: float
    rotor_nondrive_y: float


def get_bike_specs() -> Dict[str, BikeSpec]:
    return {
        "gravel": BikeSpec(
            profile="gravel",
            display_name_ru="Гравел",
            rim_bsd=0.622,
            rim_depth=0.028,
            rim_width=0.028,
            tire_width=0.044,
            tire_height=0.041,
            knob_height=0.0022,
            tread_style="gravel",
            spoke_count=28,
            wheelbase=1.045,
            bb_drop=0.072,
            chainstay_len=0.432,
            seat_tube_deg=73.0,
            seat_tube_len=0.505,
            head_tube_deg=71.0,
            head_tube_len=0.145,
            fork_offset=0.050,
            fork_a2c=0.418,
            fork_style="rigid_carbon",
            top_tube_seat_ratio=0.90,
            seatstay_seat_ratio=0.86,
            frame_tube_scale=1.02,
            aero_tubes=False,
            stem_len=0.088,
            stem_angle_deg=6.0,
            spacer_height=0.022,
            bar_style="flared_drop",
            bar_width=0.440,
            bar_flare_deg=21.0,
            seatpost_exposed=0.190,
            saddle_len=0.270,
            saddle_width=0.144,
            chainring_count=1,
            chainring_outer_radius=0.086,
            chainring_inner_radius=0.0,
            crank_len=0.172,
            cassette_cogs=12,
            cassette_max_radius=0.092,
            cassette_min_radius=0.024,
            front_rotor_radius=0.080,
            rear_rotor_radius=0.080,
            pedal_style="clipless",
            has_fenders=False,
            has_chain_guard=False,
            has_rear_rack=False,
            has_front_lamp=False,
            finish=FrameFinish(
                name="Fjord Teal / Natural Gum",
                frame_hex="#08655F",
                frame_metallic=0.40,
                frame_roughness=0.29,
                frame_clearcoat=0.36,
                fork_hex="#074E4A",
                fork_metallic=0.36,
                fork_roughness=0.30,
                rim_hex="#1D2027",
                rim_metallic=0.20,
                rim_roughness=0.34,
                tire_sidewall_hex="#AE7443",
                saddle_hex="#1B1E24",
                saddle_roughness=0.80,
                grip_hex="#1D2027",
                grip_roughness=0.86,
            ),
        ),
        "road": BikeSpec(
            profile="road",
            display_name_ru="Шоссе",
            rim_bsd=0.622,
            rim_depth=0.045,
            rim_width=0.027,
            tire_width=0.028,
            tire_height=0.026,
            knob_height=0.0,
            tread_style="slick",
            spoke_count=24,
            wheelbase=0.992,
            bb_drop=0.070,
            chainstay_len=0.410,
            seat_tube_deg=73.5,
            seat_tube_len=0.520,
            head_tube_deg=73.0,
            head_tube_len=0.140,
            fork_offset=0.045,
            fork_a2c=0.394,
            fork_style="aero_carbon",
            top_tube_seat_ratio=0.93,
            seatstay_seat_ratio=0.76,  # Dropped aero seatstays!
            frame_tube_scale=1.08,
            aero_tubes=True,
            stem_len=0.105,
            stem_angle_deg=-14.0,
            spacer_height=0.015,
            bar_style="aero_drop",
            bar_width=0.400,
            bar_flare_deg=0.0,
            seatpost_exposed=0.195,
            saddle_len=0.268,
            saddle_width=0.138,
            chainring_count=2,
            chainring_outer_radius=0.105,
            chainring_inner_radius=0.074,
            crank_len=0.172,
            cassette_cogs=12,
            cassette_max_radius=0.064,
            cassette_min_radius=0.022,
            front_rotor_radius=0.080,
            rear_rotor_radius=0.080,
            pedal_style="clipless",
            has_fenders=False,
            has_chain_guard=False,
            has_rear_rack=False,
            has_front_lamp=False,
            finish=FrameFinish(
                name="Vermilion Pearl / Carbon",
                frame_hex="#BB201C",
                frame_metallic=0.42,
                frame_roughness=0.245,
                frame_clearcoat=0.54,
                fork_hex="#BB201C",
                fork_metallic=0.24,
                fork_roughness=0.30,
                rim_hex="#181C24",
                rim_metallic=0.18,
                rim_roughness=0.26,
                tire_sidewall_hex=None,
                saddle_hex="#181B21",
                saddle_roughness=0.78,
                grip_hex="#181B21",
                grip_roughness=0.84,
            ),
        ),
        "city": BikeSpec(
            profile="city",
            display_name_ru="Город",
            rim_bsd=0.622,
            rim_depth=0.022,
            rim_width=0.025,
            tire_width=0.036,
            tire_height=0.034,
            knob_height=0.0,
            tread_style="city",
            spoke_count=28,
            wheelbase=1.065,
            bb_drop=0.062,
            chainstay_len=0.448,
            seat_tube_deg=72.0,
            seat_tube_len=0.475,
            head_tube_deg=71.5,
            head_tube_len=0.168,
            fork_offset=0.048,
            fork_a2c=0.422,
            fork_style="city_curved",
            top_tube_seat_ratio=0.28,
            seatstay_seat_ratio=0.88,
            frame_tube_scale=0.96,
            aero_tubes=False,
            stem_len=0.082,
            stem_angle_deg=17.0,
            spacer_height=0.032,
            bar_style="swept_city",
            bar_width=0.610,
            bar_flare_deg=0.0,
            seatpost_exposed=0.175,
            saddle_len=0.268,
            saddle_width=0.168,
            chainring_count=1,
            chainring_outer_radius=0.085,
            chainring_inner_radius=0.0,
            crank_len=0.170,
            cassette_cogs=11,
            cassette_max_radius=0.068,
            cassette_min_radius=0.024,
            front_rotor_radius=0.080,
            rear_rotor_radius=0.080,
            pedal_style="city_flat",
            has_fenders=True,
            has_chain_guard=True,
            has_rear_rack=True,
            has_front_lamp=True,
            finish=FrameFinish(
                name="Celadon / Cognac Leather",
                frame_hex="#619D92",
                frame_metallic=0.38,
                frame_roughness=0.28,
                frame_clearcoat=0.30,
                fork_hex="#619D92",
                fork_metallic=0.38,
                fork_roughness=0.28,
                rim_hex="#4C555E",
                rim_metallic=0.76,
                rim_roughness=0.24,
                tire_sidewall_hex=None,
                saddle_hex="#744327",
                saddle_roughness=0.58,
                grip_hex="#744327",
                grip_roughness=0.60,
            ),
        ),
        "mtb": BikeSpec(
            profile="mtb",
            display_name_ru="МТБ",
            rim_bsd=0.622,  # 29er
            rim_depth=0.023,
            rim_width=0.034,
            tire_width=0.060,  # 2.35"
            tire_height=0.054,
            knob_height=0.007,
            tread_style="mtb",
            spoke_count=28,
            wheelbase=1.185,
            bb_drop=0.055,
            chainstay_len=0.448,
            seat_tube_deg=74.5,
            seat_tube_len=0.440,  # Sloped trail frame
            head_tube_deg=66.0,   # Slack 66 deg trail head angle
            head_tube_len=0.122,
            fork_offset=0.044,
            fork_a2c=0.532,       # 130mm travel suspension fork
            fork_style="suspension",
            top_tube_seat_ratio=0.84,
            seatstay_seat_ratio=0.68,
            frame_tube_scale=1.12,
            aero_tubes=False,
            stem_len=0.048,
            stem_angle_deg=4.0,
            spacer_height=0.018,
            bar_style="mtb_riser",
            bar_width=0.780,
            bar_flare_deg=0.0,
            seatpost_exposed=0.220,
            saddle_len=0.265,
            saddle_width=0.140,
            chainring_count=1,
            chainring_outer_radius=0.068,
            chainring_inner_radius=0.0,
            crank_len=0.170,
            cassette_cogs=12,
            cassette_max_radius=0.106,  # Massive 10-52T dinner-plate cassette!
            cassette_min_radius=0.022,
            front_rotor_radius=0.090,   # 180mm front rotor!
            rear_rotor_radius=0.080,    # 160mm rear rotor
            pedal_style="mtb_flat",
            has_fenders=False,
            has_chain_guard=False,
            has_rear_rack=False,
            has_front_lamp=False,
            finish=FrameFinish(
                name="Solar Ochre / Kashima Bronze",
                frame_hex="#DE660D",
                frame_metallic=0.28,
                frame_roughness=0.31,
                frame_clearcoat=0.36,
                fork_hex="#1A1E24",
                fork_metallic=0.28,
                fork_roughness=0.34,
                rim_hex="#1A1E24",
                rim_metallic=0.20,
                rim_roughness=0.34,
                tire_sidewall_hex=None,
                saddle_hex="#1A1D23",
                saddle_roughness=0.80,
                grip_hex="#181B20",
                grip_roughness=0.86,
                stanchion_hex="#BA8A42",  # Rich anodized Kashima Bronze!
            ),
        ),
    }


def compute_keypoints(spec: BikeSpec) -> BikeKeypoints:
    """Compute mathematically exact frame/fork/drivetrain keypoints with z=0 ground contact."""
    r_out = spec.tire_outer_radius
    rear_axle: Vec3 = (-spec.wheelbase * 0.5, 0.0, r_out)
    front_axle: Vec3 = (spec.wheelbase * 0.5, 0.0, r_out)

    bb_z = r_out - spec.bb_drop
    cs_dx = math.sqrt(max(1e-4, spec.chainstay_len * spec.chainstay_len - spec.bb_drop * spec.bb_drop))
    bb: Vec3 = (rear_axle[0] + cs_dx, 0.0, bb_z)

    # Seat tube goes backward and upward at seat_tube_deg
    st_rad = math.radians(spec.seat_tube_deg)
    st_dir: Vec3 = (-math.cos(st_rad), 0.0, math.sin(st_rad))
    seat_tube_top = _add(bb, _scale(st_dir, spec.seat_tube_len))
    top_tube_rear = _add(bb, _scale(st_dir, spec.seat_tube_len * spec.top_tube_seat_ratio))
    seatstay_junction = _add(bb, _scale(st_dir, spec.seat_tube_len * spec.seatstay_seat_ratio))

    # Steering axis from front axle & fork offset
    ht_rad = math.radians(spec.head_tube_deg)
    steer_up: Vec3 = (-math.cos(ht_rad), 0.0, math.sin(ht_rad))
    steer_fwd: Vec3 = (math.sin(ht_rad), 0.0, math.cos(ht_rad))

    # Point on steering axis nearest to front axle
    steer_axle_proj = _sub(front_axle, _scale(steer_fwd, spec.fork_offset))
    # Fork crown sits at fork_a2c along steering axis from steer_axle_proj
    fork_crown = _add(steer_axle_proj, _scale(steer_up, spec.fork_a2c))
    ht_bot = _add(fork_crown, _scale(steer_up, 0.012))
    ht_top = _add(ht_bot, _scale(steer_up, spec.head_tube_len))

    top_tube_front = _lerp(ht_bot, ht_top, 0.84)
    down_tube_front = _lerp(ht_bot, ht_top, 0.16)

    # Stem & handlebar clamp
    stem_base = _add(ht_top, _scale(steer_up, spec.spacer_height + 0.018))
    # Stem goes forward perpendicular to steerer, tilted by stem_angle_deg
    stem_pitch = math.radians(90.0 - spec.head_tube_deg + spec.stem_angle_deg)
    stem_dir: Vec3 = (math.cos(stem_pitch), 0.0, math.sin(stem_pitch))
    stem_clamp = _add(stem_base, _scale(stem_dir, spec.stem_len))

    # Saddle
    saddle_clamp = _add(seat_tube_top, _scale(st_dir, spec.seatpost_exposed))
    saddle_center = (saddle_clamp[0] + 0.012, 0.0, saddle_clamp[2] + 0.044)

    # Drive-side (-Y) and Non-drive-side (+Y) lateral planes
    chain_drive_y = -0.050 if spec.profile != "mtb" else -0.054
    rotor_nondrive_y = 0.045 if spec.profile != "mtb" else 0.049

    # Rear derailleur sits directly below rear dropout on drive side
    rear_derailleur: Vec3 = (rear_axle[0] + 0.022, chain_drive_y - 0.006, rear_axle[2] - 0.088)

    # Disc calipers sit on non-drive side straddling rotor edge
    # Rear caliper sits cleanly above rear chainstay inside rear triangle
    rear_caliper: Vec3 = (
        rear_axle[0] + spec.rear_rotor_radius * 0.82,
        rotor_nondrive_y,
        rear_axle[2] + spec.rear_rotor_radius * 0.42,
    )
    # Front caliper sits behind left fork leg at rotor radius
    front_caliper: Vec3 = (
        front_axle[0] - spec.front_rotor_radius * 0.84,
        rotor_nondrive_y,
        front_axle[2] + spec.front_rotor_radius * 0.36,
    )

    return BikeKeypoints(
        rear_axle=rear_axle,
        front_axle=front_axle,
        bb=bb,
        seat_tube_top=seat_tube_top,
        top_tube_rear=top_tube_rear,
        seatstay_junction=seatstay_junction,
        ht_bot=ht_bot,
        ht_top=ht_top,
        top_tube_front=top_tube_front,
        down_tube_front=down_tube_front,
        steer_axis_up=steer_up,
        steer_axis_fwd=steer_fwd,
        fork_crown=fork_crown,
        stem_base=stem_base,
        stem_clamp=stem_clamp,
        saddle_clamp=saddle_clamp,
        saddle_center=saddle_center,
        rear_derailleur=rear_derailleur,
        rear_caliper=rear_caliper,
        front_caliper=front_caliper,
        chain_drive_y=chain_drive_y,
        rotor_nondrive_y=rotor_nondrive_y,
    )


def cassette_cog(spec: BikeSpec, index: int) -> Tuple[float, float]:
    t = index / (spec.cassette_cogs - 1)
    ratio = spec.cassette_min_radius / spec.cassette_max_radius
    return spec.cassette_max_radius * ratio ** (t ** 0.85), -0.028 - 0.032 * t


def chain_path(spec: BikeSpec, kp: BikeKeypoints) -> Tuple[list[Vec3], Vec3, Vec3, Vec3]:
    radius, y = cassette_cog(spec, 4)
    rear = _add(kp.rear_axle, (0, y, 0))
    upper = _add(rear, (0.008, 0, -radius - 0.030))
    lower = _add(rear, (0.049, 0, -radius - 0.102))
    centers = [_add(kp.bb, (0, kp.chain_drive_y, 0)), rear, upper, lower]
    # Signed pitch radii reverse the wrap at the guide pulley.
    radii = [spec.chainring_outer_radius - 0.0015, radius - 0.0012, -0.020, 0.022]
    normals = []
    for i, center in enumerate(centers):
        j = (i + 1) % 4
        dx, _, dz = _sub(centers[j], center)
        turn = math.asin((radii[i] - radii[j]) / math.hypot(dx, dz))
        normals.append(math.atan2(dz, dx) - math.pi / 2 + turn)

    points = []
    for i, center in enumerate(centers):
        start = normals[i - 1]
        sweep = (normals[i] - start) % math.copysign(math.tau, radii[i])
        steps = math.ceil(abs(sweep) * 12)
        for k in range(steps + 1):
            angle = start + sweep * k / steps
            points.append(_add(center, _scale((math.cos(angle), 0, math.sin(angle)), radii[i])))
        if i == 0:
            end = _add(rear, _scale((math.cos(normals[0]), 0, math.sin(normals[0])), radii[1]))
            midpoint = _lerp(points[-1], end, 0.5)
    return points, midpoint, upper, lower


def get_service_anchors_3d(spec: BikeSpec, kp: BikeKeypoints) -> Dict[str, dict]:
    """Return exact 3D anchor points and visibility-normal hints for all 5 Smart Garage 2.2 zones."""
    _, chain_mid, _, _ = chain_path(spec, kp)
    cassette_pos = _add(kp.rear_axle, (0.0, -0.044, 0.0))
    brake_pos = kp.front_caliper
    tire_r = (spec.rim_outer_radius + spec.tire_height * 0.5) / math.sqrt(2)
    tire_pos = _add(kp.front_axle, (tire_r, 0.0, tire_r))
    fork_pos = kp.fork_crown
    if spec.fork_style == "suspension":
        fork_pos = _add(_add(kp.fork_crown, (0.0, -0.065, 0.0)), _scale(kp.steer_axis_up, -0.095))

    return {
        "chain": {
            "position": chain_mid,
            "preferred_side": "drive",  # -Y
            "hit_radius": 0.085,
            "label_ru": "Цепь",
        },
        "brakePads": {
            "position": brake_pos,
            "preferred_side": "nondrive",  # +Y
            "hit_radius": 0.075,
            "label_ru": "Колодки",
        },
        "tires": {
            "position": tire_pos,
            "preferred_side": "both",
            "hit_radius": 0.095,
            "label_ru": "Покрышки",
        },
        "cassette": {
            "position": cassette_pos,
            "preferred_side": "drive",  # -Y
            "hit_radius": 0.085,
            "label_ru": "Кассета",
        },
        "forkService": {
            "position": fork_pos,
            "preferred_side": "both",
            "hit_radius": 0.085,
            "label_ru": "Вилка",
        },
    }
