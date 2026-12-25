package app.igliquidglass.extension;

import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

/**
 * AGSL RuntimeShader & RenderEffect optical engine for iOS 26-style Liquid Glass.
 *
 * Implements all key optical safeguards:
 * - refractionDetailIntensity = 0.0 (no dark inner cutout outlines at high displacement)
 * - refractionHeightFraction <= 0.35 (prevents capsule silhouette collapse / pinching)
 * - displacement capped at 56dp + strict clamp to inner valid backdrop bounds (zero black borders)
 * - Full 7-band spectral chromatic aberration (R-O-Y-G-C-B-V) and Simple RGB 3-band mode
 * - Glossy top/bottom rim specular + Fresnel edge glow + accurate light/dark tint blending
 */
public final class LiquidGlassShaderEngine {

    // Main Liquid Glass AGSL shader (Android 13 / API 33+)
    private static final String LIQUID_GLASS_AGSL =
            "uniform shader content;\n" +
            "uniform float2 uSize;\n" +
            "uniform float2 uMargin;\n" +
            "uniform float4 uRadii;\n" +        // (topRight, bottomRight, topLeft, bottomLeft)
            "uniform float uRefraction;\n" +    // 0.0 .. 2.0
            "uniform float uDisplacement;\n" +  // px (capped <= 56dp)
            "uniform float uSpecular;\n" +      // 0.0 .. 2.0
            "uniform float uFresnel;\n" +       // 0.0 .. 2.0
            "uniform float uChroma;\n" +        // 0.0 .. 2.0
            "uniform float uFullSpectrum;\n" +  // 1.0 = 7-color full spectrum, 0.0 = RGB simple
            "uniform float4 uTint;\n" +         // (r, g, b, a)
            "uniform float uIsDark;\n" +        // 1.0 = dark, 0.0 = light
            "\n" +
            "float sdRoundRect4(float2 p, float2 b, float4 r) {\n" +
            "    float2 rr = (p.x > 0.0) ? r.xy : r.zw;\n" +
            "    float rad = (p.y > 0.0) ? rr.y : rr.x;\n" +
            "    rad = min(rad, min(b.x, b.y));\n" +
            "    float2 q = abs(p) - b + rad;\n" +
            "    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;\n" +
            "}\n" +
            "\n" +
            "float2 calcGrad(float2 p, float2 b, float4 r) {\n" +
            "    float eps = 1.25;\n" +
            "    float dx = sdRoundRect4(p + float2(eps, 0.0), b, r) - sdRoundRect4(p - float2(eps, 0.0), b, r);\n" +
            "    float dy = sdRoundRect4(p + float2(0.0, eps), b, r) - sdRoundRect4(p - float2(0.0, eps), b, r);\n" +
            "    float2 g = float2(dx, dy);\n" +
            "    float len = length(g);\n" +
            "    return (len > 0.0001) ? (g / len) : float2(0.0, -1.0);\n" +
            "}\n" +
            "\n" +
            "half4 sampleClamped(float2 coord, float2 cMin, float2 cMax) {\n" +
            "    return content.eval(clamp(coord, cMin, cMax));\n" +
            "}\n" +
            "\n" +
            "half4 main(float2 fragCoord) {\n" +
            "    float2 local = fragCoord - uMargin;\n" +
            "    float2 halfSize = max(uSize * 0.5, float2(1.0));\n" +
            "    float2 p = local - halfSize;\n" +
            "    float d = sdRoundRect4(p, halfSize, uRadii);\n" +
            "    float mask = smoothstep(0.85, -0.85, d);\n" +
            "    if (mask <= 0.001) {\n" +
            "        return half4(0.0);\n" +
            "    }\n" +
            "\n" +
            "    float minDim = min(uSize.x, uSize.y);\n" +
            "    // Cap height fraction <= 0.35 to preserve capsule geometry without pinching\n" +
            "    float rimBand = clamp(minDim * 0.34, 8.0, 48.0);\n" +
            "    float depth = max(-d, 0.0);\n" +
            "    float edgeT = clamp(1.0 - depth / rimBand, 0.0, 1.0);\n" +
            "    // Smooth liquid meniscus curve (detailIntensity = 0.0, fold = 0.0)\n" +
            "    float curve = edgeT * edgeT * (3.0 - 2.0 * edgeT);\n" +
            "    float2 grad = calcGrad(p, halfSize, uRadii);\n" +
            "\n" +
            "    // Subtle liquid lens center curvature + strong edge meniscus refraction\n" +
            "    float2 normCenter = p / halfSize;\n" +
            "    float centerBend = (1.0 - curve) * 0.14 * uRefraction;\n" +
            "    float dispMag = uDisplacement * uRefraction * (curve * 0.86 + centerBend);\n" +
            "    float2 refractDir = normalize(grad * (0.78 + 0.22 * curve) + normCenter * 0.22 + float2(0.0001));\n" +
            "    float2 baseOffset = -refractDir * dispMag;\n" +
            "\n" +
            "    float2 cMin = uMargin + float2(1.0);\n" +
            "    float2 cMax = uMargin + uSize - float2(1.0);\n" +
            "\n" +
            "    half3 refracted;\n" +
            "    float chromaPx = uChroma * (0.14 * dispMag + 2.4 * curve);\n" +
            "    if (uChroma <= 0.01) {\n" +
            "        refracted = sampleClamped(fragCoord + baseOffset, cMin, cMax).rgb;\n" +
            "    } else if (uFullSpectrum > 0.5) {\n" +
            "        // 7-band full-spectrum dispersion (Red, Orange, Yellow, Green, Cyan, Blue, Violet)\n" +
            "        half3 c0 = sampleClamped(fragCoord + baseOffset + refractDir * (chromaPx *  1.00), cMin, cMax).rgb;\n" +
            "        half3 c1 = sampleClamped(fragCoord + baseOffset + refractDir * (chromaPx *  0.66), cMin, cMax).rgb;\n" +
            "        half3 c2 = sampleClamped(fragCoord + baseOffset + refractDir * (chromaPx *  0.33), cMin, cMax).rgb;\n" +
            "        half3 c3 = sampleClamped(fragCoord + baseOffset,                                   cMin, cMax).rgb;\n" +
            "        half3 c4 = sampleClamped(fragCoord + baseOffset + refractDir * (chromaPx * -0.33), cMin, cMax).rgb;\n" +
            "        half3 c5 = sampleClamped(fragCoord + baseOffset + refractDir * (chromaPx * -0.66), cMin, cMax).rgb;\n" +
            "        half3 c6 = sampleClamped(fragCoord + baseOffset + refractDir * (chromaPx * -1.00), cMin, cMax).rgb;\n" +
            "        half3 acc = half3(0.0);\n" +
            "        acc += c0 * half3(0.46, 0.02, 0.00);\n" +
            "        acc += c1 * half3(0.32, 0.14, 0.00);\n" +
            "        acc += c2 * half3(0.18, 0.28, 0.02);\n" +
            "        acc += c3 * half3(0.04, 0.34, 0.10);\n" +
            "        acc += c4 * half3(0.00, 0.20, 0.28);\n" +
            "        acc += c5 * half3(0.00, 0.02, 0.38);\n" +
            "        acc += c6 * half3(0.12, 0.00, 0.32);\n" +
            "        refracted = acc / half3(1.12, 1.00, 1.10);\n" +
            "        // Subtle prismatic rim iridescence\n" +
            "        float prismRim = pow(edgeT, 3.0) * clamp(uChroma, 0.0, 2.0) * 0.16;\n" +
            "        float angle = atan(grad.y, grad.x);\n" +
            "        half3 rainbow = half3(\n" +
            "            0.5 + 0.5 * sin(angle * 2.0 + 0.0),\n" +
            "            0.5 + 0.5 * sin(angle * 2.0 + 2.094),\n" +
            "            0.5 + 0.5 * sin(angle * 2.0 + 4.188)\n" +
            "        );\n" +
            "        refracted += rainbow * half(prismRim);\n" +
            "    } else {\n" +
            "        // Simple 3-band RGB chromatic aberration\n" +
            "        half rS = sampleClamped(fragCoord + baseOffset + refractDir * chromaPx, cMin, cMax).r;\n" +
            "        half gS = sampleClamped(fragCoord + baseOffset, cMin, cMax).g;\n" +
            "        half bS = sampleClamped(fragCoord + baseOffset - refractDir * chromaPx, cMin, cMax).b;\n" +
            "        refracted = half3(rS, gS, bS);\n" +
            "    }\n" +
            "\n" +
            "    // Subtle optical vibrancy boost for glass clarity\n" +
            "    half luma = dot(refracted, half3(0.299, 0.587, 0.114));\n" +
            "    refracted = mix(half3(luma), refracted, half(1.12));\n" +
            "\n" +
            "    // Light/dark tint blend\n" +
            "    half3 glassColor = mix(refracted, half3(uTint.rgb), half(uTint.a));\n" +
            "\n" +
            "    // 3D rim specular highlight (top-left primary + bottom-right bounce)\n" +
            "    float rimStroke = smoothstep(3.2, 0.4, depth) * (1.0 - smoothstep(0.0, 1.4, -d - 2.6));\n" +
            "    float bevelBand = pow(edgeT, 2.6);\n" +
            "    float2 lightDir1 = normalize(float2(-0.42, -0.91));\n" +
            "    float2 lightDir2 = normalize(float2(0.45, 0.89));\n" +
            "    float spec1 = pow(max(dot(grad, lightDir1), 0.0), 3.0);\n" +
            "    float spec2 = pow(max(dot(grad, lightDir2), 0.0), 4.0) * 0.48;\n" +
            "    float specWeight = (spec1 + spec2) * (0.38 * bevelBand + 0.62 * smoothstep(2.6, 0.0, depth));\n" +
            "    float specScale = (uIsDark > 0.5) ? 0.42 : 0.62;\n" +
            "    glassColor += half3(1.0) * half(specWeight * uSpecular * specScale);\n" +
            "\n" +
            "    // Fresnel edge glow (luminous glass rim thickness)\n" +
            "    float fresnelBand = pow(edgeT, 4.2) * 0.45 + smoothstep(2.0, 0.0, depth) * 0.55;\n" +
            "    float fresnelScale = (uIsDark > 0.5) ? 0.24 : 0.34;\n" +
            "    half3 fresnelTint = (uIsDark > 0.5) ? half3(0.84, 0.90, 1.0) : half3(1.0, 1.0, 1.0);\n" +
            "    glassColor += fresnelTint * half(fresnelBand * uFresnel * fresnelScale);\n" +
            "\n" +
            "    // Crisp hairline inner rim for iOS 26 tactile definition\n" +
            "    float hairline = smoothstep(1.6, 0.3, depth);\n" +
            "    float hairlineAlpha = (uIsDark > 0.5) ? 0.14 : 0.24;\n" +
            "    glassColor += half3(1.0) * half(hairline * hairlineAlpha * clamp(uSpecular * 0.5 + uFresnel * 0.5, 0.2, 1.5));\n" +
            "\n" +
            "    glassColor = clamp(glassColor, half3(0.0), half3(1.0));\n" +
            "    return half4(glassColor * half(mask), half(mask));\n" +
            "}\n";

