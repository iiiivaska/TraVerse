// TraVerse map-fog-engine — OpenGL ES 3.00 Reference Shaders (ADR-002 §2.2 & Gate #34)
// Canonical GLSL ES 3.00 source mirrored in fog_gl_shaders.hpp for zero-IO compile at initialize().

// ==================== PASS 1: CELL CUTOUT VERTEX ====================
// #version 300 es
// precision highp float;
// layout(location = 0) in vec2 a_corner;     // [-1, 1]^2 quad corner
// layout(location = 1) in vec3 a_cell_xyr;   // instanced [rel_merc_x, rel_merc_y, radius_merc]
// uniform mat4 u_anchored_mvp;               // projectionMatrix * Translate(anchorX, anchorY, 0)
// out vec2 v_local;
// out float v_half_len;
// void main() {
//     vec2 world_pos = a_cell_xyr.xy + a_corner * a_cell_xyr.z;
//     gl_Position = u_anchored_mvp * vec4(world_pos, 0.0, 1.0);
//     v_local = a_corner;
//     v_half_len = 0.0;
// }

// ==================== PASS 1: CAPSULE CUTOUT VERTEX ====================
// #version 300 es
// precision highp float;
// layout(location = 0) in vec2 a_corner;     // [-1, 1]^2 quad corner
// layout(location = 1) in vec4 a_cap_ab;     // instanced [ax, ay, bx, by]
// layout(location = 2) in float a_cap_r;     // instanced [radius_merc]
// uniform mat4 u_anchored_mvp;
// out vec2 v_local;
// out float v_half_len;
// void main() {
//     vec2 a = a_cap_ab.xy;
//     vec2 b = a_cap_ab.zw;
//     vec2 mid = 0.5 * (a + b);
//     vec2 delta = b - a;
//     float seg_len = length(delta);
//     vec2 dir = (seg_len > 1e-7) ? (delta / seg_len) : vec2(1.0, 0.0);
//     vec2 perp = vec2(-dir.y, dir.x);
//     float r = max(a_cap_r, 1e-7);
//     float half_len = 0.5 * seg_len;
//     float along = a_corner.x * (half_len + r);
//     float across = a_corner.y * r;
//     vec2 world_pos = mid + dir * along + perp * across;
//     gl_Position = u_anchored_mvp * vec4(world_pos, 0.0, 1.0);
//     v_local = vec2(along / r, across / r);
//     v_half_len = half_len / r;
// }

// ==================== PASS 1: R8 CUTOUT FRAGMENT ====================
// #version 300 es
// precision highp float;
// uniform float u_edge_softness;
// in vec2 v_local;
// in float v_half_len;
// out float o_fog_opacity; // Written to GL_R8 FBO with glBlendEquation(GL_MIN)
// void main() {
//     float cx = clamp(v_local.x, -v_half_len, v_half_len);
//     float d = length(vec2(v_local.x - cx, v_local.y));
//     float inner = max(0.0, 1.0 - clamp(u_edge_softness, 0.02, 0.95));
//     o_fog_opacity = clamp(smoothstep(inner, 1.0, d), 0.0, 1.0);
// }

// ==================== PASS 2: FULLSCREEN FOG VERTEX ====================
// #version 300 es
// precision highp float;
// out vec2 v_uv;
// void main() {
//     vec2 pos = vec2((gl_VertexID == 1) ? 3.0 : -1.0, (gl_VertexID == 2) ? 3.0 : -1.0);
//     gl_Position = vec4(pos, 0.0, 1.0);
//     v_uv = 0.5 * (pos + vec2(1.0));
// }

// ==================== PASS 2: FULLSCREEN FRONTIER-ONLY FOG FRAGMENT ====================
// #version 300 es
// precision highp float;
// uniform sampler2D u_r8_mask;
// uniform vec4 u_fog_tint_rgba;
// uniform vec4 u_frontier_stroke_rgba;
// uniform vec4 u_frontier_halo_rgba;
// uniform float u_opacity;           // Clamped [0.70, 0.85]
// uniform float u_shimmer_time;      // Frozen at 0.0 when static / recording active
// uniform float u_shimmer_amplitude; // 0.0 when static / recording active
// in vec2 v_uv;
// out vec4 o_color;
// void main() {
//     float mask = texture(u_r8_mask, v_uv).r;
//     float m = 1.0 - mask;
//     float base_alpha = clamp(u_opacity, 0.70, 0.85);
//     ivec2 tex_dim = textureSize(u_r8_mask, 0);
//     vec2 texel_size = vec2(1.0 / max(1.0, float(tex_dim.x)), 1.0 / max(1.0, float(tex_dim.y)));
//     const vec2 dirs[8] = vec2[8](
//         vec2(1.0, 0.0), vec2(-1.0, 0.0), vec2(0.0, 1.0), vec2(0.0, -1.0),
//         vec2(0.70710678, 0.70710678), vec2(-0.70710678, 0.70710678),
//         vec2(0.70710678, -0.70710678), vec2(-0.70710678, -0.70710678)
//     );
//     vec2 core_step = texel_size * 1.3;
//     vec2 halo_step = texel_size * 3.5;
//     float max_core = m;
//     float min_core = m;
//     float max_halo = m;
//     for (int i = 0; i < 8; ++i) {
//         float m_core = 1.0 - texture(u_r8_mask, v_uv + dirs[i] * core_step).r;
//         max_core = max(max_core, m_core);
//         min_core = min(min_core, m_core);
//         float m_halo = 1.0 - texture(u_r8_mask, v_uv + dirs[i] * halo_step).r;
//         max_halo = max(max_halo, m_halo);
//     }
//     float edge_core = smoothstep(0.15, 0.55, abs(max_core - min_core));
//     // INVARIANT: GLSL ES 3.00 §8.3 requires edge0 < edge1 for smoothstep (inverted bounds are UB).
//     float fog_side = 1.0 - smoothstep(0.35, 0.65, m);
//     float edge_halo = smoothstep(0.05, 0.45, max_halo - m) * fog_side;
//     float wave = sin(v_uv.x * 14.0 + u_shimmer_time) * cos(v_uv.y * 11.0 - u_shimmer_time * 0.7);
//     float fog_coverage = (m > 0.5) ? 0.0 : mask;
//     float fog_alpha = clamp(base_alpha * fog_coverage + u_shimmer_amplitude * wave * mask * fog_side, 0.0, 0.90);
//     float halo_alpha = clamp(edge_halo * u_frontier_halo_rgba.a, 0.0, 1.0);
//     float out_alpha = halo_alpha + fog_alpha * (1.0 - halo_alpha);
//     vec3 out_rgb = (out_alpha > 1e-5)
//         ? (u_frontier_halo_rgba.rgb * halo_alpha + u_fog_tint_rgba.rgb * fog_alpha * (1.0 - halo_alpha)) / out_alpha
//         : u_fog_tint_rgba.rgb;
//     float core_alpha = clamp(edge_core * u_frontier_stroke_rgba.a, 0.0, 1.0);
//     float final_alpha = core_alpha + out_alpha * (1.0 - core_alpha);
//     vec3 final_rgb = (final_alpha > 1e-5)
//         ? (u_frontier_stroke_rgba.rgb * core_alpha + out_rgb * out_alpha * (1.0 - core_alpha)) / final_alpha
//         : out_rgb;
//     o_color = vec4(final_rgb, final_alpha);
// }
