package app.igliquidglass.extension;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Binds independent LiquidGlassBackdropDrawables to every eligible Instagram UI surface in an Activity,
 * manages live PreDraw invalidation, restores original backgrounds cleanly when toggled off,
 * and injects a dedicated Liquid Glass settings icon button into the Profile screen's top-right action bar
 * without touching any Piko bytecode hooks.
 */
public final class LiquidGlassSurfaceBinder {

    private static final int TAG_ORIGINAL_BG = 0x534C4701;
    private static final int TAG_GLASS_DRAWABLE = 0x534C4702;
    private static final int TAG_CHILD_ORIG_BG = 0x534C4703;
    private static final int TAG_SETTINGS_BUTTON = 0x534C4705;
    private static final int TAG_ORIG_SIDE_MARGINS = 0x534C4706;
    private static final int TAG_DM_ORIG_BOTTOM_MARGIN = 0x534C4707;
    private static final int TAG_DM_APPLIED_LIFT = 0x534C4708;
    private static final int TAG_DM_LIST_ORIG_BOTTOM_MARGIN = 0x534C4709;
    private static final int TAG_DM_LIST_ORIG_PADDING_BOTTOM = 0x534C470A;
    private static final int TAG_DM_LIST_ORIG_CLIP_TO_PADDING = 0x534C470B;
    private static final int TAG_DM_WRAPPER_ORIG_BG = 0x534C470C;
    private static final int TAG_DM_SCRIM_ORIG_ALPHA = 0x534C470D;
    private static final int TAG_DM_LIST_ORIG_CONSTRAINT = 0x534C470E;
    private static final int TAG_DM_LIST_ORIG_REL_ABOVE = 0x534C470F;

    private final WeakReference<Activity> activityRef;
    private final WeakHashMap<View, GlassSurface> boundViews = new WeakHashMap<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LiquidGlassConfig.ConfigListener configListener;
    private final Runnable coalescedRefreshRunnable;

    private ViewTreeObserver.OnGlobalLayoutListener layoutListener;
    private ViewTreeObserver.OnPreDrawListener preDrawListener;
    private WeakReference<ViewGroup> currentTabBarRef = new WeakReference<>(null);
    private WeakReference<View> liftedDmContainerRef = new WeakReference<>(null);
    private final int[] tmpLocA = new int[2];
    private final int[] tmpLocB = new int[2];
    private final Rect tmpRect = new Rect();

    private long lastScanMs = 0L;
    private long lastInvalidateMs = 0L;
    private int lastKnownDecorWidth = -1;
    private boolean attached = false;
    private volatile boolean refreshPosted = false;
    private volatile boolean pendingStructuralScan = false;

