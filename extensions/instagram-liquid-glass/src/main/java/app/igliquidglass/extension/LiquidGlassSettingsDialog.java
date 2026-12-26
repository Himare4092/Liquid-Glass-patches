package app.igliquidglass.extension;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * Pure Android View bottom-sheet style live settings dialog for Instagram Liquid Glass.
 *
 * - Zero XML resources & zero ModalActivity hooks -> 100% conflict-free with Piko.
 * - Uses 100% self-contained pure-Canvas custom toggles (GlassToggleView), sliders (GlassSliderView),
 *   and TextView pills instead of OEM-themed Switch/SeekBar/Button widgets, preventing Samsung One UI
 *   and Android 15/16 framework theme/haptic/touch crashes on tablets such as Galaxy Tab S11.
 * - Keeps the upper screen visible with minimal dim so every slider updates the live
 *   Instagram surfaces in real time.
 */
public final class LiquidGlassSettingsDialog {

    private static WeakReference<Dialog> activeDialogRef = new WeakReference<>(null);
    private static WeakReference<Activity> activeActivityRef = new WeakReference<>(null);
    private static int selectedTabIndex = 0; // 0..GlassSurface.values().length-1

    private LiquidGlassSettingsDialog() {
    }

    public static void show(final Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        LiquidGlassConfig.init(activity);
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                Dialog existing = activeDialogRef.get();
                if (existing != null) {
                    try {
                        if (existing.isShowing() && activeActivityRef.get() == activity) {
                            return;
                        }
                        existing.dismiss();
                    } catch (Throwable ignored) {
                    }
                    activeDialogRef = new WeakReference<>(null);
                    activeActivityRef = new WeakReference<>(null);
                }
                try {
                    Dialog dialog = buildDialog(activity);
                    activeDialogRef = new WeakReference<>(dialog);
                    activeActivityRef = new WeakReference<>(activity);
                    dialog.show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static void dismissForActivity(Activity activity) {
        if (activity == null) return;
        if (activeActivityRef.get() == activity) {
            Dialog d = activeDialogRef.get();
            activeDialogRef = new WeakReference<>(null);
            activeActivityRef = new WeakReference<>(null);
            if (d != null) {
                try {
                    if (d.isShowing()) {
                        d.dismiss();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Dialog buildDialog(final Activity activity) {
        final DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        final float density = Math.max(1f, dm.density);
        final boolean isDark = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        final int dialogTheme = isDark
                ? android.R.style.Theme_DeviceDefault_Dialog_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_Dialog_NoActionBar;
        final Context uiCtx = new ContextThemeWrapper(activity, dialogTheme);
        final Dialog dialog = new Dialog(activity, dialogTheme);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (activeDialogRef.get() == dialog) {
                    activeDialogRef = new WeakReference<>(null);
                    activeActivityRef = new WeakReference<>(null);
                }
            }
        });

        final int panelBg = isDark ? 0xEB151820 : 0xF2F7F9FD;
        final int cardBg = isDark ? 0xCC222634 : 0xE6FFFFFF;
        final int strokeCol = isDark ? 0x44FFFFFF : 0x33000000;
        final int textPrimary = isDark ? 0xFFF5F7FA : 0xFF12161F;
        final int textSecondary = isDark ? 0xFFAAB2C2 : 0xFF556074;
        final int accentColor = 0xFF3897F0;

        final LinearLayout root = new LinearLayout(uiCtx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(density, 14), dp(density, 12), dp(density, 14), dp(density, 14));
        root.setBackground(roundRect(panelBg, strokeCol, dp(density, 24), dp(density, 1)));

        // Top drag handle pill
        View handle = new View(uiCtx);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(density, 40), dp(density, 4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(density, 10);
        handle.setLayoutParams(handleLp);
        handle.setBackground(roundRect(isDark ? 0x55FFFFFF : 0x33000000, 0, dp(density, 2), 0));
        root.addView(handle);

        // Header bar
        LinearLayout header = new LinearLayout(uiCtx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(density, 8);
        header.setLayoutParams(headerLp);

        LinearLayout titleCol = new LinearLayout(uiCtx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(uiCtx);
        title.setText("Instagram Liquid Glass");
        title.setTextColor(textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        TextView sub = new TextView(uiCtx);
        sub.setText("個別サーフェス調整・リアルタイム反映 (Piko 非競合)");
        sub.setTextColor(textSecondary);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        titleCol.addView(sub);
        header.addView(titleCol);

        GlassToggleView masterSwitch = new GlassToggleView(uiCtx, density, isDark, accentColor);
        masterSwitch.setChecked(LiquidGlassConfig.isMasterEnabled());
        masterSwitch.setOnToggleListener(new ToggleListener() {
            @Override
            public void onToggled(boolean isChecked) {
                try {
                    LiquidGlassConfig.setMasterEnabled(isChecked);
                } catch (Throwable ignored) {
                }
            }
        });
        header.addView(masterSwitch);

        TextView closeBtn = makePillButton(uiCtx, "閉じる", isDark ? 0x33FFFFFF : 0x1A000000, textPrimary, density);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeLp.leftMargin = dp(density, 8);
        closeBtn.setLayoutParams(closeLp);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    dialog.dismiss();
                } catch (Throwable ignored) {
                }
            }
        });
        header.addView(closeBtn);
        root.addView(header);

        // Surface selector chip bar (horizontal scroll)
        HorizontalScrollView chipScroll = new HorizontalScrollView(uiCtx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams chipScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipScrollLp.bottomMargin = dp(density, 10);
        chipScroll.setLayoutParams(chipScrollLp);

        final LinearLayout chipRow = new LinearLayout(uiCtx);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(chipRow);
        root.addView(chipScroll);

        // Scrollable controls container
        ScrollView bodyScroll = new ScrollView(uiCtx);
        int maxBodyHeight = Math.min(Math.round(dm.heightPixels * 0.46f), dp(density, 440));
        maxBodyHeight = Math.max(maxBodyHeight, dp(density, 220));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxBodyHeight);
        bodyScroll.setLayoutParams(scrollLp);

        final LinearLayout bodyContainer = new LinearLayout(uiCtx);
        bodyContainer.setOrientation(LinearLayout.VERTICAL);
        bodyScroll.addView(bodyContainer);
        root.addView(bodyScroll);

        // Deferred rebuild to never removeAllViews() synchronously inside a child's onClick dispatch
        final Runnable[] renderAll = new Runnable[1];
        final Runnable scheduleRerender = new Runnable() {
            @Override
            public void run() {
                root.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed()) {
                                renderAll[0].run();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        };

        renderAll[0] = new Runnable() {
            @Override
            public void run() {
                try {
                    chipRow.removeAllViews();
                    GlassSurface[] surfaces = GlassSurface.values();
                    for (int i = 0; i < surfaces.length; i++) {
                        final int idx = i;
                        boolean selected = (selectedTabIndex == idx);
                        TextView chip = makePillButton(
                                uiCtx,
                                surfaces[i].displayNameJa,
                                selected ? accentColor : cardBg,
                                selected ? Color.WHITE : textPrimary,
                                density
                        );
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        lp.rightMargin = dp(density, 6);
                        chip.setLayoutParams(lp);
                        chip.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                selectedTabIndex = idx;
                                scheduleRerender.run();
                            }
                        });
                        chipRow.addView(chip);
                    }

                    bodyContainer.removeAllViews();
                    int idx = Math.max(0, Math.min(surfaces.length - 1, selectedTabIndex));
                    buildSurfacePanel(
                            uiCtx,
                            bodyContainer,
                            surfaces[idx],
                            cardBg,
                            strokeCol,
                            textPrimary,
                            textSecondary,
                            accentColor,
                            density,
                            isDark,
                            scheduleRerender
                    );

                    // Global & footer card
                    buildGlobalCard(
                            uiCtx,
                            bodyContainer,
                            cardBg,
                            strokeCol,
                            textPrimary,
                            textSecondary,
                            accentColor,
                            density,
                            isDark,
                            scheduleRerender
                    );
                } catch (Throwable ignored) {
                }
            }
        };
        renderAll[0].run();

        dialog.setContentView(root);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawableResource(android.R.color.transparent);
            win.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            win.setDimAmount(0.18f); // Low dim so live background glass stays clearly visible
            WindowManager.LayoutParams lp = win.getAttributes();
            int maxWidthPx = dp(density, 540);
            lp.width = (dm.widthPixels > maxWidthPx) ? maxWidthPx : WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            win.setAttributes(lp);
        }
        return dialog;
    }

    private static void buildSurfacePanel(
            Context ctx,
            LinearLayout parent,
            final GlassSurface surface,
            int cardBg,
            int strokeCol,
            int textPrimary,
            int textSecondary,
            int accentColor,
            float density,
            boolean isDark,
            final Runnable scheduleRerender
    ) {
        final SurfaceOpticsConfig cfg = LiquidGlassConfig.getSurfaceConfig(surface);

        LinearLayout card = makeCard(ctx, cardBg, strokeCol, density);

        // Surface enable toggle
        addSwitchRow(ctx, card, surface.displayNameJa + " を Liquid Glass 化", cfg.enabled,
                textPrimary, accentColor, density, isDark,
                new ToggleListener() {
                    @Override
                    public void onToggled(boolean isChecked) {
                        try {
                            cfg.enabled = isChecked;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, true);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // Per-surface preset buttons
        LinearLayout presetRow = new LinearLayout(ctx);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(density, 6);
        prLp.bottomMargin = dp(density, 8);
        presetRow.setLayoutParams(prLp);

        String[][] presets = {
                {"Clear", "clear"},
                {"Thick", "thick"},
                {"Subtle", "subtle"},
                {"Default", "default"}
        };
        for (final String[] pr : presets) {
            TextView b = makePillButton(ctx, pr[0], (accentColor & 0x00FFFFFF) | 0x26000000, accentColor, density);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = dp(density, 4);
            b.setLayoutParams(blp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        LiquidGlassConfig.applyPresetToSurface(surface, pr[1]);
                        scheduleRerender.run();
                    } catch (Throwable ignored) {
                    }
                }
            });
            presetRow.addView(b);
        }
        card.addView(presetRow);

        // 1a. Transparency (Light mode)
        addSliderRow(ctx, card, "1. 透明度 (ライトモード)", Math.round(cfg.lightAlpha * 100f), 0, 85, "%",
                textPrimary, textSecondary, accentColor, density, isDark, new IntSliderListener() {
                    @Override
                    public void onChanged(int value, boolean isFinal) {
                        try {
                            cfg.lightAlpha = value / 100.0f;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 1b. Transparency (Dark mode)
        addSliderRow(ctx, card, "1. 透明度 (ダークモード)", Math.round(cfg.darkAlpha * 100f), 0, 85, "%",
                textPrimary, textSecondary, accentColor, density, isDark, new IntSliderListener() {
                    @Override
                    public void onChanged(int value, boolean isFinal) {
                        try {
                            cfg.darkAlpha = value / 100.0f;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 2. Blur radius (dp)
        addSliderRow(ctx, card, "2. ぼかし量 (Blur)", Math.round(cfg.blurRadiusDp), 0, 44, " dp",
                textPrimary, textSecondary, accentColor, density, isDark, new IntSliderListener() {
                    @Override
                    public void onChanged(int value, boolean isFinal) {
                        try {
                            cfg.blurRadiusDp = (float) value;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 3. Refraction strength (0.00 .. 2.00)
        addFloatSliderRow(ctx, card, "3. 歪み度 (屈折強度)", cfg.refractionStrength, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, accentColor, density, isDark, new FloatSliderListener() {
                    @Override
                    public void onChanged(float value, boolean isFinal) {
                        try {
                            cfg.refractionStrength = value;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 4. Refraction displacement (0 .. 56 dp safety capped)
        addSliderRow(ctx, card, "4. 歪み度 (曲がり幅 / 上限56dp)", Math.round(cfg.refractionDispDp), 0, 56, " dp",
                textPrimary, textSecondary, accentColor, density, isDark, new IntSliderListener() {
                    @Override
                    public void onChanged(int value, boolean isFinal) {
                        try {
                            cfg.refractionDispDp = (float) value;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 5. Specular / glossy rim
        addFloatSliderRow(ctx, card, "5. 反射・光沢度 (立体リム)", cfg.specularIntensity, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, accentColor, density, isDark, new FloatSliderListener() {
                    @Override
                    public void onChanged(float value, boolean isFinal) {
                        try {
                            cfg.specularIntensity = value;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 6. Fresnel edge glow
        addFloatSliderRow(ctx, card, "6. 縁の発光 (フレネル)", cfg.fresnelIntensity, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, accentColor, density, isDark, new FloatSliderListener() {
                    @Override
                    public void onChanged(float value, boolean isFinal) {
                        try {
                            cfg.fresnelIntensity = value;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 7. Chromatic aberration strength
        addFloatSliderRow(ctx, card, "7. 虹色の色収差 (強度)", cfg.chromaticAberration, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, accentColor, density, isDark, new FloatSliderListener() {
                    @Override
                    public void onChanged(float value, boolean isFinal) {
                        try {
                            cfg.chromaticAberration = value;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, isFinal);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // 8. Full 7-color spectrum dispersion toggle
        addSwitchRow(ctx, card, "8. 7色フルスペクトル分光 (OFF: 簡易RGB)", cfg.fullSpectrumChroma,
                textPrimary, accentColor, density, isDark,
                new ToggleListener() {
                    @Override
                    public void onToggled(boolean isChecked) {
                        try {
                            cfg.fullSpectrumChroma = isChecked;
                            LiquidGlassConfig.updateSurfaceConfig(surface, cfg, true);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        parent.addView(card);
    }

    private static void buildGlobalCard(
            Context ctx,
            LinearLayout parent,
            int cardBg,
            int strokeCol,
            int textPrimary,
            int textSecondary,
            int accentColor,
            float density,
            boolean isDark,
            final Runnable scheduleRerender
    ) {
        LinearLayout card = makeCard(ctx, cardBg, strokeCol, density);

        addSwitchRow(ctx, card, "公式 Floating Tab Bar を強制有効化 (再起動反映)",
                LiquidGlassConfig.getFloatingTabBarPref(), textPrimary, accentColor, density, isDark,
                new ToggleListener() {
                    @Override
                    public void onToggled(boolean isChecked) {
                        try {
                            LiquidGlassConfig.setFloatingTabBarEnabled(isChecked);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        addSwitchRow(ctx, card, "高フレームレート背景キャプチャ (60fps)",
                LiquidGlassConfig.isHighQualityBackdrop(), textPrimary, accentColor, density, isDark,
                new ToggleListener() {
                    @Override
                    public void onToggled(boolean isChecked) {
                        try {
                            LiquidGlassConfig.setHighQualityBackdrop(isChecked);
                        } catch (Throwable ignored) {
                        }
                    }
                });

        if (LiquidGlassConfig.PATCH_FORCE_BOTTOM_NAV_INSTALLED) {
            boolean forceActive = LiquidGlassConfig.isForceBottomNavBarActive();
            addSwitchRow(ctx, card, "タブレット常時下部ナビバー (再起動反映)",
                    forceActive, textPrimary, accentColor, density, isDark,
                    new ToggleListener() {
                        @Override
                        public void onToggled(boolean isChecked) {
                            try {
                                LiquidGlassConfig.setForceBottomNavEnabled(isChecked);
                                scheduleRerender.run();
                            } catch (Throwable ignored) {
                            }
                        }
                    });

            if (forceActive) {
                boolean isLandscape = (ctx.getResources().getConfiguration().orientation
                        == Configuration.ORIENTATION_LANDSCAPE);
                String portraitLabel = isLandscape
                        ? "下部ナビバー横幅 (縦画面)"
                        : "下部ナビバー横幅 (縦画面・現在)";
                String landscapeLabel = isLandscape
                        ? "下部ナビバー横幅 (横画面・現在)"
                        : "下部ナビバー横幅 (横画面)";

                addSliderRow(
                        ctx,
                        card,
                        portraitLabel,
                        LiquidGlassConfig.getBottomNavWidthPortrait(),
                        LiquidGlassConfig.MIN_BOTTOM_NAV_WIDTH_PERCENT,
                        LiquidGlassConfig.MAX_BOTTOM_NAV_WIDTH_PERCENT,
                        "%",
                        textPrimary,
                        textSecondary,
                        accentColor,
                        density,
                        isDark,
                        new IntSliderListener() {
                            @Override
                            public void onChanged(int value, boolean isFinal) {
                                try {
                                    LiquidGlassConfig.setBottomNavWidthPortrait(value, isFinal);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                );

                addSliderRow(
                        ctx,
                        card,
                        landscapeLabel,
                        LiquidGlassConfig.getBottomNavWidthLandscape(),
                        LiquidGlassConfig.MIN_BOTTOM_NAV_WIDTH_PERCENT,
                        LiquidGlassConfig.MAX_BOTTOM_NAV_WIDTH_PERCENT,
                        "%",
                        textPrimary,
                        textSecondary,
                        accentColor,
                        density,
                        isDark,
                        new IntSliderListener() {
                            @Override
                            public void onChanged(int value, boolean isFinal) {
                                try {
                                    LiquidGlassConfig.setBottomNavWidthLandscape(value, isFinal);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                );
            }
        }

        TextView resetBtn = makePillButton(ctx, "すべてのサーフェス設定を初期化", 0x26E53935, 0xFFE53935, density);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(density, 8);
        resetBtn.setLayoutParams(rlp);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    LiquidGlassConfig.resetAllToDefaults();
                    scheduleRerender.run();
                } catch (Throwable ignored) {
                }
            }
        });
        card.addView(resetBtn);

        TextView hint = new TextView(ctx);
        hint.setText("ヒント: プロフィール画面右上の Liquid Glass アイコンからいつでもこの設定画面を開けます。");
        hint.setTextColor(textSecondary);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        hint.setPadding(0, dp(density, 8), 0, 0);
        card.addView(hint);

        parent.addView(card);
    }

    private static LinearLayout makeCard(Context ctx, int bg, int stroke, float density) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(density, 12), dp(density, 10), dp(density, 12), dp(density, 10));
        card.setBackground(roundRect(bg, stroke, dp(density, 16), dp(density, 1)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(density, 10);
        card.setLayoutParams(lp);
        return card;
    }

    private static void addSwitchRow(
            Context ctx,
            LinearLayout parent,
            String label,
            boolean checked,
            int textColor,
            int accentColor,
            float density,
            boolean isDark,
            ToggleListener listener
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(density, 6), 0, dp(density, 6));

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);

        final GlassToggleView sw = new GlassToggleView(ctx, density, isDark, accentColor);
        sw.setChecked(checked);
        sw.setOnToggleListener(listener);
        row.addView(sw);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sw.toggle();
            }
        });

        parent.addView(row);
    }

    private static void addSliderRow(
            Context ctx,
            LinearLayout parent,
            String label,
            int current,
            final int min,
            int max,
            final String suffix,
            int textPrimary,
            int textSecondary,
            int accentColor,
            float density,
            boolean isDark,
            final IntSliderListener onChanged
    ) {
        final int steps = Math.max(1, max - min);
        final int initial = Math.max(0, Math.min(steps, current - min));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(0, dp(density, 6), 0, dp(density, 2));

        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(textPrimary);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(lbl);

        final TextView val = new TextView(ctx);
        val.setText((min + initial) + suffix);
        val.setTextColor(textSecondary);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        header.addView(val);
        parent.addView(header);

        GlassSliderView slider = new GlassSliderView(ctx, density, isDark, accentColor, steps, initial);
        slider.setOnSlideListener(new RawSlideListener() {
            @Override
            public void onSlide(int stepIndex, boolean isFinal) {
                int v = min + stepIndex;
                val.setText(v + suffix);
                onChanged.onChanged(v, isFinal);
            }
        });
        parent.addView(slider);
    }

    private static void addFloatSliderRow(
            Context ctx,
            LinearLayout parent,
            String label,
            float current,
            final float min,
            float max,
            final float step,
            final String suffix,
            int textPrimary,
            int textSecondary,
            int accentColor,
            float density,
            boolean isDark,
            final FloatSliderListener onChanged
    ) {
        final int steps = Math.max(1, Math.round((max - min) / step));
        final int initial = Math.max(0, Math.min(steps, Math.round((current - min) / step)));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(0, dp(density, 6), 0, dp(density, 2));

        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(textPrimary);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(lbl);

        final TextView val = new TextView(ctx);
        val.setText(String.format(Locale.US, "%.2f%s", min + initial * step, suffix));
        val.setTextColor(textSecondary);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        header.addView(val);
        parent.addView(header);

        GlassSliderView slider = new GlassSliderView(ctx, density, isDark, accentColor, steps, initial);
        slider.setOnSlideListener(new RawSlideListener() {
            @Override
            public void onSlide(int stepIndex, boolean isFinal) {
                float v = min + stepIndex * step;
                val.setText(String.format(Locale.US, "%.2f%s", v, suffix));
                onChanged.onChanged(v, isFinal);
            }
        });
        parent.addView(slider);
    }

    private static TextView makePillButton(Context ctx, String text, int bg, int fg, float density) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setPadding(dp(density, 12), dp(density, 8), dp(density, 12), dp(density, 8));
        tv.setBackground(roundRect(bg, 0, dp(density, 18), 0));
        return tv;
    }

    private static GradientDrawable roundRect(int fill, int stroke, int radiusPx, int strokeWidthPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0 && stroke != 0) {
            d.setStroke(strokeWidthPx, stroke);
        }
        return d;
    }

    private static int dp(float density, int value) {
        return Math.round(value * density);
    }

    private interface ToggleListener {
        void onToggled(boolean isChecked);
    }

    private interface RawSlideListener {
        void onSlide(int stepIndex, boolean isFinal);
    }

    private interface IntSliderListener {
        void onChanged(int value, boolean isFinal);
    }

    private interface FloatSliderListener {
        void onChanged(float value, boolean isFinal);
    }

    /**
     * Pure-Canvas iOS 26-style toggle switch. Completely avoids OEM android.widget.Switch
     * theme/resource/haptic crashes on Samsung One UI and Android 15/16 devices.
     */
    private static final class GlassToggleView extends View {
        private final float density;
        private final boolean isDark;
        private final int accentColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private boolean checked = false;
        private ToggleListener listener;

        GlassToggleView(Context ctx, float density, boolean isDark, int accentColor) {
            super(ctx);
            this.density = density;
            this.isDark = isDark;
            this.accentColor = accentColor;
            setClickable(true);
            setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(density, 46), dp(density, 28));
            lp.leftMargin = dp(density, 8);
            setLayoutParams(lp);
            setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggle();
                }
            });
        }

        void setChecked(boolean checked) {
            this.checked = checked;
            invalidate();
        }

        void setOnToggleListener(ToggleListener listener) {
            this.listener = listener;
        }

        void toggle() {
            checked = !checked;
            invalidate();
            if (listener != null) {
                listener.onToggled(checked);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float pad = 1.5f * density;
            trackRect.set(pad, pad, w - pad, h - pad);
            float r = trackRect.height() * 0.5f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(checked ? accentColor : (isDark ? 0x55FFFFFF : 0x33000000));
            canvas.drawRoundRect(trackRect, r, r, paint);

            float thumbMargin = 2.5f * density;
            float thumbR = r - thumbMargin;
            float cx = checked ? (trackRect.right - r) : (trackRect.left + r);
            float cy = trackRect.centerY();

            // Subtle thumb shadow
            paint.setColor(0x28000000);
            canvas.drawCircle(cx, cy + 0.8f * density, thumbR, paint);

            paint.setColor(Color.WHITE);
            canvas.drawCircle(cx, cy, thumbR, paint);
        }
    }

    /**
     * Pure-Canvas iOS 26-style slider. Completely avoids OEM android.widget.SeekBar / AbsSeekBar
     * theme/fluid-animation/haptic crashes on Samsung One UI and Android 15/16 tablets.
     */
    private static final class GlassSliderView extends View {
        private final float density;
        private final boolean isDark;
        private final int accentColor;
        private final int maxSteps;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF activeRect = new RectF();
        private int currentStep;
        private RawSlideListener listener;

        GlassSliderView(Context ctx, float density, boolean isDark, int accentColor, int maxSteps, int initialStep) {
            super(ctx);
            this.density = density;
            this.isDark = isDark;
            this.accentColor = accentColor;
            this.maxSteps = Math.max(1, maxSteps);
            this.currentStep = Math.max(0, Math.min(this.maxSteps, initialStep));
            setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(density, 32)));
        }

        void setOnSlideListener(RawSlideListener listener) {
            this.listener = listener;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            try {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    ViewParent p = getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(true);
                    updateFromX(event.getX(), false);
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    updateFromX(event.getX(), false);
                    return true;
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    updateFromX(event.getX(), true);
                    ViewParent p = getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(false);
                    return true;
                }
            } catch (Throwable ignored) {
            }
            return super.onTouchEvent(event);
        }

        private void updateFromX(float x, boolean isFinal) {
            int w = getWidth();
            float thumbR = 9.5f * density;
            float left = thumbR;
            float right = Math.max(left + 1f, w - thumbR);
            float frac = (x - left) / (right - left);
            if (Float.isNaN(frac) || Float.isInfinite(frac)) frac = 0f;
            frac = Math.max(0f, Math.min(1f, frac));
            int next = Math.round(frac * maxSteps);
            boolean changed = (next != currentStep);
            currentStep = next;
            if (changed) {
                invalidate();
            }
            if ((changed || isFinal) && listener != null) {
                listener.onSlide(currentStep, isFinal);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float thumbR = 9.5f * density;
            float trackH = 5.0f * density;
            float left = thumbR;
            float right = Math.max(left + 1f, w - thumbR);
            float cy = h * 0.5f;
            float frac = (float) currentStep / (float) maxSteps;
            float thumbX = left + frac * (right - left);

            // Background track
            trackRect.set(left, cy - trackH * 0.5f, right, cy + trackH * 0.5f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isDark ? 0x3AFFFFFF : 0x26000000);
            canvas.drawRoundRect(trackRect, trackH * 0.5f, trackH * 0.5f, paint);

            // Active filled track
            activeRect.set(left, cy - trackH * 0.5f, thumbX, cy + trackH * 0.5f);
            paint.setColor(accentColor);
            canvas.drawRoundRect(activeRect, trackH * 0.5f, trackH * 0.5f, paint);

            // Thumb drop shadow
            paint.setColor(0x33000000);
            canvas.drawCircle(thumbX, cy + 1.0f * density, thumbR, paint);

            // Thumb body + crisp ring
            paint.setColor(Color.WHITE);
            canvas.drawCircle(thumbX, cy, thumbR - 0.5f * density, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.0f * density);
            paint.setColor(isDark ? 0x33000000 : 0x22000000);
            canvas.drawCircle(thumbX, cy, thumbR - 0.5f * density, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
