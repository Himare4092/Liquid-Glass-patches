package app.igliquidglass.extension;

import android.app.Activity;
import android.app.Application;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * Main runtime entrypoint & zero-arg / minimal-arg bytecode hook bridge for Instagram Liquid Glass.
 * Completely isolated under app.igliquidglass.extension so it never conflicts with Piko extensions.
 */
public final class LiquidGlassRuntime {

    private static volatile boolean initialized = false;
    private static final WeakHashMap<Activity, LiquidGlassSurfaceBinder> BINDERS = new WeakHashMap<>();
    private static final WeakHashMap<Drawable, LiquidGlassBackdropDrawable> CAPSULE_GLASS_MAP = new WeakHashMap<>();
    private static volatile WeakReference<Activity> topActivityRef = new WeakReference<>(null);

    private LiquidGlassRuntime() {
    }

    /**
     * Hooked at the end of InstagramAppShell.onCreate() (never colliding with Piko's invoke-super+1 hook).
     */
    public static void init(Application application) {
        if (application == null || initialized) {
            return;
        }
        synchronized (LiquidGlassRuntime.class) {
            if (initialized) return;
            initialized = true;
            LiquidGlassConfig.init(application);
            application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                    topActivityRef = new WeakReference<>(activity);
                    LiquidGlassSurfaceBinder binder = new LiquidGlassSurfaceBinder(activity);
                    synchronized (BINDERS) {
                        BINDERS.put(activity, binder);
                    }
                }

                @Override
                public void onActivityStarted(Activity activity) {
                    topActivityRef = new WeakReference<>(activity);
                }

                @Override
                public void onActivityResumed(Activity activity) {
                    topActivityRef = new WeakReference<>(activity);
                    LiquidGlassSurfaceBinder binder;
                    synchronized (BINDERS) {
                        binder = BINDERS.get(activity);
                    }
                    if (binder != null) {
                        binder.attach();
                        binder.refreshAllBoundViews();
                    }
                }

                @Override
                public void onActivityPaused(Activity activity) {
                }

                @Override
                public void onActivityStopped(Activity activity) {
                }

                @Override
                public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
                }

                @Override
                public void onActivityDestroyed(Activity activity) {
                    LiquidGlassSettingsDialog.dismissForActivity(activity);
                    LiquidGlassSurfaceBinder binder;
                    synchronized (BINDERS) {
                        binder = BINDERS.remove(activity);
                    }
                    if (binder != null) {
                        binder.detach();
                    }
                }
            });
        }
    }

    /**
     * Zero-arg static bridge for FloatingTabBarEnabledFingerprint (zero register pressure / conflict).
     */
    public static boolean isFloatingTabBarEnabled() {
        return LiquidGlassConfig.isFloatingTabBarForced();
    }

    /**
     * Zero-arg static bridge for ForceBottomNavBarPatch tablet layout check.
     */
    public static boolean shouldForceBottomNavBar() {
        return LiquidGlassConfig.isForceBottomNavBarActive();
    }

    /**
     * Hooked at the start of Instagram's native Floating Tab Bar capsule Drawable.draw(Canvas).
     * Returns true when Liquid Glass drew the capsule (skipping the opaque solid fill).
     *
     * @param capsuleDrawable The native capsule Drawable instance (e.g. LX/03nI)
     * @param canvas          The target Canvas
     * @param nativeColor     The capsule's native ARGB fill color (used to accurately detect dark tabs like Reels)
     */
    public static boolean drawFloatingTabBarCapsule(Drawable capsuleDrawable, Canvas canvas, int nativeColor) {
        if (capsuleDrawable == null || canvas == null) {
            return false;
        }
        try {
            if (LiquidGlassBackdropDrawable.isCapturing()) {
                // Skip drawing during backdrop capture so the capsule never captures itself
                return true;
            }
            if (!LiquidGlassConfig.isMasterEnabled()) {
                return false;
            }
            SurfaceOpticsConfig navCfg = LiquidGlassConfig.getSurfaceConfig(GlassSurface.NAV_BAR);
            if (!navCfg.enabled) {
                return false;
            }

            Activity top = topActivityRef.get();
            if (top == null || top.isFinishing() || top.isDestroyed()) {
                return false;
            }
            LiquidGlassSurfaceBinder binder;
            synchronized (BINDERS) {
                binder = BINDERS.get(top);
            }
            ViewGroup tabBar = binder != null ? binder.getCurrentTabBar() : null;
            if (tabBar == null || !tabBar.isAttachedToWindow()) {
                int tabBarId = GlassSurface.resolveId(top, "tab_bar");
                if (tabBarId != 0) {
                    android.view.View found = top.findViewById(tabBarId);
                    if (found instanceof ViewGroup) {
                        tabBar = (ViewGroup) found;
                    }
                }
            }
            if (tabBar == null || !tabBar.isAttachedToWindow()) {
                return false;
            }

            LiquidGlassBackdropDrawable glass;
            synchronized (CAPSULE_GLASS_MAP) {
                glass = CAPSULE_GLASS_MAP.get(capsuleDrawable);
                if (glass == null) {
                    glass = new LiquidGlassBackdropDrawable(tabBar, GlassSurface.NAV_BAR);
                    glass.setDrawDropShadow(true);
                    CAPSULE_GLASS_MAP.put(capsuleDrawable, glass);
                }
            }

            // Accurately detect dark vs light tab bar state (e.g. Reels dark bar even in system light mode)
            boolean isDarkBar = isColorDark(nativeColor);
            glass.setDarkOverride(isDarkBar);

            Rect bounds = capsuleDrawable.getBounds();
            if (bounds == null || bounds.isEmpty()) {
                return false;
            }
            glass.setBounds(bounds);
            glass.draw(canvas);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isColorDark(int argb) {
        if (Color.alpha(argb) < 32) {
            return false;
        }
        double luma = (0.299 * Color.red(argb) + 0.587 * Color.green(argb) + 0.114 * Color.blue(argb)) / 255.0;
        return luma < 0.5;
    }
}
