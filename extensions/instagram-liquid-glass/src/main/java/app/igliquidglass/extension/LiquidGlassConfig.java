package app.igliquidglass.extension;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.EnumMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe configuration store for Instagram Liquid Glass.
 * Uses an isolated SharedPreferences file ("ig_liquid_glass_prefs") to guarantee zero conflict with Piko.
 *
 * Patch-time options write directly to the PATCH_* static fields via bytecode patches.
 */
public final class LiquidGlassConfig {
    private static final String PREFS_NAME = "ig_liquid_glass_prefs";

    // Patch-time configurable defaults (written by Morphe patches at build/patch time).
    public static boolean PATCH_LIQUID_GLASS_ENABLED = true;
    public static boolean PATCH_FLOATING_TAB_BAR_DEFAULT = true;
    public static boolean PATCH_MAGNIFIER_LENS_INSTALLED = false;
    public static boolean PATCH_SETTINGS_UI_INSTALLED = false;
    public static boolean PATCH_FORCE_BOTTOM_NAV_INSTALLED = false;
    public static float PATCH_DEFAULT_NAV_ALPHA = 0.20f;

    private static volatile SharedPreferences prefs;
    private static volatile boolean initialized;

    private static volatile boolean masterEnabled = true;
    private static volatile boolean floatingTabBarEnabled = true;
    private static volatile boolean forceBottomNavEnabled = true;
    private static volatile boolean highQualityBackdrop = true;

    // Independent magnifier lens settings
    private static volatile boolean lensEnabled = true;
    private static volatile int lensSizePercent = 100;  // 80 .. 160
    private static volatile float lensBlurDp = 10.0f;   // 0 .. 32
    private static volatile int lensAlphaPercent = 14;  // 0 .. 65

    // Per-surface independent configurations (never overwritten by a single global style)
    private static final EnumMap<GlassSurface, SurfaceOpticsConfig> SURFACES =
            new EnumMap<>(GlassSurface.class);

    // 32-slot ring buffer tracking recent snapshot configs for concurrent multi-surface draw safety
    private static final int RING_SIZE = 32;
    private static final SurfaceOpticsConfig[] OPTICS_RING = new SurfaceOpticsConfig[RING_SIZE];
    private static final AtomicInteger RING_CURSOR = new AtomicInteger(0);
    private static final AtomicInteger CONFIG_GENERATION = new AtomicInteger(1);

    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private LiquidGlassConfig() {
    }

    public static void init(Context context) {
        if (context == null) return;
        synchronized (LiquidGlassConfig.class) {
            if (initialized && prefs != null) {
                return;
            }
            Context appCtx = context.getApplicationContext();
            if (appCtx == null) appCtx = context;
            prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

            masterEnabled = prefs.getBoolean("master_enabled", PATCH_LIQUID_GLASS_ENABLED);
            floatingTabBarEnabled = prefs.getBoolean("floating_tab_bar", PATCH_FLOATING_TAB_BAR_DEFAULT);
            forceBottomNavEnabled = prefs.getBoolean("force_bottom_nav", PATCH_FORCE_BOTTOM_NAV_INSTALLED);
            highQualityBackdrop = prefs.getBoolean("high_quality_backdrop", true);

            lensEnabled = prefs.getBoolean("lens_enabled", PATCH_MAGNIFIER_LENS_INSTALLED);
            lensSizePercent = clampInt(prefs.getInt("lens_size_pct", 100), 80, 160);
            lensBlurDp = clampFloat(prefs.getFloat("lens_blur_dp", 10.0f), 0.0f, 32.0f);
            lensAlphaPercent = clampInt(prefs.getInt("lens_alpha_pct", 14), 0, 65);

            SURFACES.clear();
            for (GlassSurface s : GlassSurface.values()) {
                SurfaceOpticsConfig cfg = SurfaceOpticsConfig.loadFrom(prefs, s, PATCH_DEFAULT_NAV_ALPHA);
                SURFACES.put(s, cfg);
                recordSnapshot(cfg);
            }
            initialized = true;
            CONFIG_GENERATION.incrementAndGet();
        }
    }

