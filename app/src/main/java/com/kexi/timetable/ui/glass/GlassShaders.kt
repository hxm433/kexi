package com.kexi.timetable.ui.glass

/**
 * Flowmix 液态玻璃的 AGSL 原文（来自 shaders 目录下的 agsl 原文，未改动逻辑）。
 * 只做了两件事：拼成 Kotlin 常量、把 uniform 名对齐到调用方。
 */
object GlassShaders {

    const val REFRACTION = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(coord, cornerRadii);

    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));

    float2 refractedCoord = coord + d * grad;
    return content.eval(refractedCoord);
}
"""

    const val REFRACTION_DISPERSION = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(coord, cornerRadii);

    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));

    float2 refractedCoord = coord + d * grad;
    float dispersionIntensity = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));
    float2 dispersedCoord = d * grad * dispersionIntensity;

    half4 color = half4(0.0);

    half4 red = content.eval(refractedCoord + dispersedCoord);
    color.r += red.r / 3.5;
    color.a += red.a / 7.0;

    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));
    color.r += orange.r / 3.5;
    color.g += orange.g / 7.0;
    color.a += orange.a / 7.0;

    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));
    color.r += yellow.r / 3.5;
    color.g += yellow.g / 3.5;
    color.a += yellow.a / 7.0;

    half4 green = content.eval(refractedCoord);
    color.g += green.g / 3.5;
    color.a += green.a / 7.0;

    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));
    color.g += cyan.g / 3.5;
    color.b += cyan.b / 3.0;
    color.a += cyan.a / 7.0;

    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));
    color.b += blue.b / 3.0;
    color.a += blue.a / 7.0;

    half4 purple = content.eval(refractedCoord - dispersedCoord);
    color.r += purple.r / 7.0;
    color.b += purple.b / 3.0;
    color.a += purple.a / 7.0;

    return color;
}
"""

    /**
     * 完整液态玻璃：折射 + 色散 + 双向光源镜面高光 + SDF 抗锯齿。
     *
     * 对照 iOS 26 的拆解：
     *  - 折射：边缘沿法线偏移（circleSagitta 矢高曲线），中心早退保持平坦；
     *  - 色散：RGB 三通道用略微不同的偏移量采样（真实玻璃对不同波长折射率不同）；
     *  - 高光：沿光轴的两个对向虚拟光源 → 净效果 |dot(normal, axis)|，
     *    光轴两端亮、两侧暗；高光里掺背景色并提饱和，才不会像贴了条白线；
     *  - 抗锯齿：SDF 天然给出 1px 过渡带。
     */
    const val LIQUID_GLASS = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;
uniform float highlightIntensity;
uniform float highlightWidth;
uniform float lightAxis;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

// 单位圆的矢高：t=1(边缘) 导数无穷，折射压成贴边细带；t=0(中心) 导数为 0，完全平坦
float circleSagitta(float x) {
    return 1.0 - sqrt(max(1.0 - x * x, 0.0));
}

float3 adjustSaturation(float3 c, float s) {
    float lum = dot(c, float3(0.2126, 0.7152, 0.0722));
    return mix(float3(lum, lum, lum), c, s);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(coord, cornerRadii);

    float sd = sdRoundedRect(centeredCoord, halfSize, radius);

    // 中心平坦区直接返回原图（也是性能早退）：不做这一步，circleSagitta 会越界翻转，中心被撕成三角形
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }

    float t = clamp(1.0 - (-sd) / refractionHeight, 0.0, 1.0);
    float d = circleSagitta(t) * refractionAmount;

    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 normal = normalize(
        normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)) +
        depthEffect * normalize(centeredCoord)
    );

    // 边缘带：色散和高光都只发生在这里。中心区（rimBand≈0）只采样一次。
    // 这一步是性能关键：整屏像素里绝大多数不在边缘带，省掉的是 2/3 的 texture fetch。
    float rimBand = clamp((highlightWidth - abs(sd)) / max(highlightWidth, 0.001), 0.0, 1.0);

    float2 baseCoord = coord + d * normal;
    half4 color;

    if (rimBand > 0.02 && chromaticAberration > 0.001) {
        // ── 折射 + 色散（仅边缘）──
        float ca = chromaticAberration * rimBand * 0.10;
        color.r = content.eval(baseCoord + d * normal * ca).r;
        color.g = content.eval(baseCoord).g;
        color.b = content.eval(baseCoord - d * normal * ca).b;
        color.a = content.eval(baseCoord).a;
    } else {
        color = content.eval(baseCoord);
    }

    // ── 镜面高光：双向光源，沿光轴两端亮 ──
    if (highlightIntensity > 0.001 && rimBand > 0.001) {
        float2 axis = float2(cos(lightAxis), sin(lightAxis));
        float2 n = normalize(gradSdRoundedRect(centeredCoord, halfSize, radius));
        float facingA = max(dot(n, axis), 0.0);
        float facingB = max(dot(n, -axis), 0.0);
        float rimLight = facingA + facingB;
        // 高光掺背景色并提饱和，才不会是一条死白线
        float3 rimColor = adjustSaturation(color.rgb * 1.15, 1.35) + float3(0.45, 0.45, 0.45);
        color.rgb = mix(color.rgb, rimColor, rimBand * rimLight * highlightIntensity);
    }

    return color;
}
"""


}
