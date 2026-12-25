#!/usr/bin/env python3
"""Deterministic W3C DTCG token validator and code generator for packages/design-system.

Validates:
  - 147 Figma 01 variables + 100% parity with figma-sync-manifest.json
  - 100% semantic key parity across AtlasLight, AtlasDark, and SunlightHUD
  - Full alias resolution against private Color/Primitives
  - Strict opacity (alpha == 1.0) on all SunlightHUD UI surfaces/accents
  - Mathematical WCAG 2.1 contrast ratios across all critical foreground/background pairs
  - Zero TraVerse domain term leakage

Generates:
  - tokens/tokens.json
  - generated/map-tokens.json
  - ios/Sources/TraVerseDesignSystem/Generated/DesignTokens.swift
  - android/src/main/kotlin/com/traverse/designsystem/generated/DesignTokens.kt

Supports --check for drift detection in CI without modifying files.
"""

from __future__ import annotations

import argparse
import difflib
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any

GENERATED_HEADER = "// DO NOT EDIT — GENERATED FROM tokens/"
EXPECTED_FIGMA_FILE_ID = "qUk9Mi2T6aDBg2O11pd6We"
EXPECTED_CHANGELOG_REV = "rev-009"
EXPECTED_PRIMITIVE_COUNT = 78
EXPECTED_THEME_TOKEN_COUNT = 47
EXPECTED_METRICS_COUNT = 46
EXPECTED_TYPOGRAPHY_VAR_COUNT = 12
EXPECTED_TEXT_STYLE_COUNT = 12
EXPECTED_TEXT_STYLE_V2_COUNT = 11
EXPECTED_TOTAL_VARIABLES = 277

THEME_FILES = (
    ("atlas-light", "Theme/Alabaster", "atlasLight", "AtlasLight", "themes/atlas-light.json"),
    ("atlas-dark", "Theme/Obsidian", "atlasDark", "AtlasDark", "themes/atlas-dark.json"),
    ("sunlight-hud", "Theme/SunlightHUD", "sunlightHud", "SunlightHud", "themes/sunlight-hud.json"),
)

PRESET_FILES = (
    ("alabaster", "Alabaster", "alabaster", "ALABASTER", "atlas-light", "themes/alabaster.json"),
    ("alpine", "Alpine", "alpine", "ALPINE", "atlas-light", "themes/alpine.json"),
    ("obsidian", "Obsidian", "obsidian", "OBSIDIAN", "atlas-dark", "themes/obsidian.json"),
)

PRESET_MODES = (
    ("atlas-light", "Light", "atlasLight", "AtlasLight"),
    ("atlas-dark", "Dark", "atlasDark", "AtlasDark"),
    ("sunlight-hud", "SunlightHud", "sunlightHud", "SunlightHud"),
)

THEME_GROUPS = ("surface", "border", "ink", "accent", "hud", "map")
ALL_COLOR_GROUPS = ("surface", "border", "ink", "accent", "status", "hud", "wear", "map")
SUNLIGHT_OPAQUE_GROUPS = ("surface", "border", "ink", "accent", "hud")
SUNLIGHT_REQUIRED_OPAQUE_KEYS = frozenset({
    "surface.canvas",
    "surface.primary",
    "surface.base",
    "surface.dock",
    "surface.card",
    "surface.elevated",
    "surface.sunken",
    "surface.hud-base",
    "surface.hud-card",
    "surface.atlas-dock",
    "surface.atlas-card",
    "surface.inverse-pill",
    "border.strong",
    "border.control",
    "border.focus",
    "ink.primary",
    "ink.secondary",
    "ink.tertiary",
    "ink.muted",
    "ink.disabled",
    "ink.on-accent",
    "ink.inverse",
    "accent.primary",
    "accent.primary-pressed",
    "accent.secondary",
    "accent.fog-frontier",
    "accent.route-primary",
    "accent.route-casing",
    "accent.amber",
    "accent.amber-ink",
    "accent.amber-tint",
    "accent.amber-border",
    "accent.corridor",
    "accent.cobalt-tint",
    "accent.record-green",
    "accent.record-green-tint",
    "accent.timer-red",
    "accent.timer-red-tint",
    "status.ok",
    "status.warn",
    "status.danger",
    "hud.maneuver-bg",
    "hud.maneuver-ink",
    "hud.maneuver-arrow",
    "hud.timer-accent",
    "hud.timer-red",
    "hud.metric-accent",
    "wear.ok",
    "wear.soon",
    "wear.overdue",
})

SUNLIGHT_ZERO_NOISE_KEYS = frozenset({
    "map.fog-cloud-macro",
    "map.fog-cloud-wisp",
    "map.fog-cloud-rim",
    "map.fog-frontier-bloom",
    "map.building-shadow",
    "map.water-shallow-rim",
    "map.water-depth-shadow",
    "map.forest-outline",
    "map.bridge-shadow",
    "map.relief-terrace",
    "map.sky-horizon-top",
})

FORBIDDEN_LEGACY_HEXES = frozenset({
    "#D92D20",
    "#F5F4EF",
    "#F7F5EE",
    "#F3EFE6",
    "#D91B68",
    "#FF3B8B",
    "#D61F69",
})

V2_EXTRA_COLOR_KEYS: tuple[str, ...] = (
    "surface.glass",
    "surface.glass-stroke",
    "surface.hud-base",
    "surface.hud-card",
    "border.control",
    "border.separator",
    "ink.tertiary",
    "accent.primary",
    "accent.primary-pressed",
    "accent.primary-tint",
    "accent.secondary",
    "hud.climb-high",
    "hud.climb-low",
    "hud.climb-med",
    "hud.maneuver-arrow",
    "wear.ok",
    "wear.ok-tint",
    "wear.overdue",
    "wear.overdue-tint",
    "wear.soon",
    "wear.soon-tint",
    "map.building",
    "map.building-low",
    "map.building-mid",
    "map.building-high",
    "map.building-shadow",
    "map.building-outline",
    "map.landuse-residential",
    "map.landuse-industrial",
    "map.forest",
    "map.forest-outline",
    "map.grass",
    "map.sand",
    "map.water-shallow-rim",
    "map.water-depth-shadow",
    "map.road-motorway",
    "map.road-motorway-casing",
    "map.road-primary",
    "map.road-primary-casing",
    "map.road-minor",
    "map.road-minor-casing",
    "map.road-service",
    "map.path",
    "map.rail",
    "map.bridge-casing",
    "map.bridge-shadow",
    "map.fog-cloud-macro",
    "map.fog-cloud-wisp",
    "map.fog-cloud-rim",
    "map.fog-frontier-bloom",
    "map.light-sun",
    "map.relief-terrace",
    "map.sky-horizon-top",
    "map.label-primary",
    "map.label-secondary",
    "map.label-halo",
    "map.label-water",
    "map.label-park",
    "map.label-transit",
    "map.pin-border",
    "map.pin-fill",
    "map.pin-ink",
    "map.route-casing",
)

ALIAS_RE = re.compile(r"^\{([a-z0-9._-]+)\}$")
HEX_RE = re.compile(r"^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")
FORBIDDEN_DOMAIN_RE = re.compile(
    r"\b(?:quest|quests|bike|bikes|achievement|achievements|traversepro|rider|riders|friend|friends|group\s+ride|group\s+rides)\b",
    re.IGNORECASE,
)


class TokenValidationError(Exception):
    """Raised when token SSOT validation or WCAG contrast verification fails."""


@dataclass(frozen=True)
class RGBA:
    r: int
    g: int
    b: int
    a: int

    @property
    def red(self) -> float:
        return round(self.r / 255.0, 6)

    @property
    def green(self) -> float:
        return round(self.g / 255.0, 6)

    @property
    def blue(self) -> float:
        return round(self.b / 255.0, 6)

    @property
    def alpha(self) -> float:
        return round(self.a / 255.0, 6)

    @property
    def hex_rgb(self) -> str:
        return f"#{self.r:02X}{self.g:02X}{self.b:02X}"

    @property
    def hex_canonical(self) -> str:
        if self.a == 255:
            return self.hex_rgb
        return f"#{self.r:02X}{self.g:02X}{self.b:02X}{self.a:02X}"

    @property
    def android_argb_hex(self) -> str:
        return f"0x{self.a:02X}{self.r:02X}{self.g:02X}{self.b:02X}L"


def parse_hex_color(value: str, context: str) -> RGBA:
    if not isinstance(value, str):
        raise TokenValidationError(f"{context}: expected hex color string, got {type(value).__name__}")
    match = HEX_RE.match(value.strip())
    if not match:
        raise TokenValidationError(f"{context}: invalid hex color '{value}' (expected #RRGGBB or #RRGGBBAA)")
    raw = match.group(1)
    r = int(raw[0:2], 16)
    g = int(raw[2:4], 16)
    b = int(raw[4:6], 16)
    a = int(raw[6:8], 16) if len(raw) == 8 else 255
    return RGBA(r=r, g=g, b=b, a=a)


def composite_over(fg: RGBA, bg: RGBA) -> RGBA:
    """Alpha-composite foreground over an opaque background."""
    if fg.a == 255:
        return fg
    alpha = fg.a / 255.0
    inv = 1.0 - alpha
    return RGBA(
        r=int(round(fg.r * alpha + bg.r * inv)),
        g=int(round(fg.g * alpha + bg.g * inv)),
        b=int(round(fg.b * alpha + bg.b * inv)),
        a=255,
    )


def _srgb_channel_to_linear(channel_255: int) -> float:
    c = channel_255 / 255.0
    if c <= 0.04045:
        return c / 12.92
    return ((c + 0.055) / 1.055) ** 2.4


def relative_luminance(color: RGBA) -> float:
    return (
        0.2126 * _srgb_channel_to_linear(color.r)
        + 0.7152 * _srgb_channel_to_linear(color.g)
        + 0.0722 * _srgb_channel_to_linear(color.b)
    )


def wcag_contrast_ratio(fg: RGBA, bg: RGBA) -> float:
    """Compute WCAG 2.1 contrast ratio between foreground and opaque background."""
    effective_fg = composite_over(fg, bg)
    l_fg = relative_luminance(effective_fg)
    l_bg = relative_luminance(bg)
    lighter = max(l_fg, l_bg)
    darker = min(l_fg, l_bg)
    return (lighter + 0.05) / (darker + 0.05)


def to_camel_case(parts: list[str]) -> str:
    words: list[str] = []
    for part in parts:
        for seg in part.replace("/", "-").split("-"):
            if seg:
                words.append(seg)
    if not words:
        return ""
    return words[0] + "".join(w[0].upper() + w[1:] for w in words[1:])


def _scan_domain_leakage(data: Any, source_name: str, path: str = "") -> None:
    if isinstance(data, dict):
        for key, value in data.items():
            key_path = f"{path}.{key}" if path else str(key)
            if FORBIDDEN_DOMAIN_RE.search(str(key)):
                raise TokenValidationError(
                    f"Forbidden domain term in key '{key_path}' of {source_name}"
                )
            _scan_domain_leakage(value, source_name, key_path)
    elif isinstance(data, list):
        for idx, item in enumerate(data):
            _scan_domain_leakage(item, source_name, f"{path}[{idx}]")
    elif isinstance(data, str):
        match = FORBIDDEN_DOMAIN_RE.search(data)
        if match:
            raise TokenValidationError(
                f"Forbidden domain term '{match.group(0)}' in {source_name} at '{path}'"
            )


def _load_json(path: Path) -> dict[str, Any]:
    if not path.is_file():
        raise TokenValidationError(f"Missing required token file: {path}")
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise TokenValidationError(f"Invalid JSON in {path}: {exc}") from exc
    if not isinstance(data, dict):
        raise TokenValidationError(f"Expected top-level JSON object in {path}")
    return data


def _flatten_two_level(mapping: dict[str, Any], prefix: str, context: str) -> dict[str, dict[str, Any]]:
    result: dict[str, dict[str, Any]] = {}
    for group_name, group_val in mapping.items():
        if group_name.startswith("$"):
            continue
        if not isinstance(group_val, dict):
            raise TokenValidationError(f"{context}: expected group object at '{group_name}'")
        for leaf_name, leaf_val in group_val.items():
            if leaf_name.startswith("$"):
                continue
            if not isinstance(leaf_val, dict) or "$value" not in leaf_val:
                raise TokenValidationError(
                    f"{context}: expected DTCG token with '$value' at '{group_name}.{leaf_name}'"
                )
            full_key = f"{prefix}.{group_name}.{leaf_name}" if prefix else f"{group_name}.{leaf_name}"
            result[full_key] = leaf_val
    return result


@dataclass(frozen=True)
class ResolvedTheme:
    slug: str
    figma_collection: str
    swift_name: str
    kotlin_name: str
    opaque_surfaces_required: bool
    tokens: dict[str, RGBA]
    aliases: dict[str, str]
    scalars: dict[str, float]
    contrast_report: dict[str, float]


@dataclass(frozen=True)
class ResolvedPresetTheme:
    preset_id: str
    display_name: str
    mode_slug: str
    swift_name: str
    kotlin_name: str
    appearance: str
    opaque_surfaces_required: bool
    tokens: dict[str, RGBA]
    raw_preset_tokens: dict[str, RGBA]
    scalars: dict[str, float]
    route_solid: bool
    contrast_report: dict[str, float]


@dataclass(frozen=True)
class ValidatedTokens:
    primitives: dict[str, RGBA]
    themes: dict[str, ResolvedTheme]
    presets: dict[tuple[str, str], ResolvedPresetTheme]
    metrics: dict[str, float]
    metric_types: dict[str, str]
    font_families: dict[str, str]
    font_sizes: dict[str, float]
    text_styles: dict[str, dict[str, Any]]
    text_styles_v2: dict[str, dict[str, Any]]
    elevation: dict[str, dict[str, Any]]
    surface_glass: dict[str, dict[str, Any]]
    manifest: dict[str, Any]
    variable_count: int


def _with_alpha(color: RGBA, alpha_255: int) -> RGBA:
    return RGBA(r=color.r, g=color.g, b=color.b, a=alpha_255)


def _augment_legacy_theme_colors(slug: str, base_tokens: dict[str, RGBA]) -> dict[str, RGBA]:
    """Attach TraVerse 3.0 46 semantic tokens + Cartography 3.0 keys onto base themes."""
    is_dark = slug == "atlas-dark"
    is_sunlight = slug == "sunlight-hud"
    full = dict(base_tokens)
    full["surface.canvas"] = base_tokens["surface.base"]
    full["surface.primary"] = base_tokens["surface.card"]
    full["surface.glass"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0xFA)
        if is_sunlight
        else (RGBA(0x11, 0x15, 0x1E, 0xC7) if is_dark else RGBA(0xFF, 0xFF, 0xFF, 0xC7))
    )
    full["surface.glass-border"] = (
        RGBA(0x00, 0x00, 0x00, 0x3D)
        if is_sunlight
        else (RGBA(0xFF, 0xFF, 0xFF, 0x1C) if is_dark else RGBA(0x0D, 0x11, 0x17, 0x17))
    )
    full["surface.glass-stroke"] = full["surface.glass-border"]
    full["surface.glass-specular"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0x00)
        if is_sunlight
        else (RGBA(0xFF, 0xFF, 0xFF, 0x2E) if is_dark else RGBA(0xFF, 0xFF, 0xFF, 0xEB))
    )
    full["surface.sunken"] = (
        RGBA(0xEE, 0xF1, 0xF6, 0xFF)
        if is_sunlight
        else (RGBA(0x0D, 0x10, 0x17, 0xFF) if is_dark else RGBA(0xEB, 0xF0, 0xF5, 0xFF))
    )
    full["surface.scrim"] = (
        RGBA(0x00, 0x00, 0x00, 0x8C)
        if is_sunlight
        else (RGBA(0x02, 0x04, 0x08, 0xA3) if is_dark else RGBA(0x0D, 0x11, 0x17, 0x5C))
    )
    full["surface.hud-base"] = base_tokens["surface.base"]
    full["surface.hud-card"] = base_tokens["surface.card"]
    full["border.separator"] = (
        RGBA(0x00, 0x00, 0x00, 0x2E)
        if is_sunlight
        else (RGBA(0xFF, 0xFF, 0xFF, 0x12) if is_dark else RGBA(0x0D, 0x11, 0x17, 0x12))
    )
    full["border.control"] = (
        RGBA(0x00, 0x00, 0x00, 0xFF)
        if is_sunlight
        else (RGBA(0xFF, 0xFF, 0xFF, 0x29) if is_dark else RGBA(0x0D, 0x11, 0x17, 0x29))
    )
    full["ink.tertiary"] = base_tokens["ink.muted"]
    full["ink.disabled"] = (
        RGBA(0x6B, 0x72, 0x80, 0xFF)
        if is_sunlight
        else (RGBA(0x4E, 0x58, 0x6B, 0xFF) if is_dark else RGBA(0x98, 0xA2, 0xB3, 0xFF))
    )
    full["accent.primary"] = base_tokens["accent.corridor"]
    full["accent.primary-pressed"] = (
        RGBA(0x00, 0x1C, 0x59, 0xFF)
        if is_sunlight
        else (RGBA(0x3A, 0x80, 0xEB, 0xFF) if is_dark else RGBA(0x00, 0x3D, 0xB8, 0xFF))
    )
    full["accent.primary-soft"] = (
        RGBA(0x00, 0x2A, 0x80, 0x24)
        if is_sunlight
        else (RGBA(0x4F, 0x95, 0xFF, 0x26) if is_dark else RGBA(0x00, 0x52, 0xE6, 0x1C))
    )
    full["accent.primary-tint"] = full["accent.primary-soft"]
    full["accent.secondary"] = (
        RGBA(0x9A, 0x34, 0x00, 0xFF)
        if is_sunlight
        else (RGBA(0x2D, 0xD4, 0xBF, 0xFF) if is_dark else RGBA(0xC9, 0x46, 0x12, 0xFF))
    )
    full["accent.secondary-soft"] = (
        RGBA(0x9A, 0x34, 0x00, 0x24)
        if is_sunlight
        else (RGBA(0x2D, 0xD4, 0xBF, 0x24) if is_dark else RGBA(0xC9, 0x46, 0x12, 0x1F))
    )
    full["accent.fog-frontier"] = base_tokens["map.frontier-stroke"]
    full["accent.fog-glow"] = base_tokens["map.frontier-halo"]
    full["accent.route-primary"] = base_tokens["map.planned-route"]
    full["accent.route-casing"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0xFF)
        if is_sunlight
        else (RGBA(0x09, 0x0B, 0x10, 0xF2) if is_dark else RGBA(0xFF, 0xFF, 0xFF, 0xF2))
    )
    full["accent.route-alt"] = (
        RGBA(0x37, 0x41, 0x51, 0xE6)
        if is_sunlight
        else (RGBA(0x64, 0x78, 0x96, 0xBF) if is_dark else RGBA(0x64, 0x74, 0x8B, 0xB8))
    )
    full["status.ok"] = base_tokens["accent.record-green"]
    full["status.ok-soft"] = (
        RGBA(0x00, 0x4D, 0x33, 0x24)
        if is_sunlight
        else (RGBA(0x34, 0xD3, 0x99, 0x24) if is_dark else RGBA(0x0E, 0x7A, 0x55, 0x1F))
    )
    full["status.warn"] = base_tokens["accent.amber"]
    full["status.warn-soft"] = (
        RGBA(0x7C, 0x3F, 0x00, 0x26)
        if is_sunlight
        else (RGBA(0xFB, 0xBF, 0x24, 0x26) if is_dark else RGBA(0xB2, 0x5E, 0x09, 0x21))
    )
    full["status.danger"] = base_tokens["accent.timer-red"]
    full["status.danger-soft"] = (
        RGBA(0x7A, 0x00, 0x12, 0x24)
        if is_sunlight
        else (RGBA(0xFB, 0x71, 0x85, 0x26) if is_dark else RGBA(0xC8, 0x1E, 0x32, 0x1F))
    )
    full["hud.maneuver-arrow"] = base_tokens["hud.maneuver-ink"]
    full["hud.timer-accent"] = base_tokens["accent.timer-red"]
    full["hud.climb-low"] = base_tokens["accent.corridor"] if (is_dark or is_sunlight) else base_tokens["accent.record-green"]
    full["hud.climb-med"] = base_tokens["accent.amber"]
    full["hud.climb-high"] = base_tokens["accent.timer-red"]
    full["wear.ok"] = full["status.ok"]
    full["wear.ok-tint"] = full["status.ok-soft"]
    full["wear.soon"] = full["status.warn"]
    full["wear.soon-tint"] = full["status.warn-soft"]
    full["wear.overdue"] = full["status.danger"]
    full["wear.overdue-tint"] = full["status.danger-soft"]

    full["map.land"] = base_tokens["map.ground"]
    full["map.fog-fill"] = base_tokens["map.fog"]
    full["map.fog-frontier"] = base_tokens["map.frontier-stroke"]
    full["map.road-major"] = base_tokens["map.road-fill"]
    full["map.relief-contour"] = base_tokens["map.contour"]
    full["map.relief-shadow"] = (
        RGBA(0x37, 0x41, 0x51, 0x24)
        if is_sunlight
        else (RGBA(0x02, 0x04, 0x08, 0x52) if is_dark else RGBA(0x5B, 0x66, 0x78, 0x1F))
    )
    full["map.relief-highlight"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0x4D)
        if is_sunlight
        else (RGBA(0x47, 0x5D, 0x85, 0x24) if is_dark else RGBA(0xFF, 0xFF, 0xFF, 0x42))
    )
    full["map.relief-tint-high"] = (
        RGBA(0xCB, 0xD5, 0xE1, 0x1A)
        if is_sunlight
        else (RGBA(0x23, 0x32, 0x4D, 0x24) if is_dark else RGBA(0xCB, 0xD5, 0xE1, 0x1F))
    )
    full["map.building"] = (
        RGBA(0xD8, 0xDF, 0xE8, 0xFF)
        if is_sunlight
        else (RGBA(0x1C, 0x26, 0x3A, 0xFF) if is_dark else RGBA(0xE2, 0xDD, 0xD3, 0xFF))
    )
    full["map.building-low"] = (
        RGBA(0xD8, 0xDF, 0xE8, 0xFF)
        if is_sunlight
        else (RGBA(0x16, 0x1E, 0x2E, 0xFF) if is_dark else RGBA(0xEA, 0xE5, 0xDA, 0xFF))
    )
    full["map.building-mid"] = (
        RGBA(0xD8, 0xDF, 0xE8, 0xFF)
        if is_sunlight
        else (RGBA(0x1C, 0x26, 0x3A, 0xFF) if is_dark else RGBA(0xE2, 0xDD, 0xD3, 0xFF))
    )
    full["map.building-high"] = (
        RGBA(0xD8, 0xDF, 0xE8, 0xFF)
        if is_sunlight
        else (RGBA(0x25, 0x32, 0x4B, 0xFF) if is_dark else RGBA(0xF1, 0xEE, 0xE8, 0xFF))
    )
    full["map.building-shadow"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x02, 0x04, 0x09, 0x61) if is_dark else RGBA(0x1A, 0x22, 0x30, 0x17))
    )
    full["map.building-outline"] = (
        RGBA(0xAE, 0xB9, 0xC7, 0xFF)
        if is_sunlight
        else (RGBA(0x2E, 0x3D, 0x59, 0xA6) if is_dark else RGBA(0xCF, 0xC9, 0xBC, 0xFF))
    )
    full["map.landuse-residential"] = (
        RGBA(0xF4, 0xF6, 0xF9, 0xFF)
        if is_sunlight
        else (RGBA(0x11, 0x17, 0x26, 0xFF) if is_dark else RGBA(0xEE, 0xEB, 0xE4, 0xFF))
    )
    full["map.landuse-industrial"] = (
        RGBA(0xED, 0xF0, 0xF5, 0xFF)
        if is_sunlight
        else (RGBA(0x0F, 0x14, 0x20, 0xFF) if is_dark else RGBA(0xE7, 0xE5, 0xDF, 0xFF))
    )
    full["map.forest"] = (
        RGBA(0xCB, 0xE0, 0xCC, 0xFF)
        if is_sunlight
        else (RGBA(0x0D, 0x1F, 0x1A, 0xFF) if is_dark else RGBA(0xB8, 0xD8, 0xBD, 0xFF))
    )
    full["map.forest-outline"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x1D, 0x3B, 0x32, 0x47) if is_dark else RGBA(0x9E, 0xC4, 0xA6, 0x38))
    )
    full["map.grass"] = (
        RGBA(0xE5, 0xF1, 0xE5, 0xFF)
        if is_sunlight
        else (RGBA(0x14, 0x29, 0x22, 0xFF) if is_dark else RGBA(0xE2, 0xF0, 0xDC, 0xFF))
    )
    full["map.sand"] = (
        RGBA(0xF0, 0xEF, 0xE7, 0xFF)
        if is_sunlight
        else (RGBA(0x1A, 0x1E, 0x26, 0xFF) if is_dark else RGBA(0xEF, 0xEC, 0xE3, 0xFF))
    )
    full["map.water-shallow-rim"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x18, 0x3B, 0x63, 0x7A) if is_dark else RGBA(0xD4, 0xEA, 0xFB, 0x7A))
    )
    full["map.water-depth-shadow"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x06, 0x13, 0x26, 0x52) if is_dark else RGBA(0x6D, 0x9A, 0xC2, 0x3D))
    )
    full["map.road-motorway"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0xFF)
        if is_sunlight
        else (RGBA(0x33, 0x41, 0x5C, 0xFF) if is_dark else RGBA(0xF9, 0xE5, 0xB7, 0xFF))
    )
    full["map.road-motorway-casing"] = (
        RGBA(0x94, 0xA3, 0xB8, 0xFF)
        if is_sunlight
        else (RGBA(0x08, 0x0C, 0x15, 0xFF) if is_dark else RGBA(0xD6, 0xBC, 0x85, 0xFF))
    )
    full["map.road-primary"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0xFF)
        if is_sunlight
        else (RGBA(0x28, 0x34, 0x4B, 0xFF) if is_dark else RGBA(0xFD, 0xF6, 0xE3, 0xFF))
    )
    full["map.road-primary-casing"] = (
        RGBA(0xA3, 0xB1, 0xC2, 0xFF)
        if is_sunlight
        else (RGBA(0x0A, 0x0E, 0x18, 0xFF) if is_dark else RGBA(0xDD, 0xD3, 0xBC, 0xFF))
    )
    full["map.road-minor"] = (
        RGBA(0xE5, 0xE9, 0xF0, 0xFF)
        if is_sunlight
        else (RGBA(0x18, 0x20, 0x30, 0xFF) if is_dark else RGBA(0xFA, 0xF9, 0xF6, 0xFF))
    )
    full["map.road-minor-casing"] = (
        RGBA(0xC2, 0xCB, 0xD6, 0xFF)
        if is_sunlight
        else (RGBA(0x0C, 0x10, 0x18, 0xFF) if is_dark else RGBA(0xE2, 0xE7, 0xEE, 0xFF))
    )
    full["map.road-service"] = (
        RGBA(0xEE, 0xF1, 0xF6, 0xBF)
        if is_sunlight
        else (RGBA(0x13, 0x1A, 0x28, 0xB0) if is_dark else RGBA(0xF3, 0xF1, 0xEC, 0xBF))
    )
    full["map.path"] = (
        RGBA(0x7C, 0x87, 0x98, 0xFF)
        if is_sunlight
        else (RGBA(0x2E, 0x41, 0x52, 0xFF) if is_dark else RGBA(0xB8, 0xAE, 0xA0, 0xFF))
    )
    full["map.rail"] = (
        RGBA(0x7B, 0x85, 0x94, 0xFF)
        if is_sunlight
        else (RGBA(0x2B, 0x35, 0x48, 0xFF) if is_dark else RGBA(0xA8, 0xB3, 0xC2, 0xFF))
    )
    full["map.bridge-casing"] = (
        RGBA(0x64, 0x74, 0x8B, 0xFF)
        if is_sunlight
        else (RGBA(0x06, 0x08, 0x0E, 0xFF) if is_dark else RGBA(0xB4, 0xBF, 0xCE, 0xFF))
    )
    full["map.bridge-shadow"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x00, 0x00, 0x00, 0x52) if is_dark else RGBA(0x00, 0x00, 0x00, 0x24))
    )
    full["map.fog-cloud-macro"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x1E, 0x2C, 0x4A, 0x3D) if is_dark else RGBA(0xFF, 0xFF, 0xFF, 0x4D))
    )
    full["map.fog-cloud-wisp"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x2E, 0x42, 0x6B, 0x24) if is_dark else RGBA(0xF4, 0xF8, 0xFD, 0x2E))
    )
    full["map.fog-cloud-rim"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x16, 0x23, 0x3D, 0x42) if is_dark else RGBA(0xFF, 0xFF, 0xFF, 0x38))
    )
    full["map.fog-frontier-bloom"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x2D, 0xD4, 0xBF, 0x33) if is_dark else RGBA(0xE0, 0x5A, 0x22, 0x24))
    )
    full["map.light-sun"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0xFF)
        if is_sunlight
        else (RGBA(0x8A, 0xB4, 0xF8, 0xFF) if is_dark else RGBA(0xFF, 0xF3, 0xDC, 0xFF))
    )
    full["map.relief-terrace"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x18, 0x23, 0x36, 0xFF) if is_dark else RGBA(0xE6, 0xE1, 0xD5, 0xFF))
    )
    full["map.sky-horizon-top"] = (
        RGBA(0x00, 0x00, 0x00, 0x00)
        if is_sunlight
        else (RGBA(0x0B, 0x13, 0x24, 0xEB) if is_dark else RGBA(0xEA, 0xF0, 0xF8, 0xD9))
    )
    full["map.label-primary"] = (
        RGBA(0x00, 0x00, 0x00, 0xFF)
        if is_sunlight
        else (RGBA(0xE6, 0xEC, 0xF5, 0xFF) if is_dark else RGBA(0x16, 0x1E, 0x29, 0xFF))
    )
    full["map.label-secondary"] = (
        RGBA(0x1E, 0x24, 0x2E, 0xFF)
        if is_sunlight
        else (RGBA(0x9A, 0xA5, 0xB8, 0xFF) if is_dark else RGBA(0x4B, 0x58, 0x6B, 0xFF))
    )
    full["map.label-halo"] = (
        RGBA(0xFF, 0xFF, 0xFF, 0xF5)
        if is_sunlight
        else (RGBA(0x09, 0x0B, 0x10, 0xEB) if is_dark else RGBA(0xF5, 0xF7, 0xFA, 0xEB))
    )
    full["map.label-water"] = (
        RGBA(0x00, 0x3D, 0x73, 0xFF)
        if is_sunlight
        else (RGBA(0x76, 0xBC, 0xEF, 0xFF) if is_dark else RGBA(0x16, 0x4E, 0x7A, 0xFF))
    )
    full["map.label-park"] = (
        RGBA(0x00, 0x4D, 0x33, 0xFF)
        if is_sunlight
        else (RGBA(0x5E, 0xD4, 0xA8, 0xFF) if is_dark else RGBA(0x0E, 0x66, 0x47, 0xFF))
    )
    full["map.label-transit"] = (
        RGBA(0x1E, 0x24, 0x2E, 0xFF)
        if is_sunlight
        else (RGBA(0xA6, 0xB4, 0xC9, 0xFF) if is_dark else RGBA(0x3E, 0x4C, 0x60, 0xFF))
    )
    full["map.route-casing"] = full["accent.route-casing"]
    full["map.route-stroke"] = base_tokens["map.planned-route"]
    full["map.track-active"] = base_tokens["map.track"]
    full["map.pin-fill"] = full["accent.primary"]
    full["map.pin-ink"] = base_tokens["ink.on-accent"]
    full["map.pin-border"] = (
        RGBA(0x09, 0x0B, 0x10, 0xFF) if is_dark else RGBA(0xFF, 0xFF, 0xFF, 0xFF)
    )
    return full


