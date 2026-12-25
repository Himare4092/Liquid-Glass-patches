package app.igliquidglass.extension;

import android.content.SharedPreferences;

/**
 * Per-surface optical parameters matching all 8 Liquid Glass tuning items:
 * 1. Tint transparency (separate Light / Dark alpha)
 * 2. Blur radius (dp)
 * 3. Refraction strength (liquid warp intensity)
 * 4. Refraction displacement width (dp, capped <= 56dp to prevent black rim / distortion collapse)
 * 5. Specular / glossy rim reflection intensity
 * 6. Edge Fresnel glow intensity
 * 7. Chromatic aberration strength
 * 8. 7-color full-spectrum dispersion toggle (Full vs Simple RGB)
 */
public final class SurfaceOpticsConfig {
    public static final float MAX_BLUR_DP = 44.0f;
    public static final float MAX_REFRACTION_STRENGTH = 2.0f;
    public static final float MAX_DISPLACEMENT_DP = 56.0f; // Safety cap preventing render-bounds black edges
    public static final float MAX_SPECULAR = 2.0f;
    public static final float MAX_FRESNEL = 2.0f;
    public static final float MAX_CHROMA = 2.0f;
    public static final float MAX_HEIGHT_FRACTION = 0.35f; // < 0.375f prevents pill silhouette collapse

    public boolean enabled;
    public float lightAlpha;            // 0.0 .. 0.85
    public float darkAlpha;             // 0.0 .. 0.85
    public float blurRadiusDp;          // 0.0 .. 44.0
    public float refractionStrength;    // 0.0 .. 2.0
    public float refractionDispDp;      // 0.0 .. 56.0
    public float specularIntensity;     // 0.0 .. 2.0
    public float fresnelIntensity;      // 0.0 .. 2.0
    public float chromaticAberration;   // 0.0 .. 2.0
    public boolean fullSpectrumChroma;  // true = 7-color full spectrum, false = RGB simple

    public SurfaceOpticsConfig() {
        this.enabled = true;
        this.lightAlpha = 0.24f;
        this.darkAlpha = 0.28f;
        this.blurRadiusDp = 18.0f;
        this.refractionStrength = 1.05f;
        this.refractionDispDp = 24.0f;
        this.specularIntensity = 1.0f;
        this.fresnelIntensity = 0.85f;
        this.chromaticAberration = 0.75f;
        this.fullSpectrumChroma = true;
    }

    public SurfaceOpticsConfig copy() {
        SurfaceOpticsConfig c = new SurfaceOpticsConfig();
        c.enabled = this.enabled;
        c.lightAlpha = this.lightAlpha;
        c.darkAlpha = this.darkAlpha;
        c.blurRadiusDp = this.blurRadiusDp;
        c.refractionStrength = this.refractionStrength;
        c.refractionDispDp = this.refractionDispDp;
        c.specularIntensity = this.specularIntensity;
        c.fresnelIntensity = this.fresnelIntensity;
        c.chromaticAberration = this.chromaticAberration;
        c.fullSpectrumChroma = this.fullSpectrumChroma;
        return c;
    }

    public void clamp() {
        lightAlpha = clamp(lightAlpha, 0.0f, 0.85f);
        darkAlpha = clamp(darkAlpha, 0.0f, 0.85f);
        blurRadiusDp = clamp(blurRadiusDp, 0.0f, MAX_BLUR_DP);
        refractionStrength = clamp(refractionStrength, 0.0f, MAX_REFRACTION_STRENGTH);
        refractionDispDp = clamp(refractionDispDp, 0.0f, MAX_DISPLACEMENT_DP);
        specularIntensity = clamp(specularIntensity, 0.0f, MAX_SPECULAR);
        fresnelIntensity = clamp(fresnelIntensity, 0.0f, MAX_FRESNEL);
        chromaticAberration = clamp(chromaticAberration, 0.0f, MAX_CHROMA);
    }

