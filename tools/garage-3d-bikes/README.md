# TraVerse Garage 3D Bicycles Factory (Blender 5.2 Cycles Metal)

Parametric Blender 5.2 LTS (`Cycles Metal`, `AgX`, `OPENIMAGEDENOISE`) studio asset factory generating the 360° RGBA WebP turntables (`assets/garage-bikes/`) and 3D→2D wear anchor manifest for all 4 TraVerse Smart Garage bicycle profiles (`gravel`, `road`, `city`, `mtb`).

## Modules

- `bike_geometry.py` — Parametric A2C geometry, showroom PBR finishes, and exact 3D anchors for all 5 Smart Garage 2.2 service zones (`chain`, `brakePads`, `tires`, `cassette`, `forkService`).
- `bike_parts.py` — Modular SubD/lathe/swept-tube `bpy` builders (128-segment tires & rims, 3D tread lugs, 24–28 tangential `2-cross` spokes, hydroformed/aero frames, forks including MTB Kashima suspension fork, sculpted saddles, profile cockpits, `1×`/`2×` drivetrains with linked roller chain, ventilated `160/180mm` rotors & calipers, and City fenders/rack/guard/lamp).
- `studio_scene.py` — Cycles Metal GPU setup, `AgX - Punchy`, orbiting 6-light studio + cool rim strip-light rig (works seamlessly on both `Alabaster #FFFFFF` and `Obsidian #141926`), radial-falloff `z = 0` Shadow Catcher, and automatic 360° bounding-cylinder framing (`65 mm` telephoto, `12°` elevation).
- `validate_geometry.py` — Automated fail-fast verification of all 5 invariants (ground contact `|min_z| < 0.001 m`, zero floating disconnected parts, tire clearance `>= 8 mm`, alpha framing margin `>= 5%`, and 5/5 3D→2D anchor projections).
- `render_turntable.py` — CLI for PoC sheets (`--poc-sheets`), full 192-frame WebP pack generation (`--build-all`), and full-pack RGBA/margin/Gate-3 verification (`--verify-pack`).

## Commands

```bash
# 1. Validate all 4 profiles against all 5 invariants
/Applications/Blender.app/Contents/MacOS/Blender --background --python-exit-code 1 \
  --python tools/garage-3d-bikes/validate_geometry.py

# 2. Build production 4x48 (192 frames) 800x480 straight-alpha WebP pack + manifest.json
# Requires `cwebp` (`brew install webp`) for lossy-alpha compression (<= 5.5 MiB Gate 3 budget).
/Applications/Blender.app/Contents/MacOS/Blender --background --python-exit-code 1 \
  --python tools/garage-3d-bikes/render_turntable.py -- \
  --build-all --samples 128 --quality 76 --alpha-quality 72 --output-dir assets/garage-bikes

# 3. Verify all 192 decoded RGBA WebP frames, alpha margins (>= 5%), manifest, and <= 5.5 MiB budget
/Applications/Blender.app/Contents/MacOS/Blender --background --python-exit-code 1 \
  --python tools/garage-3d-bikes/render_turntable.py -- \
  --verify-pack --output-dir assets/garage-bikes
```

## UI Integration Note (Designer Sign-Off Contract)

- **Clean showroom by default:** healthy components (`> 25%` remaining resource) render in pure natural PBR materials with zero green overlay or pins.
- **220 pt/dp card wear callouts (`<= 25%` / `0%`):** render **only a compact 8 pt dot + soft radial halo** at the `(u, v)` projection from `assets/garage-bikes/manifest.json` when `visible == true`, and **expand the text pill only on tap** (or when the user focuses the corresponding maintenance row), keeping the studio bike silhouette uncluttered.
- **Default Hero frame:** `defaultHeroFrame = 44` (`yaw = 330°`, drive-side 3/4 view).
