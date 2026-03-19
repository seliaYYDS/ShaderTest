#version 150

uniform sampler2D DiffuseSampler;
uniform float Time;
uniform float Darken;
uniform float Collapse;
uniform float Flash;
uniform float Heat;
uniform vec2 FocusCenter;
uniform float FocusRadius;
uniform vec2 ScreenSize;

in vec2 texCoord;

out vec4 fragColor;

float saturate(float x) {
    return clamp(x, 0.0, 1.0);
}

float ring(float x, float center, float width) {
    float d = (x - center) / max(width, 0.0001);
    return exp(-d * d);
}

void main() {
    vec2 offset = texCoord - FocusCenter;
    offset.x *= ScreenSize.x / max(ScreenSize.y, 1.0);
    vec2 screenOffset = texCoord - vec2(0.5);
    screenOffset.x *= ScreenSize.x / max(ScreenSize.y, 1.0);

    float radius = max(FocusRadius, 0.001);
    float dist = length(offset) / radius;
    float wideDist = length(offset) / (radius * 2.8);
    vec2 dir = length(offset) > 0.0001 ? normalize(offset) : vec2(0.0);

    float core = 1.0 - saturate(dist);
    float wide = 1.0 - saturate(wideDist);
    float warp = Collapse * (0.004 + core * 0.018);
    vec2 heatWave = dir * (sin(dist * 18.0 - Time * 9.5) * 0.0035 + cos(offset.y * 34.0 + Time * 6.8) * 0.0018) * Heat * wide;
    vec2 warpedUv = texCoord - dir * warp + heatWave;

    vec3 base = texture(DiffuseSampler, texCoord).rgb;
    vec3 warped = texture(DiffuseSampler, warpedUv).rgb;
    vec3 red = texture(DiffuseSampler, warpedUv + dir * (Collapse * 0.004 + Flash * 0.006)).rgb;
    vec3 blue = texture(DiffuseSampler, warpedUv - dir * (Collapse * 0.004 + Flash * 0.006)).rgb;

    vec3 color = mix(base, warped, saturate(0.10 + Collapse * 0.38 + Heat * 0.16));
    color += vec3(red.r - base.r, 0.0, blue.b - base.b) * (Collapse * 0.10 + Flash * 0.18 + Heat * 0.05);

    float chantGlow = pow(core, 1.6) * Darken;
    float collapseRing = ring(dist, mix(0.34, 0.08, Collapse), 0.16) * Collapse;
    float flashCore = ring(dist, 0.0, 0.46) * Flash;
    float shockRing = ring(dist, 0.72, 0.20) * Flash;
    float emberHaze = (0.5 + 0.5 * sin(dist * 20.0 - Time * 8.0)) * wide * Heat;
    float chargeBase = smoothstep(0.03, 0.40, Darken);
    float chargeSurge = smoothstep(0.18, 0.62, Darken);
    float chargeMode = chargeBase * (1.0 - saturate(Flash * 1.4 + Heat * 0.9 + Collapse * 0.8));
    float edgeDist = length(screenOffset) / 0.82;
    float chargeVignette = smoothstep(0.14, 1.04, edgeDist) * chargeMode;
    float chargeRedBloom = smoothstep(0.08, 0.96, edgeDist) * chargeMode * (0.36 + chargeSurge * 0.64);
    float chargePulse = 0.96 + 0.04 * sin(Time * 3.2 + edgeDist * 7.0);

    color *= 1.0 - Darken * (0.14 + wide * 0.34);
    color *= 1.0 - chargeVignette * (0.16 + Darken * 0.16) * chargePulse;
    color += vec3(0.40, 0.05, 0.02) * chantGlow * 0.32;
    color += vec3(0.92, 0.22, 0.06) * collapseRing * 0.48;
    color += vec3(1.0, 0.92, 0.62) * flashCore * 1.05;
    color += vec3(1.0, 0.50, 0.16) * shockRing * 0.38;
    color += vec3(0.96, 0.32, 0.12) * emberHaze * 0.18;
    color += vec3(0.36, 0.02, 0.04) * chargeVignette * (0.18 + Darken * 0.30);
    color += vec3(0.44, 0.03, 0.06) * chargeRedBloom * (0.14 + Darken * 0.26) * chargePulse;

    float globalFlash = Flash * 0.22;
    color = mix(base * (1.0 - Darken * 0.08), color, saturate(0.34 + Darken * 0.18 + Collapse * 0.32 + Heat * 0.12 + Flash * 0.56));
    color = mix(color, vec3(1.0, 0.97, 0.90), globalFlash);

    fragColor = vec4(color, 1.0);
}
