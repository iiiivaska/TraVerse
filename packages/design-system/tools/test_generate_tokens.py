#!/usr/bin/env python3
"""Unit tests for Cartography 3.5++ 3D elevation SSOT token validation and generation."""

from __future__ import annotations

import json
import shutil
import tempfile
import unittest
from pathlib import Path

import generate_tokens as gt

PACKAGE_ROOT = Path(__file__).resolve().parent.parent


class GenerateTokens3DElevationTests(unittest.TestCase):
    def test_repo_tokens_validate_and_satisfy_3d_clearance_invariant(self) -> None:
        vt = gt.validate_tokens(PACKAGE_ROOT)
        self.assertEqual(vt.variable_count, 298)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-deck-base-height-m"], 58.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-deck-thickness-m"], 24.0)
        self.assertEqual(vt.metrics["metrics.cartography.building-max-height-m"], 54.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-amphitheater-inset-macro-m"], 68.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-amphitheater-inset-upper-m"], 96.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-collar-3d-opacity-ratio"], 0.25)

        day_geom = gt._cartography_geometry_scalars(vt.metrics, is_sunlight=False)
        self.assertGreaterEqual(
            day_geom["cloudDeckBaseHeightM"],
            day_geom["buildingMaxHeightM"] + 4.0,
        )
        sun_geom = gt._cartography_geometry_scalars(vt.metrics, is_sunlight=True)
        self.assertEqual(sun_geom["buildingMaxHeightM"], 54.0)
        self.assertEqual(sun_geom["cloudDeckBaseHeightM"], 0.0)
        self.assertEqual(sun_geom["cloudDeckThicknessM"], 0.0)
        self.assertEqual(sun_geom["cloudAmphitheaterInsetMacroM"], 0.0)
        self.assertEqual(sun_geom["cloudAmphitheaterInsetUpperM"], 0.0)
        self.assertEqual(sun_geom["cloudCollar3dOpacityRatio"], 0.0)

    def _copy_tokens_dir(self, tmp: Path) -> Path:
        pkg = tmp / "design-system"
        shutil.copytree(PACKAGE_ROOT / "tokens", pkg / "tokens")
        return pkg

    def _mutate_metric_and_manifest(self, pkg: Path, leaf: str, new_value: float) -> None:
        metrics_path = pkg / "tokens/metrics.json"
        metrics_data = json.loads(metrics_path.read_text(encoding="utf-8"))
        metrics_data["metrics"]["cartography"][leaf]["$value"] = new_value
        metrics_path.write_text(json.dumps(metrics_data, indent=2), encoding="utf-8")

        manifest_path = pkg / "tokens/figma-sync-manifest.json"
        manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
        tpath = f"metrics.cartography.{leaf}"
        for item in manifest_data["variables"]:
            if item.get("tokenPath") == tpath:
                item["value"] = new_value
        manifest_path.write_text(json.dumps(manifest_data, indent=2), encoding="utf-8")

    def test_rejects_cloud_deck_base_less_than_building_max_plus_4m(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            pkg = self._copy_tokens_dir(Path(tmpdir))
            self._mutate_metric_and_manifest(pkg, "cloud-deck-base-height-m", 57.5)
            with self.assertRaises(gt.TokenValidationError) as ctx:
                gt.validate_tokens(pkg)
            self.assertIn("cloud_deck_base_height_m", str(ctx.exception))

    def test_rejects_upper_amphitheater_inset_smaller_than_macro_inset(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            pkg = self._copy_tokens_dir(Path(tmpdir))
            self._mutate_metric_and_manifest(pkg, "cloud-amphitheater-inset-upper-m", 60.0)
            with self.assertRaises(gt.TokenValidationError) as ctx:
                gt.validate_tokens(pkg)
            self.assertIn("cloud-amphitheater-inset-upper-m", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
