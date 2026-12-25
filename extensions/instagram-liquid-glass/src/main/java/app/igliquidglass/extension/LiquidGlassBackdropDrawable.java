package app.igliquidglass.extension;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * Hardware-accelerated real-time backdrop Liquid Glass Drawable.
 *
 * Captures ONLY the views strictly behind the host view (zero self-ghosting, zero infinite recursion)
 * into a GPU RenderNode, applies chained Blur + AGSL Liquid Glass RenderEffect on API 33+,
 * Blur + specular/Fresnel overlay on API 31-32, and translucent glossy glass fallback on API 28-30.
 */
public final class LiquidGlassBackdropDrawable extends Drawable {

    private static final ThreadLocal<Boolean> CAPTURING = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private final GlassSurface surface;
    private final WeakReference<View> hostViewRef;
    private final float density;

    private final Paint fallbackFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF rectF = new RectF();
    private final float[] radii8 = new float[8];
    private final int[] hostLoc = new int[2];
    private final int[] rootLoc = new int[2];

    private static final int MAX_BACKDROP_NODE_DIM = 1024;

    private RenderNode backdropNode;
    private RenderEffect cachedEffect;
    private int cachedEffectGen = -1;
    private int cachedEffectW = -1;
    private int cachedEffectH = -1;
    private int cachedEffectMargin = -1;
    private boolean cachedEffectDark = false;
    private boolean hasCachedEffect = false;

    private int lastConfigGen = -1;
    private long lastCaptureMs = 0L;
    private boolean forceDarkOverride = false;
    private boolean hasDarkOverride = false;
    private boolean drawDropShadow = false;

    public LiquidGlassBackdropDrawable(View hostView, GlassSurface surface) {
        this.hostViewRef = new WeakReference<>(hostView);
        this.surface = surface;
        this.density = hostView.getResources().getDisplayMetrics().density;
        this.drawDropShadow = (surface == GlassSurface.NAV_BAR || surface == GlassSurface.FLOATING_PILLS);

        fallbackRimPaint.setStyle(Paint.Style.STROKE);
        fallbackRimPaint.setStrokeWidth(Math.max(1.0f, 1.1f * density));
    }

    public static boolean isCapturing() {
        return Boolean.TRUE.equals(CAPTURING.get());
    }

    public GlassSurface getSurface() {
        return surface;
    }

    public void setDarkOverride(boolean isDark) {
        this.forceDarkOverride = isDark;
        this.hasDarkOverride = true;
    }

    public void clearDarkOverride() {
        this.hasDarkOverride = false;
    }

    public void setDrawDropShadow(boolean enable) {
        this.drawDropShadow = enable;
    }

