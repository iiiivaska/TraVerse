#include <metal_stdlib>
using namespace metal;

// ============================================================================
// TraVerse map-fog-engine — 2-Pass GPU Fog of War Metal Shaders (ADR-002 §2.2)
//
// Pass 1 (Dirty-Flag Only):
//   Renders CPU-culled explored H3 cells and simplified corridor capsules
//   (40-60 m) in camera-anchor-relative Mercator space into a half-resolution
//   MTLPixelFormat.r8Unorm cutout texture (clear = 1.0 unexplored, 0.0 = revealed)
//   using MTLBlendOperation.min so overlapping corridors blend cleanly without seams.
//
// Pass 2 (Single Fullscreen Pass, above roads & 3D fill-extrusion buildings):
//   Draws a single fullscreen triangle (vertex_id 0..2, zero VBO) compositing
//   atmospheric Fog of War (alpha 0.70..0.85) modulated by the half-res R8 mask.
//   Shimmer is strictly disabled when isRecordingActive == true (static fog).
// ============================================================================

struct FogPass1Uniforms {
    float4x4 anchoredMvp;   // projectionMatrix * Translate(anchorX, anchorY, 0) computed in double on CPU
    float edgeSoftness;     // [0.0, 1.0] soft radial falloff width ratio
    float padding0;
    float padding1;
    float padding2;
};

struct FogCellInstance {
    float relX;
    float relY;
    float radiusMerc;
};

struct FogCapsuleInstance {
    float ax;
    float ay;
    float bx;
    float by;
    float radiusMerc;
};

struct FogPass1Out {
    float4 position [[position]];
    float2 localCoord;      // Cell: [-1, 1]^2; Capsule: local space along segment
    float halfLength;       // 0 for cells, half segment length / radius for capsules
    float edgeSoftness;
};

// Quad corner offsets for instanced 2-triangle (6-vertex) billboards.
constant float2 kQuadCorners[6] = {
    float2(-1.0, -1.0),
    float2( 1.0, -1.0),
    float2(-1.0,  1.0),
    float2(-1.0,  1.0),
    float2( 1.0, -1.0),
    float2( 1.0,  1.0)
};

vertex FogPass1Out fog_pass1_cell_vertex(
    uint vertexId [[vertex_id]],
    uint instanceId [[instance_id]],
    constant FogCellInstance* cells [[buffer(0)]],
    constant FogPass1Uniforms& uniforms [[buffer(1)]]
) {
    FogCellInstance cell = cells[instanceId];
    float2 corner = kQuadCorners[vertexId % 6u];
    float2 worldPos = float2(cell.relX, cell.relY) + corner * cell.radiusMerc;

    FogPass1Out out;
    out.position = uniforms.anchoredMvp * float4(worldPos, 0.0, 1.0);
    out.localCoord = corner;
    out.halfLength = 0.0;
    out.edgeSoftness = clamp(uniforms.edgeSoftness, 0.02, 0.95);
    return out;
}

vertex FogPass1Out fog_pass1_capsule_vertex(
    uint vertexId [[vertex_id]],
    uint instanceId [[instance_id]],
    constant FogCapsuleInstance* capsules [[buffer(0)]],
    constant FogPass1Uniforms& uniforms [[buffer(1)]]
) {
    FogCapsuleInstance cap = capsules[instanceId];
    float2 a = float2(cap.ax, cap.ay);
    float2 b = float2(cap.bx, cap.by);
    float2 mid = 0.5 * (a + b);
    float2 delta = b - a;
    float segLen = length(delta);
    float2 dir = (segLen > 1e-7) ? (delta / segLen) : float2(1.0, 0.0);
    float2 perp = float2(-dir.y, dir.x);

    float r = max(cap.radiusMerc, 1e-7);
    float halfLen = 0.5 * segLen;
    float2 corner = kQuadCorners[vertexId % 6u];

    float along = corner.x * (halfLen + r);
    float across = corner.y * r;
    float2 worldPos = mid + dir * along + perp * across;

    FogPass1Out out;
    out.position = uniforms.anchoredMvp * float4(worldPos, 0.0, 1.0);
    out.localCoord = float2(along / r, across / r);
    out.halfLength = halfLen / r;
    out.edgeSoftness = clamp(uniforms.edgeSoftness, 0.02, 0.95);
    return out;
}

// Outputs remaining fog opacity in R channel (0.0 = fully revealed, 1.0 = full fog).
// Pipeline MUST use MTLBlendOperation.min so overlapping cutouts smoothly union.
fragment float fog_pass1_cutout_fragment(FogPass1Out in [[stage_in]]) {
    float clampedX = clamp(in.localCoord.x, -in.halfLength, in.halfLength);
    float2 diff = float2(in.localCoord.x - clampedX, in.localCoord.y);
    float dist = length(diff);

    float innerEdge = max(0.0, 1.0 - in.edgeSoftness);
    float fogOpacity = smoothstep(innerEdge, 1.0, dist);
    return saturate(fogOpacity);
}

// ----------------------------------------------------------------------------
// Pass 2: Fullscreen Atmospheric Fog of War Composite
// ----------------------------------------------------------------------------