    public static int getGeneration() {
        return CONFIG_GENERATION.get();
    }

    public static void addListener(Runnable listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }

    private static void notifyChanged() {
        CONFIG_GENERATION.incrementAndGet();
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void recordSnapshot(SurfaceOpticsConfig cfg) {
        int slot = (RING_CURSOR.getAndIncrement() & 0x7FFFFFFF) % RING_SIZE;
        OPTICS_RING[slot] = cfg.copy();
    }

    public static boolean isMasterEnabled() {
        return PATCH_LIQUID_GLASS_ENABLED && masterEnabled;
    }

    public static void setMasterEnabled(boolean enabled) {
        masterEnabled = enabled;
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putBoolean("master_enabled", enabled).apply();
        }
        notifyChanged();
    }

    public static boolean isFloatingTabBarForced() {
        return PATCH_LIQUID_GLASS_ENABLED && masterEnabled && floatingTabBarEnabled;
    }

    public static boolean getFloatingTabBarPref() {
        return floatingTabBarEnabled;
    }

    public static void setFloatingTabBarEnabled(boolean enabled) {
        floatingTabBarEnabled = enabled;
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putBoolean("floating_tab_bar", enabled).apply();
        }
        notifyChanged();
    }

    public static boolean isForceBottomNavBarActive() {
        return PATCH_FORCE_BOTTOM_NAV_INSTALLED && forceBottomNavEnabled;
    }

    public static void setForceBottomNavEnabled(boolean enabled) {
        forceBottomNavEnabled = enabled;
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putBoolean("force_bottom_nav", enabled).apply();
        }
        notifyChanged();
    }

    public static boolean isHighQualityBackdrop() {
        return highQualityBackdrop;
    }

    public static void setHighQualityBackdrop(boolean enabled) {
        highQualityBackdrop = enabled;
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putBoolean("high_quality_backdrop", enabled).apply();
        }
        notifyChanged();
    }

    public static boolean isMagnifierLensEnabled() {
        return PATCH_MAGNIFIER_LENS_INSTALLED && isMasterEnabled() && lensEnabled;
    }

    public static boolean getLensEnabledPref() {
        return lensEnabled;
    }

    public static void setLensEnabled(boolean enabled) {
        lensEnabled = enabled;
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putBoolean("lens_enabled", enabled).apply();
        }
        notifyChanged();
    }

    public static int getLensSizePercent() {
        return lensSizePercent;
    }

    public static void setLensSizePercent(int percent) {
        lensSizePercent = clampInt(percent, 80, 160);
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putInt("lens_size_pct", lensSizePercent).apply();
        }
        notifyChanged();
    }

    public static float getLensBlurDp() {
        return lensBlurDp;
    }

    public static void setLensBlurDp(float dp) {
        lensBlurDp = clampFloat(dp, 0.0f, 32.0f);
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putFloat("lens_blur_dp", lensBlurDp).apply();
        }
        notifyChanged();
    }

    public static int getLensAlphaPercent() {
        return lensAlphaPercent;
    }

    public static void setLensAlphaPercent(int percent) {
        lensAlphaPercent = clampInt(percent, 0, 65);
        SharedPreferences p = prefs;
        if (p != null) {
            p.edit().putInt("lens_alpha_pct", lensAlphaPercent).apply();
        }
        notifyChanged();
    }

    public static SurfaceOpticsConfig getSurfaceConfig(GlassSurface surface) {
        synchronized (LiquidGlassConfig.class) {
            SurfaceOpticsConfig cfg = SURFACES.get(surface);
            if (cfg == null) {
                cfg = SurfaceOpticsConfig.createDefaultFor(surface, PATCH_DEFAULT_NAV_ALPHA);
                SURFACES.put(surface, cfg);
            }
            return cfg.copy();
        }
    }

    public static void updateSurfaceConfig(GlassSurface surface, SurfaceOpticsConfig newConfig) {
        if (surface == null || newConfig == null) return;
        SurfaceOpticsConfig copy = newConfig.copy();
        copy.clamp();
        synchronized (LiquidGlassConfig.class) {
            SURFACES.put(surface, copy);
            recordSnapshot(copy);
            SharedPreferences p = prefs;
            if (p != null) {
                SharedPreferences.Editor ed = p.edit();
                copy.saveTo(ed, surface);
                ed.apply();
            }
        }
        notifyChanged();
    }

    public static void applyPresetToSurface(GlassSurface surface, String preset) {
        SurfaceOpticsConfig cfg = getSurfaceConfig(surface);
        cfg.enabled = true;
        if ("clear".equals(preset)) {
            cfg.lightAlpha = 0.14f;
            cfg.darkAlpha = 0.18f;
            cfg.blurRadiusDp = 12.0f;
            cfg.refractionStrength = 1.35f;
            cfg.refractionDispDp = 30.0f;
            cfg.specularIntensity = 1.25f;
            cfg.fresnelIntensity = 1.05f;
            cfg.chromaticAberration = 1.00f;
            cfg.fullSpectrumChroma = true;
        } else if ("thick".equals(preset)) {
            cfg.lightAlpha = 0.34f;
            cfg.darkAlpha = 0.40f;
            cfg.blurRadiusDp = 28.0f;
            cfg.refractionStrength = 1.45f;
            cfg.refractionDispDp = 38.0f;
            cfg.specularIntensity = 1.30f;
            cfg.fresnelIntensity = 1.15f;
            cfg.chromaticAberration = 0.95f;
            cfg.fullSpectrumChroma = true;
        } else if ("subtle".equals(preset)) {
            cfg.lightAlpha = 0.24f;
            cfg.darkAlpha = 0.28f;
            cfg.blurRadiusDp = 16.0f;
            cfg.refractionStrength = 0.65f;
            cfg.refractionDispDp = 14.0f;
            cfg.specularIntensity = 0.65f;
            cfg.fresnelIntensity = 0.55f;
            cfg.chromaticAberration = 0.30f;
            cfg.fullSpectrumChroma = false;
        } else {
            cfg = SurfaceOpticsConfig.createDefaultFor(surface, PATCH_DEFAULT_NAV_ALPHA);
        }
        updateSurfaceConfig(surface, cfg);
    }

    public static void resetAllToDefaults() {
        synchronized (LiquidGlassConfig.class) {
            masterEnabled = PATCH_LIQUID_GLASS_ENABLED;
            floatingTabBarEnabled = PATCH_FLOATING_TAB_BAR_DEFAULT;
            forceBottomNavEnabled = PATCH_FORCE_BOTTOM_NAV_INSTALLED;
            highQualityBackdrop = true;
            lensEnabled = PATCH_MAGNIFIER_LENS_INSTALLED;
            lensSizePercent = 100;
            lensBlurDp = 10.0f;
            lensAlphaPercent = 14;

            SharedPreferences p = prefs;
            SharedPreferences.Editor ed = p != null ? p.edit().clear() : null;
            for (GlassSurface s : GlassSurface.values()) {
                SurfaceOpticsConfig def = SurfaceOpticsConfig.createDefaultFor(s, PATCH_DEFAULT_NAV_ALPHA);
                SURFACES.put(s, def);
                recordSnapshot(def);
                if (ed != null) {
                    def.saveTo(ed, s);
                }
            }
            if (ed != null) {
                ed.putBoolean("master_enabled", masterEnabled);
                ed.putBoolean("floating_tab_bar", floatingTabBarEnabled);
                ed.putBoolean("force_bottom_nav", forceBottomNavEnabled);
                ed.putBoolean("high_quality_backdrop", highQualityBackdrop);
                ed.putBoolean("lens_enabled", lensEnabled);
                ed.putInt("lens_size_pct", lensSizePercent);
                ed.putFloat("lens_blur_dp", lensBlurDp);
                ed.putInt("lens_alpha_pct", lensAlphaPercent);
                ed.apply();
            }
        }
        notifyChanged();
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float clampFloat(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
