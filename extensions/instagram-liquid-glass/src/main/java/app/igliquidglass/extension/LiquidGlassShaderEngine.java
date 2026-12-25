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
            "// Unnormalized true SDF gradient: |g| ~= 1 near boundary and smoothly crosses 0 across medial axis\n" +
            "// (eliminates the horizontal split line at p.y == 0 and end-cap pinch singularities).\n" +
            "float2 calcSmoothGrad(float2 p, float2 b, float4 r) {\n" +
            "    float eps = 1.5;\n" +
            "    float dx = sdRoundRect4(p + float2(eps, 0.0), b, r) - sdRoundRect4(p - float2(eps, 0.0), b, r);\n" +
            "    float dy = sdRoundRect4(p + float2(0.0, eps), b, r) - sdRoundRect4(p - float2(0.0, eps), b, r);\n" +
            "    return float2(dx, dy) / (2.0 * eps);\n" +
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
            "    // Keep rim band strictly below half-height (<= 0.30 * minDim) so edgeT reaches 0 well before medial axis\n" +
            "    float rimBand = clamp(minDim * 0.30, 6.0, 40.0);\n" +
            "    float depth = max(-d, 0.0);\n" +
            "    float edgeT = clamp(1.0 - depth / rimBand, 0.0, 1.0);\n" +
            "    // Smooth liquid meniscus curve (detailIntensity = 0.0, fold = 0.0)\n" +
            "    float curve = edgeT * edgeT * (3.0 - 2.0 * edgeT);\n" +
            "    float2 rawGrad = calcSmoothGrad(p, halfSize, uRadii);\n" +
            "\n" +
            "    // C1-continuous refraction vector field: zero discontinuity across center line or rounded end caps.\n" +
            "    // Edge meniscus bends smoothly along rawGrad * curve; center uses smooth ellipsoidal slope normCenter.\n" +
            "    float2 normCenter = p / halfSize;\n" +
            "    float2 refractVec = rawGrad * (curve * 0.92) + normCenter * (0.08 * (1.0 - curve));\n" +
            "    float dispScale = uDisplacement * uRefraction;\n" +
            "    float2 baseOffset = -refractVec * dispScale;\n" +
            "\n" +
            "    float2 cMin = uMargin + float2(1.0);\n" +
            "    float2 cMax = uMargin + uSize - float2(1.0);\n" +
            "\n" +
            "    half3 refracted;\n" +
            "    float chromaPx = uChroma * (0.12 * dispScale + 2.0 * curve);\n" +
            "    float2 chromaDir = refractVec * chromaPx;\n" +
            "    if (uChroma <= 0.01) {\n" +
            "        refracted = sampleClamped(fragCoord + baseOffset, cMin, cMax).rgb;\n" +
            "    } else if (uFullSpectrum > 0.5) {\n" +
            "        // 7-band full-spectrum dispersion (Red, Orange, Yellow, Green, Cyan, Blue, Violet)\n" +
            "        half3 c0 = sampleClamped(fragCoord + baseOffset + chromaDir *  1.00, cMin, cMax).rgb;\n" +
            "        half3 c1 = sampleClamped(fragCoord + baseOffset + chromaDir *  0.66, cMin, cMax).rgb;\n" +
            "        half3 c2 = sampleClamped(fragCoord + baseOffset + chromaDir *  0.33, cMin, cMax).rgb;\n" +
            "        half3 c3 = sampleClamped(fragCoord + baseOffset,                     cMin, cMax).rgb;\n" +
            "        half3 c4 = sampleClamped(fragCoord + baseOffset + chromaDir * -0.33, cMin, cMax).rgb;\n" +
            "        half3 c5 = sampleClamped(fragCoord + baseOffset + chromaDir * -0.66, cMin, cMax).rgb;\n" +
            "        half3 c6 = sampleClamped(fragCoord + baseOffset + chromaDir * -1.00, cMin, cMax).rgb;\n" +
            "        half3 acc = half3(0.0);\n" +
            "        acc += c0 * half3(0.46, 0.02, 0.00);\n" +
            "        acc += c1 * half3(0.32, 0.14, 0.00);\n" +
            "        acc += c2 * half3(0.18, 0.28, 0.02);\n" +
            "        acc += c3 * half3(0.04, 0.34, 0.10);\n" +
            "        acc += c4 * half3(0.00, 0.20, 0.28);\n" +
            "        acc += c5 * half3(0.00, 0.02, 0.38);\n" +
            "        acc += c6 * half3(0.12, 0.00, 0.32);\n" +
            "        refracted = acc / half3(1.12, 1.00, 1.10);\n" +
            "        // Delicate prismatic rim iridescence using continuous center angle (zero medial-axis jump, safe at 0,0)\n" +
            "        float prismRim = pow(edgeT, 3.6) * clamp(uChroma, 0.0, 2.0) * 0.085;\n" +
            "        float angle = (dot(normCenter, normCenter) > 1e-6) ? atan(normCenter.y, normCenter.x) : 0.0;\n" +
            "        half3 rainbow = half3(\n" +
            "            0.5 + 0.5 * sin(angle * 2.0 + 0.0),\n" +
            "            0.5 + 0.5 * sin(angle * 2.0 + 2.094),\n" +
            "            0.5 + 0.5 * sin(angle * 2.0 + 4.188)\n" +
            "        );\n" +
            "        refracted += rainbow * half(prismRim);\n" +
            "    } else {\n" +
            "        // Simple 3-band RGB chromatic aberration\n" +
            "        half rS = sampleClamped(fragCoord + baseOffset + chromaDir, cMin, cMax).r;\n" +
            "        half gS = sampleClamped(fragCoord + baseOffset,             cMin, cMax).g;\n" +
            "        half bS = sampleClamped(fragCoord + baseOffset - chromaDir, cMin, cMax).b;\n" +
            "        refracted = half3(rS, gS, bS);\n" +
            "    }\n" +
            "\n" +
            "    // Subtle optical vibrancy boost for glass clarity\n" +
            "    half luma = dot(refracted, half3(0.299, 0.587, 0.114));\n" +
            "    refracted = mix(half3(luma), refracted, half(1.10));\n" +
            "\n" +
            "    // Light/dark tint blend\n" +
            "    half3 glassColor = mix(refracted, half3(uTint.rgb), half(uTint.a));\n" +
            "\n" +
            "    // Balanced 3D rim specular highlight (top-left primary + bottom-right bounce), confined strictly to rim\n" +
            "    float bevelBand = pow(edgeT, 3.0);\n" +
            "    float2 lightDir1 = normalize(float2(-0.38, -0.92));\n" +
            "    float2 lightDir2 = normalize(float2(0.42, 0.91));\n" +
            "    float spec1 = pow(max(dot(rawGrad, lightDir1), 0.0), 3.0);\n" +
            "    float spec2 = pow(max(dot(rawGrad, lightDir2), 0.0), 4.0) * 0.45;\n" +
            "    float specMask = 0.30 * bevelBand + 0.70 * smoothstep(2.4, 0.0, depth);\n" +
            "    float specScale = (uIsDark > 0.5) ? 0.24 : 0.36;\n" +
            "    half3 specHighlight = half3(1.0) * half((spec1 + spec2) * specMask * uSpecular * specScale);\n" +
            "\n" +
            "    // Fresnel edge glow (refined rim thickness without clipping to solid white)\n" +
            "    float fresnelBand = pow(edgeT, 4.6) * 0.35 + smoothstep(1.9, 0.0, depth) * 0.50;\n" +
            "    float fresnelScale = (uIsDark > 0.5) ? 0.15 : 0.22;\n" +
            "    half3 fresnelTint = (uIsDark > 0.5) ? half3(0.86, 0.91, 1.0) : half3(1.0, 1.0, 1.0);\n" +
            "    half3 fresnelHighlight = fresnelTint * half(fresnelBand * uFresnel * fresnelScale);\n" +
            "\n" +
            "    // Crisp hairline inner rim for iOS 26 tactile definition\n" +
            "    float hairline = smoothstep(1.4, 0.2, depth);\n" +
            "    float hairlineAlpha = (uIsDark > 0.5) ? 0.10 : 0.16;\n" +
            "    half3 rimHighlight = half3(1.0) * half(hairline * hairlineAlpha * clamp(uSpecular * 0.5 + uFresnel * 0.5, 0.2, 1.4));\n" +
            "\n" +
            "    // Screen-blend highlights to preserve glass translucency and prevent blown-out white edges\n" +
            "    half3 totalHighlight = clamp(specHighlight + fresnelHighlight + rimHighlight, half3(0.0), half3(0.68));\n" +
            "    glassColor = half3(1.0) - (half3(1.0) - clamp(glassColor, half3(0.0), half3(1.0))) * (half3(1.0) - totalHighlight);\n" +
            "\n" +
            "    glassColor = clamp(glassColor, half3(0.0), half3(1.0));\n" +
            "    return half4(glassColor * half(mask), half(mask));\n" +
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

    /**
     * Builds an immutable GPU RenderEffect (Blur -> AGSL Liquid Glass) on API 33+,
     * or Blur-only RenderEffect on API 31-32.
     *
     * Always allocates a fresh RuntimeShader when creating an AGSL effect so an in-flight
     * RenderNode on RenderThread never races with setFloatUniform() mutations (critical on
     * Android 15/16 Vulkan/Immortalis GPUs such as Galaxy Tab S11).
     */
    public static RenderEffect buildSurfaceRenderEffect(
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
        if (Build.VERSION.SDK_INT < 31 || cfg == null) {
            return null;
        }
        if (Float.isNaN(widthPx) || Float.isNaN(heightPx) || Float.isNaN(density)
                || widthPx <= 2f || heightPx <= 2f || density <= 0.01f) {
            return null;
        }
        float safeMargin = Float.isNaN(marginPx) ? 0f : Math.max(0f, marginPx);
        float blurPx = Math.max(0.0f, cfg.blurRadiusDp * density);
        RenderEffect blurEffect = null;
        if (blurPx >= 0.75f && !Float.isNaN(blurPx) && !Float.isInfinite(blurPx)) {
            // Cap blur radius to stay well within every mobile GPU's offscreen kernel budget
            float safeBlur = Math.min(blurPx, 48.0f);
            try {
                blurEffect = RenderEffect.createBlurEffect(safeBlur, safeBlur, Shader.TileMode.CLAMP);
            } catch (Throwable ignored) {
                blurEffect = null;
            }
        }

        if (Build.VERSION.SDK_INT >= 33 && isAgslAvailable()) {
            try {
                RuntimeShader shader = createSurfaceShader();
                if (shader == null) {
                    return blurEffect;
                }
                float dispPx = Math.min(cfg.refractionDispDp, SurfaceOpticsConfig.MAX_DISPLACEMENT_DP) * density;
                if (Float.isNaN(dispPx) || Float.isInfinite(dispPx)) dispPx = 0f;

                int tintArgb = cfg.getTintArgb(isDark);
                float tr = Color.red(tintArgb) / 255.0f;
                float tg = Color.green(tintArgb) / 255.0f;
                float tb = Color.blue(tintArgb) / 255.0f;
                float ta = Color.alpha(tintArgb) / 255.0f;

                shader.setFloatUniform("uSize", widthPx, heightPx);
                shader.setFloatUniform("uMargin", safeMargin, safeMargin);
                shader.setFloatUniform("uRadii",
                        Math.max(0f, rTopRight),
                        Math.max(0f, rBottomRight),
                        Math.max(0f, rTopLeft),
                        Math.max(0f, rBottomLeft));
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
}