    public LiquidGlassSurfaceBinder(Activity activity) {
        this.activityRef = new WeakReference<>(activity);
        this.coalescedRefreshRunnable = new Runnable() {
            @Override
            public void run() {
                boolean doScan = pendingStructuralScan;
                pendingStructuralScan = false;
                refreshPosted = false;
                try {
                    if (doScan) {
                        refreshAllBoundViews();
                    } else {
                        Activity act = activityRef.get();
                        if (act != null && !act.isFinishing() && !act.isDestroyed() && act.getWindow() != null) {
                            applyBottomNavBarWidth(act.getWindow().getDecorView());
                        }
                        invalidateVisibleGlassViews();
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        this.configListener = new LiquidGlassConfig.ConfigListener() {
            @Override
            public void onConfigChanged(boolean structuralChange) {
                if (structuralChange) {
                    pendingStructuralScan = true;
                }
                if (!refreshPosted) {
                    refreshPosted = true;
                    mainHandler.post(coalescedRefreshRunnable);
                }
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

        ViewTreeObserver vto = decor.getViewTreeObserver();
        layoutListener = new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                try {
                    int w = decor.getWidth();
                    if (w > 0 && w != lastKnownDecorWidth) {
                        lastKnownDecorWidth = w;
                        applyBottomNavBarWidth(decor);
                    }
                    // Keep tablet 2-pane DM composer cleanly above the bottom nav bar (and reset instantly on IME open)
                    adjustDmThreadAboveBottomNavBar(decor);
                    adjustDmComposerBackdrop(decor);
                    long now = SystemClock.uptimeMillis();
                    if (now - lastScanMs >= 260L) {
                        lastScanMs = now;
                        scanAndBind(decor);
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        preDrawListener = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                try {
                    if (!LiquidGlassConfig.isMasterEnabled() || LiquidGlassBackdropDrawable.isCapturing()) {
                        return true;
                    }
                    long now = SystemClock.uptimeMillis();
                    long minInterval = LiquidGlassConfig.isHighQualityBackdrop() ? 16L : 33L;
                    if (now - lastInvalidateMs >= minInterval) {
                        lastInvalidateMs = now;
                        invalidateVisibleGlassViews();
                    }
                } catch (Throwable ignored) {
                }
                return true;
            }
        };
        vto.addOnGlobalLayoutListener(layoutListener);
        vto.addOnPreDrawListener(preDrawListener);

        decor.post(new Runnable() {
            @Override
            public void run() {
                try {
                    scanAndBind(decor);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public void detach() {
        attached = false;
        refreshPosted = false;
        pendingStructuralScan = false;
        mainHandler.removeCallbacks(coalescedRefreshRunnable);
        LiquidGlassConfig.removeListener(configListener);
        try {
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
            List<View> snapshot = new ArrayList<>(boundViews.keySet());
            for (View v : snapshot) {
                if (v == null) continue;
                Object d = v.getTag(TAG_GLASS_DRAWABLE);
                if (d instanceof LiquidGlassBackdropDrawable) {
                    ((LiquidGlassBackdropDrawable) d).release();
                }
            }
            boundViews.clear();
        } catch (Throwable ignored) {
        }
    }

    public ViewGroup getCurrentTabBar() {
        return currentTabBarRef.get();
    }

    public void scanAndBind(View root) {
        if (root == null) return;
        SparseArray<GlassSurface> idMap = GlassSurface.getIdToSurfaceMap(root.getContext());
        if (idMap.size() == 0) return;

        // Direct findViewById lookup for every known resource ID (fast O(N_ids))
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

        // Apply configured portrait/landscape width to bottom tab_bar when Force Bottom Navigation Bar is active
        applyBottomNavBarWidth(root);

        // Lift tablet 2-pane DM thread / composer cleanly above the bottom navigation bar
        adjustDmThreadAboveBottomNavBar(root);

        // Extend DM message_list behind the entire Liquid Glass composer pill & clear opaque composer wrappers
        adjustDmComposerBackdrop(root);

        // Place dedicated Liquid Glass Settings icon button in Profile top-right action bar
        if (LiquidGlassConfig.PATCH_SETTINGS_UI_INSTALLED) {
            ensureProfileSettingsButton(root);
        }
    }

    /**
     * Centers and resizes Instagram's bottom tab_bar horizontally using symmetric side margins
     * according to separate Portrait / Landscape width percentages when Force Bottom Navigation Bar is active.
     */
    private void applyBottomNavBarWidth(View root) {
        if (root == null) return;
        try {
            Context ctx = root.getContext();
            int tabBarId = GlassSurface.resolveId(ctx, "tab_bar");
            if (tabBarId == 0) return;

            View tabBar = root.findViewById(tabBarId);
            if (tabBar == null) return;
            ViewGroup.LayoutParams rawLp = tabBar.getLayoutParams();
            if (!(rawLp instanceof ViewGroup.MarginLayoutParams)) return;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) rawLp;

            Object savedObj = tabBar.getTag(TAG_ORIG_SIDE_MARGINS);
            int[] origMargins;
            if (savedObj instanceof int[] && ((int[]) savedObj).length == 2) {
                origMargins = (int[]) savedObj;
            } else {
                origMargins = new int[]{lp.leftMargin, lp.rightMargin};
                tabBar.setTag(TAG_ORIG_SIDE_MARGINS, origMargins);
            }

            if (!LiquidGlassConfig.isForceBottomNavBarActive()) {
                if (lp.leftMargin != origMargins[0] || lp.rightMargin != origMargins[1]) {
                    lp.leftMargin = origMargins[0];
                    lp.rightMargin = origMargins[1];
                    lp.setMarginStart(origMargins[0]);
                    lp.setMarginEnd(origMargins[1]);
                    tabBar.setLayoutParams(lp);
                    tabBar.invalidate();
                }
                return;
            }

            int parentWidth = 0;
            if (tabBar.getParent() instanceof View) {
                parentWidth = ((View) tabBar.getParent()).getWidth();
            }
            if (parentWidth <= 0) {
                parentWidth = root.getWidth();
            }
            if (parentWidth <= 0) {
                parentWidth = ctx.getResources().getDisplayMetrics().widthPixels;
            }
            if (parentWidth <= 0) return;

            boolean isLandscape = (ctx.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE);
            int pct = LiquidGlassConfig.getBottomNavWidthPercent(isLandscape);

            int targetLeft;
            int targetRight;
            if (pct >= 100) {
                targetLeft = origMargins[0];
                targetRight = origMargins[1];
            } else {
                float density = Math.max(1f, ctx.getResources().getDisplayMetrics().density);
                int minUsablePx = Math.min(parentWidth, Math.round(240f * density));
                int desiredPx = Math.round(parentWidth * (pct / 100.0f));
                int clampedPx = Math.max(minUsablePx, Math.min(parentWidth, desiredPx));
                int sideMargin = Math.max(0, (parentWidth - clampedPx) / 2);
                targetLeft = sideMargin;
                targetRight = sideMargin;
            }

            if (lp.leftMargin != targetLeft
                    || lp.rightMargin != targetRight
                    || lp.getMarginStart() != targetLeft
                    || lp.getMarginEnd() != targetRight) {
                lp.leftMargin = targetLeft;
                lp.rightMargin = targetRight;
                lp.setMarginStart(targetLeft);
                lp.setMarginEnd(targetRight);
                tabBar.setLayoutParams(lp);
                tabBar.invalidate();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * On tablets with Force Bottom Navigation Bar active, Instagram keeps the 2-pane DM thread
     * open alongside the bottom tab_bar, causing the bottom tab_bar to overlap the DM message composer.
     * This lifts the DM thread container cleanly above the floating capsule (and resets automatically
     * whenever the soft keyboard opens or the tab_bar is hidden).
     */
    private void adjustDmThreadAboveBottomNavBar(View root) {
        if (root == null) return;
        try {
            if (!LiquidGlassConfig.isForceBottomNavBarActive()) {
                restoreLiftedDmContainer();
                return;
            }

            Context ctx = root.getContext();
            int tabBarId = GlassSurface.resolveId(ctx, "tab_bar");
            if (tabBarId == 0) {
                restoreLiftedDmContainer();
                return;
            }
            View tabBar = root.findViewById(tabBarId);
            if (tabBar == null
                    || !tabBar.isAttachedToWindow()
                    || tabBar.getVisibility() != View.VISIBLE
                    || tabBar.getAlpha() <= 0.05f
                    || tabBar.getHeight() <= 0) {
                restoreLiftedDmContainer();
                return;
            }

            // When the soft keyboard (IME) is open, let the DM composer sit flush above the keyboard
            if (isSoftKeyboardVisible(root)) {
                restoreLiftedDmContainer();
                return;
            }

            // Locate visible DM message composer first; if no DM composer is on screen, nothing to lift
            View composer = findFirstVisibleByIds(root, ctx,
                    "row_thread_composer_textarea_container",
                    "row_thread_composer_controls_container",
                    "row_thread_composer_bottom_container",
                    "row_thread_composer_container");
            if (composer == null) {
                restoreLiftedDmContainer();
                return;
            }

            // Prefer lifting the enclosing DM thread pane container so both message list and composer move together
            View dmContainer = findFirstVisibleByIds(root, ctx,
                    "thread_fragment_container",
                    "direct_thread_content_below_action_bar",
                    "row_thread_composer_container");
            if (dmContainer == null) {
                restoreLiftedDmContainer();
                return;
            }
            ViewGroup.LayoutParams rawLp = dmContainer.getLayoutParams();
            if (!(rawLp instanceof ViewGroup.MarginLayoutParams)) {
                return;
            }
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) rawLp;

            View prev = liftedDmContainerRef.get();
            if (prev != null && prev != dmContainer) {
                restoreDmContainer(prev);
            }
            liftedDmContainerRef = new WeakReference<>(dmContainer);

            int origBottom;
            Object origObj = dmContainer.getTag(TAG_DM_ORIG_BOTTOM_MARGIN);
            if (origObj instanceof Integer) {
                origBottom = (Integer) origObj;
            } else {
                origBottom = lp.bottomMargin;
                dmContainer.setTag(TAG_DM_ORIG_BOTTOM_MARGIN, origBottom);
            }

            int appliedLift = Math.max(0, lp.bottomMargin - origBottom);

            // Compute exact visual top of the floating nav bar capsule
            tabBar.getLocationInWindow(tmpLocA);
            int capsuleTopInset = 0;
            Drawable tabBg = tabBar.getBackground();
            if (tabBg instanceof InsetDrawable) {
                tmpRect.setEmpty();
                if (tabBg.getPadding(tmpRect) && tmpRect.top > 0) {
                    capsuleTopInset = tmpRect.top;
                }
            }
            float density = Math.max(1f, ctx.getResources().getDisplayMetrics().density);
            int gapPx = Math.round(8f * density);
            int targetComposerBottom = tmpLocA[1] + capsuleTopInset - gapPx;

            // Compute un-lifted composer bottom in window coordinates (fixed-point stable, zero jitter)
            composer.getLocationInWindow(tmpLocB);
            int currentComposerBottom = tmpLocB[1] + composer.getHeight();
            int unLiftedComposerBottom = currentComposerBottom + appliedLift;

            int desiredLift = Math.max(0, unLiftedComposerBottom - targetComposerBottom);
            // Sanity cap so an unexpected layout state can never push the DM pane off-screen
            int maxLift = Math.max(tabBar.getHeight() + gapPx, Math.round(140f * density));
            desiredLift = Math.min(desiredLift, maxLift);

            int desiredMargin = origBottom + desiredLift;
            if (Math.abs(lp.bottomMargin - desiredMargin) >= 2 || appliedLift != desiredLift) {
                lp.bottomMargin = desiredMargin;
                dmContainer.setTag(TAG_DM_APPLIED_LIFT, desiredLift);
                dmContainer.setLayoutParams(lp);
            }
        } catch (Throwable ignored) {
        }
    }

    private void restoreLiftedDmContainer() {
        View prev = liftedDmContainerRef.get();
        if (prev != null) {
            restoreDmContainer(prev);
            liftedDmContainerRef = new WeakReference<>(null);
        }
    }

    private static void restoreDmContainer(View container) {
        if (container == null) return;
        try {
            Object origObj = container.getTag(TAG_DM_ORIG_BOTTOM_MARGIN);
            if (!(origObj instanceof Integer)) return;
            int origBottom = (Integer) origObj;
            ViewGroup.LayoutParams rawLp = container.getLayoutParams();
            if (rawLp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) rawLp;
                if (lp.bottomMargin != origBottom) {
                    lp.bottomMargin = origBottom;
                    container.setLayoutParams(lp);
                }
            }
            container.setTag(TAG_DM_APPLIED_LIFT, 0);
        } catch (Throwable ignored) {
        }
    }

    private static View findFirstVisibleByIds(View root, Context ctx, String... names) {
        for (String name : names) {
            int id = GlassSurface.resolveId(ctx, name);
            if (id == 0) continue;
            View v = root.findViewById(id);
            if (v != null
                    && v.isAttachedToWindow()
                    && v.getVisibility() == View.VISIBLE
                    && v.getWidth() > 0
                    && v.getHeight() > 0) {
                return v;
            }
        }
        return null;
    }

    private boolean isSoftKeyboardVisible(View root) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsets insets = root.getRootWindowInsets();
                if (insets != null) {
                    return insets.isVisible(WindowInsets.Type.ime());
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            tmpRect.setEmpty();
            root.getWindowVisibleDisplayFrame(tmpRect);
            int rootH = root.getHeight();
            if (rootH > 0 && tmpRect.bottom > 0) {
                float density = Math.max(1f, root.getContext().getResources().getDisplayMetrics().density);
                return (rootH - tmpRect.bottom) > Math.round(150f * density);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Prevents the lower half of the DM message composer from appearing solid black by:
     * 1. Finding the exact lowest common ancestor (commonParent) of the message list and composer.
     * 2. Releasing any ConstraintLayout bottomToTop / RelativeLayout ABOVE / bottomMargin constraints
     *    along the message list branch so the list extends behind the FULL height of the composer pill.
     * 3. Disabling clipToPadding / clipChildren / vertical fading edge on the message list and
     *    compensating paddingBottom so the newest message still rests cleanly above the composer.
     * 4. Clearing opaque backgrounds & scrim overlays along the entire composer branch up to commonParent.
     */
    private void adjustDmComposerBackdrop(View root) {
        if (root == null) return;
        try {
            Context ctx = root.getContext();
            boolean composerGlassOn = LiquidGlassConfig.isMasterEnabled()
                    && LiquidGlassConfig.getSurfaceConfig(GlassSurface.CHAT_COMPOSER).enabled;

            View composer = findFirstVisibleByIds(root, ctx,
                    "row_thread_composer_textarea_container",
                    "row_thread_composer_controls_container",
                    "row_thread_composer_bottom_container");
            if (composer == null) return;

            View msgList = findFirstVisibleByIds(root, ctx,
                    "message_list",
                    "direct_thread_lazy_column_host",
                    "message_list_refresh_container");
            if (msgList == null) return;

            // Build ancestor chains to find the exact lowest common ancestor of msgList and composer
            List<View> listAncestors = new ArrayList<>(12);
            View cursor = msgList;
            while (cursor != null) {
                listAncestors.add(cursor);
                if (cursor == root) break;
                android.view.ViewParent parent = cursor.getParent();
                cursor = (parent instanceof View) ? (View) parent : null;
            }

            List<View> composerChain = new ArrayList<>(12);
            ViewGroup commonParent = null;
            int listCommonIdx = -1;
            cursor = composer;
            while (cursor != null) {
                composerChain.add(cursor);
                if (cursor instanceof ViewGroup) {
                    int idx = listAncestors.indexOf(cursor);
                    if (idx > 0) {
                        commonParent = (ViewGroup) cursor;
                        listCommonIdx = idx;
                        break;
                    }
                }
                if (cursor == root) break;
                android.view.ViewParent parent = cursor.getParent();
                cursor = (parent instanceof View) ? (View) parent : null;
            }
            if (commonParent == null || listCommonIdx <= 0 || composerChain.size() < 2) {
                return;
            }

            List<View> listChain = listAncestors.subList(0, listCommonIdx); // [msgList .. listBranchRoot]
            View listBranchRoot = listChain.get(listChain.size() - 1);
            View composerBranchRoot = composerChain.get(composerChain.size() - 2);

            // 1. Clear or restore opaque backgrounds & scrims on every wrapper strictly between composer and commonParent
            for (int i = 1; i < composerChain.size() - 1; i++) {
                View wrapper = composerChain.get(i);
                View nextDown = composerChain.get(i - 1);
                if (!(wrapper instanceof ViewGroup)) continue;
                ViewGroup vg = (ViewGroup) wrapper;
                if (composerGlassOn) {
                    vg.setClipChildren(false);
                    vg.setClipToPadding(false);
                    Drawable bg = vg.getBackground();
                    if (bg != null && !(bg instanceof LiquidGlassBackdropDrawable)) {
                        if (vg.getTag(TAG_DM_WRAPPER_ORIG_BG) == null) {
                            vg.setTag(TAG_DM_WRAPPER_ORIG_BG, bg);
                        }
                        vg.setBackgroundColor(Color.TRANSPARENT);
                    }
                    // Hide non-interactive background/scrim siblings drawn BEFORE nextDown
                    int count = vg.getChildCount();
                    for (int c = 0; c < count; c++) {
                        View sibling = vg.getChildAt(c);
                        if (sibling == nextDown) break;
                        hideIfScrimOverlay(sibling, composer);
                    }
                } else {
                    restoreWrapperAndScrims(vg);
                }
            }

            // Also hide any pure non-interactive scrim sibling in commonParent drawn between listBranchRoot and composerBranchRoot
            int listIdxInParent = commonParent.indexOfChild(listBranchRoot);
            int compIdxInParent = commonParent.indexOfChild(composerBranchRoot);
            if (listIdxInParent >= 0 && compIdxInParent > listIdxInParent + 1) {
                for (int c = listIdxInParent + 1; c < compIdxInParent; c++) {
                    View between = commonParent.getChildAt(c);
                    if (composerGlassOn) {
                        hideIfScrimOverlay(between, composer);
                    } else {
                        restoreScrimAlpha(between);
                    }
                }
            }

            // 2. Disable clipping along the message list branch & commonParent
            if (composerGlassOn) {
                commonParent.setClipChildren(false);
                commonParent.setClipToPadding(false);
                for (int i = 0; i < listChain.size(); i++) {
                    View v = listChain.get(i);
                    if (v instanceof ViewGroup) {
                        ViewGroup vg = (ViewGroup) v;
                        if (vg.getTag(TAG_DM_LIST_ORIG_CLIP_TO_PADDING) == null) {
                            vg.setTag(TAG_DM_LIST_ORIG_CLIP_TO_PADDING, vg.getClipToPadding());
                        }
                        if (vg.getClipToPadding()) {
                            vg.setClipToPadding(false);
                        }
                        vg.setClipChildren(false);
                    }
                }
                msgList.setVerticalFadingEdgeEnabled(false);
            } else {
                for (int i = 0; i < listChain.size(); i++) {
                    View v = listChain.get(i);
                    if (v instanceof ViewGroup) {
                        ViewGroup vg = (ViewGroup) v;
                        Object savedClip = vg.getTag(TAG_DM_LIST_ORIG_CLIP_TO_PADDING);
                        if (savedClip instanceof Boolean) {
                            vg.setClipToPadding((Boolean) savedClip);
                            vg.setTag(TAG_DM_LIST_ORIG_CLIP_TO_PADDING, null);
                        }
                    }
                    restoreListLayoutConstraints(v);
                }
                Object origPadObj = msgList.getTag(TAG_DM_LIST_ORIG_PADDING_BOTTOM);
                if (origPadObj instanceof Integer) {
                    int origPad = (Integer) origPadObj;
                    if (msgList.getPaddingBottom() != origPad) {
                        msgList.setPadding(
                                msgList.getPaddingLeft(),
                                msgList.getPaddingTop(),
                                msgList.getPaddingRight(),
                                origPad
                        );
                    }
                }
                return;
            }

            // 3. Extend any view along listChain whose bottom stops above composerBottom + 8dp
            float density = Math.max(1f, ctx.getResources().getDisplayMetrics().density);
            int extraBlurBuffer = Math.round(8f * density);
            composer.getLocationInWindow(tmpLocA);
            int composerTop = tmpLocA[1];
            int composerBottom = composerTop + composer.getHeight();
            int desiredListBottom = composerBottom + extraBlurBuffer;

            boolean extendedAny = false;
            for (int i = listChain.size() - 1; i >= 0; i--) {
                View v = listChain.get(i);
                if (extendViewBottomToReach(v, desiredListBottom, composer.getHeight(), density)) {
                    extendedAny = true;
                }
            }

            // 4. Compensate RecyclerView paddingBottom so newest messages still rest cleanly above composerTop
            int msgListId = GlassSurface.resolveId(ctx, "message_list");
            if (msgList.getId() == msgListId) {
                int origPadBottom;
                Object origPadObj = msgList.getTag(TAG_DM_LIST_ORIG_PADDING_BOTTOM);
                if (origPadObj instanceof Integer) {
                    origPadBottom = (Integer) origPadObj;
                } else {
                    origPadBottom = msgList.getPaddingBottom();
                    msgList.setTag(TAG_DM_LIST_ORIG_PADDING_BOTTOM, origPadBottom);
                }

                msgList.getLocationInWindow(tmpLocB);
                int msgListBottom = tmpLocB[1] + msgList.getHeight();
                if (msgListBottom > composerTop) {
                    int desiredPadBottom = Math.max(
                            origPadBottom,
                            (msgListBottom - composerTop) + Math.round(8f * density)
                    );
                    int maxPad = origPadBottom + composer.getHeight() + Math.round(48f * density);
                    desiredPadBottom = Math.min(desiredPadBottom, maxPad);
                    if (Math.abs(msgList.getPaddingBottom() - desiredPadBottom) >= 2) {
                        msgList.setPadding(
                                msgList.getPaddingLeft(),
                                msgList.getPaddingTop(),
                                msgList.getPaddingRight(),
                                desiredPadBottom
                        );
                    }
                }
            }

            if (extendedAny) {
                composer.invalidate();
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean extendViewBottomToReach(View v, int desiredBottom, int composerHeight, float density) {
        if (v == null || !v.isAttachedToWindow() || v.getHeight() <= 0) return false;
        ViewGroup.LayoutParams rawLp = v.getLayoutParams();
        if (!(rawLp instanceof ViewGroup.MarginLayoutParams)) return false;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) rawLp;

        v.getLocationInWindow(tmpLocB);
        int vTop = tmpLocB[1];
        int currentBottom = vTop + v.getHeight();

        // Case A: Parent is ConstraintLayout (LayoutParams class & fields may be R8-obfuscated, e.g. LX/01sH).
        // Detect parent class name ("ConstraintLayout" is preserved for XML inflation) and dynamically clear
        // any int constraint field referencing a sibling/barrier at or below v's lower half, then size height directly.
        android.view.ViewParent parent = v.getParent();
        if (parent instanceof ViewGroup && parent.getClass().getName().contains("ConstraintLayout")) {
            ViewGroup clParent = (ViewGroup) parent;
            int parentBottom = vTop + clParent.getHeight() - v.getTop();
            int clampedDesiredBottom = Math.min(desiredBottom, parentBottom);
            int targetHeight = Math.max(Math.round(64f * density), clampedDesiredBottom - vTop);

            Object existingSaved = v.getTag(TAG_DM_LIST_ORIG_CONSTRAINT);
            if (existingSaved instanceof SavedConstraintState) {
                // Already released from bottom sibling/barrier constraint: keep height synced with rotation/IME
                if (Math.abs(lp.height - targetHeight) >= 2) {
                    lp.height = targetHeight;
                    lp.bottomMargin = 0;
                    v.setLayoutParams(rawLp);
                    return true;
                }
                return false;
            }

            if (currentBottom >= clampedDesiredBottom - 2) {
                return false;
            }

            // Collect IDs of siblings located in the lower half / below v (e.g. composer container, barrier, guideline)
            List<Integer> lowerSiblingIds = new ArrayList<>(6);
            int childCount = clParent.getChildCount();
            int midY = vTop + v.getHeight() / 2;
            for (int c = 0; c < childCount; c++) {
                View sib = clParent.getChildAt(c);
                if (sib == null || sib == v) continue;
                int sibId = sib.getId();
                if (sibId == View.NO_ID || sibId <= 0) continue;
                sib.getLocationInWindow(tmpLocA);
                int sibTop = tmpLocA[1];
                int sibBottom = sibTop + sib.getHeight();
                // Barriers/guidelines can have height 0 and sit right at v's bottom edge
                if (sibTop >= midY || sibBottom >= currentBottom - 8) {
                    lowerSiblingIds.add(sibId);
                }
            }

            try {
                List<Field> clearedFields = new ArrayList<>(2);
                List<Integer> clearedOrigVals = new ArrayList<>(2);
                for (Field f : rawLp.getClass().getDeclaredFields()) {
                    if (f.getType() != int.class) continue;
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    int val = f.getInt(rawLp);
                    if (val > 0 && lowerSiblingIds.contains(val)) {
                        clearedFields.add(f);
                        clearedOrigVals.add(val);
                    }
                }
                if (!clearedFields.isEmpty()) {
                    SavedConstraintState state = new SavedConstraintState(
                            clearedFields, clearedOrigVals, lp.height, lp.bottomMargin);
                    v.setTag(TAG_DM_LIST_ORIG_CONSTRAINT, state);
                    for (int i = 0; i < clearedFields.size(); i++) {
                        clearedFields.get(i).setInt(rawLp, -1); // ConstraintSet.UNSET
                    }
                    lp.height = targetHeight;
                    lp.bottomMargin = 0;
                    v.setLayoutParams(rawLp);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }

        if (currentBottom >= desiredBottom - 2) {
            return false;
        }

        // Case B: RelativeLayout — remove ABOVE rule & align to parent bottom
        if (rawLp instanceof RelativeLayout.LayoutParams) {
            RelativeLayout.LayoutParams rlp = (RelativeLayout.LayoutParams) rawLp;
            int aboveId = rlp.getRule(RelativeLayout.ABOVE);
            if (aboveId != 0) {
                if (v.getTag(TAG_DM_LIST_ORIG_REL_ABOVE) == null) {
                    v.setTag(TAG_DM_LIST_ORIG_REL_ABOVE, new int[]{aboveId, rlp.bottomMargin});
                }
                rlp.removeRule(RelativeLayout.ABOVE);
                rlp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
                rlp.bottomMargin = 0;
                v.setLayoutParams(rlp);
                return true;
            }
        }

        // Case C: FrameLayout / LinearLayout / generic MarginLayoutParams — reduce bottomMargin
        int origBottomMargin;
        Object origMarginObj = v.getTag(TAG_DM_LIST_ORIG_BOTTOM_MARGIN);
        if (origMarginObj instanceof Integer) {
            origBottomMargin = (Integer) origMarginObj;
        } else {
            origBottomMargin = lp.bottomMargin;
            v.setTag(TAG_DM_LIST_ORIG_BOTTOM_MARGIN, origBottomMargin);
        }

        int currentExtend = Math.max(0, origBottomMargin - lp.bottomMargin);
        int unExtendedBottom = currentBottom - currentExtend;
        int desiredExtend = Math.max(0, desiredBottom - unExtendedBottom);
        int maxExtend = composerHeight + Math.round(40f * density);
        desiredExtend = Math.min(desiredExtend, maxExtend);
        int targetMargin = origBottomMargin - desiredExtend;

        if (Math.abs(lp.bottomMargin - targetMargin) >= 2) {
            lp.bottomMargin = targetMargin;
            v.setLayoutParams(lp);
            return true;
        }
        return false;
    }

    private static final class SavedConstraintState {
        final List<Field> fields;
        final List<Integer> origValues;
        final int origHeight;
        final int origBottomMargin;

        SavedConstraintState(List<Field> fields, List<Integer> origValues, int origHeight, int origBottomMargin) {
            this.fields = fields;
            this.origValues = origValues;
            this.origHeight = origHeight;
            this.origBottomMargin = origBottomMargin;
        }
    }

    private static void restoreListLayoutConstraints(View v) {
        if (v == null) return;
        try {
            ViewGroup.LayoutParams rawLp = v.getLayoutParams();
            if (!(rawLp instanceof ViewGroup.MarginLayoutParams)) return;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) rawLp;

            Object savedConstraint = v.getTag(TAG_DM_LIST_ORIG_CONSTRAINT);
            if (savedConstraint instanceof SavedConstraintState) {
                SavedConstraintState state = (SavedConstraintState) savedConstraint;
                for (int i = 0; i < state.fields.size(); i++) {
                    state.fields.get(i).setInt(rawLp, state.origValues.get(i));
                }
                lp.height = state.origHeight;
                lp.bottomMargin = state.origBottomMargin;
                v.setTag(TAG_DM_LIST_ORIG_CONSTRAINT, null);
                v.setLayoutParams(rawLp);
                return;
            }

            Object savedRel = v.getTag(TAG_DM_LIST_ORIG_REL_ABOVE);
            if (savedRel instanceof int[] && ((int[]) savedRel).length == 2
                    && rawLp instanceof RelativeLayout.LayoutParams) {
                int[] arr = (int[]) savedRel;
                RelativeLayout.LayoutParams rlp = (RelativeLayout.LayoutParams) rawLp;
                rlp.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
                rlp.addRule(RelativeLayout.ABOVE, arr[0]);
                rlp.bottomMargin = arr[1];
                v.setTag(TAG_DM_LIST_ORIG_REL_ABOVE, null);
                v.setLayoutParams(rlp);
                return;
            }

            Object origMarginObj = v.getTag(TAG_DM_LIST_ORIG_BOTTOM_MARGIN);
            if (origMarginObj instanceof Integer) {
                int origMargin = (Integer) origMarginObj;
                if (lp.bottomMargin != origMargin) {
                    lp.bottomMargin = origMargin;
                    v.setLayoutParams(lp);
                }
                v.setTag(TAG_DM_LIST_ORIG_BOTTOM_MARGIN, null);
            }
        } catch (Throwable ignored) {
        }
    }

    private void hideIfScrimOverlay(View candidate, View composer) {
        if (candidate == null || candidate == composer || candidate.getVisibility() != View.VISIBLE) return;
        if (candidate.isClickable() || candidate instanceof android.widget.TextView) return;
        // Confirm it actually overlaps the composer vertically and spans wide like a scrim
        composer.getLocationInWindow(tmpLocA);
        candidate.getLocationInWindow(tmpLocB);
        int compTop = tmpLocA[1];
        int compBottom = compTop + composer.getHeight();
        int candTop = tmpLocB[1];
        int candBottom = candTop + candidate.getHeight();
        if (candBottom <= compTop || candTop >= compBottom) return;
        if (candidate.getWidth() < composer.getWidth() * 0.5f) return;

        if (candidate instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) candidate;
            // For non-empty ViewGroups, never hide children — only clear opaque solid backgrounds
            if (vg.getChildCount() > 0) {
                Drawable bg = vg.getBackground();
                if (bg != null && !(bg instanceof LiquidGlassBackdropDrawable)) {
                    if (vg.getTag(TAG_DM_WRAPPER_ORIG_BG) == null) {
                        vg.setTag(TAG_DM_WRAPPER_ORIG_BG, bg);
                    }
                    vg.setBackgroundColor(Color.TRANSPARENT);
                }
                return;
            }
        }
        if (candidate.getBackground() == null && !(candidate instanceof android.widget.ImageView)) return;

        if (candidate.getAlpha() > 0.01f) {
            if (candidate.getTag(TAG_DM_SCRIM_ORIG_ALPHA) == null) {
                candidate.setTag(TAG_DM_SCRIM_ORIG_ALPHA, candidate.getAlpha());
            }
            candidate.setAlpha(0f);
        }
    }

    private static void restoreScrimAlpha(View v) {
        if (v == null) return;
        Object savedAlpha = v.getTag(TAG_DM_SCRIM_ORIG_ALPHA);
        if (savedAlpha instanceof Float) {
            v.setAlpha((Float) savedAlpha);
            v.setTag(TAG_DM_SCRIM_ORIG_ALPHA, null);
        }
    }

    private static void restoreWrapperAndScrims(ViewGroup vg) {
        Object savedBg = vg.getTag(TAG_DM_WRAPPER_ORIG_BG);
        if (savedBg instanceof Drawable) {
            vg.setBackground((Drawable) savedBg);
            vg.setTag(TAG_DM_WRAPPER_ORIG_BG, null);
        }
        int count = vg.getChildCount();
        for (int i = 0; i < count; i++) {
            restoreScrimAlpha(vg.getChildAt(i));
        }
    }

    private void bindView(View target, GlassSurface surface) {
        if (target == null) return;
        try {
            if (surface == GlassSurface.NAV_BAR && target instanceof ViewGroup) {
                ViewGroup tabBar = (ViewGroup) target;
                // Prefer a visible tab_bar over a hidden ls_nav_bar
                if (tabBar.getVisibility() == View.VISIBLE || currentTabBarRef.get() == null) {
                    currentTabBarRef = new WeakReference<>(tabBar);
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

            Object existingGlassObj = target.getTag(TAG_GLASS_DRAWABLE);
            if (shouldGlass) {
                if (!(target.getBackground() instanceof LiquidGlassBackdropDrawable)) {
                    Drawable orig = target.getBackground();
                    if (target.getTag(TAG_ORIGINAL_BG) == null) {
                        target.setTag(TAG_ORIGINAL_BG, orig != null ? orig : Boolean.FALSE);
                    }
                    LiquidGlassBackdropDrawable glassDrawable = (existingGlassObj instanceof LiquidGlassBackdropDrawable)
                            ? (LiquidGlassBackdropDrawable) existingGlassObj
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
        } catch (Throwable ignored) {
        }
    }

    /**
     * Injects a clean Liquid Glass icon button into Instagram's ProfileActionBar right button container
     * (id/right_action_bar_buttons). Safe against removeAllViews() rebuilds and 100% compatible with Piko.
     */
    private void ensureProfileSettingsButton(View root) {
        Context ctx = root.getContext();
        int rightButtonsId = GlassSurface.resolveId(ctx, "right_action_bar_buttons");
        if (rightButtonsId == 0) {
            return;
        }

        List<ViewGroup> containers = new ArrayList<>(2);
        collectViewGroupsById(root, rightButtonsId, containers, 0);

        // Fallback if a future build nests action_bar_right_side_buttons inside profile_action_bar
        if (containers.isEmpty()) {
            int profileBarId = GlassSurface.resolveId(ctx, "profile_action_bar");
            int fallbackRightId = GlassSurface.resolveId(ctx, "action_bar_right_side_buttons");
            if (profileBarId != 0 && fallbackRightId != 0) {
                View profileBar = root.findViewById(profileBarId);
                if (profileBar != null) {
                    collectViewGroupsById(profileBar, fallbackRightId, containers, 0);
                }
            }
        }

        for (ViewGroup container : containers) {
            if (container == null || container.getVisibility() != View.VISIBLE || container.getChildCount() == 0) {
                continue;
            }
            boolean alreadyPresent = false;
            for (int i = 0; i < container.getChildCount(); i++) {
                View child = container.getChildAt(i);
                if (child != null && Boolean.TRUE.equals(child.getTag(TAG_SETTINGS_BUTTON))) {
                    alreadyPresent = true;
                    break;
                }
            }
            if (alreadyPresent) {
                continue;
            }

            float density = ctx.getResources().getDisplayMetrics().density;
            int sizePx = Math.round(44f * density);
            LiquidGlassIconButton btn = new LiquidGlassIconButton(ctx);
            btn.setTag(TAG_SETTINGS_BUTTON, Boolean.TRUE);
            btn.setContentDescription("Liquid Glass Settings");
            btn.setClickable(true);
            btn.setFocusable(true);
            btn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        Activity act = activityRef.get();
                        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
                            LiquidGlassSettingsDialog.show(act);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sizePx, sizePx);
            lp.gravity = Gravity.CENTER_VERTICAL;
            try {
                container.addView(btn, 0, lp);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void collectViewGroupsById(View node, int targetId, List<ViewGroup> out, int depth) {
        if (node == null || depth > 28) return;
        if (node.getId() == targetId && node instanceof ViewGroup) {
            out.add((ViewGroup) node);
            return;
        }
        if (node instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) node;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                collectViewGroupsById(vg.getChildAt(i), targetId, out, depth + 1);
            }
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

    public void refreshAllBoundViews() {
        try {
            Activity act = activityRef.get();
            if (act == null || act.isFinishing() || act.isDestroyed()) return;
            View decor = act.getWindow() != null ? act.getWindow().getDecorView() : null;
            if (decor != null) {
                scanAndBind(decor);
            }
            invalidateVisibleGlassViews();
        } catch (Throwable ignored) {
        }
    }

    private void invalidateVisibleGlassViews() {
        try {
            if (boundViews.isEmpty()) return;
            List<View> snapshot = new ArrayList<>(boundViews.keySet());
            int n = snapshot.size();
            for (int i = 0; i < n; i++) {
                View v = snapshot.get(i);
                if (v == null || !v.isAttachedToWindow()) {
                    continue;
                }
                if (v.getVisibility() == View.VISIBLE && v.getWidth() > 0 && v.getHeight() > 0) {
                    v.invalidate();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Clean, native-matching vector-drawn Liquid Glass droplet icon button for the Profile top-right action bar.
     * Adapts automatically to Light / Dark mode and requires zero XML drawable resources.
     */
    private static final class LiquidGlassIconButton extends View {
        private final float density;
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sparklePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path dropPath = new Path();
        private final RectF highlightArc = new RectF();

        LiquidGlassIconButton(Context context) {
            super(context);
            this.density = context.getResources().getDisplayMetrics().density;
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(1.9f * density);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);

            sparklePaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            setAlpha(isPressed() ? 0.55f : 1.0f);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            boolean isDark = (getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            int iconColor = isDark ? 0xFFF5F5F5 : 0xFF121212;
            strokePaint.setColor(iconColor);
            sparklePaint.setColor(iconColor);

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = 7.4f * density; // Matches Instagram's ~22dp action bar icon visual weight
            float tipY = cy - 10.6f * density;
            float baseCy = cy + 2.4f * density;

            // Teardrop / Liquid Glass droplet silhouette
            dropPath.reset();
            dropPath.moveTo(cx, tipY);
            dropPath.cubicTo(
                    cx + r * 0.62f, tipY + r * 0.78f,
                    cx + r, baseCy - r * 0.45f,
                    cx + r, baseCy
            );
            dropPath.arcTo(
                    cx - r, baseCy - r,
                    cx + r, baseCy + r,
                    0f, 180f, false
            );
            dropPath.cubicTo(
                    cx - r, baseCy - r * 0.45f,
                    cx - r * 0.62f, tipY + r * 0.78f,
                    cx, tipY
            );
            dropPath.close();
            canvas.drawPath(dropPath, strokePaint);

            // Inner specular highlight arc (glass sheen inside the droplet)
            float innerR = r * 0.58f;
            highlightArc.set(cx - innerR, baseCy - innerR, cx + innerR, baseCy + innerR);
            strokePaint.setStrokeWidth(1.5f * density);
            canvas.drawArc(highlightArc, 125f, 52f, false, strokePaint);
            strokePaint.setStrokeWidth(1.9f * density);

            // Small top-right sparkle dot
            canvas.drawCircle(cx + r * 1.12f, tipY + 2.8f * density, 1.35f * density, sparklePaint);
        }
    }
}