def _build_preset_full_colors(
    preset_id: str,
    mode_slug: str,
    appearance: str,
    raw: dict[str, RGBA],
) -> dict[str, RGBA]:
    """Map TraVerse 3.0 preset tokens onto the complete unified TvColorTokens surface."""
    is_dark = appearance == "dark"
    is_sunlight = mode_slug == "sunlight-hud"
    full = dict(raw)

    # Surface compatibility aliases
    full["surface.base"] = raw["surface.canvas"]
    full["surface.card"] = raw["surface.primary"]
    full["surface.dock"] = raw["surface.primary"]
    full["surface.glass-stroke"] = raw["surface.glass-border"]
    full["surface.atlas-dock"] = raw["surface.hud-base"]
    full["surface.atlas-card"] = raw["surface.hud-card"]
    full["surface.inverse-pill"] = raw["ink.primary"]

    # Border compatibility aliases
    full["border.separator"] = raw["border.subtle"]
    full["border.atlas-subtle"] = raw["border.subtle"]

    # Ink compatibility aliases
    full["ink.muted"] = raw["ink.tertiary"]

    # Accent & Status compatibility aliases
    full["accent.primary-tint"] = raw["accent.primary-soft"]
    full["accent.corridor"] = raw["accent.primary"]
    full["accent.cobalt-tint"] = (
        RGBA(0xE6, 0xEF, 0xFC, 0xFF)
        if is_sunlight
        else (RGBA(0x10, 0x1E, 0x38, 0xFF) if is_dark else RGBA(0xE6, 0xEF, 0xFC, 0xFF))
    )
    full["accent.amber"] = raw["status.warn"]
    full["accent.amber-ink"] = RGBA(0x09, 0x0B, 0x10, 0xFF) if is_dark else raw["ink.primary"]
    full["accent.amber-tint"] = (
        RGBA(0xFC, 0xEE, 0xE7, 0xFF)
        if is_sunlight
        else (RGBA(0x2D, 0x22, 0x0D, 0xFF) if is_dark else RGBA(0xFC, 0xEE, 0xE7, 0xFF))
    )
    full["accent.amber-border"] = raw["ink.primary"] if is_sunlight else raw["status.warn"]
    full["accent.record-green"] = raw["status.ok"]
    full["accent.record-green-tint"] = (
        RGBA(0xE5, 0xF3, 0xEE, 0xFF)
        if is_sunlight
        else (RGBA(0x0F, 0x29, 0x21, 0xFF) if is_dark else RGBA(0xE5, 0xF3, 0xEE, 0xFF))
    )
    full["accent.timer-red"] = raw["status.danger"]
    full["accent.timer-red-tint"] = (
        RGBA(0xFB, 0xE8, 0xEB, 0xFF)
        if is_sunlight
        else (RGBA(0x32, 0x15, 0x1C, 0xFF) if is_dark else RGBA(0xFB, 0xE8, 0xEB, 0xFF))
    )

    # Wear compatibility aliases (strictly mapped to TraVerse 3.0 status tokens)
    full["wear.ok"] = raw["status.ok"]
    full["wear.ok-tint"] = raw["status.ok-soft"]
    full["wear.soon"] = raw["status.warn"]
    full["wear.soon-tint"] = raw["status.warn-soft"]
    full["wear.overdue"] = raw["status.danger"]
    full["wear.overdue-tint"] = raw["status.danger-soft"]

    # HUD compatibility aliases
    full["hud.timer-red"] = raw["hud.timer-accent"]
    full["hud.metric-accent"] = raw["accent.secondary"]

    # Map & Cartography 3.0 compatibility aliases
    full["map.ground"] = raw["map.land"]
    full["map.road-fill"] = raw["map.road-major"]
    full["map.fog"] = raw["map.fog-fill"]
    full["map.frontier-stroke"] = raw["map.fog-frontier"]
    full["map.contour"] = raw["map.relief-contour"]
    full["map.planned-route"] = raw["accent.route-primary"]
    full["map.route-highlight"] = raw["accent.route-primary"]
    full["map.corridor-stroke"] = raw["accent.primary"]
    full["map.track"] = raw["map.track-active"]
    return full


def _verify_no_legacy_palette_leaks(label: str, colors: dict[str, RGBA]) -> None:
    leaks = [
        f"{k}={v.hex_canonical}"
        for k, v in sorted(colors.items())
        if v.hex_rgb in FORBIDDEN_LEGACY_HEXES
    ]
    if leaks:
        raise TokenValidationError(
            f"{label}: forbidden legacy v2 palette hexes detected: {', '.join(leaks)}"
        )


