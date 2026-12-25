package app.igliquidglass.extension;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Binds independent LiquidGlassBackdropDrawables to every eligible Instagram UI surface in an Activity,
 * manages live PreDraw invalidation, restores original backgrounds cleanly when toggled off,
 * attaches the iOS 26 Magnifier Lens to the tab bar, and listens for non-conflicting Settings triggers
 * (3-finger tap anywhere or long-press on non-profile tab bar area).
 */
public final class LiquidGlassSurfaceBinder {

    private static final int TAG_ORIGINAL_BG = 0x534C4701;
    private static final int TAG_GLASS_DRAWABLE = 0x534C4702;
    private static final int TAG_CHILD_ORIG_BG = 0x534C4703;
    private static final int TAG_TAB_TOUCH_HOOKED = 0x534C4704;

    private final WeakReference<Activity> activityRef;
    private final WeakHashMap<View, GlassSurface> boundViews = new WeakHashMap<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable configListener;

    private ViewTreeObserver.OnGlobalLayoutListener layoutListener;
    private ViewTreeObserver.OnPreDrawListener preDrawListener;
    private WeakReference<ViewGroup> currentTabBarRef = new WeakReference<>(null);
    private WeakReference<LiquidGlassMagnifierOverlay> magnifierRef = new WeakReference<>(null);

    private long lastScanMs = 0L;
    private long lastInvalidateMs = 0L;
    private boolean attached = false;

