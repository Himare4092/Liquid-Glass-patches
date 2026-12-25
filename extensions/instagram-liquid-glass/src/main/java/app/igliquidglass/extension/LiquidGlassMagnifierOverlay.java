package app.igliquidglass.extension;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;

/**
 * iOS 26-style touch & slide Magnifier Glass Lens overlay for Instagram's bottom navigation bar.
 *
 * Geometry follows the verified Liquid Glass proportions:
 * - lensWidth  = tabSlotWidth * 1.24f * sizeScale
 * - lensHeight = barHeight    * 1.34f * sizeScale
 * - edgeOverhang = lensWidth / 12.0f
 * - smooth lift/expand interpolation during touch & slide, never intercepting or blocking tab taps.
 */
public final class LiquidGlassMagnifierOverlay extends View {

    private final WeakReference<ViewGroup> tabBarRef;
    private final float density;
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF lensRect = new RectF();
    private final Path clipPath = new Path();
    private final int[] barLoc = new int[2];
    private final int[] selfLoc = new int[2];
    private final int[] rootLoc = new int[2];

    private RenderNode lensNode;
    private RuntimeShader lensShader;

    private boolean active = false;
    private float targetCenterX = 0f;
    private float currentCenterX = 0f;
    private float liftProgress = 0f; // 0.0 (hidden) .. 1.0 (fully expanded)
    private long lastFrameMs = 0L;

    public LiquidGlassMagnifierOverlay(Context context, ViewGroup tabBar) {
        super(context);
        this.tabBarRef = new WeakReference<>(tabBar);
        this.density = context.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setElevation(24f * density);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(1.3f * density);

        if (Build.VERSION.SDK_INT >= 33 && LiquidGlassShaderEngine.isAgslAvailable()) {
            lensShader = LiquidGlassShaderEngine.createMagnifierShader();
        }
    }