    // iOS 26-style Magnifier Lens AGSL shader (API 33+)
    private static final String MAGNIFIER_LENS_AGSL =
            "uniform shader content;\n" +
            "uniform float2 uSize;\n" +
            "uniform float2 uMargin;\n" +
            "uniform float uCornerRadius;\n" +
            "uniform float uMagnify;\n" +       // e.g. 1.18
            "uniform float uDisplacement;\n" +  // px
            "uniform float4 uTint;\n" +
            "uniform float uIsDark;\n" +
            "\n" +
            "float sdPill(float2 p, float2 b, float r) {\n" +
            "    float rad = min(r, min(b.x, b.y));\n" +
            "    float2 q = abs(p) - b + rad;\n" +
            "    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;\n" +
            "}\n" +
            "\n" +
            "half4 main(float2 fragCoord) {\n" +
            "    float2 local = fragCoord - uMargin;\n" +
            "    float2 halfSize = max(uSize * 0.5, float2(1.0));\n" +
            "    float2 p = local - halfSize;\n" +
            "    float d = sdPill(p, halfSize, uCornerRadius);\n" +
            "    float mask = smoothstep(0.85, -0.85, d);\n" +
            "    if (mask <= 0.001) return half4(0.0);\n" +
            "\n" +
            "    float minDim = min(uSize.x, uSize.y);\n" +
            "    float rimBand = clamp(minDim * 0.34, 6.0, 36.0);\n" +
            "    float depth = max(-d, 0.0);\n" +
            "    float edgeT = clamp(1.0 - depth / rimBand, 0.0, 1.0);\n" +
            "    float curve = edgeT * edgeT * (3.0 - 2.0 * edgeT);\n" +
            "\n" +
            "    // Spherical magnification near center + liquid meniscus warp at rim\n" +
            "    float2 magCoord = uMargin + halfSize + p / max(uMagnify, 1.0);\n" +
            "    float2 dir = normalize(p + float2(0.0001));\n" +
            "    float2 sampleBase = magCoord - dir * (uDisplacement * curve);\n" +
            "    float2 cMin = uMargin + float2(1.0);\n" +
            "    float2 cMax = uMargin + uSize - float2(1.0);\n" +
            "\n" +
            "    // Prismatic rainbow rim on magnifier lens\n" +
            "    float chromaPx = (2.8 + 0.16 * uDisplacement) * curve;\n" +
            "    half rS = content.eval(clamp(sampleBase + dir * chromaPx, cMin, cMax)).r;\n" +
            "    half gS = content.eval(clamp(sampleBase, cMin, cMax)).g;\n" +
            "    half bS = content.eval(clamp(sampleBase - dir * chromaPx, cMin, cMax)).b;\n" +
            "    half3 col = half3(rS, gS, bS);\n" +
            "\n" +
            "    col = mix(col, half3(uTint.rgb), half(uTint.a));\n" +
            "\n" +
            "    // Bright glossy top highlight & outer fresnel\n" +
            "    float topGlow = pow(max(-dir.y, 0.0), 2.2) * (0.45 * curve + 0.55 * smoothstep(2.4, 0.0, depth));\n" +
            "    float rimGlow = pow(edgeT, 3.6) * 0.32 + smoothstep(1.8, 0.0, depth) * 0.36;\n" +
            "    float scale = (uIsDark > 0.5) ? 0.52 : 0.72;\n" +
            "    col += half3(1.0) * half((topGlow * 0.65 + rimGlow * 0.55) * scale);\n" +
            "    col = clamp(col, half3(0.0), half3(1.0));\n" +
            "    return half4(col * half(mask), half(mask));\n" +
            "}\n";