    public void release() {
        if (Build.VERSION.SDK_INT >= 29 && backdropNode != null) {
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    backdropNode.setRenderEffect(null);
                }
                backdropNode.discardDisplayList();
            } catch (Throwable ignored) {
            }
            backdropNode = null;
        }
        cachedEffect = null;
        hasCachedEffect = false;
    }

    private boolean resolveIsDark(View host) {
        if (hasDarkOverride) {
            return forceDarkOverride;
        }
        int uiMode = host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
    }

    private void computeCornerRadii(float w, float h, float[] out4) {
        float halfMin = Math.min(w, h) * 0.5f;
        float r = Math.min(surface.defaultCornerDp * density, halfMin);
        switch (surface.cornerMode) {
            case PILL:
                out4[0] = halfMin;
                out4[1] = halfMin;
                out4[2] = halfMin;
                out4[3] = halfMin;
                break;
            case TOP_ROUNDED:
                out4[0] = r;
                out4[1] = r;
                out4[2] = 0f;
                out4[3] = 0f;
                break;
            case BOTTOM_ROUNDED:
                out4[0] = 0f;
                out4[1] = 0f;
                out4[2] = r;
                out4[3] = r;
                break;
            case ALL_ROUNDED:
            default:
                out4[0] = r;
                out4[1] = r;
                out4[2] = r;
                out4[3] = r;
                break;
        }
    }

    @Override
    public void draw(Canvas canvas) {
        if (canvas == null || isCapturing()) {
            return;
        }
        try {
            View host = hostViewRef.get();
            if (host == null || !host.isAttachedToWindow() || !LiquidGlassConfig.isMasterEnabled()) {
                return;
            }
            SurfaceOpticsConfig cfg = LiquidGlassConfig.getSurfaceConfig(surface);
            if (!cfg.enabled) {
                return;
            }

            Rect bounds = getBounds();
            int w = bounds.width();
            int h = bounds.height();
            if (w <= 2 || h <= 2) {
                return;
            }

            boolean isDark = resolveIsDark(host);
            float[] r4 = new float[4]; // TL, TR, BR, BL
            computeCornerRadii(w, h, r4);
            rectF.set(bounds);

            if (drawDropShadow) {
                drawSoftShadow(canvas, rectF, r4, isDark);
            }

            boolean renderedGpu = false;
            if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated()) {
                renderedGpu = drawHardwareLiquidGlass(canvas, host, bounds, cfg, r4, isDark);
            }
            if (!renderedGpu) {
                drawFallbackGlass(canvas, rectF, cfg, r4, isDark);
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean drawHardwareLiquidGlass(
            Canvas canvas,
            View host,
            Rect bounds,
            SurfaceOpticsConfig cfg,
            float[] r4,
            boolean isDark
    ) {
        if (Build.VERSION.SDK_INT < 31) {
            return false;
        }
        try {
            View root = findCaptureRoot(host);
            if (root == null || root == host || !root.isAttachedToWindow()) {
                return false;
            }

            int w = bounds.width();
            int h = bounds.height();
            float blurPx = cfg.blurRadiusDp * density;
            float dispPx = Math.min(cfg.refractionDispDp, SurfaceOpticsConfig.MAX_DISPLACEMENT_DP) * density;
            int marginPx = Math.round(Math.min(Math.max(blurPx, dispPx * 0.65f) + 8.0f * density, 48.0f * density));
            int rawNodeW = w + marginPx * 2;
            int rawNodeH = h + marginPx * 2;
            if (rawNodeW <= 2 || rawNodeH <= 2) {
                return false;
            }

            // Downscale very large tablet surfaces (e.g. 2560px bars on Galaxy Tab S11) so GPU
            // offscreen RenderNode + blur + AGSL shader never exceeds safe tile/memory budgets.
            int maxRawDim = Math.max(rawNodeW, rawNodeH);
            float scale = (maxRawDim > MAX_BACKDROP_NODE_DIM)
                    ? Math.max(0.25f, (float) MAX_BACKDROP_NODE_DIM / (float) maxRawDim)
                    : 1.0f;
            int scaledW = Math.max(4, Math.round(w * scale));
            int scaledH = Math.max(4, Math.round(h * scale));
            int scaledMargin = Math.max(2, Math.round(marginPx * scale));
            int nodeW = scaledW + scaledMargin * 2;
            int nodeH = scaledH + scaledMargin * 2;

            if (backdropNode == null) {
                backdropNode = new RenderNode("iglg_" + surface.key);
            }

            long now = SystemClock.uptimeMillis();
            int gen = LiquidGlassConfig.getGeneration();
            boolean needsRecapture = (gen != lastConfigGen)
                    || !backdropNode.hasDisplayList()
                    || (now - lastCaptureMs) >= (LiquidGlassConfig.isHighQualityBackdrop() ? 16L : 33L);

            if (needsRecapture) {
                host.getLocationInWindow(hostLoc);
                root.getLocationInWindow(rootLoc);
                int relX = (hostLoc[0] - rootLoc[0]) + bounds.left;
                int relY = (hostLoc[1] - rootLoc[1]) + bounds.top;

                backdropNode.setPosition(0, 0, nodeW, nodeH);
                boolean captured = false;
                CAPTURING.set(Boolean.TRUE);
                try {
                    Canvas rc = backdropNode.beginRecording(nodeW, nodeH);
                    try {
                        // Neutral backdrop base prevents black fringes at window edges
                        rc.drawColor(isDark ? 0xFF0E1014 : 0xFFF2F4F8);
                        if (scale < 0.999f) {
                            rc.scale(scale, scale);
                        }
                        rc.translate(marginPx - relX, marginPx - relY);
                        rc.clipRect(
                                relX - marginPx,
                                relY - marginPx,
                                relX + w + marginPx,
                                relY + h + marginPx
                        );
                        captureBehindTarget(root, host, rc);
                        captured = true;
                    } finally {
                        backdropNode.endRecording();
                    }
                } catch (Throwable t) {
                    captured = false;
                } finally {
                    CAPTURING.set(Boolean.FALSE);
                }
                if (!captured) {
                    return false;
                }
                lastCaptureMs = now;
                lastConfigGen = gen;
            }

            // Rebuild RenderEffect ONLY when config, dimensions, or theme actually change.
            // Never mutate an existing RuntimeShader in-place while RenderThread may be reading it.
            boolean effectDirty = !hasCachedEffect
                    || cachedEffectGen != gen
                    || cachedEffectW != scaledW
                    || cachedEffectH != scaledH
                    || cachedEffectMargin != scaledMargin
                    || cachedEffectDark != isDark;
            if (effectDirty) {
                cachedEffect = LiquidGlassShaderEngine.buildSurfaceRenderEffect(
                        cfg,
                        scaledW,
                        scaledH,
                        scaledMargin,
                        r4[0] * scale,
                        r4[1] * scale,
                        r4[2] * scale,
                        r4[3] * scale,
                        density * scale,
                        isDark
                );
                cachedEffectGen = gen;
                cachedEffectW = scaledW;
                cachedEffectH = scaledH;
                cachedEffectMargin = scaledMargin;
                cachedEffectDark = isDark;
                hasCachedEffect = true;
                backdropNode.setRenderEffect(cachedEffect);
            }

            int save = canvas.save();
            try {
                buildRoundedPath(bounds, r4);
                canvas.clipPath(clipPath);
                canvas.translate(bounds.left - marginPx, bounds.top - marginPx);
                if (scale < 0.999f) {
                    float invScale = (float) rawNodeW / (float) nodeW;
                    float invScaleY = (float) rawNodeH / (float) nodeH;
                    canvas.scale(invScale, invScaleY);
                }
                canvas.drawRenderNode(backdropNode);
            } finally {
                canvas.restoreToCount(save);
            }

            // On API 31-32 (blur-only without AGSL), paint specular + Fresnel + tint overlay in Java
            if (Build.VERSION.SDK_INT < 33 || !LiquidGlassShaderEngine.isAgslAvailable()) {
                drawOverlayHighlights(canvas, rectF, cfg, r4, isDark, true);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Draws only the views strictly behind targetView in z-order, completely avoiding
     * self-capture ghosting and infinite draw loops without modifying view visibility or alpha.
     */
    static void captureBehindTarget(View root, View target, Canvas canvas) {
        // Fast path: if Instagram's main content container exists and does not contain target, draw it directly.
        if (root instanceof ViewGroup) {
            int mainId = GlassSurface.resolveId(root.getContext(), "layout_container_main");
            if (mainId != 0) {
                View mainContainer = root.findViewById(mainId);
                if (mainContainer != null
                        && mainContainer != target
                        && mainContainer.getVisibility() == View.VISIBLE
                        && !isDescendantOf(target, mainContainer)) {
                    drawSingleViewAtRootCoords(root, mainContainer, canvas);
                    return;
                }
            }
        }

        // General path: walk ancestor chain from root -> target and draw all siblings before each ancestor.
        ArrayList<View> chain = new ArrayList<>(12);
        View cursor = target;
        while (cursor != null) {
            chain.add(cursor);
            if (cursor == root) break;
            ViewParent p = cursor.getParent();
            cursor = (p instanceof View) ? (View) p : null;
        }
        if (chain.isEmpty() || chain.get(chain.size() - 1) != root) {
            return;
        }

        Drawable rootBg = root.getBackground();
        if (rootBg != null && !(rootBg instanceof LiquidGlassBackdropDrawable)) {
            rootBg.draw(canvas);
        }

        int saved = canvas.save();
        try {
            for (int i = chain.size() - 1; i >= 1; i--) {
                View parentView = chain.get(i);
                View nextInChain = chain.get(i - 1);
                if (!(parentView instanceof ViewGroup)) {
                    break;
                }
                ViewGroup vg = (ViewGroup) parentView;
                if (i < chain.size() - 1) {
                    Drawable bg = vg.getBackground();
                    if (bg != null && !(bg instanceof LiquidGlassBackdropDrawable)) {
                        bg.draw(canvas);
                    }
                }
                int count = vg.getChildCount();
                for (int c = 0; c < count; c++) {
                    View child = vg.getChildAt(c);
                    if (child == nextInChain) {
                        break; // Stop before target branch so target & anything above it are never captured
                    }
                    if (child == null || child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0.01f) {
                        continue;
                    }
                    int cs = canvas.save();
                    canvas.translate(
                            child.getLeft() - vg.getScrollX() + child.getTranslationX(),
                            child.getTop() - vg.getScrollY() + child.getTranslationY()
                    );
                    if (!canvas.quickReject(0, 0, child.getWidth(), child.getHeight(), Canvas.EdgeType.BW)) {
                        try {
                            child.draw(canvas);
                        } catch (Throwable ignored) {
                        }
                    }
                    canvas.restoreToCount(cs);
                }
                canvas.translate(
                        nextInChain.getLeft() - vg.getScrollX() + nextInChain.getTranslationX(),
                        nextInChain.getTop() - vg.getScrollY() + nextInChain.getTranslationY()
                );
            }
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    private static void drawSingleViewAtRootCoords(View root, View child, Canvas canvas) {
        int[] rLoc = new int[2];
        int[] cLoc = new int[2];
        root.getLocationInWindow(rLoc);
        child.getLocationInWindow(cLoc);
        int save = canvas.save();
        try {
            canvas.translate(cLoc[0] - rLoc[0], cLoc[1] - rLoc[1]);
            child.draw(canvas);
        } catch (Throwable ignored) {
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private static boolean isDescendantOf(View view, View ancestor) {
        ViewParent p = view.getParent();
        while (p instanceof View) {
            if (p == ancestor) return true;
            p = p.getParent();
        }
        return false;
    }

    static View findCaptureRoot(View view) {
        Context ctx = view.getContext();
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) {
                Window w = ((Activity) ctx).getWindow();
                if (w != null) {
                    View decor = w.getDecorView();
                    if (decor != null) return decor;
                }
                break;
            }
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return view.getRootView();
    }

    private void buildRoundedPath(Rect bounds, float[] r4) {
        clipPath.reset();
        rectF.set(bounds);
        radii8[0] = r4[0];
        radii8[1] = r4[0];
        radii8[2] = r4[1];
        radii8[3] = r4[1];
        radii8[4] = r4[2];
        radii8[5] = r4[2];
        radii8[6] = r4[3];
        radii8[7] = r4[3];
        clipPath.addRoundRect(rectF, radii8, Path.Direction.CW);
    }

    private void drawSoftShadow(Canvas canvas, RectF rect, float[] r4, boolean isDark) {
        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(isDark ? 0x38000000 : 0x20000000);
        float spread = 2.0f * density;
        RectF shadowRect = new RectF(
                rect.left - spread * 0.5f,
                rect.top + spread * 0.6f,
                rect.right + spread * 0.5f,
                rect.bottom + spread * 1.4f
        );
        float avgR = (r4[0] + r4[1] + r4[2] + r4[3]) * 0.25f;
        canvas.drawRoundRect(shadowRect, avgR, avgR, shadowPaint);
    }

    private void drawFallbackGlass(Canvas canvas, RectF rect, SurfaceOpticsConfig cfg, float[] r4, boolean isDark) {
        drawOverlayHighlights(canvas, rect, cfg, r4, isDark, false);
    }

    private void drawOverlayHighlights(
            Canvas canvas,
            RectF rect,
            SurfaceOpticsConfig cfg,
            float[] r4,
            boolean isDark,
            boolean alreadyBlurred
    ) {
        buildRoundedPath(getBounds(), r4);

        // Translucent frosted tint fill
        float baseAlpha = cfg.getEffectiveAlpha(isDark);
        if (!alreadyBlurred) {
            baseAlpha = Math.min(0.88f, baseAlpha + 0.36f);
        }
        int a = Math.max(0, Math.min(255, Math.round(baseAlpha * 255f)));
        int baseColor = isDark ? ((a << 24) | 0x00181A20) : ((a << 24) | 0x00F6F8FC);
        fallbackFillPaint.setStyle(Paint.Style.FILL);
        fallbackFillPaint.setShader(null);
        fallbackFillPaint.setColor(baseColor);
        canvas.drawPath(clipPath, fallbackFillPaint);

        // Specular + Fresnel rim stroke gradient
        float rimStrength = Math.min(1.0f, (cfg.specularIntensity * 0.5f + cfg.fresnelIntensity * 0.5f) * 0.65f);
        int topAlpha = Math.round((isDark ? 110 : 185) * rimStrength);
        int midAlpha = Math.round((isDark ? 28 : 55) * rimStrength);
        int botAlpha = Math.round((isDark ? 65 : 110) * rimStrength);
        int topCol = Color.argb(Math.min(255, topAlpha), 255, 255, 255);
        int midCol = cfg.chromaticAberration > 0.2f
                ? Color.argb(Math.min(255, midAlpha), 190, 225, 255)
                : Color.argb(Math.min(255, midAlpha), 255, 255, 255);
        int botCol = Color.argb(Math.min(255, botAlpha), 255, 255, 255);

        fallbackRimPaint.setShader(new LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                new int[]{topCol, midCol, botCol},
                new float[]{0f, 0.5f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawPath(clipPath, fallbackRimPaint);
        fallbackRimPaint.setShader(null);
    }

    @Override
    public void setAlpha(int alpha) {
        fallbackFillPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        fallbackFillPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