def _verify_preset_wcag(
    preset_id: str,
    mode_slug: str,
    raw: dict[str, RGBA],
    full: dict[str, RGBA],
) -> dict[str, float]:
    """Validate TraVerse 3.0 WCAG 2.1 AA/AAA contrast, Sunlight HUD >= 12:1, and zero legacy leaks."""
    label = f"{preset_id}/{mode_slug}"
    is_sunlight = mode_slug == "sunlight-hud"

    _verify_no_legacy_palette_leaks(label, raw)

    # HUD & primary backing surfaces MUST ALWAYS be strictly opaque (alpha == 1.0) in every mode
    for hud_bg in ("surface.canvas", "surface.primary", "surface.elevated", "surface.sunken", "surface.hud-base", "surface.hud-card", "hud.maneuver-bg"):
        c = raw[hud_bg]
        if c.a != 255:
            raise TokenValidationError(
                f"{label}: surface '{hud_bg}' must be strictly opaque (alpha == 1.0), got {c.hex_canonical}"
            )

    if is_sunlight:
        for key in sorted(SUNLIGHT_REQUIRED_OPAQUE_KEYS):
            rgba = full.get(key)
            if rgba is not None and rgba.a != 255:
                raise TokenValidationError(
                    f"SunlightHUD opacity violation in {label}: '{key}' has alpha={rgba.alpha:.3f} "
                    f"({rgba.hex_canonical}); SunlightHUD backing/solid token must be strictly opaque (alpha == 1.0)"
                )
        glass = raw["surface.glass"]
        if glass.alpha < 0.98:
            raise TokenValidationError(
                f"SunlightHUD opacity violation in {label}: 'surface.glass' has alpha={glass.alpha:.3f}; "
                "must be >= 0.98 (#FFFFFFFA)"
            )
        for key in sorted(SUNLIGHT_ZERO_NOISE_KEYS):
            rgba = raw.get(key)
            if rgba is None:
                raise TokenValidationError(
                    f"SunlightHUD zero-noise violation in {label}: missing required token '{key}'"
                )
            if rgba.a != 0:
                raise TokenValidationError(
                    f"SunlightHUD zero-noise violation in {label}: '{key}' has alpha={rgba.alpha:.3f} "
                    f"({rgba.hex_canonical}); cloud/shadow/sky/terrace tokens must have alpha == 0.0 in SunlightHUD"
                )

    rules: list[tuple[str, str, float]] = [
        ("ink.primary", "surface.canvas", 20.0 if is_sunlight else 15.0),
        ("ink.primary", "surface.primary", 20.0 if is_sunlight else 15.0),
        ("ink.primary", "surface.hud-base", 20.0 if is_sunlight else 15.0),
        ("ink.primary", "surface.hud-card", 20.0 if is_sunlight else 15.0),
        ("ink.secondary", "surface.canvas", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.primary", 12.0 if is_sunlight else 7.0),
        ("ink.tertiary", "surface.primary", 12.0 if is_sunlight else 4.5),
        ("ink.inverse", "surface.inverse-pill", 20.0 if is_sunlight else 15.0),
        ("ink.on-accent", "accent.primary", 12.0 if is_sunlight else 4.8),
        ("ink.on-accent", "accent.primary-pressed", 12.0 if is_sunlight else 4.5),
        ("accent.primary", "surface.primary", 12.0 if is_sunlight else 4.5),
        ("accent.secondary", "surface.primary", 7.0 if is_sunlight else 4.5),
        ("status.ok", "surface.primary", 7.0 if is_sunlight else 4.5),
        ("status.warn", "surface.primary", 7.0 if is_sunlight else 4.5),
        ("status.danger", "surface.primary", 7.0 if is_sunlight else 4.5),
        ("hud.maneuver-ink", "hud.maneuver-bg", 12.0 if is_sunlight else 4.8),
        ("hud.maneuver-arrow", "hud.maneuver-bg", 12.0 if is_sunlight else 4.8),
        (
            ("accent.amber", "surface.primary", 7.0)
            if mode_slug == "atlas-dark"
            else ("accent.amber-ink", "accent.amber-tint", 12.0)
        ),
    ]

    report: dict[str, float] = {}
    failures: list[str] = []
    for fg_key, bg_key, min_ratio in rules:
        fg = full[fg_key]
        bg = full[bg_key]
        ratio = wcag_contrast_ratio(fg, bg)
        report[f"{fg_key}_on_{bg_key}"] = round(ratio, 2)
        if ratio < min_ratio:
            failures.append(
                f"{label}: WCAG contrast failure for '{fg_key}' ({fg.hex_canonical}) on "
                f"'{bg_key}' ({bg.hex_canonical}) = {ratio:.2f}:1 < required {min_ratio:.1f}:1"
            )

    # Verify TvHoldActionButton resting contrast (ink.primary over accent.primary-soft composited on surface.hud-base)
    hold_bg = composite_over(full["accent.primary-soft"], full["surface.hud-base"])
    hold_ratio = wcag_contrast_ratio(full["ink.primary"], hold_bg)
    report["ink.primary_on_accent.primary-soft"] = round(hold_ratio, 2)
    if hold_ratio < 10.0:
        failures.append(
            f"{label}: WCAG contrast failure for resting hold button 'ink.primary' on "
            f"'accent.primary-soft' = {hold_ratio:.2f}:1 < required 10.0:1"
        )

    # Verify offline cartographic label readability against composited map.label-halo over map.land
    label_halo_bg = composite_over(full["map.label-halo"], full["map.land"])
    label_rules: tuple[tuple[str, float], ...] = (
        ("map.label-primary", 7.0),
        ("map.label-secondary", 4.5),
        ("map.label-water", 4.5),
        ("map.label-park", 4.5),
        ("map.label-transit", 4.5),
    )
    for fg_key, min_ratio in label_rules:
        fg = full[fg_key]
        ratio = wcag_contrast_ratio(fg, label_halo_bg)
        report[f"{fg_key}_on_map.label-halo"] = round(ratio, 2)
        if ratio < min_ratio:
            failures.append(
                f"{label}: WCAG contrast failure for '{fg_key}' ({fg.hex_canonical}) on "
                f"'map.label-halo' ({full['map.label-halo'].hex_canonical} over {full['map.land'].hex_canonical}) "
                f"= {ratio:.2f}:1 < required {min_ratio:.1f}:1"
            )
    # River labels use a water-matched halo; verify map.label-water directly over map.water >= 4.5:1
    water_lbl_ratio = wcag_contrast_ratio(full["map.label-water"], full["map.water"])
    report["map.label-water_on_map.water"] = round(water_lbl_ratio, 2)
    if water_lbl_ratio < 4.5:
        failures.append(
            f"{label}: WCAG contrast failure for 'map.label-water' ({full['map.label-water'].hex_canonical}) on "
            f"'map.water' ({full['map.water'].hex_canonical}) = {water_lbl_ratio:.2f}:1 < required 4.5:1"
        )
    if failures:
        raise TokenValidationError("\n".join(failures))
    return report


def _verify_theme_wcag(theme_slug: str, resolved: dict[str, RGBA]) -> dict[str, float]:
    """Validate WCAG 2.1 contrast ratios, zero legacy leaks, and strict SunlightHUD opacity."""
    is_sunlight = theme_slug == "sunlight-hud"
    _verify_no_legacy_palette_leaks(theme_slug, resolved)

    if is_sunlight:
        for key, rgba in resolved.items():
            if key in SUNLIGHT_REQUIRED_OPAQUE_KEYS and rgba.a != 255:
                raise TokenValidationError(
                    f"SunlightHUD opacity violation: '{key}' has alpha={rgba.alpha:.3f} "
                    f"({rgba.hex_canonical}); all SunlightHUD backing/solid tokens must be strictly opaque (alpha == 1.0)"
                )

    # Ensure backing surfaces themselves are opaque before contrast verification
    for bg_key in (
        "surface.base",
        "surface.dock",
        "surface.card",
        "surface.atlas-dock",
        "surface.atlas-card",
        "surface.inverse-pill",
        "accent.amber-tint",
        "hud.maneuver-bg",
    ):
        bg_rgba = resolved[bg_key]
        if bg_rgba.a != 255:
            raise TokenValidationError(
                f"{theme_slug}: backing surface '{bg_key}' must be opaque (alpha == 1.0), got {bg_rgba.hex_canonical}"
            )

    rules: list[tuple[str, str, float]] = [
        ("ink.primary", "surface.base", 20.0 if is_sunlight else 15.0),
        ("ink.primary", "surface.dock", 20.0 if is_sunlight else 15.0),
        ("ink.primary", "surface.card", 20.0 if is_sunlight else 15.0),
        ("ink.primary", "surface.atlas-dock", 20.0 if is_sunlight else 15.0),
        ("ink.primary", "surface.atlas-card", 18.0 if is_sunlight else 14.0),
        ("ink.secondary", "surface.base", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.dock", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.card", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.atlas-dock", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.atlas-card", 12.0 if is_sunlight else 6.5),
        ("ink.muted", "surface.base", 12.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.dock", 12.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.card", 12.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.atlas-dock", 12.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.atlas-card", 11.0 if is_sunlight else 4.5),
        ("ink.inverse", "surface.inverse-pill", 20.0 if is_sunlight else 15.0),
        ("accent.amber-ink", "accent.amber-tint", 12.0 if is_sunlight else 12.0) if not (theme_slug == "atlas-dark") else ("accent.amber", "surface.dock", 7.0),
        ("hud.maneuver-ink", "hud.maneuver-bg", 12.0 if is_sunlight else 4.8),
        ("hud.timer-red", "surface.atlas-dock", 7.0 if is_sunlight else 4.5),
        ("hud.metric-accent", "surface.atlas-dock", 7.0 if is_sunlight else 4.5),
        ("ink.on-accent", "accent.corridor", 12.0 if is_sunlight else 4.8),
        ("ink.on-accent", "accent.record-green", 7.0 if is_sunlight else 4.5),
        ("ink.on-accent", "accent.timer-red", 7.0 if is_sunlight else 4.5),
    ]

    report: dict[str, float] = {}
    failures: list[str] = []
    for fg_key, bg_key, min_ratio in rules:
        fg = resolved[fg_key]
        bg = resolved[bg_key]
        ratio = wcag_contrast_ratio(fg, bg)
        pair_label = f"{fg_key}_on_{bg_key}"
        report[pair_label] = round(ratio, 2)
        if ratio < min_ratio:
            failures.append(
                f"{theme_slug}: WCAG contrast failure for '{fg_key}' ({fg.hex_canonical}) on "
                f"'{bg_key}' ({bg.hex_canonical}) = {ratio:.2f}:1 < required {min_ratio:.1f}:1"
            )

    if failures:
        raise TokenValidationError("\n".join(failures))
    return report


def validate_tokens(package_root: Path) -> ValidatedTokens:
    tokens_dir = package_root / "tokens"
    primitives_raw = _load_json(tokens_dir / "primitives.json")
    metrics_raw = _load_json(tokens_dir / "metrics.json")
    typography_raw = _load_json(tokens_dir / "typography.json")
    elevation_raw = _load_json(tokens_dir / "elevation.json")
    manifest_raw = _load_json(tokens_dir / "figma-sync-manifest.json")

    _scan_domain_leakage(primitives_raw, "tokens/primitives.json")
    _scan_domain_leakage(metrics_raw, "tokens/metrics.json")
    _scan_domain_leakage(typography_raw, "tokens/typography.json")
    _scan_domain_leakage(elevation_raw, "tokens/elevation.json")
    _scan_domain_leakage(manifest_raw, "tokens/figma-sync-manifest.json")

    # 1. Primitives (37)
    prim_section = primitives_raw.get("color", {}).get("primitives")
    if not isinstance(prim_section, dict):
        raise TokenValidationError("tokens/primitives.json missing 'color.primitives'")
    prim_flat = _flatten_two_level(prim_section, "color.primitives", "tokens/primitives.json")
    primitives: dict[str, RGBA] = {
        key: parse_hex_color(meta["$value"], f"primitives.{key}")
        for key, meta in prim_flat.items()
    }
    if len(primitives) != EXPECTED_PRIMITIVE_COUNT:
        raise TokenValidationError(
            f"Expected {EXPECTED_PRIMITIVE_COUNT} Color/Primitives tokens, found {len(primitives)}"
        )

    # 2. Themes (27 x 3 = 81) + 100% key parity + alias resolution + WCAG/opacity
    raw_themes: dict[str, dict[str, dict[str, Any]]] = {}
    theme_meta: dict[str, tuple[str, str, str, bool]] = {}
    for slug, figma_col, swift_name, kotlin_name, rel_path in THEME_FILES:
        data = _load_json(tokens_dir / rel_path)
        _scan_domain_leakage(data, f"tokens/{rel_path}")
        ext = data.get("$extensions", {}).get("com.traverse.theme", {})
        opaque_req = bool(ext.get("opaqueSurfacesRequired", slug == "sunlight-hud"))
        if slug == "sunlight-hud" and not opaque_req:
            raise TokenValidationError("themes/sunlight-hud.json must set opaqueSurfacesRequired=true")
        flat = _flatten_two_level(data, "", f"tokens/{rel_path}")
        raw_themes[slug] = flat
        theme_meta[slug] = (figma_col, swift_name, kotlin_name, opaque_req)

    # Verify 100% key parity across all 3 themes
    reference_slug = THEME_FILES[0][0]
    reference_keys = set(raw_themes[reference_slug].keys())
    parity_errors: list[str] = []
    for slug, _, _, _, _ in THEME_FILES[1:]:
        current_keys = set(raw_themes[slug].keys())
        missing = sorted(reference_keys - current_keys)
        extra = sorted(current_keys - reference_keys)
        if missing:
            parity_errors.append(
                f"Theme key parity error: '{slug}' is missing keys present in '{reference_slug}': {', '.join(missing)}"
            )
        if extra:
            parity_errors.append(
                f"Theme key parity error: '{slug}' has extra keys not in '{reference_slug}': {', '.join(extra)}"
            )
    if parity_errors:
        raise TokenValidationError("\n".join(parity_errors))

    if len(reference_keys) != EXPECTED_THEME_TOKEN_COUNT:
        raise TokenValidationError(
            f"Expected {EXPECTED_THEME_TOKEN_COUNT} semantic tokens per theme, found {len(reference_keys)}"
        )

    # Resolve aliases & scalars, and verify WCAG + SunlightHUD opacity
    resolved_themes: dict[str, ResolvedTheme] = {}
    for slug, figma_col, swift_name, kotlin_name, _ in THEME_FILES:
        flat = raw_themes[slug]
        resolved_colors: dict[str, RGBA] = {}
        aliases: dict[str, str] = {}
        scalars: dict[str, float] = {}
        for key, meta in flat.items():
            raw_val = meta["$value"]
            token_type = meta.get("$type", "color")
            if token_type == "number":
                if not isinstance(raw_val, (int, float)) or isinstance(raw_val, bool):
                    raise TokenValidationError(f"themes/{slug}: '{key}' must be a numeric float")
                scalars[key] = float(raw_val)
                continue
            if not isinstance(raw_val, str):
                raise TokenValidationError(f"themes/{slug}: '{key}' must be an alias string")
            alias_match = ALIAS_RE.match(raw_val.strip())
            if not alias_match:
                raise TokenValidationError(
                    f"themes/{slug}: '{key}' must reference a Color/Primitives alias like "
                    f"'{{color.primitives.porcelain.0}}', got '{raw_val}'"
                )
            target = alias_match.group(1)
            if target not in primitives:
                raise TokenValidationError(
                    f"themes/{slug}: '{key}' references unknown primitive '{target}'"
                )
            resolved_colors[key] = primitives[target]
            aliases[key] = target

        if scalars.get("map.hex-interior-opacity", -1.0) != 0.0:
            raise TokenValidationError(
                f"themes/{slug}: 'map.hex-interior-opacity' must be strictly 0.0 (C2 frontier-only invariant)"
            )

        contrast_report = _verify_theme_wcag(slug, resolved_colors)
        if slug == "sunlight-hud":
            augmented_sunlight = _augment_legacy_theme_colors(slug, resolved_colors)
            for zn_key in sorted(SUNLIGHT_ZERO_NOISE_KEYS):
                zn_rgba = augmented_sunlight.get(zn_key)
                if zn_rgba is None or zn_rgba.a != 0:
                    raise TokenValidationError(
                        f"SunlightHUD zero-noise violation in base theme '{slug}': '{zn_key}' must have alpha == 0.0"
                    )
        _, _, _, opaque_req = theme_meta[slug]
        resolved_themes[slug] = ResolvedTheme(
            slug=slug,
            figma_collection=figma_col,
            swift_name=swift_name,
            kotlin_name=kotlin_name,
            opaque_surfaces_required=opaque_req,
            tokens=resolved_colors,
            aliases=aliases,
            scalars=scalars,
            contrast_report=contrast_report,
        )

    # 3. Metrics (34: spacing + space1..8 + concentric radii + touch + safe-area)
    metrics_section = metrics_raw.get("metrics")
    if not isinstance(metrics_section, dict):
        raise TokenValidationError("tokens/metrics.json missing 'metrics'")
    metrics_flat = _flatten_two_level(metrics_section, "metrics", "tokens/metrics.json")
    metrics: dict[str, float] = {}
    metric_types: dict[str, str] = {}
    for key, meta in metrics_flat.items():
        val = meta["$value"]
        if not isinstance(val, (int, float)) or isinstance(val, bool) or val <= 0:
            raise TokenValidationError(f"metrics.{key}: expected positive number, got {val!r}")
        metrics[key] = float(val)
        metric_types[key] = str(meta.get("$type", "dimension"))
    if len(metrics) != EXPECTED_METRICS_COUNT:
        raise TokenValidationError(f"Expected {EXPECTED_METRICS_COUNT} Metrics tokens, found {len(metrics)}")

    # Ergonomic minimums & TraVerse 3.0 concentric geometry invariants
    if metrics.get("metrics.touch.min", 0) < 44:
        raise TokenValidationError("metrics.touch.min must be >= 44pt")
    if metrics.get("metrics.touch.hud-secondary", 0) < 52:
        raise TokenValidationError("metrics.touch.hud-secondary must be >= 52pt")
    if metrics.get("metrics.touch.hud-primary", 0) < 64:
        raise TokenValidationError("metrics.touch.hud-primary must be >= 64pt")
    if metrics.get("metrics.radius.dock", 0) - metrics.get("metrics.space.1", 0) != metrics.get("metrics.radius.dock-pill", -1):
        raise TokenValidationError("Concentric geometry violation: radius.dock - space.1 must equal radius.dock-pill")
    if metrics.get("metrics.radius.sheet", 0) - metrics.get("metrics.space.4", 0) != metrics.get("metrics.radius.inner-card", -1):
        raise TokenValidationError("Concentric geometry violation: radius.sheet - space.4 must equal radius.inner-card")
    if metrics.get("metrics.radius.sheet", 0) - metrics.get("metrics.space.4", 0) != metrics.get("metrics.radius.button-lg", -1):
        raise TokenValidationError("Concentric geometry violation: radius.sheet - space.4 must equal radius.button-lg")

    # Cartography 3.5 thin H3 stroke curve & interior hex facet invariants
    fw_curve = [
        metrics.get("metrics.cartography.frontier-width-z10", 0),
        metrics.get("metrics.cartography.frontier-width-z12", 0),
        metrics.get("metrics.cartography.frontier-width-z14", 0),
        metrics.get("metrics.cartography.frontier-width-z15", 0),
        metrics.get("metrics.cartography.frontier-width-z17", 0),
    ]
    if not all(fw_curve[i] < fw_curve[i + 1] for i in range(len(fw_curve) - 1)):
        raise TokenValidationError(f"Cartography 3.5 frontier width curve must strictly increase with zoom: {fw_curve}")
    if metrics.get("metrics.cartography.frontier-width-sunlight-z10", 0) >= metrics.get("metrics.cartography.frontier-width-sunlight-z17", 0):
        raise TokenValidationError("Cartography 3.5 SunlightHUD frontier width curve must increase from z10 to z17")
    if metrics.get("metrics.cartography.hex-facet-width-min", 0) >= metrics.get("metrics.cartography.hex-facet-width-max", 0):
        raise TokenValidationError("Cartography 3.5 hex-facet-width-min must be less than hex-facet-width-max")
    if not (0.0 < metrics.get("metrics.cartography.hex-facet-opacity", 0) <= 0.15):
        raise TokenValidationError("Cartography 3.5 hex-facet-opacity must be in (0.0, 0.15]")
    if metrics.get("metrics.cartography.frontier-miter-limit", 0) < 1.2:
        raise TokenValidationError("Cartography 3.5 frontier-miter-limit must be >= 1.2 (> 1/sin(60deg))")

    # 4. Typography (11 variables + 11 textStyles)
    typo_section = typography_raw.get("typography")
    if not isinstance(typo_section, dict):
        raise TokenValidationError("tokens/typography.json missing 'typography'")
    typo_flat = _flatten_two_level(typo_section, "typography", "tokens/typography.json")
    font_families: dict[str, str] = {}
    font_sizes: dict[str, float] = {}
    for key, meta in typo_flat.items():
        val = meta["$value"]
        if key.startswith("typography.font-family."):
            if not isinstance(val, str) or not val.strip():
                raise TokenValidationError(f"{key}: expected non-empty font family string")
            font_families[key] = val.strip()
        elif key.startswith("typography.font-size."):
            if not isinstance(val, (int, float)) or isinstance(val, bool) or val <= 0:
                raise TokenValidationError(f"{key}: expected positive font size")
            font_sizes[key] = float(val)
        else:
            raise TokenValidationError(f"Unexpected typography variable group in '{key}'")
    if len(font_families) + len(font_sizes) != EXPECTED_TYPOGRAPHY_VAR_COUNT:
        raise TokenValidationError(
            f"Expected {EXPECTED_TYPOGRAPHY_VAR_COUNT} Typography variables, found {len(font_families) + len(font_sizes)}"
        )

    raw_text_styles = typography_raw.get("textStyles")
    if not isinstance(raw_text_styles, dict) or len(raw_text_styles) != EXPECTED_TEXT_STYLE_COUNT:
        raise TokenValidationError(
            f"tokens/typography.json must define exactly {EXPECTED_TEXT_STYLE_COUNT} textStyles"
        )

    def _resolve_text_styles(raw_styles: dict[str, Any], section_label: str) -> dict[str, dict[str, Any]]:
        out: dict[str, dict[str, Any]] = {}
        for style_key, style in raw_styles.items():
            fam_ref = style["fontFamily"]
            fam_match = ALIAS_RE.match(fam_ref) if isinstance(fam_ref, str) else None
            if fam_match:
                target = fam_match.group(1)
                if target not in font_families:
                    raise TokenValidationError(f"{section_label}.{style_key}: unknown fontFamily alias '{target}'")
                fam_val = font_families[target]
            else:
                fam_val = str(fam_ref)

            size_ref = style["fontSize"]
            if isinstance(size_ref, str):
                size_match = ALIAS_RE.match(size_ref)
                if not size_match or size_match.group(1) not in font_sizes:
                    raise TokenValidationError(f"{section_label}.{style_key}: unknown fontSize alias '{size_ref}'")
                size_val = font_sizes[size_match.group(1)]
            else:
                size_val = float(size_ref)

            out[style_key] = {
                "figmaStyle": style["figmaStyle"],
                "fontFamily": fam_val,
                "fontWeight": int(style["fontWeight"]),
                "fontSize": size_val,
                "lineHeight": float(style["lineHeight"]),
                "letterSpacing": float(style["letterSpacing"]),
                "tabularNums": bool(style["tabularNums"]),
                "slashedZero": bool(style["slashedZero"]),
                "uppercase": bool(style["uppercase"]),
                "swiftTextStyle": str(style["swiftTextStyle"]),
                "hudDynamicTypeMaxScale": (
                    float(style["hudDynamicTypeMaxScale"])
                    if style.get("hudDynamicTypeMaxScale") is not None
                    else None
                ),
            }
        return out

    resolved_text_styles = _resolve_text_styles(raw_text_styles, "textStyles")

    raw_text_styles_v2 = typography_raw.get("textStylesV2")
    if not isinstance(raw_text_styles_v2, dict) or len(raw_text_styles_v2) != EXPECTED_TEXT_STYLE_V2_COUNT:
        raise TokenValidationError(
            f"tokens/typography.json must define exactly {EXPECTED_TEXT_STYLE_V2_COUNT} textStylesV2"
        )
    resolved_text_styles_v2 = _resolve_text_styles(raw_text_styles_v2, "textStylesV2")
    if resolved_text_styles_v2["button-label"]["uppercase"]:
        raise TokenValidationError("textStylesV2.button-label must be Sentence case (uppercase == false)")
    if resolved_text_styles_v2["hud-speed-hero"]["fontSize"] != 64.0:
        raise TokenValidationError("textStylesV2.hud-speed-hero must be 64pt")
    if resolved_text_styles_v2["hud-maneuver-distance"]["fontSize"] != 30.0:
        raise TokenValidationError("textStylesV2.hud-maneuver-distance must be 30pt")

    # 4b. TraVerse 2.0 3-Theme Visual Presets (Cube / Horizon / Vice x Day / Dark / SunlightHUD)
    raw_presets: dict[str, dict[str, Any]] = {}
    preset_flat_keys: dict[str, set[str]] = {}
    for preset_id, _, _, _, _, rel_path in PRESET_FILES:
        pdata = _load_json(tokens_dir / rel_path)
        _scan_domain_leakage(pdata, f"tokens/{rel_path}")
        raw_presets[preset_id] = pdata
        flat = _flatten_two_level(pdata, "", f"tokens/{rel_path}")
        preset_flat_keys[preset_id] = set(flat.keys())

    ref_preset_id = PRESET_FILES[0][0]
    ref_preset_keys = preset_flat_keys[ref_preset_id]
    preset_parity_errors: list[str] = []
    for preset_id, _, _, _, _, _ in PRESET_FILES[1:]:
        cur_keys = preset_flat_keys[preset_id]
        missing = sorted(ref_preset_keys - cur_keys)
        extra = sorted(cur_keys - ref_preset_keys)
        if missing:
            preset_parity_errors.append(
                f"Preset key parity error: '{preset_id}' is missing keys from '{ref_preset_id}': {', '.join(missing)}"
            )
        if extra:
            preset_parity_errors.append(
                f"Preset key parity error: '{preset_id}' has extra keys not in '{ref_preset_id}': {', '.join(extra)}"
            )
    if preset_parity_errors:
        raise TokenValidationError("\n".join(preset_parity_errors))

    resolved_presets: dict[tuple[str, str], ResolvedPresetTheme] = {}
    for preset_id, display_name, swift_prefix, kotlin_prefix, default_mode, rel_path in PRESET_FILES:
        pdata = raw_presets[preset_id]
        ext = pdata.get("$extensions", {}).get("com.traverse.theme", {})
        base_appearance = str(ext.get("appearance", "light"))
        mode_overrides = ext.get("modeOverrides", {})
        flat_base = _flatten_two_level(pdata, "", f"tokens/{rel_path}")

        base_colors: dict[str, RGBA] = {}
        base_scalars: dict[str, float] = {}
        base_bools: dict[str, bool] = {}
        for key, meta in flat_base.items():
            val = meta["$value"]
            ttype = meta.get("$type", "color")
            if ttype == "color":
                base_colors[key] = parse_hex_color(val, f"{preset_id}.{key}")
            elif ttype in ("number", "dimension"):
                if not isinstance(val, (int, float)) or isinstance(val, bool):
                    raise TokenValidationError(f"{preset_id}.{key}: expected number, got {val!r}")
                base_scalars[key] = float(val)
            elif ttype == "boolean":
                if not isinstance(val, bool):
                    raise TokenValidationError(f"{preset_id}.{key}: expected boolean, got {val!r}")
                base_bools[key] = val

        for mode_slug, mode_suffix, _, _ in PRESET_MODES:
            override = mode_overrides.get(mode_slug, {}) if isinstance(mode_overrides, dict) else {}
            mode_colors = dict(base_colors)
            mode_scalars = dict(base_scalars)
            mode_bools = dict(base_bools)
            appearance = str(override.get("appearance", base_appearance))
            opaque_req = bool(override.get("opaqueSurfacesRequired", mode_slug == "sunlight-hud"))

            for group_name, group_dict in override.items():
                if not isinstance(group_dict, dict):
                    continue
                for leaf_name, leaf_val in group_dict.items():
                    full_key = f"{group_name}.{leaf_name}"
                    if full_key in mode_colors:
                        mode_colors[full_key] = parse_hex_color(
                            leaf_val, f"{preset_id}/{mode_slug}.{full_key}"
                        )
                    elif full_key in mode_scalars:
                        mode_scalars[full_key] = float(leaf_val)
                    elif full_key in mode_bools:
                        mode_bools[full_key] = bool(leaf_val)

            if mode_scalars.get("map.hex-interior-opacity", -1.0) != 0.0:
                raise TokenValidationError(
                    f"{preset_id}/{mode_slug}: 'map.hex-interior-opacity' must be strictly 0.0"
                )
            if not mode_bools.get("map.route-solid", False):
                raise TokenValidationError(
                    f"{preset_id}/{mode_slug}: 'map.route-solid' must be true (solid 2-layer route invariant)"
                )
            if mode_scalars.get("map.route-casing-width", 0.0) <= mode_scalars.get("map.route-width", 0.0):
                raise TokenValidationError(
                    f"{preset_id}/{mode_slug}: 'map.route-casing-width' must exceed 'map.route-width'"
                )

            full_colors = _build_preset_full_colors(preset_id, mode_slug, appearance, mode_colors)
            contrast_report = _verify_preset_wcag(preset_id, mode_slug, mode_colors, full_colors)
            resolved_presets[(preset_id, mode_slug)] = ResolvedPresetTheme(
                preset_id=preset_id,
                display_name=display_name,
                mode_slug=mode_slug,
                swift_name=f"{swift_prefix}{mode_suffix}",
                kotlin_name=f"{display_name}{mode_suffix}",
                appearance=appearance,
                opaque_surfaces_required=opaque_req,
                tokens=full_colors,
                raw_preset_tokens=mode_colors,
                scalars=mode_scalars,
                route_solid=mode_bools["map.route-solid"],
                contrast_report=contrast_report,
            )

    # 5. Elevation (3 effect styles + surfaceGlass)
    elevation_styles = elevation_raw.get("elevation")
    surface_glass = elevation_raw.get("surfaceGlass")
    if not isinstance(elevation_styles, dict) or len(elevation_styles) != 3:
        raise TokenValidationError("tokens/elevation.json must define exactly 3 elevation styles")
    if not isinstance(surface_glass, dict):
        raise TokenValidationError("tokens/elevation.json missing 'surfaceGlass'")
    if surface_glass.get("ios26Glass", {}).get("allowedInSunlightHud", True):
        raise TokenValidationError("surfaceGlass.ios26Glass must set allowedInSunlightHud=false")
    if surface_glass.get("iosLegacyMaterial", {}).get("allowedInSunlightHud", True):
        raise TokenValidationError("surfaceGlass.iosLegacyMaterial must set allowedInSunlightHud=false")
    if float(surface_glass.get("reduceTransparencyFallback", {}).get("opacity", 0.0)) != 1.0:
        raise TokenValidationError("surfaceGlass.reduceTransparencyFallback.opacity must be 1.0")

    # 6. Total variable count & Figma sync manifest parity
    all_source_paths: set[str] = set()
    all_source_paths.update(primitives.keys())
    for slug, rt in resolved_themes.items():
        for k in rt.tokens.keys():
            all_source_paths.add(f"themes.{slug}.{k}")
        for k in rt.scalars.keys():
            all_source_paths.add(f"themes.{slug}.{k}")
    all_source_paths.update(metrics.keys())
    all_source_paths.update(font_families.keys())
    all_source_paths.update(font_sizes.keys())

    if len(all_source_paths) != EXPECTED_TOTAL_VARIABLES:
        raise TokenValidationError(
            f"Expected {EXPECTED_TOTAL_VARIABLES} total Figma variables, found {len(all_source_paths)}"
        )

    if manifest_raw.get("figmaFileId") != EXPECTED_FIGMA_FILE_ID:
        raise TokenValidationError(
            f"figma-sync-manifest.json figmaFileId mismatch: expected '{EXPECTED_FIGMA_FILE_ID}', "
            f"got '{manifest_raw.get('figmaFileId')}'"
        )
    if manifest_raw.get("changelogRev") != EXPECTED_CHANGELOG_REV:
        raise TokenValidationError(
            f"figma-sync-manifest.json changelogRev mismatch: expected '{EXPECTED_CHANGELOG_REV}', "
            f"got '{manifest_raw.get('changelogRev')}'"
        )

    manifest_vars = manifest_raw.get("variables")
    if not isinstance(manifest_vars, list) or len(manifest_vars) != EXPECTED_TOTAL_VARIABLES:
        raise TokenValidationError(
            f"figma-sync-manifest.json must list exactly {EXPECTED_TOTAL_VARIABLES} variables, "
            f"found {len(manifest_vars) if isinstance(manifest_vars, list) else 'invalid'}"
        )

    manifest_paths: set[str] = set()
    for entry in manifest_vars:
        tpath = entry.get("tokenPath")
        if not isinstance(tpath, str) or not tpath:
            raise TokenValidationError("figma-sync-manifest.json contains variable without tokenPath")
        if tpath in manifest_paths:
            raise TokenValidationError(f"figma-sync-manifest.json contains duplicate tokenPath '{tpath}'")
        manifest_paths.add(tpath)
        scopes = entry.get("scopes", [])
        if "ALL_SCOPES" in scopes:
            raise TokenValidationError(f"figma-sync-manifest.json: '{tpath}' must not use ALL_SCOPES")
        # Verify value/alias alignment
        if tpath.startswith("color.primitives."):
            expected_hex = primitives[tpath].hex_canonical
            manifest_rgba = parse_hex_color(entry.get("value", ""), f"manifest.{tpath}")
            if manifest_rgba.hex_canonical != expected_hex:
                raise TokenValidationError(
                    f"figma-sync-manifest.json value drift at '{tpath}': "
                    f"manifest has {manifest_rgba.hex_canonical}, primitives.json has {expected_hex}"
                )
        elif tpath.startswith("themes."):
            parts = tpath.split(".", 2)
            theme_slug, semantic_key = parts[1], parts[2]
            if theme_slug in resolved_themes and semantic_key in resolved_themes[theme_slug].aliases:
                expected_alias = resolved_themes[theme_slug].aliases[semantic_key]
                if entry.get("aliasOf") != expected_alias:
                    raise TokenValidationError(
                        f"figma-sync-manifest.json alias drift at '{tpath}': "
                        f"manifest has '{entry.get('aliasOf')}', theme has '{expected_alias}'"
                    )
            elif theme_slug in resolved_themes and semantic_key in resolved_themes[theme_slug].scalars:
                expected_scalar = resolved_themes[theme_slug].scalars[semantic_key]
                if float(entry.get("value", -1.0)) != expected_scalar:
                    raise TokenValidationError(
                        f"figma-sync-manifest.json scalar drift at '{tpath}': "
                        f"manifest has {entry.get('value')!r}, theme has {expected_scalar}"
                    )

    missing_in_manifest = sorted(all_source_paths - manifest_paths)
    extra_in_manifest = sorted(manifest_paths - all_source_paths)
    if missing_in_manifest or extra_in_manifest:
        msgs = []
        if missing_in_manifest:
            msgs.append(f"missing from figma-sync-manifest.json: {', '.join(missing_in_manifest)}")
        if extra_in_manifest:
            msgs.append(f"extra in figma-sync-manifest.json: {', '.join(extra_in_manifest)}")
        raise TokenValidationError("Figma manifest parity error: " + "; ".join(msgs))

    return ValidatedTokens(
        primitives=primitives,
        themes=resolved_themes,
        presets=resolved_presets,
        metrics=metrics,
        metric_types=metric_types,
        font_families=font_families,
        font_sizes=font_sizes,
        text_styles=resolved_text_styles,
        text_styles_v2=resolved_text_styles_v2,
        elevation=elevation_styles,
        surface_glass=surface_glass,
        manifest=manifest_raw,
        variable_count=len(all_source_paths),
    )


def render_compiled_tokens_json(vt: ValidatedTokens) -> str:
    presets_payload: dict[str, Any] = {}
    for preset_id, display_name, _, _, default_mode, _ in PRESET_FILES:
        modes_out: dict[str, Any] = {}
        for mode_slug, _, _, _ in PRESET_MODES:
            rp = vt.presets[(preset_id, mode_slug)]
            modes_out[mode_slug] = {
                "appearance": rp.appearance,
                "opaqueSurfacesRequired": rp.opaque_surfaces_required,
                "wcagContrast": rp.contrast_report,
                "routeSolid": rp.route_solid,
                "scalars": {k: v for k, v in sorted(rp.scalars.items())},
                "tokens": {
                    tk: {
                        "hex": rgba.hex_canonical,
                        "r": rgba.red,
                        "g": rgba.green,
                        "b": rgba.blue,
                        "alpha": rgba.alpha,
                    }
                    for tk, rgba in sorted(rp.raw_preset_tokens.items())
                },
            }
        presets_payload[preset_id] = {
            "displayName": display_name,
            "defaultMode": default_mode,
            "modes": modes_out,
        }

    payload = {
        "schemaVersion": "3.0.0",
        "generatedNote": "DO NOT EDIT — GENERATED FROM tokens/",
        "figmaSync": {
            "figmaFileId": vt.manifest["figmaFileId"],
            "changelogRev": vt.manifest["changelogRev"],
            "variableCount": vt.variable_count,
            "pages": vt.manifest["pages"],
            "sections": vt.manifest["sections"],
        },
        "primitives": {
            k: {
                "hex": v.hex_canonical,
                "r": v.red,
                "g": v.green,
                "b": v.blue,
                "alpha": v.alpha,
            }
            for k, v in sorted(vt.primitives.items())
        },
        "themes": {
            slug: {
                "figmaCollection": rt.figma_collection,
                "opaqueSurfacesRequired": rt.opaque_surfaces_required,
                "wcagContrast": rt.contrast_report,
                "tokens": {
                    tk: {
                        "alias": rt.aliases[tk],
                        "hex": rgba.hex_canonical,
                        "r": rgba.red,
                        "g": rgba.green,
                        "b": rgba.blue,
                        "alpha": rgba.alpha,
                    }
                    for tk, rgba in sorted(rt.tokens.items())
                },
                "scalars": {k: v for k, v in sorted(rt.scalars.items())},
            }
            for slug, rt in vt.themes.items()
        },
        "presets": presets_payload,
        "metrics": {k: v for k, v in sorted(vt.metrics.items())},
        "typography": {
            "fontFamilies": {k: v for k, v in sorted(vt.font_families.items())},
            "fontSizes": {k: v for k, v in sorted(vt.font_sizes.items())},
            "textStyles": vt.text_styles,
            "textStylesV2": vt.text_styles_v2,
        },
        "elevation": vt.elevation,
        "surfaceGlass": vt.surface_glass,
    }
    return json.dumps(payload, indent=2, ensure_ascii=False) + "\n"


def _cartography_geometry_scalars(metrics: dict[str, float], is_sunlight: bool) -> dict[str, float]:
    """Resolve Cartography 3.5 H3 frontier width curve and interior hex facet scalars for a theme mode."""
    sun_z10 = metrics["metrics.cartography.frontier-width-sunlight-z10"]
    sun_z17 = metrics["metrics.cartography.frontier-width-sunlight-z17"]
    sun_span = sun_z17 - sun_z10
    return {
        "frontierWidthZ10": sun_z10 if is_sunlight else metrics["metrics.cartography.frontier-width-z10"],
        "frontierWidthZ12": round(sun_z10 + sun_span * 0.25, 3) if is_sunlight else metrics["metrics.cartography.frontier-width-z12"],
        "frontierWidthZ14": round(sun_z10 + sun_span * 0.50, 3) if is_sunlight else metrics["metrics.cartography.frontier-width-z14"],
        "frontierWidthZ15": round(sun_z10 + sun_span * 0.75, 3) if is_sunlight else metrics["metrics.cartography.frontier-width-z15"],
        "frontierWidthZ17": sun_z17 if is_sunlight else metrics["metrics.cartography.frontier-width-z17"],
        "hexFacetWidthMin": metrics["metrics.cartography.hex-facet-width-min"],
        "hexFacetWidthMax": metrics["metrics.cartography.hex-facet-width-max"],
        "hexFacetMinZoom": metrics["metrics.cartography.hex-facet-min-zoom"],
        "hexFacetOpacity": 0.0 if is_sunlight else metrics["metrics.cartography.hex-facet-opacity"],
        "frontierMiterLimit": metrics["metrics.cartography.frontier-miter-limit"],
    }


def render_map_tokens_json(vt: ValidatedTokens) -> str:
    map_keys = (
        ("fog", "map.fog"),
        ("fogCloudMacro", "map.fog-cloud-macro"),
        ("fogCloudWisp", "map.fog-cloud-wisp"),
        ("fogCloudRim", "map.fog-cloud-rim"),
        ("fogFrontierBloom", "map.fog-frontier-bloom"),
        ("privacyZone", "map.privacy-zone"),
        ("routeHighlight", "map.route-highlight"),
        ("corridorStroke", "map.corridor-stroke"),
        ("ground", "map.ground"),
        ("landuseResidential", "map.landuse-residential"),
        ("landuseIndustrial", "map.landuse-industrial"),
        ("forest", "map.forest"),
        ("forestOutline", "map.forest-outline"),
        ("park", "map.park"),
        ("grass", "map.grass"),
        ("sand", "map.sand"),
        ("water", "map.water"),
        ("waterStroke", "map.water-stroke"),
        ("waterShallowRim", "map.water-shallow-rim"),
        ("waterDepthShadow", "map.water-depth-shadow"),
        ("building", "map.building"),
        ("buildingLow", "map.building-low"),
        ("buildingMid", "map.building-mid"),
        ("buildingHigh", "map.building-high"),
        ("buildingShadow", "map.building-shadow"),
        ("buildingOutline", "map.building-outline"),
        ("roadMotorway", "map.road-motorway"),
        ("roadMotorwayCasing", "map.road-motorway-casing"),
        ("roadPrimary", "map.road-primary"),
        ("roadPrimaryCasing", "map.road-primary-casing"),
        ("roadFill", "map.road-fill"),
        ("roadCasing", "map.road-casing"),
        ("roadMinor", "map.road-minor"),
        ("roadMinorCasing", "map.road-minor-casing"),
        ("roadService", "map.road-service"),
        ("path", "map.path"),
        ("cycleway", "map.cycleway"),
        ("rail", "map.rail"),
        ("bridgeCasing", "map.bridge-casing"),
        ("bridgeShadow", "map.bridge-shadow"),
        ("lightSun", "map.light-sun"),
        ("reliefTerrace", "map.relief-terrace"),
        ("skyHorizonTop", "map.sky-horizon-top"),
        ("contour", "map.contour"),
        ("labelPrimary", "map.label-primary"),
        ("labelSecondary", "map.label-secondary"),
        ("labelHalo", "map.label-halo"),
        ("labelWater", "map.label-water"),
        ("labelPark", "map.label-park"),
        ("labelTransit", "map.label-transit"),
        ("frontierStroke", "map.frontier-stroke"),
        ("frontierHalo", "map.frontier-halo"),
        ("reliefShadow", "map.relief-shadow"),
        ("reliefHighlight", "map.relief-highlight"),
        ("reliefTintHigh", "map.relief-tint-high"),
        ("reliefContour", "map.relief-contour"),
        ("track", "map.track"),
        ("plannedRoute", "map.planned-route"),
        ("routeCasing", "map.route-casing"),
        ("routeAlt", "accent.route-alt"),
        ("pinFill", "map.pin-fill"),
        ("pinInk", "map.pin-ink"),
        ("pinBorder", "map.pin-border"),
    )

    def _serialize_map_dict(
        color_map: dict[str, RGBA],
        hex_interior_opacity: float,
        is_sunlight: bool,
        route_width: float = 5.5,
        route_casing_width: float = 10.0,
        route_solid: bool = True,
    ) -> dict[str, Any]:
        theme_map: dict[str, Any] = {}
        for out_name, token_key in map_keys:
            rgba = color_map[token_key]
            theme_map[out_name] = {
                "token": token_key.replace(".", "/"),
                "hex": rgba.hex_canonical,
                "hexRgb": rgba.hex_rgb,
                "r": rgba.red,
                "g": rgba.green,
                "b": rgba.blue,
                "alpha": rgba.alpha,
                "rgbaArray": [rgba.red, rgba.green, rgba.blue, rgba.alpha],
            }
        theme_map["hexInteriorOpacity"] = hex_interior_opacity
        theme_map["routeWidth"] = route_width
        theme_map["routeCasingWidth"] = route_casing_width
        theme_map["routeSolid"] = route_solid
        theme_map.update(_cartography_geometry_scalars(vt.metrics, is_sunlight=is_sunlight))
        return theme_map

    themes_out: dict[str, Any] = {}
    for slug, rt in vt.themes.items():
        full_colors = _augment_legacy_theme_colors(slug, rt.tokens)
        themes_out[slug] = _serialize_map_dict(
            full_colors,
            rt.scalars["map.hex-interior-opacity"],
            is_sunlight=(slug == "sunlight-hud"),
        )

    presets_out: dict[str, Any] = {}
    for preset_id, _, _, _, _, _ in PRESET_FILES:
        presets_out[preset_id] = {}
        for mode_slug, _, _, _ in PRESET_MODES:
            rp = vt.presets[(preset_id, mode_slug)]
            presets_out[preset_id][mode_slug] = _serialize_map_dict(
                rp.tokens,
                rp.scalars["map.hex-interior-opacity"],
                is_sunlight=(mode_slug == "sunlight-hud"),
                route_width=rp.scalars["map.route-width"],
                route_casing_width=rp.scalars["map.route-casing-width"],
                route_solid=rp.route_solid,
            )

    payload = {
        "schemaVersion": "3.0.0",
        "generatedNote": "DO NOT EDIT — GENERATED FROM tokens/",
        "figmaChangelogRev": vt.manifest["changelogRev"],
        "themes": themes_out,
        "presets": presets_out,
    }
    return json.dumps(payload, indent=2, ensure_ascii=False) + "\n"


def _semantic_color_keys(vt: ValidatedTokens) -> list[str]:
    ordered: list[str] = []
    sample = _augment_legacy_theme_colors("atlas-light", vt.themes["atlas-light"].tokens)
    for group in ALL_COLOR_GROUPS:
        group_keys = sorted(k for k in sample.keys() if k.startswith(f"{group}."))
        ordered.extend(group_keys)
    return ordered


def _swift_prop_name(dot_key: str) -> str:
    parts = dot_key.split(".")
    if parts[0] in ("metrics", "typography"):
        parts = parts[1:]
    return to_camel_case(parts)


def _swift_rgba_literal(rgba: RGBA) -> str:
    return (
        f'TvColorRGBA(red: {rgba.red:.6f}, green: {rgba.green:.6f}, '
        f'blue: {rgba.blue:.6f}, alpha: {rgba.alpha:.6f}, hex: "{rgba.hex_canonical}")'
    )


def render_swift(vt: ValidatedTokens) -> str:
    color_keys = _semantic_color_keys(vt)
    metric_keys = sorted(vt.metrics.keys())
    lines: list[str] = [
        GENERATED_HEADER,
        f"// Source: Figma {vt.manifest['figmaFileId']} ({vt.manifest['changelogRev']}), {vt.variable_count} variables.",
        "",
        "import Foundation",
        "#if canImport(CoreGraphics)",
        "import CoreGraphics",
        "public typealias TvDimension = CGFloat",
        "#else",
        "public typealias TvDimension = Double",
        "#endif",
        "#if canImport(SwiftUI)",
        "import SwiftUI",
        "#endif",
        "",
        "public enum TvThemeMode: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {",
        '    case atlasLight = "atlas-light"',
        '    case atlasDark = "atlas-dark"',
        '    case sunlightHud = "sunlight-hud"',
        "",
        "    public var id: String { rawValue }",
        "",
        "    public var displayName: String {",
        "        switch self {",
        '        case .atlasLight: return "Atlas Light"',
        '        case .atlasDark: return "Atlas Dark"',
        '        case .sunlightHud: return "Sunlight HUD"',
        "        }",
        "    }",
        "",
        "    public var requiresOpaqueSurfaces: Bool {",
        "        self == .sunlightHud",
        "    }",
        "}",
        "",
        "public enum TvVisualPreset: String, CaseIterable, Codable, Sendable, Equatable, Hashable, Identifiable {",
        '    case alabaster = "alabaster"',
        '    case alpine = "alpine"',
        '    case obsidian = "obsidian"',
        "",
        "    // Backward-compatible TraVerse 2.0 aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)",
        "    public static let cube: TvVisualPreset = .alabaster",
        "    public static let horizon: TvVisualPreset = .alpine",
        "    public static let vice: TvVisualPreset = .obsidian",
        "",
        "    public static func fromStorageCode(_ raw: String?) -> TvVisualPreset? {",
        "        guard let normalized = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),",
        "              !normalized.isEmpty else { return nil }",
        "        switch normalized {",
        '        case "alabaster", "cube": return .alabaster',
        '        case "alpine", "horizon": return .alpine',
        '        case "obsidian", "vice": return .obsidian',
        "        default: return nil",
        "        }",
        "    }",
        "",
        "    public init(from decoder: Decoder) throws {",
        "        let container = try decoder.singleValueContainer()",
        "        let raw = try container.decode(String.self)",
        "        guard let resolved = TvVisualPreset.fromStorageCode(raw) else {",
        "            throw DecodingError.dataCorruptedError(",
        "                in: container,",
        '                debugDescription: "Unknown TvVisualPreset value: \\(raw)"',
        "            )",
        "        }",
        "        self = resolved",
        "    }",
        "",
        "    public var id: String { rawValue }",
        "",
        "    public var displayName: String {",
        "        switch self {",
        '        case .alabaster: return "Alabaster"',
        '        case .alpine: return "Alpine"',
        '        case .obsidian: return "Obsidian"',
        "        }",
        "    }",
        "",
        "    public var defaultMode: TvThemeMode {",
        "        switch self {",
        "        case .alabaster, .alpine: return .atlasLight",
        "        case .obsidian: return .atlasDark",
        "        }",
        "    }",
        "}",
        "",
        "public struct TvColorRGBA: Sendable, Equatable, Hashable {",
        "    public let red: Double",
        "    public let green: Double",
        "    public let blue: Double",
        "    public let alpha: Double",
        "    public let hex: String",
        "",
        "    public init(red: Double, green: Double, blue: Double, alpha: Double, hex: String) {",
        "        self.red = red",
        "        self.green = green",
        "        self.blue = blue",
        "        self.alpha = alpha",
        "        self.hex = hex",
        "    }",
        "",
        "    #if canImport(SwiftUI)",
        "    public var color: Color {",
        "        Color(.sRGB, red: red, green: green, blue: blue, opacity: alpha)",
        "    }",
        "    #endif",
        "}",
        "",
        "// WHY / INVARIANT: Large token aggregates use immutable reference storage so TvTheme and",
        "// @Environment(\\.tvTheme) stay 8-byte pointers and never overflow iOS's 1 MB Debug stack.",
        "public struct TvColorRGBATokens: Sendable, Equatable, Hashable {",
        "    private final class Storage: Sendable {",
    ]
    for k in color_keys:
        lines.append(f"        let {_swift_prop_name(k)}: TvColorRGBA")
    lines.append("")
    init_params = ",\n        ".join(f"{_swift_prop_name(k)}: TvColorRGBA" for k in color_keys)
    storage_init_params = ",\n            ".join(f"{_swift_prop_name(k)}: TvColorRGBA" for k in color_keys)
    lines.append(f"        init(\n            {storage_init_params}\n        ) {{")
    for k in color_keys:
        prop = _swift_prop_name(k)
        lines.append(f"            self.{prop} = {prop}")
    lines.append("        }")
    lines.append("    }")
    lines.append("")
    lines.append("    private let storage: Storage")
    lines.append("")
    for k in color_keys:
        prop = _swift_prop_name(k)
        lines.append(f"    public var {prop}: TvColorRGBA {{ storage.{prop} }}")
    lines.append("")
    lines.append(f"    public init(\n        {init_params}\n    ) {{")
    storage_init_args = ",\n            ".join(f"{_swift_prop_name(k)}: {_swift_prop_name(k)}" for k in color_keys)
    lines.append(f"        self.storage = Storage(\n            {storage_init_args}\n        )")
    lines.append("    }")
    lines.append("")
    lines.append("    public static func == (lhs: TvColorRGBATokens, rhs: TvColorRGBATokens) -> Bool {")
    lines.append("        if lhs.storage === rhs.storage { return true }")
    eq_clauses = [f"lhs.storage.{_swift_prop_name(k)} == rhs.storage.{_swift_prop_name(k)}" for k in color_keys]
    lines.append("        return " + "\n            && ".join(eq_clauses))
    lines.append("    }")
    lines.append("")
    lines.append("    public func hash(into hasher: inout Hasher) {")
    for k in color_keys:
        lines.append(f"        hasher.combine(storage.{_swift_prop_name(k)})")
    lines.append("    }")
    lines.append("")
    lines.append("    public var canvas: TvColorRGBA { surfaceCanvas }")
    lines.append("")
    lines.append("    public var surfaceValues: [(name: String, value: TvColorRGBA)] {[")
    for k in color_keys:
        if k.startswith("surface.") and k not in ("surface.glass", "surface.glass-border", "surface.glass-stroke", "surface.glass-specular", "surface.scrim"):
            lines.append(f'        ("{k.replace(".", "/")}", {_swift_prop_name(k)}),')
    lines.append("    ]}")
    lines.append("}")
    lines.append("")

    # SwiftUI Color wrapper
    lines.append("#if canImport(SwiftUI)")
    lines.append("public struct TvColorTokens: Sendable, Equatable {")
    lines.append("    public let raw: TvColorRGBATokens")
    lines.append("")
    lines.append("    public init(raw: TvColorRGBATokens) {")
    lines.append("        self.raw = raw")
    lines.append("    }")
    lines.append("")
    lines.append("    public var canvas: Color { raw.surfaceCanvas.color }")
    for k in color_keys:
        prop = _swift_prop_name(k)
        lines.append(f"    public var {prop}: Color {{ raw.{prop}.color }}")
    lines.append("}")
    lines.append("#endif")
    lines.append("")

    # Metrics
    lines.append("public struct TvMetricTokens: Sendable, Equatable, Hashable {")
    lines.append("    private final class Storage: Sendable {")
    for k in metric_keys:
        lines.append(f"        let {_swift_prop_name(k)}: TvDimension")
    lines.append("")
    metric_storage_params = ",\n            ".join(f"{_swift_prop_name(k)}: TvDimension" for k in metric_keys)
    lines.append(f"        init(\n            {metric_storage_params}\n        ) {{")
    for k in metric_keys:
        prop = _swift_prop_name(k)
        lines.append(f"            self.{prop} = {prop}")
    lines.append("        }")
    lines.append("    }")
    lines.append("")
    lines.append("    private let storage: Storage")
    lines.append("")
    for k in metric_keys:
        prop = _swift_prop_name(k)
        lines.append(f"    public var {prop}: TvDimension {{ storage.{prop} }}")
    lines.append("")
    metric_init_params = ",\n        ".join(f"{_swift_prop_name(k)}: TvDimension" for k in metric_keys)
    metric_init_args = ",\n            ".join(f"{_swift_prop_name(k)}: {_swift_prop_name(k)}" for k in metric_keys)
    lines.append(f"    public init(\n        {metric_init_params}\n    ) {{")
    lines.append(f"        self.storage = Storage(\n            {metric_init_args}\n        )")
    lines.append("    }")
    lines.append("")
    lines.append("    public static func == (lhs: TvMetricTokens, rhs: TvMetricTokens) -> Bool {")
    lines.append("        if lhs.storage === rhs.storage { return true }")
    metric_eq_clauses = [f"lhs.storage.{_swift_prop_name(k)} == rhs.storage.{_swift_prop_name(k)}" for k in metric_keys]
    lines.append("        return " + "\n            && ".join(metric_eq_clauses))
    lines.append("    }")
    lines.append("")
    lines.append("    public func hash(into hasher: inout Hasher) {")
    for k in metric_keys:
        lines.append(f"        hasher.combine(storage.{_swift_prop_name(k)})")
    lines.append("    }")
    lines.append("")
    lines.append("    public static let standard = TvMetricTokens(")
    metric_inits = [
        f"        {_swift_prop_name(k)}: {vt.metrics[k]:.1f}"
        if vt.metrics[k] == round(vt.metrics[k], 1)
        else f"        {_swift_prop_name(k)}: {vt.metrics[k]:g}"
        for k in metric_keys
    ]
    lines.append(",\n".join(metric_inits))
    lines.append("    )")
    lines.append("}")
    lines.append("")

    # Typography
    lines.extend([
        "public enum TvFontRelativeStyle: String, Sendable, Equatable, Hashable {",
        "    case largeTitle",
        "    case title",
        "    case title2",
        "    case title3",
        "    case headline",
        "    case subheadline",
        "    case body",
        "    case caption",
        "    case caption2",
        "",
        "    #if canImport(SwiftUI)",
        "    public var swiftUITextStyle: Font.TextStyle {",
        "        switch self {",
        "        case .largeTitle: return .largeTitle",
        "        case .title: return .title",
        "        case .title2: return .title2",
        "        case .title3: return .title3",
        "        case .headline: return .headline",
        "        case .subheadline: return .subheadline",
        "        case .body: return .body",
        "        case .caption: return .caption",
        "        case .caption2: return .caption2",
        "        }",
        "    }",
        "    #endif",
        "}",
        "",
        "public struct TvTextStyleToken: Sendable, Equatable, Hashable {",
        "    public let figmaStyle: String",
        "    public let fontFamily: String",
        "    public let fontWeight: Int",
        "    public let fontSize: TvDimension",
        "    public let lineHeight: TvDimension",
        "    public let letterSpacing: TvDimension",
        "    public let tabularNums: Bool",
        "    public let slashedZero: Bool",
        "    public let uppercase: Bool",
        "    public let relativeStyle: TvFontRelativeStyle",
        "    public let hudDynamicTypeMaxScale: Double?",
        "",
        "    public var lineSpacing: TvDimension {",
        "        max(0, lineHeight - fontSize)",
        "    }",
        "",
        "    #if canImport(SwiftUI)",
        "    public var swiftUIWeight: Font.Weight {",
        "        switch fontWeight {",
        "        case ..<450: return .regular",
        "        case 450..<550: return .medium",
        "        case 550..<650: return .semibold",
        "        default: return .bold",
        "        }",
        "    }",
        "",
        "    public static func dynamicTypeScaleFactor(for size: DynamicTypeSize) -> Double {",
        "        switch size {",
        "        case .xSmall: return 0.82",
        "        case .small: return 0.88",
        "        case .medium: return 0.94",
        "        case .large: return 1.00",
        "        case .xLarge: return 1.12",
        "        case .xxLarge: return 1.24",
        "        case .xxxLarge: return 1.35",
        "        case .accessibility1: return 1.60",
        "        case .accessibility2: return 1.85",
        "        case .accessibility3: return 2.00",
        "        case .accessibility4: return 2.20",
        "        case .accessibility5: return 2.35",
        "        @unknown default: return 1.00",
        "        }",
        "    }",
        "",
        "    public func effectiveFontSize(for scale: Double) -> TvDimension {",
        "        let safeScale = max(scale, 0.5)",
        "        let clampedScale = hudDynamicTypeMaxScale.map { min(safeScale, $0) } ?? safeScale",
        "        return TvDimension(Double(fontSize) * clampedScale)",
        "    }",
        "",
        "    public func effectiveFontSize(for dynamicTypeSize: DynamicTypeSize) -> TvDimension {",
        "        effectiveFontSize(for: Self.dynamicTypeScaleFactor(for: dynamicTypeSize))",
        "    }",
        "",
        "    public var font: Font {",
        "        let base = Font.custom(fontFamily, size: fontSize, relativeTo: relativeStyle.swiftUITextStyle).weight(swiftUIWeight)",
        "        return tabularNums ? base.monospacedDigit() : base",
        "    }",
        "",
        "    public func font(for dynamicTypeSize: DynamicTypeSize) -> Font {",
        "        if hudDynamicTypeMaxScale != nil {",
        "            let cappedSize = effectiveFontSize(for: dynamicTypeSize)",
        "            let base = Font.custom(fontFamily, fixedSize: cappedSize).weight(swiftUIWeight)",
        "            return tabularNums ? base.monospacedDigit() : base",
        "        }",
        "        return font",
        "    }",
        "    #endif",
        "}",
        "",
        "public struct TvTypographyTokens: Sendable, Equatable, Hashable {",
    ])
    all_text_styles = {**vt.text_styles, **vt.text_styles_v2}
    typo_fields: list[tuple[str, str]] = []
    for k in sorted(vt.font_families.keys()):
        typo_fields.append((_swift_prop_name(k), "String"))
    for k in sorted(vt.font_sizes.keys()):
        typo_fields.append((_swift_prop_name(k), "TvDimension"))
    for style_key in all_text_styles.keys():
        typo_fields.append((to_camel_case([style_key]), "TvTextStyleToken"))

    lines.append("    private final class Storage: Sendable {")
    for prop, ty in typo_fields:
        lines.append(f"        let {prop}: {ty}")
    lines.append("")
    typo_storage_params = ",\n            ".join(f"{prop}: {ty}" for prop, ty in typo_fields)
    lines.append(f"        init(\n            {typo_storage_params}\n        ) {{")
    for prop, _ in typo_fields:
        lines.append(f"            self.{prop} = {prop}")
    lines.append("        }")
    lines.append("    }")
    lines.append("")
    lines.append("    private let storage: Storage")
    lines.append("")
    for prop, ty in typo_fields:
        lines.append(f"    public var {prop}: {ty} {{ storage.{prop} }}")
    lines.append("")
    typo_init_params = ",\n        ".join(f"{prop}: {ty}" for prop, ty in typo_fields)
    typo_init_args = ",\n            ".join(f"{prop}: {prop}" for prop, _ in typo_fields)
    lines.append(f"    public init(\n        {typo_init_params}\n    ) {{")
    lines.append(f"        self.storage = Storage(\n            {typo_init_args}\n        )")
    lines.append("    }")
    lines.append("")
    lines.append("    public static func == (lhs: TvTypographyTokens, rhs: TvTypographyTokens) -> Bool {")
    lines.append("        if lhs.storage === rhs.storage { return true }")
    typo_eq_clauses = [f"lhs.storage.{prop} == rhs.storage.{prop}" for prop, _ in typo_fields]
    lines.append("        return " + "\n            && ".join(typo_eq_clauses))
    lines.append("    }")
    lines.append("")
    lines.append("    public func hash(into hasher: inout Hasher) {")
    for prop, _ in typo_fields:
        lines.append(f"        hasher.combine(storage.{prop})")
    lines.append("    }")
    lines.append("")
    lines.append("    public static let standard = TvTypographyTokens(")
    typo_inits: list[str] = []
    for k in sorted(vt.font_families.keys()):
        typo_inits.append(f'        {_swift_prop_name(k)}: "{vt.font_families[k]}"')
    for k in sorted(vt.font_sizes.keys()):
        typo_inits.append(f"        {_swift_prop_name(k)}: {vt.font_sizes[k]:.1f}")
    for style_key, style in all_text_styles.items():
        cap = (
            f"{style['hudDynamicTypeMaxScale']:.2f}"
            if style["hudDynamicTypeMaxScale"] is not None
            else "nil"
        )
        typo_inits.append(
            f"        {to_camel_case([style_key])}: TvTextStyleToken(\n"
            f'            figmaStyle: "{style["figmaStyle"]}",\n'
            f'            fontFamily: "{style["fontFamily"]}",\n'
            f"            fontWeight: {style['fontWeight']},\n"
            f"            fontSize: {style['fontSize']:.1f},\n"
            f"            lineHeight: {style['lineHeight']:.1f},\n"
            f"            letterSpacing: {style['letterSpacing']:.1f},\n"
            f"            tabularNums: {'true' if style['tabularNums'] else 'false'},\n"
            f"            slashedZero: {'true' if style['slashedZero'] else 'false'},\n"
            f"            uppercase: {'true' if style['uppercase'] else 'false'},\n"
            f"            relativeStyle: .{style['swiftTextStyle']},\n"
            f"            hudDynamicTypeMaxScale: {cap}\n"
            "        )"
        )
    lines.append(",\n".join(typo_inits))
    lines.append("    )")
    lines.append("")
    lines.append("    #if canImport(SwiftUI)")
    lines.append("    public func symbolFont(size: TvDimension, weight: Font.Weight = .medium) -> Font {")
    lines.append("        Font.system(size: size, weight: weight)")
    lines.append("    }")
    lines.append("    #endif")
    lines.append("}")
    lines.append("")

    # Elevation & Glass recipe
    lines.extend([
        "public struct TvElevationStyleToken: Sendable, Equatable, Hashable {",
        "    public let figmaStyle: String",
        "    public let offsetX: TvDimension",
        "    public let offsetY: TvDimension",
        "    public let blurRadius: TvDimension",
        "    public let opacity: Double",
        "    public let sunlightBorderWidth: TvDimension",
        "    public let shadowColor: TvColorRGBA",
        "}",
        "",
        "public struct TvElevationTokens: Sendable, Equatable, Hashable {",
        "    private final class Storage: Sendable {",
        "        let dock: TvElevationStyleToken",
        "        let floatingControl: TvElevationStyleToken",
        "        let cardSubtle: TvElevationStyleToken",
        "",
        "        init(",
        "            dock: TvElevationStyleToken,",
        "            floatingControl: TvElevationStyleToken,",
        "            cardSubtle: TvElevationStyleToken",
        "        ) {",
        "            self.dock = dock",
        "            self.floatingControl = floatingControl",
        "            self.cardSubtle = cardSubtle",
        "        }",
        "    }",
        "",
        "    private let storage: Storage",
        "",
        "    public var dock: TvElevationStyleToken { storage.dock }",
        "    public var floatingControl: TvElevationStyleToken { storage.floatingControl }",
        "    public var cardSubtle: TvElevationStyleToken { storage.cardSubtle }",
        "",
        "    public init(",
        "        dock: TvElevationStyleToken,",
        "        floatingControl: TvElevationStyleToken,",
        "        cardSubtle: TvElevationStyleToken",
        "    ) {",
        "        self.storage = Storage(",
        "            dock: dock,",
        "            floatingControl: floatingControl,",
        "            cardSubtle: cardSubtle",
        "        )",
        "    }",
        "",
        "    public static func == (lhs: TvElevationTokens, rhs: TvElevationTokens) -> Bool {",
        "        if lhs.storage === rhs.storage { return true }",
        "        return lhs.storage.dock == rhs.storage.dock",
        "            && lhs.storage.floatingControl == rhs.storage.floatingControl",
        "            && lhs.storage.cardSubtle == rhs.storage.cardSubtle",
        "    }",
        "",
        "    public func hash(into hasher: inout Hasher) {",
        "        hasher.combine(storage.dock)",
        "        hasher.combine(storage.floatingControl)",
        "        hasher.combine(storage.cardSubtle)",
        "    }",
        "}",
        "",
        "public enum TvSurfaceGlassPreference: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {",
        '    case ios26Glass = "ios26-glass"',
        '    case iosLegacyMaterial = "ios-legacy-material"',
        '    case opaqueFallback = "opaque-fallback"',
        "",
        "    public var id: String { rawValue }",
        "",
        "    public var displayName: String {",
        "        switch self {",
        '        case .ios26Glass: return "iOS 26 Glass"',
        '        case .iosLegacyMaterial: return "iOS 16.4 Material"',
        '        case .opaqueFallback: return "Reduce Transparency"',
        "        }",
        "    }",
        "}",
        "",
        "public struct TvGlassSurfaceRecipe: Sendable, Equatable, Hashable {",
        "    public let resolvedMode: TvSurfaceGlassPreference",
        "    public let tintOpacity: Double",
        "    public let requiresOpaqueBacking: Bool",
        "",
        "    public static func resolve(",
        "        themeMode: TvThemeMode,",
        "        preference: TvSurfaceGlassPreference,",
        "        reduceTransparency: Bool",
        "    ) -> TvGlassSurfaceRecipe {",
        "        if themeMode.requiresOpaqueSurfaces || reduceTransparency || preference == .opaqueFallback {",
        "            return TvGlassSurfaceRecipe(",
        "                resolvedMode: .opaqueFallback,",
        f"                tintOpacity: {float(vt.surface_glass['reduceTransparencyFallback']['opacity']):.2f},",
        "                requiresOpaqueBacking: true",
        "            )",
        "        }",
        "        switch preference {",
        "        case .ios26Glass:",
        "            return TvGlassSurfaceRecipe(",
        "                resolvedMode: .ios26Glass,",
        f"                tintOpacity: {float(vt.surface_glass['ios26Glass']['tintOpacity']):.2f},",
        "                requiresOpaqueBacking: false",
        "            )",
        "        case .iosLegacyMaterial:",
        "            return TvGlassSurfaceRecipe(",
        "                resolvedMode: .iosLegacyMaterial,",
        f"                tintOpacity: {float(vt.surface_glass['iosLegacyMaterial']['tintOpacity']):.2f},",
        "                requiresOpaqueBacking: false",
        "            )",
        "        case .opaqueFallback:",
        "            return TvGlassSurfaceRecipe(",
        "                resolvedMode: .opaqueFallback,",
        f"                tintOpacity: {float(vt.surface_glass['reduceTransparencyFallback']['opacity']):.2f},",
        "                requiresOpaqueBacking: true",
        "            )",
        "        }",
        "    }",
        "}",
        "",
        "public struct TvMapFogTokens: Sendable, Equatable, Hashable {",
        "    private final class Storage: Sendable {",
        "        let fog: TvColorRGBA",
        "        let fogCloudMacro: TvColorRGBA",
        "        let fogCloudWisp: TvColorRGBA",
        "        let fogCloudRim: TvColorRGBA",
        "        let fogFrontierBloom: TvColorRGBA",
        "        let privacyZone: TvColorRGBA",
        "        let routeHighlight: TvColorRGBA",
        "        let corridorStroke: TvColorRGBA",
        "        let ground: TvColorRGBA",
        "        let landuseResidential: TvColorRGBA",
        "        let landuseIndustrial: TvColorRGBA",
        "        let forest: TvColorRGBA",
        "        let forestOutline: TvColorRGBA",
        "        let park: TvColorRGBA",
        "        let grass: TvColorRGBA",
        "        let sand: TvColorRGBA",
        "        let water: TvColorRGBA",
        "        let waterStroke: TvColorRGBA",
        "        let waterShallowRim: TvColorRGBA",
        "        let waterDepthShadow: TvColorRGBA",
        "        let building: TvColorRGBA",
        "        let buildingLow: TvColorRGBA",
        "        let buildingMid: TvColorRGBA",
        "        let buildingHigh: TvColorRGBA",
        "        let buildingShadow: TvColorRGBA",
        "        let buildingOutline: TvColorRGBA",
        "        let roadMotorway: TvColorRGBA",
        "        let roadMotorwayCasing: TvColorRGBA",
        "        let roadPrimary: TvColorRGBA",
        "        let roadPrimaryCasing: TvColorRGBA",
        "        let roadFill: TvColorRGBA",
        "        let roadCasing: TvColorRGBA",
        "        let roadMinor: TvColorRGBA",
        "        let roadMinorCasing: TvColorRGBA",
        "        let roadService: TvColorRGBA",
        "        let path: TvColorRGBA",
        "        let cycleway: TvColorRGBA",
        "        let rail: TvColorRGBA",
        "        let bridgeCasing: TvColorRGBA",
        "        let bridgeShadow: TvColorRGBA",
        "        let lightSun: TvColorRGBA",
        "        let reliefTerrace: TvColorRGBA",
        "        let skyHorizonTop: TvColorRGBA",
        "        let contour: TvColorRGBA",
        "        let labelPrimary: TvColorRGBA",
        "        let labelSecondary: TvColorRGBA",
        "        let labelHalo: TvColorRGBA",
        "        let labelWater: TvColorRGBA",
        "        let labelPark: TvColorRGBA",
        "        let labelTransit: TvColorRGBA",
        "        let frontierStroke: TvColorRGBA",
        "        let frontierHalo: TvColorRGBA",
        "        let reliefShadow: TvColorRGBA",
        "        let reliefHighlight: TvColorRGBA",
        "        let reliefTintHigh: TvColorRGBA",
        "        let track: TvColorRGBA",
        "        let plannedRoute: TvColorRGBA",
        "        let routeCasing: TvColorRGBA",
        "        let routeAlt: TvColorRGBA",
        "        let pinFill: TvColorRGBA",
        "        let pinInk: TvColorRGBA",
        "        let pinBorder: TvColorRGBA",
        "        let hexInteriorOpacity: Double",
        "        let routeWidth: Double",
        "        let routeCasingWidth: Double",
        "        let routeSolid: Bool",
        "        let frontierWidthZ10: Double",
        "        let frontierWidthZ12: Double",
        "        let frontierWidthZ14: Double",
        "        let frontierWidthZ15: Double",
        "        let frontierWidthZ17: Double",
        "        let hexFacetWidthMin: Double",
        "        let hexFacetWidthMax: Double",
        "        let hexFacetMinZoom: Double",
        "        let hexFacetOpacity: Double",
        "        let frontierMiterLimit: Double",
        "",
        "        init(",
        "            fog: TvColorRGBA,",
        "            fogCloudMacro: TvColorRGBA,",
        "            fogCloudWisp: TvColorRGBA,",
        "            fogCloudRim: TvColorRGBA,",
        "            fogFrontierBloom: TvColorRGBA,",
        "            privacyZone: TvColorRGBA,",
        "            routeHighlight: TvColorRGBA,",
        "            corridorStroke: TvColorRGBA,",
        "            ground: TvColorRGBA,",
        "            landuseResidential: TvColorRGBA,",
        "            landuseIndustrial: TvColorRGBA,",
        "            forest: TvColorRGBA,",
        "            forestOutline: TvColorRGBA,",
        "            park: TvColorRGBA,",
        "            grass: TvColorRGBA,",
        "            sand: TvColorRGBA,",
        "            water: TvColorRGBA,",
        "            waterStroke: TvColorRGBA,",
        "            waterShallowRim: TvColorRGBA,",
        "            waterDepthShadow: TvColorRGBA,",
        "            building: TvColorRGBA,",
        "            buildingLow: TvColorRGBA,",
        "            buildingMid: TvColorRGBA,",
        "            buildingHigh: TvColorRGBA,",
        "            buildingShadow: TvColorRGBA,",
        "            buildingOutline: TvColorRGBA,",
        "            roadMotorway: TvColorRGBA,",
        "            roadMotorwayCasing: TvColorRGBA,",
        "            roadPrimary: TvColorRGBA,",
        "            roadPrimaryCasing: TvColorRGBA,",
        "            roadFill: TvColorRGBA,",
        "            roadCasing: TvColorRGBA,",
        "            roadMinor: TvColorRGBA,",
        "            roadMinorCasing: TvColorRGBA,",
        "            roadService: TvColorRGBA,",
        "            path: TvColorRGBA,",
        "            cycleway: TvColorRGBA,",
        "            rail: TvColorRGBA,",
        "            bridgeCasing: TvColorRGBA,",
        "            bridgeShadow: TvColorRGBA,",
        "            lightSun: TvColorRGBA,",
        "            reliefTerrace: TvColorRGBA,",
        "            skyHorizonTop: TvColorRGBA,",
        "            contour: TvColorRGBA,",
        "            labelPrimary: TvColorRGBA,",
        "            labelSecondary: TvColorRGBA,",
        "            labelHalo: TvColorRGBA,",
        "            labelWater: TvColorRGBA,",
        "            labelPark: TvColorRGBA,",
        "            labelTransit: TvColorRGBA,",
        "            frontierStroke: TvColorRGBA,",
        "            frontierHalo: TvColorRGBA,",
        "            reliefShadow: TvColorRGBA,",
        "            reliefHighlight: TvColorRGBA,",
        "            reliefTintHigh: TvColorRGBA,",
        "            track: TvColorRGBA,",
        "            plannedRoute: TvColorRGBA,",
        "            routeCasing: TvColorRGBA,",
        "            routeAlt: TvColorRGBA,",
        "            pinFill: TvColorRGBA,",
        "            pinInk: TvColorRGBA,",
        "            pinBorder: TvColorRGBA,",
        "            hexInteriorOpacity: Double,",
        "            routeWidth: Double,",
        "            routeCasingWidth: Double,",
        "            routeSolid: Bool,",
        "            frontierWidthZ10: Double,",
        "            frontierWidthZ12: Double,",
        "            frontierWidthZ14: Double,",
        "            frontierWidthZ15: Double,",
        "            frontierWidthZ17: Double,",
        "            hexFacetWidthMin: Double,",
        "            hexFacetWidthMax: Double,",
        "            hexFacetMinZoom: Double,",
        "            hexFacetOpacity: Double,",
        "            frontierMiterLimit: Double",
        "        ) {",
        "            self.fog = fog",
        "            self.fogCloudMacro = fogCloudMacro",
        "            self.fogCloudWisp = fogCloudWisp",
        "            self.fogCloudRim = fogCloudRim",
        "            self.fogFrontierBloom = fogFrontierBloom",
        "            self.privacyZone = privacyZone",
        "            self.routeHighlight = routeHighlight",
        "            self.corridorStroke = corridorStroke",
        "            self.ground = ground",
        "            self.landuseResidential = landuseResidential",
        "            self.landuseIndustrial = landuseIndustrial",
        "            self.forest = forest",
        "            self.forestOutline = forestOutline",
        "            self.park = park",
        "            self.grass = grass",
        "            self.sand = sand",
        "            self.water = water",
        "            self.waterStroke = waterStroke",
        "            self.waterShallowRim = waterShallowRim",
        "            self.waterDepthShadow = waterDepthShadow",
        "            self.building = building",
        "            self.buildingLow = buildingLow",
        "            self.buildingMid = buildingMid",
        "            self.buildingHigh = buildingHigh",
        "            self.buildingShadow = buildingShadow",
        "            self.buildingOutline = buildingOutline",
        "            self.roadMotorway = roadMotorway",
        "            self.roadMotorwayCasing = roadMotorwayCasing",
        "            self.roadPrimary = roadPrimary",
        "            self.roadPrimaryCasing = roadPrimaryCasing",
        "            self.roadFill = roadFill",
        "            self.roadCasing = roadCasing",
        "            self.roadMinor = roadMinor",
        "            self.roadMinorCasing = roadMinorCasing",
        "            self.roadService = roadService",
        "            self.path = path",
        "            self.cycleway = cycleway",
        "            self.rail = rail",
        "            self.bridgeCasing = bridgeCasing",
        "            self.bridgeShadow = bridgeShadow",
        "            self.lightSun = lightSun",
        "            self.reliefTerrace = reliefTerrace",
        "            self.skyHorizonTop = skyHorizonTop",
        "            self.contour = contour",
        "            self.labelPrimary = labelPrimary",
        "            self.labelSecondary = labelSecondary",
        "            self.labelHalo = labelHalo",
        "            self.labelWater = labelWater",
        "            self.labelPark = labelPark",
        "            self.labelTransit = labelTransit",
        "            self.frontierStroke = frontierStroke",
        "            self.frontierHalo = frontierHalo",
        "            self.reliefShadow = reliefShadow",
        "            self.reliefHighlight = reliefHighlight",
        "            self.reliefTintHigh = reliefTintHigh",
        "            self.track = track",
        "            self.plannedRoute = plannedRoute",
        "            self.routeCasing = routeCasing",
        "            self.routeAlt = routeAlt",
        "            self.pinFill = pinFill",
        "            self.pinInk = pinInk",
        "            self.pinBorder = pinBorder",
        "            self.hexInteriorOpacity = hexInteriorOpacity",
        "            self.routeWidth = routeWidth",
        "            self.routeCasingWidth = routeCasingWidth",
        "            self.routeSolid = routeSolid",
        "            self.frontierWidthZ10 = frontierWidthZ10",
        "            self.frontierWidthZ12 = frontierWidthZ12",
        "            self.frontierWidthZ14 = frontierWidthZ14",
        "            self.frontierWidthZ15 = frontierWidthZ15",
        "            self.frontierWidthZ17 = frontierWidthZ17",
        "            self.hexFacetWidthMin = hexFacetWidthMin",
        "            self.hexFacetWidthMax = hexFacetWidthMax",
        "            self.hexFacetMinZoom = hexFacetMinZoom",
        "            self.hexFacetOpacity = hexFacetOpacity",
        "            self.frontierMiterLimit = frontierMiterLimit",
        "        }",
        "    }",
        "",
        "    private let storage: Storage",
        "",
        "    public var fog: TvColorRGBA { storage.fog }",
        "    public var fogCloudMacro: TvColorRGBA { storage.fogCloudMacro }",
        "    public var fogCloudWisp: TvColorRGBA { storage.fogCloudWisp }",
        "    public var fogCloudRim: TvColorRGBA { storage.fogCloudRim }",
        "    public var fogFrontierBloom: TvColorRGBA { storage.fogFrontierBloom }",
        "    public var privacyZone: TvColorRGBA { storage.privacyZone }",
        "    public var routeHighlight: TvColorRGBA { storage.routeHighlight }",
        "    public var corridorStroke: TvColorRGBA { storage.corridorStroke }",
        "    public var ground: TvColorRGBA { storage.ground }",
        "    public var landuseResidential: TvColorRGBA { storage.landuseResidential }",
        "    public var landuseIndustrial: TvColorRGBA { storage.landuseIndustrial }",
        "    public var forest: TvColorRGBA { storage.forest }",
        "    public var forestOutline: TvColorRGBA { storage.forestOutline }",
        "    public var park: TvColorRGBA { storage.park }",
        "    public var grass: TvColorRGBA { storage.grass }",
        "    public var sand: TvColorRGBA { storage.sand }",
        "    public var water: TvColorRGBA { storage.water }",
        "    public var waterStroke: TvColorRGBA { storage.waterStroke }",
        "    public var waterShallowRim: TvColorRGBA { storage.waterShallowRim }",
        "    public var waterDepthShadow: TvColorRGBA { storage.waterDepthShadow }",
        "    public var building: TvColorRGBA { storage.building }",
        "    public var buildingLow: TvColorRGBA { storage.buildingLow }",
        "    public var buildingMid: TvColorRGBA { storage.buildingMid }",
        "    public var buildingHigh: TvColorRGBA { storage.buildingHigh }",
        "    public var buildingShadow: TvColorRGBA { storage.buildingShadow }",
        "    public var buildingOutline: TvColorRGBA { storage.buildingOutline }",
        "    public var roadMotorway: TvColorRGBA { storage.roadMotorway }",
        "    public var roadMotorwayCasing: TvColorRGBA { storage.roadMotorwayCasing }",
        "    public var roadPrimary: TvColorRGBA { storage.roadPrimary }",
        "    public var roadPrimaryCasing: TvColorRGBA { storage.roadPrimaryCasing }",
        "    public var roadFill: TvColorRGBA { storage.roadFill }",
        "    public var roadCasing: TvColorRGBA { storage.roadCasing }",
        "    public var roadMinor: TvColorRGBA { storage.roadMinor }",
        "    public var roadMinorCasing: TvColorRGBA { storage.roadMinorCasing }",
        "    public var roadService: TvColorRGBA { storage.roadService }",
        "    public var path: TvColorRGBA { storage.path }",
        "    public var cycleway: TvColorRGBA { storage.cycleway }",
        "    public var rail: TvColorRGBA { storage.rail }",
        "    public var bridgeCasing: TvColorRGBA { storage.bridgeCasing }",
        "    public var bridgeShadow: TvColorRGBA { storage.bridgeShadow }",
        "    public var lightSun: TvColorRGBA { storage.lightSun }",
        "    public var reliefTerrace: TvColorRGBA { storage.reliefTerrace }",
        "    public var skyHorizonTop: TvColorRGBA { storage.skyHorizonTop }",
        "    public var contour: TvColorRGBA { storage.contour }",
        "    public var labelPrimary: TvColorRGBA { storage.labelPrimary }",
        "    public var labelSecondary: TvColorRGBA { storage.labelSecondary }",
        "    public var labelHalo: TvColorRGBA { storage.labelHalo }",
        "    public var labelWater: TvColorRGBA { storage.labelWater }",
        "    public var labelPark: TvColorRGBA { storage.labelPark }",
        "    public var labelTransit: TvColorRGBA { storage.labelTransit }",
        "    public var frontierStroke: TvColorRGBA { storage.frontierStroke }",
        "    public var frontierHalo: TvColorRGBA { storage.frontierHalo }",
        "    public var reliefShadow: TvColorRGBA { storage.reliefShadow }",
        "    public var reliefHighlight: TvColorRGBA { storage.reliefHighlight }",
        "    public var reliefTintHigh: TvColorRGBA { storage.reliefTintHigh }",
        "    public var track: TvColorRGBA { storage.track }",
        "    public var plannedRoute: TvColorRGBA { storage.plannedRoute }",
        "    public var routeCasing: TvColorRGBA { storage.routeCasing }",
        "    public var routeAlt: TvColorRGBA { storage.routeAlt }",
        "    public var pinFill: TvColorRGBA { storage.pinFill }",
        "    public var pinInk: TvColorRGBA { storage.pinInk }",
        "    public var pinBorder: TvColorRGBA { storage.pinBorder }",
        "    public var hexInteriorOpacity: Double { storage.hexInteriorOpacity }",
        "    public var routeWidth: Double { storage.routeWidth }",
        "    public var routeCasingWidth: Double { storage.routeCasingWidth }",
        "    public var routeSolid: Bool { storage.routeSolid }",
        "    public var frontierWidthZ10: Double { storage.frontierWidthZ10 }",
        "    public var frontierWidthZ12: Double { storage.frontierWidthZ12 }",
        "    public var frontierWidthZ14: Double { storage.frontierWidthZ14 }",
        "    public var frontierWidthZ15: Double { storage.frontierWidthZ15 }",
        "    public var frontierWidthZ17: Double { storage.frontierWidthZ17 }",
        "    public var hexFacetWidthMin: Double { storage.hexFacetWidthMin }",
        "    public var hexFacetWidthMax: Double { storage.hexFacetWidthMax }",
        "    public var hexFacetMinZoom: Double { storage.hexFacetMinZoom }",
        "    public var hexFacetOpacity: Double { storage.hexFacetOpacity }",
        "    public var frontierMiterLimit: Double { storage.frontierMiterLimit }",
        "",
        "    // TraVerse 3.0 canonical Cartography 3.0 aliases",
        "    public var land: TvColorRGBA { storage.ground }",
        "    public var roadMajor: TvColorRGBA { storage.roadFill }",
        "    public var fogFill: TvColorRGBA { storage.fog }",
        "    public var fogFrontier: TvColorRGBA { storage.frontierStroke }",
        "    public var fogGlow: TvColorRGBA { storage.frontierHalo }",
        "    public var reliefContour: TvColorRGBA { storage.contour }",
        "    public var routePrimary: TvColorRGBA { storage.plannedRoute }",
        "",
        "    public init(",
        "        fog: TvColorRGBA,",
        "        fogCloudMacro: TvColorRGBA,",
        "        fogCloudWisp: TvColorRGBA,",
        "        fogCloudRim: TvColorRGBA,",
        "        fogFrontierBloom: TvColorRGBA,",
        "        privacyZone: TvColorRGBA,",
        "        routeHighlight: TvColorRGBA,",
        "        corridorStroke: TvColorRGBA,",
        "        ground: TvColorRGBA,",
        "        landuseResidential: TvColorRGBA,",
        "        landuseIndustrial: TvColorRGBA,",
        "        forest: TvColorRGBA,",
        "        forestOutline: TvColorRGBA,",
        "        park: TvColorRGBA,",
        "        grass: TvColorRGBA,",
        "        sand: TvColorRGBA,",
        "        water: TvColorRGBA,",
        "        waterStroke: TvColorRGBA,",
        "        waterShallowRim: TvColorRGBA,",
        "        waterDepthShadow: TvColorRGBA,",
        "        building: TvColorRGBA,",
        "        buildingLow: TvColorRGBA,",
        "        buildingMid: TvColorRGBA,",
        "        buildingHigh: TvColorRGBA,",
        "        buildingShadow: TvColorRGBA,",
        "        buildingOutline: TvColorRGBA,",
        "        roadMotorway: TvColorRGBA,",
        "        roadMotorwayCasing: TvColorRGBA,",
        "        roadPrimary: TvColorRGBA,",
        "        roadPrimaryCasing: TvColorRGBA,",
        "        roadFill: TvColorRGBA,",
        "        roadCasing: TvColorRGBA,",
        "        roadMinor: TvColorRGBA,",
        "        roadMinorCasing: TvColorRGBA,",
        "        roadService: TvColorRGBA,",
        "        path: TvColorRGBA,",
        "        cycleway: TvColorRGBA,",
        "        rail: TvColorRGBA,",
        "        bridgeCasing: TvColorRGBA,",
        "        bridgeShadow: TvColorRGBA,",
        "        lightSun: TvColorRGBA,",
        "        reliefTerrace: TvColorRGBA,",
        "        skyHorizonTop: TvColorRGBA,",
        "        contour: TvColorRGBA,",
        "        labelPrimary: TvColorRGBA,",
        "        labelSecondary: TvColorRGBA,",
        "        labelHalo: TvColorRGBA,",
        "        labelWater: TvColorRGBA,",
        "        labelPark: TvColorRGBA,",
        "        labelTransit: TvColorRGBA,",
        "        frontierStroke: TvColorRGBA,",
        "        frontierHalo: TvColorRGBA,",
        "        reliefShadow: TvColorRGBA,",
        "        reliefHighlight: TvColorRGBA,",
        "        reliefTintHigh: TvColorRGBA,",
        "        track: TvColorRGBA,",
        "        plannedRoute: TvColorRGBA,",
        "        routeCasing: TvColorRGBA,",
        "        routeAlt: TvColorRGBA,",
        "        pinFill: TvColorRGBA,",
        "        pinInk: TvColorRGBA,",
        "        pinBorder: TvColorRGBA,",
        "        hexInteriorOpacity: Double,",
        "        routeWidth: Double = 5.5,",
        "        routeCasingWidth: Double = 10.0,",
        "        routeSolid: Bool = true,",
        "        frontierWidthZ10: Double = 0.70,",
        "        frontierWidthZ12: Double = 0.90,",
        "        frontierWidthZ14: Double = 1.10,",
        "        frontierWidthZ15: Double = 1.25,",
        "        frontierWidthZ17: Double = 1.40,",
        "        hexFacetWidthMin: Double = 0.38,",
        "        hexFacetWidthMax: Double = 0.50,",
        "        hexFacetMinZoom: Double = 13.5,",
        "        hexFacetOpacity: Double = 0.075,",
        "        frontierMiterLimit: Double = 2.05",
        "    ) {",
        "        self.storage = Storage(",
        "            fog: fog,",
        "            fogCloudMacro: fogCloudMacro,",
        "            fogCloudWisp: fogCloudWisp,",
        "            fogCloudRim: fogCloudRim,",
        "            fogFrontierBloom: fogFrontierBloom,",
        "            privacyZone: privacyZone,",
        "            routeHighlight: routeHighlight,",
        "            corridorStroke: corridorStroke,",
        "            ground: ground,",
        "            landuseResidential: landuseResidential,",
        "            landuseIndustrial: landuseIndustrial,",
        "            forest: forest,",
        "            forestOutline: forestOutline,",
        "            park: park,",
        "            grass: grass,",
        "            sand: sand,",
        "            water: water,",
        "            waterStroke: waterStroke,",
        "            waterShallowRim: waterShallowRim,",
        "            waterDepthShadow: waterDepthShadow,",
        "            building: building,",
        "            buildingLow: buildingLow,",
        "            buildingMid: buildingMid,",
        "            buildingHigh: buildingHigh,",
        "            buildingShadow: buildingShadow,",
        "            buildingOutline: buildingOutline,",
        "            roadMotorway: roadMotorway,",
        "            roadMotorwayCasing: roadMotorwayCasing,",
        "            roadPrimary: roadPrimary,",
        "            roadPrimaryCasing: roadPrimaryCasing,",
        "            roadFill: roadFill,",
        "            roadCasing: roadCasing,",
        "            roadMinor: roadMinor,",
        "            roadMinorCasing: roadMinorCasing,",
        "            roadService: roadService,",
        "            path: path,",
        "            cycleway: cycleway,",
        "            rail: rail,",
        "            bridgeCasing: bridgeCasing,",
        "            bridgeShadow: bridgeShadow,",
        "            lightSun: lightSun,",
        "            reliefTerrace: reliefTerrace,",
        "            skyHorizonTop: skyHorizonTop,",
        "            contour: contour,",
        "            labelPrimary: labelPrimary,",
        "            labelSecondary: labelSecondary,",
        "            labelHalo: labelHalo,",
        "            labelWater: labelWater,",
        "            labelPark: labelPark,",
        "            labelTransit: labelTransit,",
        "            frontierStroke: frontierStroke,",
        "            frontierHalo: frontierHalo,",
        "            reliefShadow: reliefShadow,",
        "            reliefHighlight: reliefHighlight,",
        "            reliefTintHigh: reliefTintHigh,",
        "            track: track,",
        "            plannedRoute: plannedRoute,",
        "            routeCasing: routeCasing,",
        "            routeAlt: routeAlt,",
        "            pinFill: pinFill,",
        "            pinInk: pinInk,",
        "            pinBorder: pinBorder,",
        "            hexInteriorOpacity: hexInteriorOpacity,",
        "            routeWidth: routeWidth,",
        "            routeCasingWidth: routeCasingWidth,",
        "            routeSolid: routeSolid,",
        "            frontierWidthZ10: frontierWidthZ10,",
        "            frontierWidthZ12: frontierWidthZ12,",
        "            frontierWidthZ14: frontierWidthZ14,",
        "            frontierWidthZ15: frontierWidthZ15,",
        "            frontierWidthZ17: frontierWidthZ17,",
        "            hexFacetWidthMin: hexFacetWidthMin,",
        "            hexFacetWidthMax: hexFacetWidthMax,",
        "            hexFacetMinZoom: hexFacetMinZoom,",
        "            hexFacetOpacity: hexFacetOpacity,",
        "            frontierMiterLimit: frontierMiterLimit",
        "        )",
        "    }",
        "",
        "    public static func == (lhs: TvMapFogTokens, rhs: TvMapFogTokens) -> Bool {",
        "        if lhs.storage === rhs.storage { return true }",
        "        return lhs.storage.fog == rhs.storage.fog",
        "            && lhs.storage.fogCloudMacro == rhs.storage.fogCloudMacro",
        "            && lhs.storage.fogCloudWisp == rhs.storage.fogCloudWisp",
        "            && lhs.storage.fogCloudRim == rhs.storage.fogCloudRim",
        "            && lhs.storage.fogFrontierBloom == rhs.storage.fogFrontierBloom",
        "            && lhs.storage.privacyZone == rhs.storage.privacyZone",
        "            && lhs.storage.routeHighlight == rhs.storage.routeHighlight",
        "            && lhs.storage.corridorStroke == rhs.storage.corridorStroke",
        "            && lhs.storage.ground == rhs.storage.ground",
        "            && lhs.storage.landuseResidential == rhs.storage.landuseResidential",
        "            && lhs.storage.landuseIndustrial == rhs.storage.landuseIndustrial",
        "            && lhs.storage.forest == rhs.storage.forest",
        "            && lhs.storage.forestOutline == rhs.storage.forestOutline",
        "            && lhs.storage.park == rhs.storage.park",
        "            && lhs.storage.grass == rhs.storage.grass",
        "            && lhs.storage.sand == rhs.storage.sand",
        "            && lhs.storage.water == rhs.storage.water",
        "            && lhs.storage.waterStroke == rhs.storage.waterStroke",
        "            && lhs.storage.waterShallowRim == rhs.storage.waterShallowRim",
        "            && lhs.storage.waterDepthShadow == rhs.storage.waterDepthShadow",
        "            && lhs.storage.building == rhs.storage.building",
        "            && lhs.storage.buildingLow == rhs.storage.buildingLow",
        "            && lhs.storage.buildingMid == rhs.storage.buildingMid",
        "            && lhs.storage.buildingHigh == rhs.storage.buildingHigh",
        "            && lhs.storage.buildingShadow == rhs.storage.buildingShadow",
        "            && lhs.storage.buildingOutline == rhs.storage.buildingOutline",
        "            && lhs.storage.roadMotorway == rhs.storage.roadMotorway",
        "            && lhs.storage.roadMotorwayCasing == rhs.storage.roadMotorwayCasing",
        "            && lhs.storage.roadPrimary == rhs.storage.roadPrimary",
        "            && lhs.storage.roadPrimaryCasing == rhs.storage.roadPrimaryCasing",
        "            && lhs.storage.roadFill == rhs.storage.roadFill",
        "            && lhs.storage.roadCasing == rhs.storage.roadCasing",
        "            && lhs.storage.roadMinor == rhs.storage.roadMinor",
        "            && lhs.storage.roadMinorCasing == rhs.storage.roadMinorCasing",
        "            && lhs.storage.roadService == rhs.storage.roadService",
        "            && lhs.storage.path == rhs.storage.path",
        "            && lhs.storage.cycleway == rhs.storage.cycleway",
        "            && lhs.storage.rail == rhs.storage.rail",
        "            && lhs.storage.bridgeCasing == rhs.storage.bridgeCasing",
        "            && lhs.storage.bridgeShadow == rhs.storage.bridgeShadow",
        "            && lhs.storage.lightSun == rhs.storage.lightSun",
        "            && lhs.storage.reliefTerrace == rhs.storage.reliefTerrace",
        "            && lhs.storage.skyHorizonTop == rhs.storage.skyHorizonTop",
        "            && lhs.storage.contour == rhs.storage.contour",
        "            && lhs.storage.labelPrimary == rhs.storage.labelPrimary",
        "            && lhs.storage.labelSecondary == rhs.storage.labelSecondary",
        "            && lhs.storage.labelHalo == rhs.storage.labelHalo",
        "            && lhs.storage.labelWater == rhs.storage.labelWater",
        "            && lhs.storage.labelPark == rhs.storage.labelPark",
        "            && lhs.storage.labelTransit == rhs.storage.labelTransit",
        "            && lhs.storage.frontierStroke == rhs.storage.frontierStroke",
        "            && lhs.storage.frontierHalo == rhs.storage.frontierHalo",
        "            && lhs.storage.reliefShadow == rhs.storage.reliefShadow",
        "            && lhs.storage.reliefHighlight == rhs.storage.reliefHighlight",
        "            && lhs.storage.reliefTintHigh == rhs.storage.reliefTintHigh",
        "            && lhs.storage.track == rhs.storage.track",
        "            && lhs.storage.plannedRoute == rhs.storage.plannedRoute",
        "            && lhs.storage.routeCasing == rhs.storage.routeCasing",
        "            && lhs.storage.routeAlt == rhs.storage.routeAlt",
        "            && lhs.storage.pinFill == rhs.storage.pinFill",
        "            && lhs.storage.pinInk == rhs.storage.pinInk",
        "            && lhs.storage.pinBorder == rhs.storage.pinBorder",
        "            && lhs.storage.hexInteriorOpacity == rhs.storage.hexInteriorOpacity",
        "            && lhs.storage.routeWidth == rhs.storage.routeWidth",
        "            && lhs.storage.routeCasingWidth == rhs.storage.routeCasingWidth",
        "            && lhs.storage.routeSolid == rhs.storage.routeSolid",
        "            && lhs.storage.frontierWidthZ10 == rhs.storage.frontierWidthZ10",
        "            && lhs.storage.frontierWidthZ12 == rhs.storage.frontierWidthZ12",
        "            && lhs.storage.frontierWidthZ14 == rhs.storage.frontierWidthZ14",
        "            && lhs.storage.frontierWidthZ15 == rhs.storage.frontierWidthZ15",
        "            && lhs.storage.frontierWidthZ17 == rhs.storage.frontierWidthZ17",
        "            && lhs.storage.hexFacetWidthMin == rhs.storage.hexFacetWidthMin",
        "            && lhs.storage.hexFacetWidthMax == rhs.storage.hexFacetWidthMax",
        "            && lhs.storage.hexFacetMinZoom == rhs.storage.hexFacetMinZoom",
        "            && lhs.storage.hexFacetOpacity == rhs.storage.hexFacetOpacity",
        "            && lhs.storage.frontierMiterLimit == rhs.storage.frontierMiterLimit",
        "    }",
        "",
        "    public func hash(into hasher: inout Hasher) {",
        "        hasher.combine(storage.fog)",
        "        hasher.combine(storage.fogCloudMacro)",
        "        hasher.combine(storage.fogCloudWisp)",
        "        hasher.combine(storage.fogCloudRim)",
        "        hasher.combine(storage.fogFrontierBloom)",
        "        hasher.combine(storage.privacyZone)",
        "        hasher.combine(storage.routeHighlight)",
        "        hasher.combine(storage.corridorStroke)",
        "        hasher.combine(storage.ground)",
        "        hasher.combine(storage.landuseResidential)",
        "        hasher.combine(storage.landuseIndustrial)",
        "        hasher.combine(storage.forest)",
        "        hasher.combine(storage.forestOutline)",
        "        hasher.combine(storage.park)",
        "        hasher.combine(storage.grass)",
        "        hasher.combine(storage.sand)",
        "        hasher.combine(storage.water)",
        "        hasher.combine(storage.waterStroke)",
        "        hasher.combine(storage.waterShallowRim)",
        "        hasher.combine(storage.waterDepthShadow)",
        "        hasher.combine(storage.building)",
        "        hasher.combine(storage.buildingLow)",
        "        hasher.combine(storage.buildingMid)",
        "        hasher.combine(storage.buildingHigh)",
        "        hasher.combine(storage.buildingShadow)",
        "        hasher.combine(storage.buildingOutline)",
        "        hasher.combine(storage.roadMotorway)",
        "        hasher.combine(storage.roadMotorwayCasing)",
        "        hasher.combine(storage.roadPrimary)",
        "        hasher.combine(storage.roadPrimaryCasing)",
        "        hasher.combine(storage.roadFill)",
        "        hasher.combine(storage.roadCasing)",
        "        hasher.combine(storage.roadMinor)",
        "        hasher.combine(storage.roadMinorCasing)",
        "        hasher.combine(storage.roadService)",
        "        hasher.combine(storage.path)",
        "        hasher.combine(storage.cycleway)",
        "        hasher.combine(storage.rail)",
        "        hasher.combine(storage.bridgeCasing)",
        "        hasher.combine(storage.bridgeShadow)",
        "        hasher.combine(storage.lightSun)",
        "        hasher.combine(storage.reliefTerrace)",
        "        hasher.combine(storage.skyHorizonTop)",
        "        hasher.combine(storage.contour)",
        "        hasher.combine(storage.labelPrimary)",
        "        hasher.combine(storage.labelSecondary)",
        "        hasher.combine(storage.labelHalo)",
        "        hasher.combine(storage.labelWater)",
        "        hasher.combine(storage.labelPark)",
        "        hasher.combine(storage.labelTransit)",
        "        hasher.combine(storage.frontierStroke)",
        "        hasher.combine(storage.frontierHalo)",
        "        hasher.combine(storage.reliefShadow)",
        "        hasher.combine(storage.reliefHighlight)",
        "        hasher.combine(storage.reliefTintHigh)",
        "        hasher.combine(storage.track)",
        "        hasher.combine(storage.plannedRoute)",
        "        hasher.combine(storage.routeCasing)",
        "        hasher.combine(storage.routeAlt)",
        "        hasher.combine(storage.pinFill)",
        "        hasher.combine(storage.pinInk)",
        "        hasher.combine(storage.pinBorder)",
        "        hasher.combine(storage.hexInteriorOpacity)",
        "        hasher.combine(storage.routeWidth)",
        "        hasher.combine(storage.routeCasingWidth)",
        "        hasher.combine(storage.routeSolid)",
        "        hasher.combine(storage.frontierWidthZ10)",
        "        hasher.combine(storage.frontierWidthZ12)",
        "        hasher.combine(storage.frontierWidthZ14)",
        "        hasher.combine(storage.frontierWidthZ15)",
        "        hasher.combine(storage.frontierWidthZ17)",
        "        hasher.combine(storage.hexFacetWidthMin)",
        "        hasher.combine(storage.hexFacetWidthMax)",
        "        hasher.combine(storage.hexFacetMinZoom)",
        "        hasher.combine(storage.hexFacetOpacity)",
        "        hasher.combine(storage.frontierMiterLimit)",
        "    }",
        "}",
        "",
        "public struct TvTheme: Sendable, Equatable {",
        "    private final class Storage: Sendable {",
        "        let preset: TvVisualPreset",
        "        let mode: TvThemeMode",
        "        let isDarkAppearance: Bool",
        "        let rawColors: TvColorRGBATokens",
        "        #if canImport(SwiftUI)",
        "        let colors: TvColorTokens",
        "        #endif",
        "        let metrics: TvMetricTokens",
        "        let typography: TvTypographyTokens",
        "        let elevation: TvElevationTokens",
        "        let mapFog: TvMapFogTokens",
        "",
        "        init(",
        "            preset: TvVisualPreset,",
        "            mode: TvThemeMode,",
        "            isDarkAppearance: Bool,",
        "            rawColors: TvColorRGBATokens,",
        "            metrics: TvMetricTokens,",
        "            typography: TvTypographyTokens,",
        "            elevation: TvElevationTokens,",
        "            mapFog: TvMapFogTokens",
        "        ) {",
        "            self.preset = preset",
        "            self.mode = mode",
        "            self.isDarkAppearance = isDarkAppearance",
        "            self.rawColors = rawColors",
        "            #if canImport(SwiftUI)",
        "            self.colors = TvColorTokens(raw: rawColors)",
        "            #endif",
        "            self.metrics = metrics",
        "            self.typography = typography",
        "            self.elevation = elevation",
        "            self.mapFog = mapFog",
        "        }",
        "    }",
        "",
        "    private let storage: Storage",
        "",
        "    public var preset: TvVisualPreset { storage.preset }",
        "    public var mode: TvThemeMode { storage.mode }",
        "    public var isDarkAppearance: Bool { storage.isDarkAppearance }",
        "    public var rawColors: TvColorRGBATokens { storage.rawColors }",
        "    #if canImport(SwiftUI)",
        "    public var colors: TvColorTokens { storage.colors }",
        "    #endif",
        "    public var metrics: TvMetricTokens { storage.metrics }",
        "    public var typography: TvTypographyTokens { storage.typography }",
        "    public var elevation: TvElevationTokens { storage.elevation }",
        "    public var mapFog: TvMapFogTokens { storage.mapFog }",
        "",
        "    public var isOpaqueSurfaceRequired: Bool { mode.requiresOpaqueSurfaces }",
        "",
        "    public init(",
        "        preset: TvVisualPreset? = nil,",
        "        mode: TvThemeMode,",
        "        isDarkAppearance: Bool? = nil,",
        "        rawColors: TvColorRGBATokens,",
        "        metrics: TvMetricTokens,",
        "        typography: TvTypographyTokens,",
        "        elevation: TvElevationTokens,",
        "        hexInteriorOpacity: Double = 0.0,",
        "        routeWidth: Double = 5.5,",
        "        routeCasingWidth: Double = 10.0,",
        "        routeSolid: Bool = true",
        "    ) {",
        "        let resolvedPreset = preset ?? (mode == .atlasDark ? .obsidian : .alabaster)",
        "        let resolvedDark = isDarkAppearance ?? (mode == .atlasDark)",
        "        let isSunlight = mode == .sunlightHud",
        "        let sunZ10 = Double(metrics.cartographyFrontierWidthSunlightZ10)",
        "        let sunZ17 = Double(metrics.cartographyFrontierWidthSunlightZ17)",
        "        let sunSpan = sunZ17 - sunZ10",
        "        let mapFog = TvMapFogTokens(",
        "            fog: rawColors.mapFog,",
        "            fogCloudMacro: rawColors.mapFogCloudMacro,",
        "            fogCloudWisp: rawColors.mapFogCloudWisp,",
        "            fogCloudRim: rawColors.mapFogCloudRim,",
        "            fogFrontierBloom: rawColors.mapFogFrontierBloom,",
        "            privacyZone: rawColors.mapPrivacyZone,",
        "            routeHighlight: rawColors.mapRouteHighlight,",
        "            corridorStroke: rawColors.mapCorridorStroke,",
        "            ground: rawColors.mapGround,",
        "            landuseResidential: rawColors.mapLanduseResidential,",
        "            landuseIndustrial: rawColors.mapLanduseIndustrial,",
        "            forest: rawColors.mapForest,",
        "            forestOutline: rawColors.mapForestOutline,",
        "            park: rawColors.mapPark,",
        "            grass: rawColors.mapGrass,",
        "            sand: rawColors.mapSand,",
        "            water: rawColors.mapWater,",
        "            waterStroke: rawColors.mapWaterStroke,",
        "            waterShallowRim: rawColors.mapWaterShallowRim,",
        "            waterDepthShadow: rawColors.mapWaterDepthShadow,",
        "            building: rawColors.mapBuilding,",
        "            buildingLow: rawColors.mapBuildingLow,",
        "            buildingMid: rawColors.mapBuildingMid,",
        "            buildingHigh: rawColors.mapBuildingHigh,",
        "            buildingShadow: rawColors.mapBuildingShadow,",
        "            buildingOutline: rawColors.mapBuildingOutline,",
        "            roadMotorway: rawColors.mapRoadMotorway,",
        "            roadMotorwayCasing: rawColors.mapRoadMotorwayCasing,",
        "            roadPrimary: rawColors.mapRoadPrimary,",
        "            roadPrimaryCasing: rawColors.mapRoadPrimaryCasing,",
        "            roadFill: rawColors.mapRoadFill,",
        "            roadCasing: rawColors.mapRoadCasing,",
        "            roadMinor: rawColors.mapRoadMinor,",
        "            roadMinorCasing: rawColors.mapRoadMinorCasing,",
        "            roadService: rawColors.mapRoadService,",
        "            path: rawColors.mapPath,",
        "            cycleway: rawColors.mapCycleway,",
        "            rail: rawColors.mapRail,",
        "            bridgeCasing: rawColors.mapBridgeCasing,",
        "            bridgeShadow: rawColors.mapBridgeShadow,",
        "            lightSun: rawColors.mapLightSun,",
        "            reliefTerrace: rawColors.mapReliefTerrace,",
        "            skyHorizonTop: rawColors.mapSkyHorizonTop,",
        "            contour: rawColors.mapContour,",
        "            labelPrimary: rawColors.mapLabelPrimary,",
        "            labelSecondary: rawColors.mapLabelSecondary,",
        "            labelHalo: rawColors.mapLabelHalo,",
        "            labelWater: rawColors.mapLabelWater,",
        "            labelPark: rawColors.mapLabelPark,",
        "            labelTransit: rawColors.mapLabelTransit,",
        "            frontierStroke: rawColors.mapFrontierStroke,",
        "            frontierHalo: rawColors.mapFrontierHalo,",
        "            reliefShadow: rawColors.mapReliefShadow,",
        "            reliefHighlight: rawColors.mapReliefHighlight,",
        "            reliefTintHigh: rawColors.mapReliefTintHigh,",
        "            track: rawColors.mapTrack,",
        "            plannedRoute: rawColors.mapPlannedRoute,",
        "            routeCasing: rawColors.mapRouteCasing,",
        "            routeAlt: rawColors.accentRouteAlt,",
        "            pinFill: rawColors.mapPinFill,",
        "            pinInk: rawColors.mapPinInk,",
        "            pinBorder: rawColors.mapPinBorder,",
        "            hexInteriorOpacity: hexInteriorOpacity,",
        "            routeWidth: routeWidth,",
        "            routeCasingWidth: routeCasingWidth,",
        "            routeSolid: routeSolid,",
        "            frontierWidthZ10: isSunlight ? sunZ10 : Double(metrics.cartographyFrontierWidthZ10),",
        "            frontierWidthZ12: isSunlight ? (sunZ10 + sunSpan * 0.25) : Double(metrics.cartographyFrontierWidthZ12),",
        "            frontierWidthZ14: isSunlight ? (sunZ10 + sunSpan * 0.50) : Double(metrics.cartographyFrontierWidthZ14),",
        "            frontierWidthZ15: isSunlight ? (sunZ10 + sunSpan * 0.75) : Double(metrics.cartographyFrontierWidthZ15),",
        "            frontierWidthZ17: isSunlight ? sunZ17 : Double(metrics.cartographyFrontierWidthZ17),",
        "            hexFacetWidthMin: Double(metrics.cartographyHexFacetWidthMin),",
        "            hexFacetWidthMax: Double(metrics.cartographyHexFacetWidthMax),",
        "            hexFacetMinZoom: Double(metrics.cartographyHexFacetMinZoom),",
        "            hexFacetOpacity: isSunlight ? 0.0 : Double(metrics.cartographyHexFacetOpacity),",
        "            frontierMiterLimit: Double(metrics.cartographyFrontierMiterLimit)",
        "        )",
        "        self.storage = Storage(",
        "            preset: resolvedPreset,",
        "            mode: mode,",
        "            isDarkAppearance: resolvedDark,",
        "            rawColors: rawColors,",
        "            metrics: metrics,",
        "            typography: typography,",
        "            elevation: elevation,",
        "            mapFog: mapFog",
        "        )",
        "    }",
        "",
        "    public static func == (lhs: TvTheme, rhs: TvTheme) -> Bool {",
        "        if lhs.storage === rhs.storage { return true }",
        "        return lhs.storage.preset == rhs.storage.preset",
        "            && lhs.storage.mode == rhs.storage.mode",
        "            && lhs.storage.isDarkAppearance == rhs.storage.isDarkAppearance",
        "            && lhs.storage.rawColors == rhs.storage.rawColors",
        "            && lhs.storage.metrics == rhs.storage.metrics",
        "            && lhs.storage.typography == rhs.storage.typography",
        "            && lhs.storage.elevation == rhs.storage.elevation",
        "            && lhs.storage.mapFog == rhs.storage.mapFog",
        "    }",
        "",
        f'    public static let figmaFileId = "{vt.manifest["figmaFileId"]}"',
        f'    public static let figmaChangelogRev = "{vt.manifest["changelogRev"]}"',
        f"    public static let totalVariableCount = {vt.variable_count}",
        "",
    ])

    def _append_swift_theme_const(
        const_name: str,
        preset_swift: str,
        mode_swift: str,
        is_dark: bool,
        elev_slug: str,
        colors_map: dict[str, RGBA],
        hex_interior_opacity: float,
        route_width: float = 5.5,
        route_casing_width: float = 10.0,
        route_solid: bool = True,
    ) -> None:
        lines.append(f"    public static let {const_name} = TvTheme(")
        lines.append(f"        preset: .{preset_swift},")
        lines.append(f"        mode: .{mode_swift},")
        lines.append(f"        isDarkAppearance: {'true' if is_dark else 'false'},")
        lines.append("        rawColors: TvColorRGBATokens(")
        color_inits = [
            f"            {_swift_prop_name(k)}: {_swift_rgba_literal(colors_map[k])}"
            for k in color_keys
        ]
        lines.append(",\n".join(color_inits))
        lines.append("        ),")
        lines.append("        metrics: .standard,")
        lines.append("        typography: .standard,")
        lines.append("        elevation: TvElevationTokens(")
        elev_items: list[str] = []
        for e_key, e_prop in (("dock", "dock"), ("floating-control", "floatingControl"), ("card-subtle", "cardSubtle")):
            ed = vt.elevation[e_key]
            shadow_rgba = parse_hex_color(ed["shadowColor"], f"elevation.{e_key}.shadowColor")
            elev_items.append(
                f"            {e_prop}: TvElevationStyleToken(\n"
                f'                figmaStyle: "{ed["figmaStyle"]}",\n'
                f"                offsetX: {float(ed['offsetX']):.1f},\n"
                f"                offsetY: {float(ed['offsetY']):.1f},\n"
                f"                blurRadius: {float(ed['blurRadius']):.1f},\n"
                f"                opacity: {float(ed['opacity'][elev_slug]):.2f},\n"
                f"                sunlightBorderWidth: {float(ed['sunlightBorderWidth']):.1f},\n"
                f"                shadowColor: {_swift_rgba_literal(shadow_rgba)}\n"
                "            )"
            )
        lines.append(",\n".join(elev_items))
        lines.append("        ),")
        lines.append(f"        hexInteriorOpacity: {hex_interior_opacity:.1f},")
        lines.append(f"        routeWidth: {route_width:.1f},")
        lines.append(f"        routeCasingWidth: {route_casing_width:.1f},")
        lines.append(f"        routeSolid: {'true' if route_solid else 'false'}")
        lines.append("    )")
        lines.append("")

    for slug, _, swift_name, _, _ in THEME_FILES:
        rt = vt.themes[slug]
        full_colors = _augment_legacy_theme_colors(slug, rt.tokens)
        _append_swift_theme_const(
            const_name=swift_name,
            preset_swift="obsidian" if slug == "atlas-dark" else "alabaster",
            mode_swift=swift_name,
            is_dark=(slug == "atlas-dark"),
            elev_slug=slug,
            colors_map=full_colors,
            hex_interior_opacity=rt.scalars["map.hex-interior-opacity"],
        )

    for preset_id, _, swift_prefix, _, _, _ in PRESET_FILES:
        for mode_slug, _, mode_swift, _ in PRESET_MODES:
            rp = vt.presets[(preset_id, mode_slug)]
            _append_swift_theme_const(
                const_name=rp.swift_name,
                preset_swift=swift_prefix,
                mode_swift=mode_swift,
                is_dark=(rp.appearance == "dark"),
                elev_slug=mode_slug,
                colors_map=rp.tokens,
                hex_interior_opacity=rp.scalars["map.hex-interior-opacity"],
                route_width=rp.scalars["map.route-width"],
                route_casing_width=rp.scalars["map.route-casing-width"],
                route_solid=rp.route_solid,
            )

    lines.extend([
        "    public static var alabaster: TvTheme { alabasterLight }",
        "    public static var alpine: TvTheme { alpineLight }",
        "    public static var obsidian: TvTheme { obsidianDark }",
        "",
        "    // Backward-compatible TraVerse 2.0 preset aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)",
        "    public static var cube: TvTheme { alabasterLight }",
        "    public static var cubeLight: TvTheme { alabasterLight }",
        "    public static var cubeDark: TvTheme { alabasterDark }",
        "    public static var cubeSunlightHud: TvTheme { alabasterSunlightHud }",
        "    public static var horizon: TvTheme { alpineLight }",
        "    public static var horizonLight: TvTheme { alpineLight }",
        "    public static var horizonDark: TvTheme { alpineDark }",
        "    public static var horizonSunlightHud: TvTheme { alpineSunlightHud }",
        "    public static var vice: TvTheme { obsidianDark }",
        "    public static var viceLight: TvTheme { obsidianLight }",
        "    public static var viceDark: TvTheme { obsidianDark }",
        "    public static var viceSunlightHud: TvTheme { obsidianSunlightHud }",
        "",
        "    public static func resolve(_ mode: TvThemeMode) -> TvTheme {",
        "        switch mode {",
        "        case .atlasLight: return .atlasLight",
        "        case .atlasDark: return .atlasDark",
        "        case .sunlightHud: return .sunlightHud",
        "        }",
        "    }",
        "",
        "    public static func resolve(preset: TvVisualPreset, mode: TvThemeMode? = nil) -> TvTheme {",
        "        let resolvedMode = mode ?? preset.defaultMode",
        "        switch (preset, resolvedMode) {",
        "        case (.alabaster, .atlasLight): return .alabasterLight",
        "        case (.alabaster, .atlasDark): return .alabasterDark",
        "        case (.alabaster, .sunlightHud): return .alabasterSunlightHud",
        "        case (.alpine, .atlasLight): return .alpineLight",
        "        case (.alpine, .atlasDark): return .alpineDark",
        "        case (.alpine, .sunlightHud): return .alpineSunlightHud",
        "        case (.obsidian, .atlasLight): return .obsidianLight",
        "        case (.obsidian, .atlasDark): return .obsidianDark",
        "        case (.obsidian, .sunlightHud): return .obsidianSunlightHud",
        "        }",
        "    }",
        "}",
        "",
        "#if canImport(SwiftUI)",
        "private struct TvThemeEnvironmentKey: EnvironmentKey {",
        "    static let defaultValue: TvTheme = .alabasterLight",
        "}",
        "",
        "public extension EnvironmentValues {",
        "    var tvTheme: TvTheme {",
        "        get { self[TvThemeEnvironmentKey.self] }",
        "        set { self[TvThemeEnvironmentKey.self] = newValue }",
        "    }",
        "}",
        "",
        "public extension View {",
        "    func tvTheme(_ theme: TvTheme) -> some View {",
        "        environment(\\.tvTheme, theme)",
        "    }",
        "}",
        "#endif",
        "",
    ])
    return "\n".join(lines)


def _kotlin_font_weight(weight: int) -> str:
    return {
        400: "FontWeight.Normal",
        500: "FontWeight.Medium",
        600: "FontWeight.SemiBold",
        700: "FontWeight.Bold",
    }.get(weight, f"FontWeight({weight})")


def _kotlin_font_family_expr(family: str) -> str:
    if family == "Oswald":
        return "fontFamilies.display"
    if family == "JetBrains Mono":
        return "fontFamilies.mono"
    return "fontFamilies.ui"


def render_kotlin(vt: ValidatedTokens) -> str:
    color_keys = _semantic_color_keys(vt)
    metric_keys = sorted(vt.metrics.keys())
    display_family = vt.font_families["typography.font-family.display"]
    mono_family = vt.font_families["typography.font-family.mono"]
    ui_family = vt.font_families["typography.font-family.ui"]
    lines: list[str] = [
        GENERATED_HEADER,
        f"// Source: Figma {vt.manifest['figmaFileId']} ({vt.manifest['changelogRev']}), {vt.variable_count} variables.",
        '@file:Suppress("MagicNumber", "LongParameterList")',
        "",
        "package com.traverse.designsystem.generated",
        "",
        "import androidx.compose.runtime.Immutable",
        "import androidx.compose.runtime.staticCompositionLocalOf",
        "import androidx.compose.ui.graphics.Color",
        "import androidx.compose.ui.text.PlatformTextStyle",
        "import androidx.compose.ui.text.TextStyle",
        "import androidx.compose.ui.text.font.DeviceFontFamilyName",
        "import androidx.compose.ui.text.font.Font",
        "import androidx.compose.ui.text.font.FontFamily",
        "import androidx.compose.ui.text.font.FontWeight",
        "import androidx.compose.ui.text.style.LineHeightStyle",
        "import androidx.compose.ui.unit.Dp",
        "import androidx.compose.ui.unit.dp",
        "import androidx.compose.ui.unit.sp",
        "",
        "enum class TvThemeMode(val id: String, val displayName: String, val requiresOpaqueSurfaces: Boolean) {",
        '    AtlasLight("atlas-light", "Atlas Light", false),',
        '    AtlasDark("atlas-dark", "Atlas Dark", false),',
        '    SunlightHud("sunlight-hud", "Sunlight HUD", true),',
        "}",
        "",
        "enum class TvVisualPreset(",
        "    val id: String,",
        "    val displayName: String,",
        "    val defaultMode: TvThemeMode,",
        ") {",
        '    ALABASTER("alabaster", "Alabaster", TvThemeMode.AtlasLight),',
        '    ALPINE("alpine", "Alpine", TvThemeMode.AtlasLight),',
        '    OBSIDIAN("obsidian", "Obsidian", TvThemeMode.AtlasDark),',
        "    ;",
        "",
        "    companion object {",
        "        // Backward-compatible TraVerse 2.0 aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)",
        "        val CUBE: TvVisualPreset get() = ALABASTER",
        "        val HORIZON: TvVisualPreset get() = ALPINE",
        "        val VICE: TvVisualPreset get() = OBSIDIAN",
        "",
        "        fun fromStorageCode(raw: String?): TvVisualPreset? = when (raw?.trim()?.lowercase()) {",
        '            "alabaster", "cube" -> ALABASTER',
        '            "alpine", "horizon" -> ALPINE',
        '            "obsidian", "vice" -> OBSIDIAN',
        "            else -> null",
        "        }",
        "    }",
        "}",
        "",
        "@Immutable",
        "data class TvFontFamilies(",
        "    val display: FontFamily,",
        "    val mono: FontFamily,",
        "    val ui: FontFamily,",
        ") {",
        "    companion object {",
        "        /**",
        "         * Default device-named font families resolved by exact Token SSOT family names.",
        "         * Host apps bundling TTF/OTF resources should pass their `R.font.*`-backed",
        "         * [TvFontFamilies] into `TvThemeProvider` / `TvTheme.resolve`.",
        "         */",
        "        val DeviceDefaults = TvFontFamilies(",
        "            display = FontFamily(",
        f'                Font(DeviceFontFamilyName("{display_family}"), FontWeight.Bold),',
        "            ),",
        "            mono = FontFamily(",
        f'                Font(DeviceFontFamilyName("{mono_family}"), FontWeight.Medium),',
        f'                Font(DeviceFontFamilyName("{mono_family}"), FontWeight.Bold),',
        "            ),",
        "            ui = FontFamily(",
        f'                Font(DeviceFontFamilyName("{ui_family}"), FontWeight.Normal),',
        f'                Font(DeviceFontFamilyName("{ui_family}"), FontWeight.Medium),',
        f'                Font(DeviceFontFamilyName("{ui_family}"), FontWeight.SemiBold),',
        f'                Font(DeviceFontFamilyName("{ui_family}"), FontWeight.Bold),',
        "            ),",
        "        )",
        "    }",
        "}",
        "",
        "@Immutable",
        "class TvColorTokens internal constructor(",
        "    private val packed: LongArray,",
        ") {",
    ]
    for idx, k in enumerate(color_keys):
        lines.append(f"    val {_swift_prop_name(k)}: Color get() = Color(packed[{idx}].toULong())")
    lines.append("    val canvas: Color get() = surfaceCanvas")
    lines.append("")
    copy_keys = [
        "surface.glass",
        "surface.glass-stroke",
        "surface.glass-border",
        "surface.card",
        "surface.primary",
        "surface.elevated",
        "surface.canvas",
        "surface.base",
        "border.separator",
        "border.subtle",
    ]
    key_to_idx = {k: idx for idx, k in enumerate(color_keys)}
    lines.append("    fun copy(")
    for ck in copy_keys:
        prop = _swift_prop_name(ck)
        lines.append(f"        {prop}: Color = this.{prop},")
    lines.append("    ): TvColorTokens {")
    lines.append("        val next = packed.copyOf()")
    for ck in copy_keys:
        prop = _swift_prop_name(ck)
        lines.append(f"        next[{key_to_idx[ck]}] = {prop}.value.toLong()")
    lines.append("        return TvColorTokens(next)")
    lines.append("    }")
    lines.append("")
    lines.append("    override fun equals(other: Any?): Boolean =")
    lines.append("        this === other || (other is TvColorTokens && packed.contentEquals(other.packed))")
    lines.append("")
    lines.append("    override fun hashCode(): Int = packed.contentHashCode()")
    lines.append("}")
    lines.append("")

    lines.append("@Immutable")
    lines.append("data class TvMetricTokens(")
    for k in metric_keys:
        kt_type = "Float" if vt.metric_types.get(k) == "number" else "Dp"
        lines.append(f"    val {_swift_prop_name(k)}: {kt_type},")
    lines.append(") {")
    lines.append("    companion object {")
    lines.append("        val Standard = TvMetricTokens(")
    for k in metric_keys:
        val_str = f"{vt.metrics[k]:.1f}" if vt.metrics[k] == round(vt.metrics[k], 1) else f"{vt.metrics[k]:g}"
        suffix = "f" if vt.metric_types.get(k) == "number" else ".dp"
        lines.append(f"            {_swift_prop_name(k)} = {val_str}{suffix},")
    lines.append("        )")
    lines.append("    }")
    lines.append("}")
    lines.append("")

    lines.extend([
        "@Immutable",
        "data class TvTextStyleSpec(",
        "    val figmaStyle: String,",
        "    val fontFamilyName: String,",
        "    val textStyle: TextStyle,",
        "    val uppercase: Boolean,",
        "    val hudDynamicTypeMaxScale: Float?,",
        ") {",
        "    /**",
        "     * Returns a [TextStyle] enforcing [hudDynamicTypeMaxScale] when system `fontScale`",
        "     * exceeds the token cap, preventing handlebar HUD numerals from clipping.",
        "     */",
        "    fun resolvedForFontScale(currentFontScale: Float): TextStyle {",
        "        val maxScale = hudDynamicTypeMaxScale ?: return textStyle",
        "        if (currentFontScale <= maxScale || currentFontScale <= 0f) return textStyle",
        "        val compensation = maxScale / currentFontScale",
        "        return textStyle.copy(",
        "            fontSize = textStyle.fontSize * compensation,",
        "            lineHeight = textStyle.lineHeight * compensation,",
        "        )",
        "    }",
        "}",
        "",
        "private val TvDefaultPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)",
        "private val TvDefaultLineHeightStyle = LineHeightStyle(",
        "    alignment = LineHeightStyle.Alignment.Center,",
        "    trim = LineHeightStyle.Trim.None,",
        ")",
        "",
        "@Immutable",
        "data class TvTypographyTokens(",
    ])
    all_text_styles = {**vt.text_styles, **vt.text_styles_v2}
    for k in sorted(vt.font_families.keys()):
        lines.append(f"    val {_swift_prop_name(k)}: String,")
    for k in sorted(vt.font_sizes.keys()):
        lines.append(f"    val {_swift_prop_name(k)}: Float,")
    for style_key in all_text_styles.keys():
        lines.append(f"    val {to_camel_case([style_key])}: TvTextStyleSpec,")
    lines.append(") {")
    lines.append("    companion object {")
    lines.append("        fun create(fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults): TvTypographyTokens =")
    lines.append("            TvTypographyTokens(")
    for k in sorted(vt.font_families.keys()):
        lines.append(f'                {_swift_prop_name(k)} = "{vt.font_families[k]}",')
    for k in sorted(vt.font_sizes.keys()):
        lines.append(f"                {_swift_prop_name(k)} = {vt.font_sizes[k]:.1f}f,")
    for style_key, style in all_text_styles.items():
        features: list[str] = []
        if style["tabularNums"]:
            features.append("tnum")
        if style["slashedZero"]:
            features.append("zero")
        feat_expr = f'"{", ".join(features)}"' if features else "null"
        cap = (
            f"{style['hudDynamicTypeMaxScale']:.2f}f"
            if style["hudDynamicTypeMaxScale"] is not None
            else "null"
        )
        lines.extend([
            f"                {to_camel_case([style_key])} = TvTextStyleSpec(",
            f'                    figmaStyle = "{style["figmaStyle"]}",',
            f'                    fontFamilyName = "{style["fontFamily"]}",',
            "                    textStyle = TextStyle(",
            f"                        fontFamily = {_kotlin_font_family_expr(style['fontFamily'])},",
            f"                        fontWeight = {_kotlin_font_weight(style['fontWeight'])},",
            f"                        fontSize = {style['fontSize']:.1f}.sp,",
            f"                        lineHeight = {style['lineHeight']:.1f}.sp,",
            f"                        letterSpacing = {style['letterSpacing']:.1f}.sp,",
            f"                        fontFeatureSettings = {feat_expr},",
            "                        platformStyle = TvDefaultPlatformTextStyle,",
            "                        lineHeightStyle = TvDefaultLineHeightStyle,",
            "                    ),",
            f"                    uppercase = {'true' if style['uppercase'] else 'false'},",
            f"                    hudDynamicTypeMaxScale = {cap},",
            "                ),",
        ])
    lines.append("            )")
    lines.append("")
    lines.append("        val Standard: TvTypographyTokens = create(TvFontFamilies.DeviceDefaults)")
    lines.append("    }")
    lines.append("}")
    lines.append("")

    lines.extend([
        "@Immutable",
        "data class TvElevationSpec(",
        "    val figmaStyle: String,",
        "    val elevation: Dp,",
        "    val shadowOpacity: Float,",
        "    val sunlightBorderWidth: Dp,",
        ")",
        "",
        "@Immutable",
        "data class TvElevationTokens(",
        "    val dock: TvElevationSpec,",
        "    val floatingControl: TvElevationSpec,",
        "    val cardSubtle: TvElevationSpec,",
        ")",
        "",
    ])

    kotlin_map_fog_spec: tuple[tuple[str, str, str, bool], ...] = (
        ("fog", "map.fog", "both", True),
        ("fogCloudMacro", "map.fog-cloud-macro", "rgb", True),
        ("fogCloudWisp", "map.fog-cloud-wisp", "rgb", True),
        ("fogCloudRim", "map.fog-cloud-rim", "rgb", True),
        ("fogFrontierBloom", "map.fog-frontier-bloom", "rgb", True),
        ("privacyZone", "map.privacy-zone", "canonical", True),
        ("routeHighlight", "map.route-highlight", "none", False),
        ("corridorStroke", "map.corridor-stroke", "none", False),
        ("ground", "map.ground", "rgb", False),
        ("landuseResidential", "map.landuse-residential", "rgb", False),
        ("landuseIndustrial", "map.landuse-industrial", "rgb", False),
        ("forest", "map.forest", "rgb", False),
        ("forestOutline", "map.forest-outline", "rgb", True),
        ("park", "map.park", "rgb", False),
        ("grass", "map.grass", "rgb", False),
        ("sand", "map.sand", "rgb", False),
        ("water", "map.water", "rgb", False),
        ("waterStroke", "map.water-stroke", "rgb", False),
        ("waterShallowRim", "map.water-shallow-rim", "rgb", True),
        ("waterDepthShadow", "map.water-depth-shadow", "rgb", True),
        ("building", "map.building", "rgb", False),
        ("buildingLow", "map.building-low", "rgb", False),
        ("buildingMid", "map.building-mid", "rgb", False),
        ("buildingHigh", "map.building-high", "rgb", False),
        ("buildingShadow", "map.building-shadow", "rgb", True),
        ("buildingOutline", "map.building-outline", "rgb", True),
        ("roadMotorway", "map.road-motorway", "rgb", False),
        ("roadMotorwayCasing", "map.road-motorway-casing", "rgb", False),
        ("roadPrimary", "map.road-primary", "rgb", False),
        ("roadPrimaryCasing", "map.road-primary-casing", "rgb", False),
        ("roadFill", "map.road-fill", "rgb", False),
        ("roadCasing", "map.road-casing", "rgb", False),
        ("roadMinor", "map.road-minor", "rgb", False),
        ("roadMinorCasing", "map.road-minor-casing", "rgb", False),
        ("roadService", "map.road-service", "rgb", True),
        ("path", "map.path", "rgb", False),
        ("cycleway", "map.cycleway", "rgb", True),
        ("rail", "map.rail", "rgb", False),
        ("bridgeCasing", "map.bridge-casing", "rgb", False),
        ("bridgeShadow", "map.bridge-shadow", "rgb", True),
        ("lightSun", "map.light-sun", "rgb", False),
        ("reliefTerrace", "map.relief-terrace", "rgb", True),
        ("skyHorizonTop", "map.sky-horizon-top", "rgb", True),
        ("contour", "map.contour", "rgb_named", True),
        ("labelPrimary", "map.label-primary", "rgb", False),
        ("labelSecondary", "map.label-secondary", "rgb", False),
        ("labelHalo", "map.label-halo", "rgb", True),
        ("labelWater", "map.label-water", "rgb", False),
        ("labelPark", "map.label-park", "rgb", False),
        ("labelTransit", "map.label-transit", "rgb", False),
        ("frontierStroke", "map.frontier-stroke", "rgb", True),
        ("frontierHalo", "map.frontier-halo", "canonical", True),
        ("reliefShadow", "map.relief-shadow", "rgb", True),
        ("reliefHighlight", "map.relief-highlight", "rgb", True),
        ("reliefTintHigh", "map.relief-tint-high", "rgb", True),
        ("track", "map.track", "rgb", False),
        ("plannedRoute", "map.planned-route", "rgb", False),
        ("routeCasing", "map.route-casing", "rgb", True),
        ("routeAlt", "accent.route-alt", "rgb", True),
        ("pinFill", "map.pin-fill", "rgb", False),
        ("pinInk", "map.pin-ink", "rgb", False),
        ("pinBorder", "map.pin-border", "rgb", False),
    )
    kotlin_map_fog_scalars: tuple[str, ...] = (
        "hexInteriorOpacity",
        "routeWidth",
        "routeCasingWidth",
        "frontierWidthZ10",
        "frontierWidthZ12",
        "frontierWidthZ14",
        "frontierWidthZ15",
        "frontierWidthZ17",
        "hexFacetWidthMin",
        "hexFacetWidthMax",
        "hexFacetMinZoom",
        "hexFacetOpacity",
        "frontierMiterLimit",
    )

    # WHY / INVARIANT: Backing TvMapFogTokens with primitive arrays keeps JVM constructor
    # arity at 5 parameters (well below the 255-slot JVM method parameter limit).
    lines.extend([
        "@Immutable",
        "class TvMapFogTokens internal constructor(",
        "    private val packedColors: LongArray,",
        "    private val hexStrings: Array<String>,",
        "    private val alphas: FloatArray,",
        "    private val scalars: FloatArray,",
        "    val routeSolid: Boolean = true,",
        ") {",
    ])
    hex_idx = 0
    alpha_idx = 0
    for c_idx, (prop, _, hex_mode, has_alpha) in enumerate(kotlin_map_fog_spec):
        lines.append(f"    val {prop}: Color get() = Color(packedColors[{c_idx}].toULong())")
        if hex_mode == "both":
            lines.append(f"    val {prop}Hex: String get() = hexStrings[{hex_idx}]")
            hex_idx += 1
            lines.append(f"    val {prop}HexRgb: String get() = hexStrings[{hex_idx}]")
            hex_idx += 1
        elif hex_mode == "rgb_named":
            lines.append(f"    val {prop}HexRgb: String get() = hexStrings[{hex_idx}]")
            hex_idx += 1
        elif hex_mode in ("rgb", "canonical"):
            lines.append(f"    val {prop}Hex: String get() = hexStrings[{hex_idx}]")
            hex_idx += 1
        if has_alpha:
            lines.append(f"    val {prop}Alpha: Float get() = alphas[{alpha_idx}]")
            alpha_idx += 1
    for s_idx, s_name in enumerate(kotlin_map_fog_scalars):
        lines.append(f"    val {s_name}: Float get() = scalars[{s_idx}]")
    lines.extend([
        "",
        "    // TraVerse 3.0 canonical Cartography 3.0 aliases",
        "    val land: Color get() = ground",
        "    val landHex: String get() = groundHex",
        "    val roadMajor: Color get() = roadFill",
        "    val roadMajorHex: String get() = roadFillHex",
        "    val fogFill: Color get() = fog",
        "    val fogFrontier: Color get() = frontierStroke",
        "    val fogGlow: Color get() = frontierHalo",
        "    val reliefContour: Color get() = contour",
        "    val routePrimary: Color get() = plannedRoute",
        "",
        "    override fun equals(other: Any?): Boolean =",
        "        this === other || (",
        "            other is TvMapFogTokens &&",
        "                packedColors.contentEquals(other.packedColors) &&",
        "                hexStrings.contentEquals(other.hexStrings) &&",
        "                alphas.contentEquals(other.alphas) &&",
        "                scalars.contentEquals(other.scalars) &&",
        "                routeSolid == other.routeSolid",
        "        )",
        "",
        "    override fun hashCode(): Int {",
        "        var result = packedColors.contentHashCode()",
        "        result = 31 * result + hexStrings.contentHashCode()",
        "        result = 31 * result + alphas.contentHashCode()",
        "        result = 31 * result + scalars.contentHashCode()",
        "        result = 31 * result + routeSolid.hashCode()",
        "        return result",
        "    }",
        "}",
        "",
        "@Immutable",
        "data class TvTheme(",
        "    val mode: TvThemeMode,",
        "    val colors: TvColorTokens,",
        "    val metrics: TvMetricTokens,",
        "    val typography: TvTypographyTokens,",
        "    val elevation: TvElevationTokens,",
        "    val mapFog: TvMapFogTokens,",
        "    val preset: TvVisualPreset = if (mode == TvThemeMode.AtlasDark) TvVisualPreset.OBSIDIAN else TvVisualPreset.ALABASTER,",
        "    val isDarkAppearance: Boolean = mode == TvThemeMode.AtlasDark,",
        ") {",
        "    val isOpaqueSurfaceRequired: Boolean get() = mode.requiresOpaqueSurfaces",
        "",
        "    companion object {",
        f'        const val FIGMA_FILE_ID: String = "{vt.manifest["figmaFileId"]}"',
        f'        const val FIGMA_CHANGELOG_REV: String = "{vt.manifest["changelogRev"]}"',
        f"        const val TOTAL_VARIABLE_COUNT: Int = {vt.variable_count}",
        "",
    ])

    def _append_kotlin_theme_const(
        const_name: str,
        preset_kt: str,
        mode_kt: str,
        is_dark: bool,
        elev_slug: str,
        colors_map: dict[str, RGBA],
        hex_interior_opacity: float,
        route_width: float = 5.5,
        route_casing_width: float = 10.0,
        route_solid: bool = True,
    ) -> None:
        geom = _cartography_geometry_scalars(vt.metrics, is_sunlight=(mode_kt == "SunlightHud"))
        lines.append(f"        val {const_name} = TvTheme(")
        lines.append(f"            mode = TvThemeMode.{mode_kt},")
        lines.append("            colors = TvColorTokens(")
        lines.append("                longArrayOf(")
        for k in color_keys:
            lines.append(f"                    Color({colors_map[k].android_argb_hex}).value.toLong(), // {_swift_prop_name(k)}")
        lines.append("                ),")
        lines.append("            ),")
        lines.append("            metrics = TvMetricTokens.Standard,")
        lines.append("            typography = TvTypographyTokens.Standard,")
        lines.append("            elevation = TvElevationTokens(")
        for e_key, e_prop in (("dock", "dock"), ("floating-control", "floatingControl"), ("card-subtle", "cardSubtle")):
            ed = vt.elevation[e_key]
            lines.append(
                f"                {e_prop} = TvElevationSpec(\n"
                f'                    figmaStyle = "{ed["figmaStyle"]}",\n'
                f"                    elevation = {float(ed['androidElevationDp']):.1f}.dp,\n"
                f"                    shadowOpacity = {float(ed['opacity'][elev_slug]):.2f}f,\n"
                f"                    sunlightBorderWidth = {float(ed['sunlightBorderWidth']):.1f}.dp,\n"
                "                ),"
            )
        lines.append("            ),")
        lines.append("            mapFog = TvMapFogTokens(")
        lines.append("                packedColors = longArrayOf(")
        for prop, token_key, _, _ in kotlin_map_fog_spec:
            lines.append(f"                    Color({colors_map[token_key].android_argb_hex}).value.toLong(), // {prop}")
        lines.append("                ),")
        lines.append("                hexStrings = arrayOf(")
        for prop, token_key, hex_mode, _ in kotlin_map_fog_spec:
            c = colors_map[token_key]
            if hex_mode == "both":
                lines.append(f'                    "{c.hex_canonical}", // {prop}Hex')
                lines.append(f'                    "{c.hex_rgb}", // {prop}HexRgb')
            elif hex_mode in ("rgb", "rgb_named"):
                lines.append(f'                    "{c.hex_rgb}", // {prop}')
            elif hex_mode == "canonical":
                lines.append(f'                    "{c.hex_canonical}", // {prop}Hex')
        lines.append("                ),")
        lines.append("                alphas = floatArrayOf(")
        for prop, token_key, _, has_alpha in kotlin_map_fog_spec:
            if has_alpha:
                lines.append(f"                    {colors_map[token_key].alpha:.6f}f, // {prop}Alpha")
        lines.append("                ),")
        scalar_values = [
            ("hexInteriorOpacity", hex_interior_opacity),
            ("routeWidth", route_width),
            ("routeCasingWidth", route_casing_width),
            ("frontierWidthZ10", geom["frontierWidthZ10"]),
            ("frontierWidthZ12", geom["frontierWidthZ12"]),
            ("frontierWidthZ14", geom["frontierWidthZ14"]),
            ("frontierWidthZ15", geom["frontierWidthZ15"]),
            ("frontierWidthZ17", geom["frontierWidthZ17"]),
            ("hexFacetWidthMin", geom["hexFacetWidthMin"]),
            ("hexFacetWidthMax", geom["hexFacetWidthMax"]),
            ("hexFacetMinZoom", geom["hexFacetMinZoom"]),
            ("hexFacetOpacity", geom["hexFacetOpacity"]),
            ("frontierMiterLimit", geom["frontierMiterLimit"]),
        ]
        lines.append("                scalars = floatArrayOf(")
        for s_name, s_val in scalar_values:
            s_str = f"{s_val:.1f}" if s_val == round(s_val, 1) else f"{s_val:g}"
            lines.append(f"                    {s_str}f, // {s_name}")
        lines.append("                ),")
        lines.append(f"                routeSolid = {'true' if route_solid else 'false'},")
        lines.append("            ),")
        lines.append(f"            preset = TvVisualPreset.{preset_kt},")
        lines.append(f"            isDarkAppearance = {'true' if is_dark else 'false'},")
        lines.append("        )")
        lines.append("")

    for slug, _, _, kotlin_name, _ in THEME_FILES:
        rt = vt.themes[slug]
        full_colors = _augment_legacy_theme_colors(slug, rt.tokens)
        _append_kotlin_theme_const(
            const_name=kotlin_name,
            preset_kt="OBSIDIAN" if slug == "atlas-dark" else "ALABASTER",
            mode_kt=kotlin_name,
            is_dark=(slug == "atlas-dark"),
            elev_slug=slug,
            colors_map=full_colors,
            hex_interior_opacity=rt.scalars["map.hex-interior-opacity"],
        )

    for preset_id, _, _, kotlin_enum, _, _ in PRESET_FILES:
        for mode_slug, _, _, mode_kt in PRESET_MODES:
            rp = vt.presets[(preset_id, mode_slug)]
            _append_kotlin_theme_const(
                const_name=rp.kotlin_name,
                preset_kt=kotlin_enum,
                mode_kt=mode_kt,
                is_dark=(rp.appearance == "dark"),
                elev_slug=mode_slug,
                colors_map=rp.tokens,
                hex_interior_opacity=rp.scalars["map.hex-interior-opacity"],
                route_width=rp.scalars["map.route-width"],
                route_casing_width=rp.scalars["map.route-casing-width"],
                route_solid=rp.route_solid,
            )

    lines.extend([
        "        val Alabaster: TvTheme get() = AlabasterLight",
        "        val Alpine: TvTheme get() = AlpineLight",
        "        val Obsidian: TvTheme get() = ObsidianDark",
        "",
        "        // Backward-compatible TraVerse 2.0 preset aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)",
        "        val Cube: TvTheme get() = AlabasterLight",
        "        val CubeLight: TvTheme get() = AlabasterLight",
        "        val CubeDark: TvTheme get() = AlabasterDark",
        "        val CubeSunlightHud: TvTheme get() = AlabasterSunlightHud",
        "        val Horizon: TvTheme get() = AlpineLight",
        "        val HorizonLight: TvTheme get() = AlpineLight",
        "        val HorizonDark: TvTheme get() = AlpineDark",
        "        val HorizonSunlightHud: TvTheme get() = AlpineSunlightHud",
        "        val Vice: TvTheme get() = ObsidianDark",
        "        val ViceLight: TvTheme get() = ObsidianLight",
        "        val ViceDark: TvTheme get() = ObsidianDark",
        "        val ViceSunlightHud: TvTheme get() = ObsidianSunlightHud",
        "",
        "        fun resolve(",
        "            mode: TvThemeMode,",
        "            fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,",
        "        ): TvTheme {",
        "            val base = when (mode) {",
        "                TvThemeMode.AtlasLight -> AtlasLight",
        "                TvThemeMode.AtlasDark -> AtlasDark",
        "                TvThemeMode.SunlightHud -> SunlightHud",
        "            }",
        "            if (fontFamilies == TvFontFamilies.DeviceDefaults) return base",
        "            return base.copy(typography = TvTypographyTokens.create(fontFamilies))",
        "        }",
        "",
        "        fun resolve(",
        "            preset: TvVisualPreset,",
        "            mode: TvThemeMode = preset.defaultMode,",
        "            fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,",
        "        ): TvTheme {",
        "            val base = when (preset) {",
        "                TvVisualPreset.ALABASTER -> when (mode) {",
        "                    TvThemeMode.AtlasLight -> AlabasterLight",
        "                    TvThemeMode.AtlasDark -> AlabasterDark",
        "                    TvThemeMode.SunlightHud -> AlabasterSunlightHud",
        "                }",
        "                TvVisualPreset.ALPINE -> when (mode) {",
        "                    TvThemeMode.AtlasLight -> AlpineLight",
        "                    TvThemeMode.AtlasDark -> AlpineDark",
        "                    TvThemeMode.SunlightHud -> AlpineSunlightHud",
        "                }",
        "                TvVisualPreset.OBSIDIAN -> when (mode) {",
        "                    TvThemeMode.AtlasLight -> ObsidianLight",
        "                    TvThemeMode.AtlasDark -> ObsidianDark",
        "                    TvThemeMode.SunlightHud -> ObsidianSunlightHud",
        "                }",
        "            }",
        "            if (fontFamilies == TvFontFamilies.DeviceDefaults) return base",
        "            return base.copy(typography = TvTypographyTokens.create(fontFamilies))",
        "        }",
        "    }",
        "}",
        "",
        "val LocalTvTheme = staticCompositionLocalOf { TvTheme.AlabasterLight }",
        "",
    ])
    return "\n".join(lines)


def generate_outputs(package_root: Path) -> dict[Path, str]:
    vt = validate_tokens(package_root)
    return {
        package_root / "tokens/tokens.json": render_compiled_tokens_json(vt),
        package_root / "generated/map-tokens.json": render_map_tokens_json(vt),
        package_root / "ios/Sources/TraVerseDesignSystem/Generated/DesignTokens.swift": render_swift(vt),
        package_root
        / "android/src/main/kotlin/com/traverse/designsystem/generated/DesignTokens.kt": render_kotlin(vt),
    }


def run_generator(package_root: Path, check: bool = False, verbose: bool = False) -> int:
    outputs = generate_outputs(package_root)
    drifts: list[str] = []

    for target_path, expected_content in outputs.items():
        rel = target_path.relative_to(package_root)
        if check:
            if not target_path.is_file():
                drifts.append(f"Missing generated file: {rel}")
                continue
            actual_content = target_path.read_text(encoding="utf-8")
            if actual_content != expected_content:
                diff = "".join(
                    difflib.unified_diff(
                        actual_content.splitlines(keepends=True),
                        expected_content.splitlines(keepends=True),
                        fromfile=f"actual/{rel}",
                        tofile=f"expected/{rel}",
                        n=2,
                    )
                )
                drifts.append(f"Drift detected in {rel}:\n{diff[:1200]}")
        else:
            target_path.parent.mkdir(parents=True, exist_ok=True)
            target_path.write_text(expected_content, encoding="utf-8")
            if verbose:
                print(f"Generated {rel}")

    if check and drifts:
        print("TOKEN CODEGEN CHECK FAILED:", file=sys.stderr)
        for item in drifts:
            print(item, file=sys.stderr)
        print(
            "\nRun 'python3 packages/design-system/tools/generate_tokens.py' to regenerate.",
            file=sys.stderr,
        )
        return 1

    status = "CHECK PASS" if check else "GENERATED"
    print(
        f"generate_tokens: {status} ({EXPECTED_TOTAL_VARIABLES} Figma variables, 3 base themes + "
        f"9 TraVerse 3.0 preset themes [Alabaster/Alpine/Obsidian x Light/Dark/SunlightHUD], "
        f"WCAG & SunlightHUD >= 12:1 verified, {len(outputs)} artifacts)"
    )
    return 0


def main(argv: list[str] | None = None) -> int:
    default_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(
        description="Validate W3C DTCG Token SSOT and generate SwiftUI, Compose, and Map/Fog tokens."
    )
    parser.add_argument(
        "--root",
        type=Path,
        default=default_root,
        help="Path to packages/design-system root (defaults to script parent).",
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Verify generated files match tokens/ without modifying disk.",
    )
    parser.add_argument("--verbose", action="store_true", help="Print each generated file.")
    args = parser.parse_args(argv)

    try:
        return run_generator(args.root.resolve(), check=args.check, verbose=args.verbose)
    except TokenValidationError as exc:
        print(f"TOKEN VALIDATION FAILED:\n{exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
