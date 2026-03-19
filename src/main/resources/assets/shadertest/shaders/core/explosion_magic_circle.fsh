#version 150

uniform float OuterRadius;
uniform float InnerRadius;
uniform float Softness;
uniform float Intensity;
uniform float Time;
uniform float Collapse;
uniform float HalfMask;
uniform float UnfoldProgress;
uniform float HalfGap;

in vec4 vertexColor;
in vec3 localPos;

out vec4 fragColor;

float saturate(float x) {
    return clamp(x, 0.0, 1.0);
}

float ringPulse(float radius, float center, float width) {
    float d = (radius - center) / max(width, 0.0001);
    return exp(-d * d);
}

void main() {
    vec2 planePos = localPos.xz;
    float radial = length(planePos);
    float outer = max(OuterRadius, 0.001);
    float inner = clamp(InnerRadius, 0.0, outer);
    float unfold = saturate(UnfoldProgress);
    float splitMask = 1.0;

    if (abs(HalfMask) > 0.5) {
        float direction = sign(HalfMask);
        planePos.y -= direction * HalfGap;
        float signedCoord = planePos.y * direction;
        splitMask = smoothstep(-Softness * 1.15, 0.0, signedCoord);
        if (splitMask <= 0.001) {
            discard;
        }
        radial = length(planePos);
    }

    float revealRadius = mix(0.0, outer + Softness * 1.4 + 0.04, unfold);
    float radialReveal = 1.0 - smoothstep(revealRadius, revealRadius + Softness * 1.8 + 0.04, radial);
    if (radialReveal <= 0.001) {
        discard;
    }

    if (radial > outer + Softness * 2.0 || radial < max(inner - Softness * 2.0, 0.0)) {
        discard;
    }

    float angle = atan(planePos.y, planePos.x);
    float normalized = radial / outer;
    float pulse = 0.74 + 0.26 * sin(Time * 1.7 + normalized * 11.0);

    float ringMask = smoothstep(max(inner - Softness, 0.0), inner, radial)
            * (1.0 - smoothstep(outer, outer + Softness, radial));
    float outerRim = ringPulse(radial, outer, Softness * 0.65 + 0.05);
    float innerRim = ringPulse(radial, inner, Softness * 0.85 + 0.03);
    float spokes = pow(abs(sin(angle * 10.0 + Time * (1.3 + Collapse * 2.0))), 18.0);
    float runes = pow(abs(sin(angle * 22.0 - radial * (2.6 + Collapse * 4.2) + Time * 2.8)), 16.0);
    float lattice = pow(abs(sin(normalized * 18.0 - Time * 1.9 + angle * 3.0)), 10.0) * (0.20 + Collapse * 0.70);
    float arcGaps = smoothstep(0.24, 0.84, 0.5 + 0.5 * sin(angle * 6.0 - Time * 0.7 + normalized * 6.5));
    float innerGlyphs = ringPulse(normalized, 0.34 + Collapse * 0.08, 0.05) * (0.42 + 0.58 * spokes);
    float outerGlyphs = ringPulse(normalized, 0.80, 0.045) * (0.38 + 0.62 * runes);
    float emberBand = ringPulse(normalized, 0.63 - Collapse * 0.05, 0.07) * (0.40 + 0.60 * runes);
    float clearWindow = 1.0 - ringPulse(normalized, 0.53, 0.08) * 0.84;
    float voidCuts = 1.0 - saturate(
            ringPulse(normalized, 0.46, 0.06) * 0.45
            + pow(abs(sin(angle * 4.0 - Time * 0.5 + normalized * 9.0)), 18.0) * 0.36
            + pow(abs(sin(angle * 2.0 + Time * 0.3 + normalized * 5.0)), 24.0) * 0.28
    );
    float blackVeins = pow(abs(sin(angle * 14.0 + normalized * 11.0 - Time * 1.1)), 18.0) * ringMask;
    float collapseGlow = mix(1.0, 1.65, Collapse);

    float alpha = (ringMask * 0.28 + outerRim * 0.72 + innerRim * 0.26
            + spokes * ringMask * 0.14 + runes * ringMask * 0.14 + lattice * ringMask * 0.08
            + innerGlyphs * 0.28 + outerGlyphs * 0.22 + emberBand * 0.18)
            * mix(0.28, 1.0, arcGaps) * clearWindow * voidCuts * splitMask * radialReveal
            * Intensity * pulse * collapseGlow * vertexColor.a;
    alpha = saturate(alpha);
    if (alpha < 0.004) {
        discard;
    }

    vec3 emberRed = mix(vec3(0.12, 0.01, 0.02), vertexColor.rgb, 0.82);
    vec3 crimson = vec3(0.55, 0.04, 0.05);
    vec3 gold = vec3(1.0, 0.18, 0.16);
    vec3 darkVoid = vec3(0.02, 0.0, 0.0);

    vec3 color = emberRed * (0.20 + ringMask * 0.96 + outerRim * 0.52 + innerRim * 0.18);
    color = mix(color, crimson, 0.14 + ringMask * 0.18);
    color += gold * (outerRim * 0.18 + outerGlyphs * 0.30 + innerGlyphs * 0.16 + emberBand * 0.24) * collapseGlow;
    color += vec3(0.86, 0.10, 0.10) * (runes * 0.08 + lattice * 0.06 + Collapse * 0.05);
    color -= vec3(0.22, 0.05, 0.03) * blackVeins * (0.44 + Collapse * 0.24);
    color = max(color, darkVoid);
    color *= mix(0.80, 1.05, arcGaps);
    color *= mix(0.76, 1.0, voidCuts);

    fragColor = vec4(color, alpha);
}