    public static SurfaceOpticsConfig createDefaultFor(GlassSurface surface, float navBarDefaultAlpha) {
        SurfaceOpticsConfig cfg = new SurfaceOpticsConfig();
        cfg.enabled = surface.defaultEnabled;
        switch (surface) {
            case NAV_BAR:
                cfg.lightAlpha = clamp(navBarDefaultAlpha, 0.02f, 0.80f);
                cfg.darkAlpha = clamp(navBarDefaultAlpha + 0.04f, 0.04f, 0.85f);
                cfg.blurRadiusDp = 16.0f;
                cfg.refractionStrength = 1.25f;
                cfg.refractionDispDp = 28.0f;
                cfg.specularIntensity = 1.15f;
                cfg.fresnelIntensity = 0.95f;
                cfg.chromaticAberration = 0.90f;
                cfg.fullSpectrumChroma = true;
                break;
            case TOP_HEADER:
            case CHAT_HEADER:
                cfg.lightAlpha = 0.30f;
                cfg.darkAlpha = 0.34f;
                cfg.blurRadiusDp = 20.0f;
                cfg.refractionStrength = 0.85f;
                cfg.refractionDispDp = 18.0f;
                cfg.specularIntensity = 0.85f;
                cfg.fresnelIntensity = 0.70f;
                cfg.chromaticAberration = 0.55f;
                cfg.fullSpectrumChroma = true;
                break;
            case CHAT_COMPOSER:
            case REPLY_COMPOSER:
            case SEARCH_BAR:
                cfg.lightAlpha = 0.24f;
                cfg.darkAlpha = 0.30f;
                cfg.blurRadiusDp = 18.0f;
                cfg.refractionStrength = 1.10f;
                cfg.refractionDispDp = 22.0f;
                cfg.specularIntensity = 1.05f;
                cfg.fresnelIntensity = 0.90f;
                cfg.chromaticAberration = 0.75f;
                cfg.fullSpectrumChroma = true;
                break;
            case BOTTOM_SHEET:
                cfg.lightAlpha = 0.42f;
                cfg.darkAlpha = 0.46f;
                cfg.blurRadiusDp = 26.0f;
                cfg.refractionStrength = 0.70f;
                cfg.refractionDispDp = 16.0f;
                cfg.specularIntensity = 0.80f;
                cfg.fresnelIntensity = 0.75f;
                cfg.chromaticAberration = 0.45f;
                cfg.fullSpectrumChroma = true;
                break;
            case FLOATING_PILLS:
            default:
                cfg.lightAlpha = 0.22f;
                cfg.darkAlpha = 0.26f;
                cfg.blurRadiusDp = 14.0f;
                cfg.refractionStrength = 1.20f;
                cfg.refractionDispDp = 24.0f;
                cfg.specularIntensity = 1.10f;
                cfg.fresnelIntensity = 0.90f;
                cfg.chromaticAberration = 0.85f;
                cfg.fullSpectrumChroma = true;
                break;
        }
        cfg.clamp();
        return cfg;
    }

    public static SurfaceOpticsConfig loadFrom(SharedPreferences prefs, GlassSurface surface, float navBarDefaultAlpha) {
        SurfaceOpticsConfig def = createDefaultFor(surface, navBarDefaultAlpha);
        if (prefs == null) {
            return def;
        }
        String p = "surf_" + surface.key + "_";
        def.enabled = prefs.getBoolean(p + "enabled", def.enabled);
        def.lightAlpha = prefs.getFloat(p + "light_alpha", def.lightAlpha);
        def.darkAlpha = prefs.getFloat(p + "dark_alpha", def.darkAlpha);
        def.blurRadiusDp = prefs.getFloat(p + "blur_dp", def.blurRadiusDp);
        def.refractionStrength = prefs.getFloat(p + "refraction", def.refractionStrength);
        def.refractionDispDp = prefs.getFloat(p + "disp_dp", def.refractionDispDp);
        def.specularIntensity = prefs.getFloat(p + "specular", def.specularIntensity);
        def.fresnelIntensity = prefs.getFloat(p + "fresnel", def.fresnelIntensity);
        def.chromaticAberration = prefs.getFloat(p + "chroma", def.chromaticAberration);
        def.fullSpectrumChroma = prefs.getBoolean(p + "full_spectrum", def.fullSpectrumChroma);
        def.clamp();
        return def;
    }

    public void saveTo(SharedPreferences.Editor editor, GlassSurface surface) {
        clamp();
        String p = "surf_" + surface.key + "_";
        editor.putBoolean(p + "enabled", enabled);
        editor.putFloat(p + "light_alpha", lightAlpha);
        editor.putFloat(p + "dark_alpha", darkAlpha);
        editor.putFloat(p + "blur_dp", blurRadiusDp);
        editor.putFloat(p + "refraction", refractionStrength);
        editor.putFloat(p + "disp_dp", refractionDispDp);
        editor.putFloat(p + "specular", specularIntensity);
        editor.putFloat(p + "fresnel", fresnelIntensity);
        editor.putFloat(p + "chroma", chromaticAberration);
        editor.putBoolean(p + "full_spectrum", fullSpectrumChroma);
    }

    public float getEffectiveAlpha(boolean isDark) {
        return isDark ? darkAlpha : lightAlpha;
    }

    /**
     * Computes tint ARGB color for light/dark mode.
     * Light mode uses crisp cool white tint; dark mode uses translucent obsidian tint.
     */
    public int getTintArgb(boolean isDark) {
        float a = getEffectiveAlpha(isDark);
        int alphaByte = Math.max(0, Math.min(255, Math.round(a * 255.0f)));
        if (isDark) {
            return (alphaByte << 24) | 0x00181A20;
        } else {
            return (alphaByte << 24) | 0x00F6F8FC;
        }
    }

    private static float clamp(float v, float min, float max) {
        if (Float.isNaN(v) || Float.isInfinite(v)) {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }
}