    public static LiquidGlassMagnifierOverlay attachToTabBar(ViewGroup tabBar) {
        if (tabBar == null || !(tabBar.getParent() instanceof ViewGroup)) {
            return null;
        }
        ViewGroup parent = (ViewGroup) tabBar.getParent();
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child instanceof LiquidGlassMagnifierOverlay) {
                return (LiquidGlassMagnifierOverlay) child;
            }
        }
        LiquidGlassMagnifierOverlay overlay = new LiquidGlassMagnifierOverlay(tabBar.getContext(), tabBar);
        ViewGroup.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        try {
            parent.addView(overlay, lp);
        } catch (Throwable t) {
            return null;
        }
        return overlay;
    }

    public void onTabBarTouchEvent(MotionEvent event) {
        if (!LiquidGlassConfig.isMagnifierLensEnabled()) {
            if (active || liftProgress > 0.001f) {
                active = false;
                liftProgress = 0f;
                invalidate();
            }
            return;
        }
        ViewGroup bar = tabBarRef.get();
        if (bar == null || bar.getWidth() <= 0 || bar.getHeight() <= 0) {
            return;
        }

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            float rawX = event.getRawX();
            targetCenterX = rawX;
            currentCenterX = rawX;
            active = true;
            lastFrameMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        } else if (action == MotionEvent.ACTION_MOVE) {
            targetCenterX = event.getRawX();
            active = true;
            postInvalidateOnAnimation();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            active = false;
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (LiquidGlassBackdropDrawable.isCapturing()) {
            return;
        }
        if (!LiquidGlassConfig.isMagnifierLensEnabled()) {
            return;
        }
        ViewGroup bar = tabBarRef.get();
        if (bar == null || bar.getVisibility() != View.VISIBLE || bar.getWidth() <= 0 || bar.getHeight() <= 0) {
            return;
        }

        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000.0f));
        lastFrameMs = now;

        float targetLift = active ? 1.0f : 0.0f;
        float speed = active ? 18.0f : 14.0f;
        liftProgress += (targetLift - liftProgress) * Math.min(1.0f, dt * speed);
        if (Math.abs(targetLift - liftProgress) < 0.004f) {
            liftProgress = targetLift;
        }
        currentCenterX += (targetCenterX - currentCenterX) * Math.min(1.0f, dt * 24.0f);

        if (liftProgress <= 0.005f) {
            return;
        }

        bar.getLocationInWindow(barLoc);
        this.getLocationInWindow(selfLoc);

        int tabCount = Math.max(4, countVisibleTabs(bar));
        float sizeScale = LiquidGlassConfig.getLensSizePercent() / 100.0f;
        float barW = bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight();
        float barH = bar.getHeight() - bar.getPaddingTop() - bar.getPaddingBottom();
        if (barW <= 10f || barH <= 10f) {
            return;
        }

        float tabSlot = barW / (float) tabCount;
        float fullW = tabSlot * 1.24f * sizeScale;
        float fullH = barH * 1.34f * sizeScale;
        float edgeOverhang = fullW / 12.0f;

        // Smooth scale interpolation from 0.72 -> 1.0
        float scale = 0.72f + 0.28f * liftProgress;
        float lensW = fullW * scale;
        float lensH = fullH * scale;

        float barLeftLocal = (barLoc[0] - selfLoc[0]) + bar.getPaddingLeft();
        float barRightLocal = barLeftLocal + barW;
        float barCenterYLocal = (barLoc[1] - selfLoc[1]) + bar.getPaddingTop() + barH * 0.5f;

        float minCx = barLeftLocal + lensW * 0.5f - edgeOverhang;
        float maxCx = barRightLocal - lensW * 0.5f + edgeOverhang;
        float localCx = Math.max(minCx, Math.min(maxCx, currentCenterX - selfLoc[0]));
        float liftOffsetY = -4.0f * density * liftProgress;
        float localCy = barCenterYLocal + liftOffsetY;

        lensRect.set(
                localCx - lensW * 0.5f,
                localCy - lensH * 0.5f,
                localCx + lensW * 0.5f,
                localCy + lensH * 0.5f
        );
        float radius = lensH * 0.5f;

        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean isDark = (uiMode == Configuration.UI_MODE_NIGHT_YES);

        // Soft floating shadow under the magnifier lens
        shadowPaint.setColor(Color.argb(Math.round((isDark ? 72 : 44) * liftProgress), 0, 0, 0));
        RectF shadowR = new RectF(
                lensRect.left - 2f * density,
                lensRect.top + 3f * density,
                lensRect.right + 2f * density,
                lensRect.bottom + 5f * density
        );
        canvas.drawRoundRect(shadowR, radius, radius, shadowPaint);

        boolean drewHardware = false;
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated()) {
            drewHardware = drawHardwareLens(canvas, bar, lensRect, radius, isDark);
        }
        if (!drewHardware) {
            drawFallbackLens(canvas, lensRect, radius, isDark);
        }

        if (active || liftProgress > 0.005f) {
            postInvalidateOnAnimation();
        }
    }

    private boolean drawHardwareLens(Canvas canvas, ViewGroup bar, RectF rect, float radius, boolean isDark) {
        if (Build.VERSION.SDK_INT < 31) return false;
        View root = LiquidGlassBackdropDrawable.findCaptureRoot(bar);
        if (root == null) return false;

        int w = Math.max(2, Math.round(rect.width()));
        int h = Math.max(2, Math.round(rect.height()));
        float blurDp = LiquidGlassConfig.getLensBlurDp();
        float alphaFrac = (LiquidGlassConfig.getLensAlphaPercent() / 100.0f) * liftProgress;
        int marginPx = Math.round(Math.min(Math.max(blurDp * density, 26f * density) + 8f * density, 44f * density));
        int nodeW = w + marginPx * 2;
        int nodeH = h + marginPx * 2;

        if (lensNode == null) {
            lensNode = new RenderNode("iglg_magnifier_lens");
        }

        root.getLocationInWindow(rootLoc);
        float relX = (selfLoc[0] - rootLoc[0]) + rect.left;
        float relY = (selfLoc[1] - rootLoc[1]) + rect.top;

        lensNode.setPosition(0, 0, nodeW, nodeH);
        boolean ok = false;
        try {
            Canvas rc = lensNode.beginRecording(nodeW, nodeH);
            try {
                rc.drawColor(isDark ? 0xFF0E1014 : 0xFFF4F6FA);
                rc.translate(marginPx - relX, marginPx - relY);
                rc.clipRect(relX - marginPx, relY - marginPx, relX + w + marginPx, relY + h + marginPx);
                // Capture the bar + its background so the magnifier actually magnifies the icons under the finger!
                LiquidGlassBackdropDrawable.captureBehindTarget(root, this, rc);
                ok = true;
            } finally {
                lensNode.endRecording();
            }
        } catch (Throwable t) {
            ok = false;
        }
        if (!ok) return false;

        RenderEffect effect = LiquidGlassShaderEngine.buildMagnifierRenderEffect(
                lensShader, w, h, marginPx, radius, blurDp, alphaFrac, density, isDark
        );
        lensNode.setRenderEffect(effect);
        lensNode.setAlpha(liftProgress);

        int save = canvas.save();
        try {
            clipPath.reset();
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.clipPath(clipPath);
            canvas.translate(rect.left - marginPx, rect.top - marginPx);
            canvas.drawRenderNode(lensNode);
        } finally {
            canvas.restoreToCount(save);
        }

        if (Build.VERSION.SDK_INT < 33 || lensShader == null) {
            drawFallbackLens(canvas, rect, radius, isDark);
        }
        return true;
    }

    private void drawFallbackLens(Canvas canvas, RectF rect, float radius, boolean isDark) {
        float alphaFrac = (LiquidGlassConfig.getLensAlphaPercent() / 100.0f) * liftProgress;
        int a = Math.max(0, Math.min(200, Math.round((alphaFrac + 0.14f) * 255f)));
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(isDark ? Color.argb(a, 34, 38, 48) : Color.argb(a, 250, 252, 255));
        canvas.drawRoundRect(rect, radius, radius, fillPaint);

        int topA = Math.round((isDark ? 150 : 220) * liftProgress);
        int botA = Math.round((isDark ? 70 : 120) * liftProgress);
        rimPaint.setShader(new LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                Color.argb(topA, 255, 255, 255),
                Color.argb(botA, 210, 230, 255),
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(rect, radius, radius, rimPaint);
        rimPaint.setShader(null);
    }

    private static int countVisibleTabs(ViewGroup bar) {
        int count = 0;
        for (int i = 0; i < bar.getChildCount(); i++) {
            View c = bar.getChildAt(i);
            if (c != null && c.getVisibility() == View.VISIBLE) {
                count++;
            }
        }
        return count;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (Build.VERSION.SDK_INT >= 29 && lensNode != null) {
            try {
                lensNode.discardDisplayList();
            } catch (Throwable ignored) {
            }
            lensNode = null;
        }
        lensShader = null;
    }
}
