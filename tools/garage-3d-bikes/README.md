# TraVerse Garage 3D Bicycles Factory (Blender 5.2 Cycles Metal)

Parametric Blender 5.2 LTS (`Cycles Metal`, `AgX`, `OPENIMAGEDENOISE`) studio asset factory generating the 360° RGBA WebP turntables (`assets/garage-bikes/`) and 3D→2D wear anchor manifest for all 4 TraVerse Smart Garage bicycle profiles (`gravel`, `road`, `city`, `mtb`).

## Modules

- `bike_geometry.py` — Parametric A2C geometry, showroom PBR finishes, and exact 3D anchors for all 5 Smart Garage 2.2 service zones (`chain`, `brakePads`, `tires`, `cassette`, `forkService`).
- `bike_parts.py` — Modular SubD/lathe/swept-tube `bpy` builders (128-segment tires & rims, 3D tread lugs, 24–28 tangential `2-cross` spokes, hydroformed/aero frames, forks including MTB Kashima fork and rear air shock, sculpted saddles, profile cockpits, `1×`/`2×` drivetrains with linked roller chain and pinned derailleur pulleys, ventilated `160/180mm` rotors & calipers, and City step-through frame, fenders, rack, guard and lights).
- `studio_scene.py` — Cycles Metal GPU setup, `AgX - Punchy`, orbiting 6-light studio + cool rim strip-light rig (works seamlessly on both `Alabaster #FFFFFF` and `Obsidian #141926`), radial-falloff `z = 0` Shadow Catcher, and automatic 360° bounding-cylinder framing (`65 mm` telephoto, `12°` elevation).
- `validate_geometry.py` — Automated fail-fast verification of all 5 invariants (ground contact `|min_z| < 0.001 m`, zero floating vertex-connected mesh islands via `BVHTree overlap, 0 mm tolerance`, tire clearance `>= 8 mm` at frame/fork and `>= 10 mm` at both fenders, alpha framing margin `>= 5%`, and 5/5 3D→2D anchor projections).
- `render_turntable.py` — CLI for PoC sheets (`--poc-sheets`), full 192-frame WebP pack generation (`--build-all`, fail-closed if `cwebp` is missing unless `--allow-blender-webp` is passed), and full-pack RGBA/margin/anchor/Gate-3 verification (`--verify-pack`).

## Commands

```bash
# Avoid stale Metal binary archives when compiling kernels on macOS.
export CYCLES_METAL_DISABLE_BINARY_ARCHIVES=1

# 1. Validate all 4 profiles against all 5 invariants (including BVHTree mesh-island connectivity)
/Applications/Blender.app/Contents/MacOS/Blender --background --factory-startup --python-exit-code 1 \
  --python tools/garage-3d-bikes/validate_geometry.py

# 2. Build production 4x48 (192 frames) 800x480 straight-alpha WebP pack + manifest.json
# Requires `cwebp` (`brew install webp`) for lossless alpha and lossy RGB compression (<= 5.5 MiB Gate 3 budget).
/Applications/Blender.app/Contents/MacOS/Blender --background --factory-startup --python-exit-code 1 \
  --python tools/garage-3d-bikes/render_turntable.py -- \
  --build-all --samples 32 --quality 72 --alpha-quality 100 --output-dir assets/garage-bikes

# 3. Verify all 192 decoded RGBA WebP frames, alpha margins (>= 5%), 960 exact center-pixel hits (including hidden anchors), and <= 5.5 MiB budget
/Applications/Blender.app/Contents/MacOS/Blender --background --factory-startup --python-exit-code 1 \
  --python tools/garage-3d-bikes/render_turntable.py -- \
  --verify-pack --output-dir assets/garage-bikes
```

The production preset uses fixed 32-sample coverage, OpenImageDenoise and a fixed seed. The shadow catcher is filtered before lossless alpha encoding. Frame 12 is directly behind the bike (90°). Frame 20 shows the rear three-quarter view from the non-drive side (150°).

## UI Integration Note (Designer Sign-Off Contract)

Aligned with `SmartGarage22Engine.swift` wear thresholds:

- **Healthy (`> 40%` remaining resource — `OK`):** 100% clean showroom 3D bike with natural PBR materials and zero green paint or pins.
- **Attention (`15%–40%` remaining resource — `DUE_SOON`):** compact `8 pt` amber dot + soft radial halo at `(u, v)` from `assets/garage-bikes/manifest.json` when `visible == true`.
- **Critical (`<= 15%` / `0%` remaining resource — `OVERDUE`):** compact `8 pt` terracotta/red critical dot + soft radial halo.
- **220 pt/dp card restraint:** expand the text pill **only on tap** (or when the user focuses the corresponding maintenance row), keeping the studio bike silhouette uncluttered.
- **Default Hero frame:** `defaultHeroFrame = 44` (`yaw = 330°`, drive-side 3/4 view).
