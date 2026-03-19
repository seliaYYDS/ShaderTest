#version 150

uniform sampler2D DiffuseSampler;
uniform float Intensity;
uniform float Time;
uniform vec2 StrikeCenter;
uniform float FocusRadius;
uniform vec2 ScreenSize;
uniform float RadarStrength;

in vec2 texCoord;

out vec4 fragColor;

float saturate(float x) {
    return clamp(x, 0.0, 1.0);
}

float ring(float x, float center, float width) {
    float d = (x - center) / max(width, 0.0001);
    return exp(-d * d);
}

float lineBand(float value, float width) {
    return 1.0 - smoothstep(0.0, width, abs(value));
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

void main() {
    float pixelSize = mix(1.0, 5.0, RadarStrength);
    vec2 pixelUv = (floor(texCoord * ScreenSize / pixelSize) + 0.5) * pixelSize / ScreenSize;
    vec2 sourceUv = mix(texCoord, pixelUv, saturate(RadarStrength * 1.0));

    vec2 offset = texCoord - StrikeCenter;
    offset.x *= ScreenSize.x / max(ScreenSize.y, 1.0);

    float radius = max(FocusRadius, 0.001);
    float dist = length(offset) / radius;
    float wideDist = length(offset) / (radius * 2.6);
    vec2 dir = length(offset) > 0.0001 ? normalize(offset) : vec2(0.0);

    float coreFalloff = 1.0 - saturate(dist);
    float wideFalloff = 1.0 - saturate(wideDist);
    float pulse = 0.86 + 0.14 * sin(Time * 7.6);

    float warp = Intensity * (0.004 + coreFalloff * 0.016);
    float chroma = Intensity * (0.003 + coreFalloff * 0.010);
    float wideChroma = Intensity * (0.003 + wideFalloff * 0.014);

    vec3 smoothBase = texture(DiffuseSampler, sourceUv).rgb;
    vec3 base = texture(DiffuseSampler, pixelUv).rgb;
    vec3 warped = texture(DiffuseSampler, sourceUv - dir * warp).rgb;
    vec3 red = texture(DiffuseSampler, sourceUv + dir * chroma).rgb;
    vec3 blue = texture(DiffuseSampler, sourceUv - dir * chroma).rgb;
    vec3 wideRed = texture(DiffuseSampler, sourceUv + dir * wideChroma).rgb;
    vec3 wideBlue = texture(DiffuseSampler, sourceUv - dir * wideChroma).rgb;

    vec3 color = mix(base, warped, saturate(0.10 + Intensity * 0.18));
    color += vec3(red.r - base.r, 0.0, blue.b - base.b) * (0.12 * coreFalloff + 0.04 * Intensity);
    color += vec3(wideRed.r - base.r, 0.0, wideBlue.b - base.b) * (0.16 * wideFalloff + 0.05 * Intensity);

    float bloom = pow(coreFalloff, 1.45) * Intensity;
    float haze = pow(wideFalloff, 1.20) * Intensity;
    float shock = ring(dist, 0.55, 0.16) * Intensity;
    float outerShock = ring(dist, 0.92, 0.24) * Intensity;
    float hotCore = ring(dist, 0.0, 0.28) * Intensity;

    color += vec3(0.18, 0.28, 0.48) * bloom * (0.48 + pulse * 0.20);
    color += vec3(0.14, 0.22, 0.40) * haze * 0.22;
    color += vec3(0.58, 0.78, 1.0) * shock * (0.56 + pulse * 0.18);
    color += vec3(0.28, 0.46, 0.80) * outerShock * 0.28;
    color += vec3(0.88, 0.94, 1.0) * hotCore * 0.18;

    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    color = mix(vec3(luma), color, 1.0 + haze * 0.18);
    color = mix(base, color, saturate(0.24 + Intensity * 0.32));

    vec2 gridUv = texCoord * ScreenSize.xy;
    float coarseGridX = lineBand(fract(gridUv.x / 56.0) - 0.5, 0.028);
    float coarseGridY = lineBand(fract(gridUv.y / 56.0) - 0.5, 0.028);
    float fineGridX = lineBand(fract(gridUv.x / 14.0) - 0.5, 0.018);
    float fineGridY = lineBand(fract(gridUv.y / 14.0) - 0.5, 0.018);
    float grid = max(coarseGridX, coarseGridY) * 0.85 + max(fineGridX, fineGridY) * 0.28;

    float stripeBase = hash12(vec2(floor(gridUv.y / 10.0), floor(Time * 9.0)));
    float stripeDetail = hash12(vec2(floor(gridUv.y / 22.0) + 91.0, floor(Time * 5.0)));
    float stripeWave = sin(gridUv.y * 0.055 + Time * 8.0 + sin(gridUv.x * 0.007 + Time * 1.8) * 0.8);
    float stripeNoise = (stripeBase - 0.5) * 0.18 + (stripeDetail - 0.5) * 0.10 + stripeWave * 0.04;
    float interference = smoothstep(0.80, 1.0, stripeBase) * (0.04 + stripeDetail * 0.08);

    vec3 hudTint = vec3(0.15, 0.80, 0.42);
    vec3 noiseTint = vec3(0.07, 0.28, 0.16);

    float greenLuma = dot(color, vec3(0.20, 0.72, 0.08));
    vec3 greenBiased = mix(color, vec3(greenLuma * 0.78, greenLuma * 1.10, greenLuma * 0.82), 0.22);
    color = mix(color, greenBiased, RadarStrength * 0.42);
    color = mix(color, color * vec3(0.82, 1.08, 0.88), RadarStrength * 0.34);
    color += hudTint * grid * RadarStrength * 0.12;
    color += noiseTint * stripeNoise * RadarStrength * 1.08;
    color += vec3(interference) * RadarStrength * 0.14;
    color += vec3(0.02, 0.07, 0.04) * lineBand(fract(gridUv.y / 6.0 + Time * 0.28) - 0.5, 0.16) * RadarStrength * 0.05;

    fragColor = vec4(color, 1.0);
}