    private static volatile boolean shaderAvailableChecked;
    private static volatile boolean shaderAvailable;

    private LiquidGlassShaderEngine() {
    }

    public static boolean isAgslAvailable() {
        if (Build.VERSION.SDK_INT < 33) {
            return false;
        }
        if (!shaderAvailableChecked) {
            synchronized (LiquidGlassShaderEngine.class) {
                if (!shaderAvailableChecked) {
                    try {
                        new RuntimeShader(LIQUID_GLASS_AGSL);
                        shaderAvailable = true;
                    } catch (Throwable t) {
                        shaderAvailable = false;
                    }
                    shaderAvailableChecked = true;
                }
            }
        }
        return shaderAvailable;
    }

    public static RuntimeShader createSurfaceShader() {
        if (!isAgslAvailable()) return null;
        try {
            return new RuntimeShader(LIQUID_GLASS_AGSL);
        } catch (Throwable t) {
            return null;
        }
    }

    public static RuntimeShader createMagnifierShader() {
        if (!isAgslAvailable()) return null;
        try {
            return new RuntimeShader(MAGNIFIER_LENS_AGSL);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Builds the combined GPU RenderEffect (Blur -> AGSL Liquid Glass) on API 33+,
     * or Blur-only RenderEffect on API 31-32.
     */
    public static RenderEffect buildSurfaceRenderEffect(
            RuntimeShader shader,
            SurfaceOpticsConfig cfg,
            float widthPx,
            float heightPx,
            float marginPx,
            float rTopLeft,
            float rTopRight,
            float rBottomRight,
            float rBottomLeft,
            float density,
            boolean isDark
    ) {
        if (Build.VERSION.SDK_INT < 31 || widthPx <= 1f || heightPx <= 1f) {
            return null;
        }
        float blurPx = Math.max(0.0f, cfg.blurRadiusDp * density);
        RenderEffect blurEffect = null;
        if (blurPx >= 0.75f) {
            // Clamp blur radius to safe GPU limits
            float safeBlur = Math.min(blurPx, 96.0f);
            blurEffect = RenderEffect.createBlurEffect(safeBlur, safeBlur, Shader.TileMode.CLAMP);
        }

        if (Build.VERSION.SDK_INT >= 33 && shader != null) {
            try {
                float dispPx = Math.min(cfg.refractionDispDp, SurfaceOpticsConfig.MAX_DISPLACEMENT_DP) * density;
                int tintArgb = cfg.getTintArgb(isDark);
                float tr = Color.red(tintArgb) / 255.0f;
                float tg = Color.green(tintArgb) / 255.0f;
                float tb = Color.blue(tintArgb) / 255.0f;
                float ta = Color.alpha(tintArgb) / 255.0f;

                shader.setFloatUniform("uSize", widthPx, heightPx);
                shader.setFloatUniform("uMargin", marginPx, marginPx);
                shader.setFloatUniform("uRadii", rTopRight, rBottomRight, rTopLeft, rBottomLeft);
                shader.setFloatUniform("uRefraction", cfg.refractionStrength);
                shader.setFloatUniform("uDisplacement", dispPx);
                shader.setFloatUniform("uSpecular", cfg.specularIntensity);
                shader.setFloatUniform("uFresnel", cfg.fresnelIntensity);
                shader.setFloatUniform("uChroma", cfg.chromaticAberration);
                shader.setFloatUniform("uFullSpectrum", cfg.fullSpectrumChroma ? 1.0f : 0.0f);
                shader.setFloatUniform("uTint", tr, tg, tb, ta);
                shader.setFloatUniform("uIsDark", isDark ? 1.0f : 0.0f);

                RenderEffect glassEffect = RenderEffect.createRuntimeShaderEffect(shader, "content");
                if (blurEffect != null) {
                    return RenderEffect.createChainEffect(glassEffect, blurEffect);
                }
                return glassEffect;
            } catch (Throwable t) {
                return blurEffect;
            }
        }
        return blurEffect;
    }

    public static RenderEffect buildMagnifierRenderEffect(
            RuntimeShader shader,
            float widthPx,
            float heightPx,
            float marginPx,
            float cornerRadiusPx,
            float blurDp,
            float alphaFraction,
            float density,
            boolean isDark
    ) {
        if (Build.VERSION.SDK_INT < 31 || widthPx <= 1f || heightPx <= 1f) {
            return null;
        }
        float blurPx = Math.max(0.0f, blurDp * density);
        RenderEffect blurEffect = null;
        if (blurPx >= 0.75f) {
            float safeBlur = Math.min(blurPx, 72.0f);
            blurEffect = RenderEffect.createBlurEffect(safeBlur, safeBlur, Shader.TileMode.CLAMP);
        }

        if (Build.VERSION.SDK_INT >= 33 && shader != null) {
            try {
                float dispPx = Math.min(26.0f * density, 52.0f * density);
                float tr = isDark ? 0.14f : 0.98f;
                float tg = isDark ? 0.16f : 0.99f;
                float tb = isDark ? 0.20f : 1.00f;

                shader.setFloatUniform("uSize", widthPx, heightPx);
                shader.setFloatUniform("uMargin", marginPx, marginPx);
                shader.setFloatUniform("uCornerRadius", cornerRadiusPx);
                shader.setFloatUniform("uMagnify", 1.18f);
                shader.setFloatUniform("uDisplacement", dispPx);
                shader.setFloatUniform("uTint", tr, tg, tb, Math.max(0.0f, Math.min(0.65f, alphaFraction)));
                shader.setFloatUniform("uIsDark", isDark ? 1.0f : 0.0f);

                RenderEffect lensEffect = RenderEffect.createRuntimeShaderEffect(shader, "content");
                if (blurEffect != null) {
                    return RenderEffect.createChainEffect(lensEffect, blurEffect);
                }
                return lensEffect;
            } catch (Throwable t) {
                return blurEffect;
            }
        }
        return blurEffect;
    }
}
