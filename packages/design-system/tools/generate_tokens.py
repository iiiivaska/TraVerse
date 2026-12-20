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
EXPECTED_CHANGELOG_REV = "rev-008"
EXPECTED_PRIMITIVE_COUNT = 64
EXPECTED_THEME_TOKEN_COUNT = 47
EXPECTED_TYPOGRAPHY_VAR_COUNT = 12
EXPECTED_TEXT_STYLE_COUNT = 12
EXPECTED_TOTAL_VARIABLES = 235

THEME_FILES = (
    ("atlas-light", "Theme/AtlasLight", "atlasLight", "AtlasLight", "themes/atlas-light.json"),
    ("atlas-dark", "Theme/AtlasDark", "atlasDark", "AtlasDark", "themes/atlas-dark.json"),
    ("sunlight-hud", "Theme/SunlightHUD", "sunlightHud", "SunlightHud", "themes/sunlight-hud.json"),
)

THEME_GROUPS = ("surface", "border", "ink", "accent", "hud", "map")
SUNLIGHT_OPAQUE_GROUPS = ("surface", "border", "ink", "accent", "hud")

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
class ValidatedTokens:
    primitives: dict[str, RGBA]
    themes: dict[str, ResolvedTheme]
    metrics: dict[str, float]
    font_families: dict[str, str]
    font_sizes: dict[str, float]
    text_styles: dict[str, dict[str, Any]]
    elevation: dict[str, dict[str, Any]]
    surface_glass: dict[str, dict[str, Any]]
    manifest: dict[str, Any]
    variable_count: int