    public LiquidGlassSurfaceBinder(Activity activity) {
        this.activityRef = new WeakReference<>(activity);
        this.configListener = new Runnable() {
            @Override
            public void run() {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshAllBoundViews();
                    }
                });
            }
        };
    }

    public void attach() {
        Activity act = activityRef.get();
        if (act == null || attached) return;
        Window window = act.getWindow();
        if (window == null) return;
        final View decor = window.getDecorView();
        if (decor == null) return;

        attached = true;
        LiquidGlassConfig.addListener(configListener);

        installThreeFingerSettingsDetector(act, window);

        ViewTreeObserver vto = decor.getViewTreeObserver();
        layoutListener = new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                long now = SystemClock.uptimeMillis();
                if (now - lastScanMs >= 260L) {
                    lastScanMs = now;
                    scanAndBind(decor);
                }
            }
        };
        preDrawListener = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (!LiquidGlassConfig.isMasterEnabled() || LiquidGlassBackdropDrawable.isCapturing()) {
                    return true;
                }
                long now = SystemClock.uptimeMillis();
                long minInterval = LiquidGlassConfig.isHighQualityBackdrop() ? 16L : 33L;
                if (now - lastInvalidateMs >= minInterval) {
                    lastInvalidateMs = now;
                    invalidateVisibleGlassViews();
                }
                return true;
            }
        };
        vto.addOnGlobalLayoutListener(layoutListener);
        vto.addOnPreDrawListener(preDrawListener);

        decor.post(new Runnable() {
            @Override
            public void run() {
                scanAndBind(decor);
            }
        });
    }

    public void detach() {
        attached = false;
        LiquidGlassConfig.removeListener(configListener);
        Activity act = activityRef.get();
        if (act != null && act.getWindow() != null) {
            View decor = act.getWindow().getDecorView();
            if (decor != null) {
                ViewTreeObserver vto = decor.getViewTreeObserver();
                if (vto.isAlive()) {
                    if (layoutListener != null) vto.removeOnGlobalLayoutListener(layoutListener);
                    if (preDrawListener != null) vto.removeOnPreDrawListener(preDrawListener);
                }
            }
        }
        for (View v : boundViews.keySet()) {
            if (v == null) continue;
            Object d = v.getTag(TAG_GLASS_DRAWABLE);
            if (d instanceof LiquidGlassBackdropDrawable) {
                ((LiquidGlassBackdropDrawable) d).release();
            }
        }
        boundViews.clear();
    }

    public ViewGroup getCurrentTabBar() {
        return currentTabBarRef.get();
    }

    public void scanAndBind(View root) {
        if (root == null) return;
        SparseArray<GlassSurface> idMap = GlassSurface.getIdToSurfaceMap(root.getContext());
        if (idMap.size() == 0) return;

        // Direct findViewById lookup for every known resource ID (fast O(N_ids) instead of full tree traversal)
        int n = idMap.size();
        for (int i = 0; i < n; i++) {
            int id = idMap.keyAt(i);
            GlassSurface surface = idMap.valueAt(i);
            View target = root.findViewById(id);
            if (target != null) {
                bindView(target, surface);
            }
        }

        // Soften opaque scrims / shadows that block Liquid Glass transparency around the tab bar
        adjustTabBarAuxiliaryViews(root);
    }

    private void bindView(View target, GlassSurface surface) {
        if (surface == GlassSurface.NAV_BAR && target instanceof ViewGroup) {
            ViewGroup tabBar = (ViewGroup) target;
            currentTabBarRef = new WeakReference<>(tabBar);
            hookTabBarTouch(tabBar);
            if (LiquidGlassConfig.PATCH_MAGNIFIER_LENS_INSTALLED) {
                LiquidGlassMagnifierOverlay overlay = LiquidGlassMagnifierOverlay.attachToTabBar(tabBar);
                if (overlay != null) {
                    magnifierRef = new WeakReference<>(overlay);
                }
            }
        }

        boolean shouldGlass = LiquidGlassConfig.isMasterEnabled()
                && LiquidGlassConfig.getSurfaceConfig(surface).enabled;

        // For Floating Tab Bar, Instagram's native capsule Drawable (hooked by LiquidGlassRuntime.drawFloatingTabBarCapsule)
        // draws the glass inside the InsetDrawable bounds, so do NOT replace the InsetDrawable wrapper on tab_bar.
        if (surface == GlassSurface.NAV_BAR && isUsingFloatingCapsuleBackground(target)) {
            boundViews.put(target, surface);
            target.invalidate();
            return;
        }

        Drawable existingGlass = (Drawable) target.getTag(TAG_GLASS_DRAWABLE);
        if (shouldGlass) {
            if (!(target.getBackground() instanceof LiquidGlassBackdropDrawable)) {
                Drawable orig = target.getBackground();
                if (target.getTag(TAG_ORIGINAL_BG) == null) {
                    target.setTag(TAG_ORIGINAL_BG, orig != null ? orig : Boolean.FALSE);
                }
                LiquidGlassBackdropDrawable glassDrawable = (existingGlass instanceof LiquidGlassBackdropDrawable)
                        ? (LiquidGlassBackdropDrawable) existingGlass
                        : new LiquidGlassBackdropDrawable(target, surface);
                target.setTag(TAG_GLASS_DRAWABLE, glassDrawable);
                target.setBackground(glassDrawable);
            }
            makeOpaqueDirectChildrenTransparent(target, surface, true);
            boundViews.put(target, surface);
            target.invalidate();
        } else {
            restoreOriginalBackground(target);
            makeOpaqueDirectChildrenTransparent(target, surface, false);
        }
    }

    private boolean isUsingFloatingCapsuleBackground(View tabBar) {
        Drawable bg = tabBar.getBackground();
        if (bg instanceof InsetDrawable) {
            Drawable inner = ((InsetDrawable) bg).getDrawable();
            return inner != null && !(inner instanceof ColorDrawable) && !(inner instanceof LiquidGlassBackdropDrawable);
        }
        return false;
    }

    private void restoreOriginalBackground(View target) {
        if (target.getBackground() instanceof LiquidGlassBackdropDrawable) {
            Object saved = target.getTag(TAG_ORIGINAL_BG);
            if (saved instanceof Drawable) {
                target.setBackground((Drawable) saved);
            } else if (saved == Boolean.FALSE) {
                target.setBackground(null);
            }
            target.invalidate();
        }
    }

    private void makeOpaqueDirectChildrenTransparent(View target, GlassSurface surface, boolean makeTransparent) {
        if (!(target instanceof ViewGroup)) return;
        // Only clear solid opaque wrapper fills inside headers/composers/sheets; never touch icons/text buttons
        if (surface == GlassSurface.FLOATING_PILLS) return;
        ViewGroup vg = (ViewGroup) target;
        int count = Math.min(vg.getChildCount(), 6);
        for (int i = 0; i < count; i++) {
            View child = vg.getChildAt(i);
            if (child == null || !(child instanceof ViewGroup)) continue;
            if (makeTransparent) {
                Drawable cbg = child.getBackground();
                if (cbg instanceof ColorDrawable) {
                    int color = ((ColorDrawable) cbg).getColor();
                    if (Color.alpha(color) > 180) {
                        if (child.getTag(TAG_CHILD_ORIG_BG) == null) {
                            child.setTag(TAG_CHILD_ORIG_BG, cbg);
                        }
                        child.setBackgroundColor(Color.TRANSPARENT);
                    }
                }
            } else {
                Object saved = child.getTag(TAG_CHILD_ORIG_BG);
                if (saved instanceof Drawable) {
                    child.setBackground((Drawable) saved);
                    child.setTag(TAG_CHILD_ORIG_BG, null);
                }
            }
        }
    }

    private void adjustTabBarAuxiliaryViews(View root) {
        boolean navGlass = LiquidGlassConfig.isMasterEnabled()
                && LiquidGlassConfig.getSurfaceConfig(GlassSurface.NAV_BAR).enabled;

        int shadowId = GlassSurface.resolveId(root.getContext(), "tab_bar_shadow");
        if (shadowId != 0) {
            View shadow = root.findViewById(shadowId);
            if (shadow != null) {
                shadow.setAlpha(navGlass ? 0.0f : 1.0f);
            }
        }
        int gradId = GlassSurface.resolveId(root.getContext(), "floating_tab_bar_nav_bar_gradient");
        if (gradId != 0) {
            View grad = root.findViewById(gradId);
            if (grad != null) {
                grad.setAlpha(navGlass ? 0.18f : 1.0f);
            }
        }
    }

    private void hookTabBarTouch(final ViewGroup tabBar) {
        if (Boolean.TRUE.equals(tabBar.getTag(TAG_TAB_TOUCH_HOOKED))) {
            return;
        }
        tabBar.setTag(TAG_TAB_TOUCH_HOOKED, Boolean.TRUE);

        final int touchSlop = ViewConfiguration.get(tabBar.getContext()).getScaledTouchSlop();
        final Runnable longPressTrigger = new Runnable() {
            @Override
            public void run() {
                if (!LiquidGlassConfig.PATCH_SETTINGS_UI_INSTALLED) return;
                Activity act = activityRef.get();
                if (act != null && !act.isFinishing()) {
                    LiquidGlassSettingsDialog.show(act);
                }
            }
        };

        final float[] downXY = new float[2];
        final View.OnTouchListener glassTouchListener = new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                LiquidGlassMagnifierOverlay overlay = magnifierRef.get();
                if (overlay != null) {
                    overlay.onTabBarTouchEvent(event);
                }

                // Long-press on non-profile (left 80%) area of tab bar opens Liquid Glass settings
                if (LiquidGlassConfig.PATCH_SETTINGS_UI_INSTALLED) {
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        downXY[0] = event.getRawX();
                        downXY[1] = event.getRawY();
                        int[] loc = new int[2];
                        tabBar.getLocationOnScreen(loc);
                        float relX = (event.getRawX() - loc[0]) / Math.max(1f, (float) tabBar.getWidth());
                        // Avoid right-most profile tab (which has Instagram's native account switcher long-press)
                        if (relX < 0.78f) {
                            mainHandler.removeCallbacks(longPressTrigger);
                            mainHandler.postDelayed(longPressTrigger, 850L);
                        }
                    } else if (action == MotionEvent.ACTION_MOVE) {
                        float dx = Math.abs(event.getRawX() - downXY[0]);
                        float dy = Math.abs(event.getRawY() - downXY[1]);
                        if (dx > touchSlop * 2 || dy > touchSlop * 2) {
                            mainHandler.removeCallbacks(longPressTrigger);
                        }
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        mainHandler.removeCallbacks(longPressTrigger);
                    }
                }
                // Always return false so Instagram's native tab click & Piko NavigationBarPatch work untouched!
                return false;
            }
        };

        tabBar.setOnTouchListener(glassTouchListener);
    }

    /**
     * Non-conflicting Window.Callback wrapper: a 3-finger tap anywhere opens Liquid Glass Settings.
     * Never consumes normal 1-finger or 2-finger gestures, and never touches ModalActivity or Piko settings.
     */
    private void installThreeFingerSettingsDetector(final Activity activity, Window window) {
        if (!LiquidGlassConfig.PATCH_SETTINGS_UI_INSTALLED) {
            return;
        }
        final Window.Callback orig = window.getCallback();
        if (orig == null || orig instanceof SettingsGestureWindowCallback) {
            return;
        }
        window.setCallback(new SettingsGestureWindowCallback(activity, orig));
    }

    public void refreshAllBoundViews() {
        Activity act = activityRef.get();
        if (act == null || act.isFinishing()) return;
        View decor = act.getWindow() != null ? act.getWindow().getDecorView() : null;
        if (decor != null) {
            scanAndBind(decor);
        }
        invalidateVisibleGlassViews();
    }

    private void invalidateVisibleGlassViews() {
        Iterator<Map.Entry<View, GlassSurface>> it = boundViews.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<View, GlassSurface> entry = it.next();
            View v = entry.getKey();
            if (v == null || !v.isAttachedToWindow()) {
                continue;
            }
            if (v.getVisibility() == View.VISIBLE && v.getWidth() > 0 && v.getHeight() > 0) {
                v.invalidate();
            }
        }
    }

    private static final class SettingsGestureWindowCallback implements Window.Callback {
        private final WeakReference<Activity> activityRef;
        private final Window.Callback delegate;
        private long lastTriggerMs = 0L;

        SettingsGestureWindowCallback(Activity activity, Window.Callback delegate) {
            this.activityRef = new WeakReference<>(activity);
            this.delegate = delegate;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (LiquidGlassConfig.PATCH_SETTINGS_UI_INSTALLED
                    && event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN
                    && event.getPointerCount() == 3) {
                long now = SystemClock.uptimeMillis();
                if (now - lastTriggerMs > 800L) {
                    lastTriggerMs = now;
                    Activity act = activityRef.get();
                    if (act != null && !act.isFinishing()) {
                        LiquidGlassSettingsDialog.show(act);
                    }
                }
            }
            return delegate.dispatchTouchEvent(event);
        }

        @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) { return delegate.dispatchKeyEvent(event); }
        @Override public boolean dispatchKeyShortcutEvent(android.view.KeyEvent event) { return delegate.dispatchKeyShortcutEvent(event); }
        @Override public boolean dispatchTrackballEvent(MotionEvent event) { return delegate.dispatchTrackballEvent(event); }
        @Override public boolean dispatchGenericMotionEvent(MotionEvent event) { return delegate.dispatchGenericMotionEvent(event); }
        @Override public boolean dispatchPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent event) { return delegate.dispatchPopulateAccessibilityEvent(event); }
        @Override public View onCreatePanelView(int featureId) { return delegate.onCreatePanelView(featureId); }
        @Override public boolean onCreatePanelMenu(int featureId, android.view.Menu menu) { return delegate.onCreatePanelMenu(featureId, menu); }
        @Override public boolean onPreparePanel(int featureId, View view, android.view.Menu menu) { return delegate.onPreparePanel(featureId, view, menu); }
        @Override public boolean onMenuOpened(int featureId, android.view.Menu menu) { return delegate.onMenuOpened(featureId, menu); }
        @Override public boolean onMenuItemSelected(int featureId, android.view.MenuItem item) { return delegate.onMenuItemSelected(featureId, item); }
        @Override public void onWindowAttributesChanged(android.view.WindowManager.LayoutParams attrs) { delegate.onWindowAttributesChanged(attrs); }
        @Override public void onContentChanged() { delegate.onContentChanged(); }
        @Override public void onWindowFocusChanged(boolean hasFocus) { delegate.onWindowFocusChanged(hasFocus); }
        @Override public void onAttachedToWindow() { delegate.onAttachedToWindow(); }
        @Override public void onDetachedFromWindow() { delegate.onDetachedFromWindow(); }
        @Override public void onPanelClosed(int featureId, android.view.Menu menu) { delegate.onPanelClosed(featureId, menu); }
        @Override public boolean onSearchRequested() { return delegate.onSearchRequested(); }
        @Override public boolean onSearchRequested(android.view.SearchEvent searchEvent) { return delegate.onSearchRequested(searchEvent); }
        @Override public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback callback) { return delegate.onWindowStartingActionMode(callback); }
        @Override public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback callback, int type) { return delegate.onWindowStartingActionMode(callback, type); }
        @Override public void onActionModeStarted(android.view.ActionMode mode) { delegate.onActionModeStarted(mode); }
        @Override public void onActionModeFinished(android.view.ActionMode mode) { delegate.onActionModeFinished(mode); }
    }
}