struct FogPass2Uniforms {
    float4 fogTintRgba;         // Token-sourced map/fog RGBA (RGB tint + base alpha)
    float4 frontierStrokeRgba;  // Token-sourced map/frontier-stroke RGBA (~2.6px outer boundary)
    float4 frontierHaloRgba;    // Token-sourced map/frontier-halo RGBA (6-7px fog-side halo)
    float opacity;              // Clamped [0.70, 0.85] per ADR-002 §2.2
    float shimmerTime;          // Frozen at 0.0 whenever shimmerEnabled == false / recording active
    float shimmerAmplitude;     // 0.0 when static fog; subtle <= 0.03 during interactive browse
    float padding;
};

struct FogPass2Out {
    float4 position [[position]];
    float2 uv;
};

vertex FogPass2Out fog_pass2_fullscreen_vertex(uint vertexId [[vertex_id]]) {
    // Fullscreen triangle covering NDC [-1, 1]^2 with zero VBO overhead.
    float2 pos = float2(
        (vertexId == 1u) ? 3.0 : -1.0,
        (vertexId == 2u) ? 3.0 : -1.0
    );
    FogPass2Out out;
    out.position = float4(pos, 0.0, 1.0);
    out.uv = float2(0.5 * (pos.x + 1.0), 0.5 * (1.0 - pos.y));
    return out;
}

// Single-pass frontier-only fog composite (0% interior cell grid lines).
// Pass 1 stores 0.0 for revealed regions and 1.0 for unexplored fog, so m = 1.0 - mask.
fragment float4 fog_pass2_composite_fragment(
    FogPass2Out in [[stage_in]],
    texture2d<float, access::sample> r8VisibilityMask [[texture(0)]],
    sampler linearSampler [[sampler(0)]],
    constant FogPass2Uniforms& uniforms [[buffer(0)]]
) {
    float maskValue = r8VisibilityMask.sample(linearSampler, in.uv).r;
    float m = 1.0 - maskValue;
    float baseAlpha = clamp(uniforms.opacity, 0.70, 0.85);

    float2 texelSize = float2(
        1.0 / max(1.0, float(r8VisibilityMask.get_width())),
        1.0 / max(1.0, float(r8VisibilityMask.get_height()))
    );

    constexpr float2 kDirs[8] = {
        float2( 1.0,  0.0), float2(-1.0,  0.0),
        float2( 0.0,  1.0), float2( 0.0, -1.0),
        float2( 0.70710678,  0.70710678), float2(-0.70710678,  0.70710678),
        float2( 0.70710678, -0.70710678), float2(-0.70710678, -0.70710678)
    };

    float2 coreStep = texelSize * 1.3;
    float2 haloStep = texelSize * 3.5;

    float maxNeighborCore = m;
    float minNeighborCore = m;
    float maxNeighborHalo = m;

    for (int i = 0; i < 8; ++i) {
        float mCore = 1.0 - r8VisibilityMask.sample(linearSampler, in.uv + kDirs[i] * coreStep).r;
        maxNeighborCore = max(maxNeighborCore, mCore);
        minNeighborCore = min(minNeighborCore, mCore);

        float mHalo = 1.0 - r8VisibilityMask.sample(linearSampler, in.uv + kDirs[i] * haloStep).r;
        maxNeighborHalo = max(maxNeighborHalo, mHalo);
    }

    // Strictly outer perimeter of merged revealed cutouts; interior neighbors share m == 1.0 -> gradient 0.
    float edgeCore = smoothstep(0.15f, 0.55f, abs(maxNeighborCore - minNeighborCore));
    // INVARIANT: Metal Shading Language §6.4 requires edge0 < edge1 for smoothstep (inverted bounds are UB).
    float fogSideWeight = 1.0f - smoothstep(0.35f, 0.65f, m);
    float edgeHalo = smoothstep(0.05f, 0.45f, maxNeighborHalo - m) * fogSideWeight;

    // Subtle atmospheric shimmer strictly gated off during recording (shimmerAmplitude == 0.0).
    float shimmerWave = sin(in.uv.x * 14.0 + uniforms.shimmerTime) *
                        cos(in.uv.y * 11.0 - uniforms.shimmerTime * 0.7);
    float shimmerOffset = uniforms.shimmerAmplitude * shimmerWave * maskValue;

    float fogCoverage = (m > 0.5) ? 0.0 : maskValue;
    float fogAlpha = clamp(baseAlpha * fogCoverage + shimmerOffset * fogSideWeight, 0.0, 0.90);

    float haloAlpha = clamp(edgeHalo * uniforms.frontierHaloRgba.a, 0.0, 1.0);
    float outAlpha = haloAlpha + fogAlpha * (1.0 - haloAlpha);
    float3 outRgb = (outAlpha > 1e-5)
        ? (uniforms.frontierHaloRgba.rgb * haloAlpha + uniforms.fogTintRgba.rgb * fogAlpha * (1.0 - haloAlpha)) / outAlpha
        : uniforms.fogTintRgba.rgb;

    float coreAlpha = clamp(edgeCore * uniforms.frontierStrokeRgba.a, 0.0, 1.0);
    float finalAlpha = coreAlpha + outAlpha * (1.0 - coreAlpha);
    float3 finalRgb = (finalAlpha > 1e-5)
        ? (uniforms.frontierStrokeRgba.rgb * coreAlpha + outRgb * outAlpha * (1.0 - coreAlpha)) / finalAlpha
        : outRgb;

    return float4(finalRgb, finalAlpha);
}