def _verify_theme_wcag(theme_slug: str, resolved: dict[str, RGBA]) -> dict[str, float]:
    """Validate WCAG 2.1 contrast ratios and strict SunlightHUD opacity."""
    is_sunlight = theme_slug == "sunlight-hud"

    if is_sunlight:
        for key, rgba in resolved.items():
            group = key.split(".", 1)[0]
            if group in SUNLIGHT_OPAQUE_GROUPS and rgba.a != 255:
                raise TokenValidationError(
                    f"SunlightHUD opacity violation: '{key}' has alpha={rgba.alpha:.3f} "
                    f"({rgba.hex_canonical}); all SunlightHUD {group}/* tokens must be strictly opaque (alpha == 1.0)"
                )

    # Ensure backing surfaces themselves are opaque before contrast verification
    for bg_key in (
        "surface.base",
        "surface.dock",
        "surface.card",
        "surface.atlas-dock",
        "surface.atlas-card",
        "surface.inverse-pill",
        "accent.amber",
        "hud.maneuver-bg",
    ):
        bg_rgba = resolved[bg_key]
        if bg_rgba.a != 255:
            raise TokenValidationError(
                f"{theme_slug}: backing surface '{bg_key}' must be opaque (alpha == 1.0), got {bg_rgba.hex_canonical}"
            )

    rules: list[tuple[str, str, float]] = [
        ("ink.primary", "surface.base", 15.0 if is_sunlight else 12.0),
        ("ink.primary", "surface.dock", 15.0 if is_sunlight else 12.0),
        ("ink.primary", "surface.card", 15.0 if is_sunlight else 12.0),
        ("ink.primary", "surface.atlas-dock", 15.0 if is_sunlight else 12.0),
        ("ink.primary", "surface.atlas-card", 15.0 if is_sunlight else 12.0),
        ("ink.secondary", "surface.base", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.dock", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.card", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.atlas-dock", 12.0 if is_sunlight else 7.0),
        ("ink.secondary", "surface.atlas-card", 11.5 if is_sunlight else 6.5),
        ("ink.muted", "surface.base", 7.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.dock", 7.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.card", 7.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.atlas-dock", 7.0 if is_sunlight else 4.5),
        ("ink.muted", "surface.atlas-card", 6.5 if is_sunlight else 4.5),
        ("ink.inverse", "surface.inverse-pill", 15.0 if is_sunlight else 12.0),
        # Instrument amber #F5A600 + #0A0C0F = 9.64:1 (exceeds WCAG AAA 7.0:1);
        # Dark #FFB81C + #0A0C0F = 11.31:1.
        ("accent.amber-ink", "accent.amber", 9.0),
        ("hud.maneuver-ink", "hud.maneuver-bg", 11.0),
        ("hud.timer-red", "surface.atlas-dock", 4.5),
        ("hud.metric-accent", "surface.atlas-dock", 3.0),
        ("ink.on-accent", "accent.corridor", 4.5),
        ("ink.on-accent", "accent.record-green", 4.5),
        ("ink.on-accent", "accent.timer-red", 4.5),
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

    # 3. Metrics (18)
    metrics_section = metrics_raw.get("metrics")
    if not isinstance(metrics_section, dict):
        raise TokenValidationError("tokens/metrics.json missing 'metrics'")
    metrics_flat = _flatten_two_level(metrics_section, "metrics", "tokens/metrics.json")
    metrics: dict[str, float] = {}
    for key, meta in metrics_flat.items():
        val = meta["$value"]
        if not isinstance(val, (int, float)) or isinstance(val, bool) or val <= 0:
            raise TokenValidationError(f"metrics.{key}: expected positive number, got {val!r}")
        metrics[key] = float(val)
    if len(metrics) != 18:
        raise TokenValidationError(f"Expected 18 Metrics tokens, found {len(metrics)}")

    # Ergonomic minimums (ADR-005 & Figma 01)
    if metrics.get("metrics.touch.min", 0) < 44:
        raise TokenValidationError("metrics.touch.min must be >= 44pt")
    if metrics.get("metrics.touch.hud-secondary", 0) < 52:
        raise TokenValidationError("metrics.touch.hud-secondary must be >= 52pt")
    if metrics.get("metrics.touch.hud-primary", 0) < 64:
        raise TokenValidationError("metrics.touch.hud-primary must be >= 64pt")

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

    resolved_text_styles: dict[str, dict[str, Any]] = {}
    for style_key, style in raw_text_styles.items():
        fam_ref = style["fontFamily"]
        fam_match = ALIAS_RE.match(fam_ref) if isinstance(fam_ref, str) else None
        if fam_match:
            target = fam_match.group(1)
            if target not in font_families:
                raise TokenValidationError(f"textStyles.{style_key}: unknown fontFamily alias '{target}'")
            fam_val = font_families[target]
        else:
            fam_val = str(fam_ref)

        size_ref = style["fontSize"]
        if isinstance(size_ref, str):
            size_match = ALIAS_RE.match(size_ref)
            if not size_match or size_match.group(1) not in font_sizes:
                raise TokenValidationError(f"textStyles.{style_key}: unknown fontSize alias '{size_ref}'")
            size_val = font_sizes[size_match.group(1)]
        else:
            size_val = float(size_ref)

        resolved_text_styles[style_key] = {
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
        metrics=metrics,
        font_families=font_families,
        font_sizes=font_sizes,
        text_styles=resolved_text_styles,
        elevation=elevation_styles,
        surface_glass=surface_glass,
        manifest=manifest_raw,
        variable_count=len(all_source_paths),
    )


def render_compiled_tokens_json(vt: ValidatedTokens) -> str:
    payload = {
        "schemaVersion": "1.0.0",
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
        "metrics": {k: v for k, v in sorted(vt.metrics.items())},
        "typography": {
            "fontFamilies": {k: v for k, v in sorted(vt.font_families.items())},
            "fontSizes": {k: v for k, v in sorted(vt.font_sizes.items())},
            "textStyles": vt.text_styles,
        },
        "elevation": vt.elevation,
        "surfaceGlass": vt.surface_glass,
    }
    return json.dumps(payload, indent=2, ensure_ascii=False) + "\n"


def render_map_tokens_json(vt: ValidatedTokens) -> str:
    map_keys = (
        ("fog", "map.fog"),
        ("privacyZone", "map.privacy-zone"),
        ("routeHighlight", "map.route-highlight"),
        ("corridorStroke", "map.corridor-stroke"),
        ("ground", "map.ground"),
        ("park", "map.park"),
        ("water", "map.water"),
        ("waterStroke", "map.water-stroke"),
        ("roadFill", "map.road-fill"),
        ("roadCasing", "map.road-casing"),
        ("cycleway", "map.cycleway"),
        ("contour", "map.contour"),
        ("frontierStroke", "map.frontier-stroke"),
        ("frontierHalo", "map.frontier-halo"),
        ("track", "map.track"),
        ("plannedRoute", "map.planned-route"),
    )
    themes_out: dict[str, Any] = {}
    for slug, rt in vt.themes.items():
        theme_map: dict[str, Any] = {}
        for out_name, token_key in map_keys:
            rgba = rt.tokens[token_key]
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
        theme_map["hexInteriorOpacity"] = rt.scalars["map.hex-interior-opacity"]
        themes_out[slug] = theme_map

    payload = {
        "schemaVersion": "1.1.0",
        "generatedNote": "DO NOT EDIT — GENERATED FROM tokens/",
        "figmaChangelogRev": vt.manifest["changelogRev"],
        "themes": themes_out,
    }
    return json.dumps(payload, indent=2, ensure_ascii=False) + "\n"


def _semantic_color_keys(vt: ValidatedTokens) -> list[str]:
    ordered: list[str] = []
    sample = vt.themes["atlas-light"].tokens
    for group in THEME_GROUPS:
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
    lines.append("    public var surfaceValues: [(name: String, value: TvColorRGBA)] {[")
    for k in color_keys:
        if k.startswith("surface."):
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
    typo_fields: list[tuple[str, str]] = []
    for k in sorted(vt.font_families.keys()):
        typo_fields.append((_swift_prop_name(k), "String"))
    for k in sorted(vt.font_sizes.keys()):
        typo_fields.append((_swift_prop_name(k), "TvDimension"))
    for style_key in vt.text_styles.keys():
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
    for style_key, style in vt.text_styles.items():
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
        "        let privacyZone: TvColorRGBA",
        "        let routeHighlight: TvColorRGBA",
        "        let corridorStroke: TvColorRGBA",
        "        let ground: TvColorRGBA",
        "        let park: TvColorRGBA",
        "        let water: TvColorRGBA",
        "        let waterStroke: TvColorRGBA",
        "        let roadFill: TvColorRGBA",
        "        let roadCasing: TvColorRGBA",
        "        let cycleway: TvColorRGBA",
        "        let contour: TvColorRGBA",
        "        let frontierStroke: TvColorRGBA",
        "        let frontierHalo: TvColorRGBA",
        "        let track: TvColorRGBA",
        "        let plannedRoute: TvColorRGBA",
        "        let hexInteriorOpacity: Double",
        "",
        "        init(",
        "            fog: TvColorRGBA,",
        "            privacyZone: TvColorRGBA,",
        "            routeHighlight: TvColorRGBA,",
        "            corridorStroke: TvColorRGBA,",
        "            ground: TvColorRGBA,",
        "            park: TvColorRGBA,",
        "            water: TvColorRGBA,",
        "            waterStroke: TvColorRGBA,",
        "            roadFill: TvColorRGBA,",
        "            roadCasing: TvColorRGBA,",
        "            cycleway: TvColorRGBA,",
        "            contour: TvColorRGBA,",
        "            frontierStroke: TvColorRGBA,",
        "            frontierHalo: TvColorRGBA,",
        "            track: TvColorRGBA,",
        "            plannedRoute: TvColorRGBA,",
        "            hexInteriorOpacity: Double",
        "        ) {",
        "            self.fog = fog",
        "            self.privacyZone = privacyZone",
        "            self.routeHighlight = routeHighlight",
        "            self.corridorStroke = corridorStroke",
        "            self.ground = ground",
        "            self.park = park",
        "            self.water = water",
        "            self.waterStroke = waterStroke",
        "            self.roadFill = roadFill",
        "            self.roadCasing = roadCasing",
        "            self.cycleway = cycleway",
        "            self.contour = contour",
        "            self.frontierStroke = frontierStroke",
        "            self.frontierHalo = frontierHalo",
        "            self.track = track",
        "            self.plannedRoute = plannedRoute",
        "            self.hexInteriorOpacity = hexInteriorOpacity",
        "        }",
        "    }",
        "",
        "    private let storage: Storage",
        "",
        "    public var fog: TvColorRGBA { storage.fog }",
        "    public var privacyZone: TvColorRGBA { storage.privacyZone }",
        "    public var routeHighlight: TvColorRGBA { storage.routeHighlight }",
        "    public var corridorStroke: TvColorRGBA { storage.corridorStroke }",
        "    public var ground: TvColorRGBA { storage.ground }",
        "    public var park: TvColorRGBA { storage.park }",
        "    public var water: TvColorRGBA { storage.water }",
        "    public var waterStroke: TvColorRGBA { storage.waterStroke }",
        "    public var roadFill: TvColorRGBA { storage.roadFill }",
        "    public var roadCasing: TvColorRGBA { storage.roadCasing }",
        "    public var cycleway: TvColorRGBA { storage.cycleway }",
        "    public var contour: TvColorRGBA { storage.contour }",
        "    public var frontierStroke: TvColorRGBA { storage.frontierStroke }",
        "    public var frontierHalo: TvColorRGBA { storage.frontierHalo }",
        "    public var track: TvColorRGBA { storage.track }",
        "    public var plannedRoute: TvColorRGBA { storage.plannedRoute }",
        "    public var hexInteriorOpacity: Double { storage.hexInteriorOpacity }",
        "",
        "    public init(",
        "        fog: TvColorRGBA,",
        "        privacyZone: TvColorRGBA,",
        "        routeHighlight: TvColorRGBA,",
        "        corridorStroke: TvColorRGBA,",
        "        ground: TvColorRGBA,",
        "        park: TvColorRGBA,",
        "        water: TvColorRGBA,",
        "        waterStroke: TvColorRGBA,",
        "        roadFill: TvColorRGBA,",
        "        roadCasing: TvColorRGBA,",
        "        cycleway: TvColorRGBA,",
        "        contour: TvColorRGBA,",
        "        frontierStroke: TvColorRGBA,",
        "        frontierHalo: TvColorRGBA,",
        "        track: TvColorRGBA,",
        "        plannedRoute: TvColorRGBA,",
        "        hexInteriorOpacity: Double",
        "    ) {",
        "        self.storage = Storage(",
        "            fog: fog,",
        "            privacyZone: privacyZone,",
        "            routeHighlight: routeHighlight,",
        "            corridorStroke: corridorStroke,",
        "            ground: ground,",
        "            park: park,",
        "            water: water,",
        "            waterStroke: waterStroke,",
        "            roadFill: roadFill,",
        "            roadCasing: roadCasing,",
        "            cycleway: cycleway,",
        "            contour: contour,",
        "            frontierStroke: frontierStroke,",
        "            frontierHalo: frontierHalo,",
        "            track: track,",
        "            plannedRoute: plannedRoute,",
        "            hexInteriorOpacity: hexInteriorOpacity",
        "        )",
        "    }",
        "",
        "    public static func == (lhs: TvMapFogTokens, rhs: TvMapFogTokens) -> Bool {",
        "        if lhs.storage === rhs.storage { return true }",
        "        return lhs.storage.fog == rhs.storage.fog",
        "            && lhs.storage.privacyZone == rhs.storage.privacyZone",
        "            && lhs.storage.routeHighlight == rhs.storage.routeHighlight",
        "            && lhs.storage.corridorStroke == rhs.storage.corridorStroke",
        "            && lhs.storage.ground == rhs.storage.ground",
        "            && lhs.storage.park == rhs.storage.park",
        "            && lhs.storage.water == rhs.storage.water",
        "            && lhs.storage.waterStroke == rhs.storage.waterStroke",
        "            && lhs.storage.roadFill == rhs.storage.roadFill",
        "            && lhs.storage.roadCasing == rhs.storage.roadCasing",
        "            && lhs.storage.cycleway == rhs.storage.cycleway",
        "            && lhs.storage.contour == rhs.storage.contour",
        "            && lhs.storage.frontierStroke == rhs.storage.frontierStroke",
        "            && lhs.storage.frontierHalo == rhs.storage.frontierHalo",
        "            && lhs.storage.track == rhs.storage.track",
        "            && lhs.storage.plannedRoute == rhs.storage.plannedRoute",
        "            && lhs.storage.hexInteriorOpacity == rhs.storage.hexInteriorOpacity",
        "    }",
        "",
        "    public func hash(into hasher: inout Hasher) {",
        "        hasher.combine(storage.fog)",
        "        hasher.combine(storage.privacyZone)",
        "        hasher.combine(storage.routeHighlight)",
        "        hasher.combine(storage.corridorStroke)",
        "        hasher.combine(storage.ground)",
        "        hasher.combine(storage.park)",
        "        hasher.combine(storage.water)",
        "        hasher.combine(storage.waterStroke)",
        "        hasher.combine(storage.roadFill)",
        "        hasher.combine(storage.roadCasing)",
        "        hasher.combine(storage.cycleway)",
        "        hasher.combine(storage.contour)",
        "        hasher.combine(storage.frontierStroke)",
        "        hasher.combine(storage.frontierHalo)",
        "        hasher.combine(storage.track)",
        "        hasher.combine(storage.plannedRoute)",
        "        hasher.combine(storage.hexInteriorOpacity)",
        "    }",
        "}",
        "",
        "public struct TvTheme: Sendable, Equatable {",
        "    private final class Storage: Sendable {",
        "        let mode: TvThemeMode",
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
        "            mode: TvThemeMode,",
        "            rawColors: TvColorRGBATokens,",
        "            metrics: TvMetricTokens,",
        "            typography: TvTypographyTokens,",
        "            elevation: TvElevationTokens,",
        "            mapFog: TvMapFogTokens",
        "        ) {",
        "            self.mode = mode",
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
        "    public var mode: TvThemeMode { storage.mode }",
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
        "        mode: TvThemeMode,",
        "        rawColors: TvColorRGBATokens,",
        "        metrics: TvMetricTokens,",
        "        typography: TvTypographyTokens,",
        "        elevation: TvElevationTokens,",
        "        hexInteriorOpacity: Double = 0.0",
        "    ) {",
        "        let mapFog = TvMapFogTokens(",
        "            fog: rawColors.mapFog,",
        "            privacyZone: rawColors.mapPrivacyZone,",
        "            routeHighlight: rawColors.mapRouteHighlight,",
        "            corridorStroke: rawColors.mapCorridorStroke,",
        "            ground: rawColors.mapGround,",
        "            park: rawColors.mapPark,",
        "            water: rawColors.mapWater,",
        "            waterStroke: rawColors.mapWaterStroke,",
        "            roadFill: rawColors.mapRoadFill,",
        "            roadCasing: rawColors.mapRoadCasing,",
        "            cycleway: rawColors.mapCycleway,",
        "            contour: rawColors.mapContour,",
        "            frontierStroke: rawColors.mapFrontierStroke,",
        "            frontierHalo: rawColors.mapFrontierHalo,",
        "            track: rawColors.mapTrack,",
        "            plannedRoute: rawColors.mapPlannedRoute,",
        "            hexInteriorOpacity: hexInteriorOpacity",
        "        )",
        "        self.storage = Storage(",
        "            mode: mode,",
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
        "        return lhs.storage.mode == rhs.storage.mode",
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

    for slug, _, swift_name, _, _ in THEME_FILES:
        rt = vt.themes[slug]
        lines.append(f"    public static let {swift_name} = TvTheme(")
        lines.append(f"        mode: .{swift_name},")
        lines.append("        rawColors: TvColorRGBATokens(")
        color_inits = [
            f"            {_swift_prop_name(k)}: {_swift_rgba_literal(rt.tokens[k])}"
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
                f"                opacity: {float(ed['opacity'][slug]):.2f},\n"
                f"                sunlightBorderWidth: {float(ed['sunlightBorderWidth']):.1f},\n"
                f"                shadowColor: {_swift_rgba_literal(shadow_rgba)}\n"
                "            )"
            )
        lines.append(",\n".join(elev_items))
        lines.append("        ),")
        lines.append(f"        hexInteriorOpacity: {rt.scalars['map.hex-interior-opacity']:.1f}")
        lines.append("    )")
        lines.append("")

    lines.extend([
        "    public static func resolve(_ mode: TvThemeMode) -> TvTheme {",
        "        switch mode {",
        "        case .atlasLight: return .atlasLight",
        "        case .atlasDark: return .atlasDark",
        "        case .sunlightHud: return .sunlightHud",
        "        }",
        "    }",
        "}",
        "",
        "#if canImport(SwiftUI)",
        "private struct TvThemeEnvironmentKey: EnvironmentKey {",
        "    static let defaultValue: TvTheme = .atlasLight",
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
        "data class TvColorTokens(",
    ]
    for k in color_keys:
        lines.append(f"    val {_swift_prop_name(k)}: Color,")
    lines.append(")")
    lines.append("")

    lines.append("@Immutable")
    lines.append("data class TvMetricTokens(")
    for k in metric_keys:
        lines.append(f"    val {_swift_prop_name(k)}: Dp,")
    lines.append(") {")
    lines.append("    companion object {")
    lines.append("        val Standard = TvMetricTokens(")
    for k in metric_keys:
        lines.append(f"            {_swift_prop_name(k)} = {vt.metrics[k]:.1f}.dp,")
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
    for k in sorted(vt.font_families.keys()):
        lines.append(f"    val {_swift_prop_name(k)}: String,")
    for k in sorted(vt.font_sizes.keys()):
        lines.append(f"    val {_swift_prop_name(k)}: Float,")
    for style_key in vt.text_styles.keys():
        lines.append(f"    val {to_camel_case([style_key])}: TvTextStyleSpec,")
    lines.append(") {")
    lines.append("    companion object {")
    lines.append("        fun create(fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults): TvTypographyTokens =")
    lines.append("            TvTypographyTokens(")
    for k in sorted(vt.font_families.keys()):
        lines.append(f'                {_swift_prop_name(k)} = "{vt.font_families[k]}",')
    for k in sorted(vt.font_sizes.keys()):
        lines.append(f"                {_swift_prop_name(k)} = {vt.font_sizes[k]:.1f}f,")
    for style_key, style in vt.text_styles.items():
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
        "@Immutable",
        "data class TvMapFogTokens(",
        "    val fog: Color,",
        "    val fogHex: String,",
        "    val fogHexRgb: String,",
        "    val fogAlpha: Float,",
        "    val privacyZone: Color,",
        "    val privacyZoneHex: String,",
        "    val privacyZoneAlpha: Float,",
        "    val routeHighlight: Color,",
        "    val corridorStroke: Color,",
        "    val ground: Color,",
        "    val groundHex: String,",
        "    val park: Color,",
        "    val parkHex: String,",
        "    val water: Color,",
        "    val waterHex: String,",
        "    val waterStroke: Color,",
        "    val waterStrokeHex: String,",
        "    val roadFill: Color,",
        "    val roadFillHex: String,",
        "    val roadCasing: Color,",
        "    val roadCasingHex: String,",
        "    val cycleway: Color,",
        "    val cyclewayHex: String,",
        "    val contour: Color,",
        "    val contourHexRgb: String,",
        "    val contourAlpha: Float,",
        "    val frontierStroke: Color,",
        "    val frontierStrokeHex: String,",
        "    val frontierHalo: Color,",
        "    val frontierHaloHex: String,",
        "    val frontierHaloAlpha: Float,",
        "    val track: Color,",
        "    val trackHex: String,",
        "    val plannedRoute: Color,",
        "    val plannedRouteHex: String,",
        "    val hexInteriorOpacity: Float,",
        ")",
        "",
        "@Immutable",
        "data class TvTheme(",
        "    val mode: TvThemeMode,",
        "    val colors: TvColorTokens,",
        "    val metrics: TvMetricTokens,",
        "    val typography: TvTypographyTokens,",
        "    val elevation: TvElevationTokens,",
        "    val mapFog: TvMapFogTokens,",
        ") {",
        "    val isOpaqueSurfaceRequired: Boolean get() = mode.requiresOpaqueSurfaces",
        "",
        "    companion object {",
        f'        const val FIGMA_FILE_ID: String = "{vt.manifest["figmaFileId"]}"',
        f'        const val FIGMA_CHANGELOG_REV: String = "{vt.manifest["changelogRev"]}"',
        f"        const val TOTAL_VARIABLE_COUNT: Int = {vt.variable_count}",
        "",
    ])

    for slug, _, _, kotlin_name, _ in THEME_FILES:
        rt = vt.themes[slug]
        fog = rt.tokens["map.fog"]
        priv = rt.tokens["map.privacy-zone"]
        route = rt.tokens["map.route-highlight"]
        corr = rt.tokens["map.corridor-stroke"]
        ground = rt.tokens["map.ground"]
        park = rt.tokens["map.park"]
        water = rt.tokens["map.water"]
        water_stroke = rt.tokens["map.water-stroke"]
        road_fill = rt.tokens["map.road-fill"]
        road_casing = rt.tokens["map.road-casing"]
        cycleway = rt.tokens["map.cycleway"]
        contour = rt.tokens["map.contour"]
        frontier_stroke = rt.tokens["map.frontier-stroke"]
        frontier_halo = rt.tokens["map.frontier-halo"]
        track = rt.tokens["map.track"]
        planned_route = rt.tokens["map.planned-route"]
        hex_interior_opacity = rt.scalars["map.hex-interior-opacity"]
        lines.append(f"        val {kotlin_name} = TvTheme(")
        lines.append(f"            mode = TvThemeMode.{kotlin_name},")
        lines.append("            colors = TvColorTokens(")
        for k in color_keys:
            lines.append(f"                {_swift_prop_name(k)} = Color({rt.tokens[k].android_argb_hex}),")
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
                f"                    shadowOpacity = {float(ed['opacity'][slug]):.2f}f,\n"
                f"                    sunlightBorderWidth = {float(ed['sunlightBorderWidth']):.1f}.dp,\n"
                "                ),"
            )
        lines.append("            ),")
        lines.append("            mapFog = TvMapFogTokens(")
        lines.append(f"                fog = Color({fog.android_argb_hex}),")
        lines.append(f'                fogHex = "{fog.hex_canonical}",')
        lines.append(f'                fogHexRgb = "{fog.hex_rgb}",')
        lines.append(f"                fogAlpha = {fog.alpha:.6f}f,")
        lines.append(f"                privacyZone = Color({priv.android_argb_hex}),")
        lines.append(f'                privacyZoneHex = "{priv.hex_canonical}",')
        lines.append(f"                privacyZoneAlpha = {priv.alpha:.6f}f,")
        lines.append(f"                routeHighlight = Color({route.android_argb_hex}),")
        lines.append(f"                corridorStroke = Color({corr.android_argb_hex}),")
        lines.append(f"                ground = Color({ground.android_argb_hex}),")
        lines.append(f'                groundHex = "{ground.hex_rgb}",')
        lines.append(f"                park = Color({park.android_argb_hex}),")
        lines.append(f'                parkHex = "{park.hex_rgb}",')
        lines.append(f"                water = Color({water.android_argb_hex}),")
        lines.append(f'                waterHex = "{water.hex_rgb}",')
        lines.append(f"                waterStroke = Color({water_stroke.android_argb_hex}),")
        lines.append(f'                waterStrokeHex = "{water_stroke.hex_rgb}",')
        lines.append(f"                roadFill = Color({road_fill.android_argb_hex}),")
        lines.append(f'                roadFillHex = "{road_fill.hex_rgb}",')
        lines.append(f"                roadCasing = Color({road_casing.android_argb_hex}),")
        lines.append(f'                roadCasingHex = "{road_casing.hex_rgb}",')
        lines.append(f"                cycleway = Color({cycleway.android_argb_hex}),")
        lines.append(f'                cyclewayHex = "{cycleway.hex_rgb}",')
        lines.append(f"                contour = Color({contour.android_argb_hex}),")
        lines.append(f'                contourHexRgb = "{contour.hex_rgb}",')
        lines.append(f"                contourAlpha = {contour.alpha:.6f}f,")
        lines.append(f"                frontierStroke = Color({frontier_stroke.android_argb_hex}),")
        lines.append(f'                frontierStrokeHex = "{frontier_stroke.hex_rgb}",')
        lines.append(f"                frontierHalo = Color({frontier_halo.android_argb_hex}),")
        lines.append(f'                frontierHaloHex = "{frontier_halo.hex_canonical}",')
        lines.append(f"                frontierHaloAlpha = {frontier_halo.alpha:.6f}f,")
        lines.append(f"                track = Color({track.android_argb_hex}),")
        lines.append(f'                trackHex = "{track.hex_rgb}",')
        lines.append(f"                plannedRoute = Color({planned_route.android_argb_hex}),")
        lines.append(f'                plannedRouteHex = "{planned_route.hex_rgb}",')
        lines.append(f"                hexInteriorOpacity = {hex_interior_opacity:.1f}f,")
        lines.append("            ),")
        lines.append("        )")
        lines.append("")

    lines.extend([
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
        "    }",
        "}",
        "",
        "val LocalTvTheme = staticCompositionLocalOf { TvTheme.AtlasLight }",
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
        f"generate_tokens: {status} ({EXPECTED_TOTAL_VARIABLES} variables, 3 themes, "
        f"WCAG & SunlightHUD opacity verified, {len(outputs)} artifacts)"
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
