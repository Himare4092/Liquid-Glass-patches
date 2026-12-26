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
    public static boolean PATCH_SETTINGS_UI_INSTALLED = false;
    public static boolean PATCH_FORCE_BOTTOM_NAV_INSTALLED = false;
    public static float PATCH_DEFAULT_NAV_ALPHA = 0.08f;
    public static int PATCH_DEFAULT_BOTTOM_NAV_WIDTH_PORTRAIT = 100;
    public static int PATCH_DEFAULT_BOTTOM_NAV_WIDTH_LANDSCAPE = 100;

    public static final int MIN_BOTTOM_NAV_WIDTH_PERCENT = 35;
    public static final int MAX_BOTTOM_NAV_WIDTH_PERCENT = 100;

    private static volatile SharedPreferences prefs;
    private static volatile boolean initialized;

    private static volatile boolean masterEnabled = true;
    private static volatile boolean floatingTabBarEnabled = true;
    private static volatile boolean forceBottomNavEnabled = true;
    private static volatile boolean highQualityBackdrop = true;
    private static volatile int bottomNavWidthPortrait = 100;
    private static volatile int bottomNavWidthLandscape = 100;

    // Per-surface independent configurations (never overwritten by a single global style)
    private static final EnumMap<GlassSurface, SurfaceOpticsConfig> SURFACES =
            new EnumMap<>(GlassSurface.class);

    // 32-slot ring buffer tracking recent snapshot configs for concurrent multi-surface draw safety
    private static final int RING_SIZE = 32;
    private static final SurfaceOpticsConfig[] OPTICS_RING = new SurfaceOpticsConfig[RING_SIZE];
    private static final AtomicInteger RING_CURSOR = new AtomicInteger(0);
    private static final AtomicInteger CONFIG_GENERATION = new AtomicInteger(1);

    public interface ConfigListener {
        void onConfigChanged(boolean structuralChange);
    }

    private static final CopyOnWriteArrayList<ConfigListener> LISTENERS = new CopyOnWriteArrayList<>();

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
            bottomNavWidthPortrait = clampWidthPercent(
                    prefs.getInt("bottom_nav_width_portrait", PATCH_DEFAULT_BOTTOM_NAV_WIDTH_PORTRAIT));
            bottomNavWidthLandscape = clampWidthPercent(
                    prefs.getInt("bottom_nav_width_landscape", PATCH_DEFAULT_BOTTOM_NAV_WIDTH_LANDSCAPE));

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

    public static void addListener(ConfigListener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeListener(ConfigListener listener) {
        LISTENERS.remove(listener);
    }

    private static void notifyChanged(boolean structuralChange) {
        CONFIG_GENERATION.incrementAndGet();
        for (ConfigListener l : LISTENERS) {
            try {
                l.onConfigChanged(structuralChange);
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
            try {
                p.edit().putBoolean("master_enabled", enabled).apply();
            } catch (Throwable ignored) {
            }
        }
        notifyChanged(true);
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
            try {
                p.edit().putBoolean("floating_tab_bar", enabled).apply();
            } catch (Throwable ignored) {
            }
        }
        notifyChanged(false);
    }

    public static boolean isForceBottomNavBarActive() {
        return PATCH_FORCE_BOTTOM_NAV_INSTALLED && forceBottomNavEnabled;
    }

    public static void setForceBottomNavEnabled(boolean enabled) {
        forceBottomNavEnabled = enabled;
        SharedPreferences p = prefs;
        if (p != null) {
            try {
                p.edit().putBoolean("force_bottom_nav", enabled).apply();
            } catch (Throwable ignored) {
            }
        }
        notifyChanged(true);
    }

    public static int getBottomNavWidthPortrait() {
        return clampWidthPercent(bottomNavWidthPortrait);
    }

    public static int getBottomNavWidthLandscape() {
        return clampWidthPercent(bottomNavWidthLandscape);
    }

    public static int getBottomNavWidthPercent(boolean isLandscape) {
        return isLandscape ? getBottomNavWidthLandscape() : getBottomNavWidthPortrait();
    }

    public static void setBottomNavWidthPortrait(int percent, boolean persist) {
        int clamped = clampWidthPercent(percent);
        bottomNavWidthPortrait = clamped;
        if (persist) {
            SharedPreferences p = prefs;
            if (p != null) {
                try {
                    p.edit().putInt("bottom_nav_width_portrait", clamped).apply();
                } catch (Throwable ignored) {
                }
            }
        }
        notifyChanged(false);
    }

    public static void setBottomNavWidthLandscape(int percent, boolean persist) {
        int clamped = clampWidthPercent(percent);
        bottomNavWidthLandscape = clamped;
        if (persist) {
            SharedPreferences p = prefs;
            if (p != null) {
                try {
                    p.edit().putInt("bottom_nav_width_landscape", clamped).apply();
                } catch (Throwable ignored) {
                }
            }
        }
        notifyChanged(false);
    }

    private static int clampWidthPercent(int percent) {
        return Math.max(MIN_BOTTOM_NAV_WIDTH_PERCENT, Math.min(MAX_BOTTOM_NAV_WIDTH_PERCENT, percent));
    }

    public static boolean isHighQualityBackdrop() {
        return highQualityBackdrop;
    }

    public static void setHighQualityBackdrop(boolean enabled) {
        highQualityBackdrop = enabled;
        SharedPreferences p = prefs;
        if (p != null) {
            try {
                p.edit().putBoolean("high_quality_backdrop", enabled).apply();
            } catch (Throwable ignored) {
            }
        }
        notifyChanged(false);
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
        updateSurfaceConfig(surface, newConfig, true);
    }

    /**
     * Updates a surface's optical config. During rapid slider drags, callers pass persist=false
     * for smooth live preview without flooding SharedPreferences disk flushes, then persist=true on release.
     */
    public static void updateSurfaceConfig(GlassSurface surface, SurfaceOpticsConfig newConfig, boolean persist) {
        if (surface == null || newConfig == null) return;
        SurfaceOpticsConfig copy = newConfig.copy();
        copy.clamp();
        boolean structuralChange = false;
        synchronized (LiquidGlassConfig.class) {
            SurfaceOpticsConfig prev = SURFACES.get(surface);
            if (prev == null || prev.enabled != copy.enabled) {
                structuralChange = true;
            }
            SURFACES.put(surface, copy);
            recordSnapshot(copy);
            if (persist) {
                SharedPreferences p = prefs;
                if (p != null) {
                    try {
                        SharedPreferences.Editor ed = p.edit();
                        copy.saveTo(ed, surface);
                        ed.apply();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        notifyChanged(structuralChange);
    }

    public static void applyPresetToSurface(GlassSurface surface, String preset) {
        SurfaceOpticsConfig cfg = getSurfaceConfig(surface);
        cfg.enabled = true;
        if ("clear".equals(preset)) {
            cfg.lightAlpha = 0.06f;
            cfg.darkAlpha = 0.10f;
            cfg.blurRadiusDp = 2.0f;
            cfg.refractionStrength = 1.45f;
            cfg.refractionDispDp = 38.0f;
            cfg.specularIntensity = 1.00f;
            cfg.fresnelIntensity = 0.95f;
            cfg.chromaticAberration = 1.15f;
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
            bottomNavWidthPortrait = clampWidthPercent(PATCH_DEFAULT_BOTTOM_NAV_WIDTH_PORTRAIT);
            bottomNavWidthLandscape = clampWidthPercent(PATCH_DEFAULT_BOTTOM_NAV_WIDTH_LANDSCAPE);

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
                try {
                    ed.putBoolean("master_enabled", masterEnabled);
                    ed.putBoolean("floating_tab_bar", floatingTabBarEnabled);
                    ed.putBoolean("force_bottom_nav", forceBottomNavEnabled);
                    ed.putBoolean("high_quality_backdrop", highQualityBackdrop);
                    ed.putInt("bottom_nav_width_portrait", bottomNavWidthPortrait);
                    ed.putInt("bottom_nav_width_landscape", bottomNavWidthLandscape);
                    ed.apply();
                } catch (Throwable ignored) {
                }
            }
        }
        notifyChanged(true);
    }
}
