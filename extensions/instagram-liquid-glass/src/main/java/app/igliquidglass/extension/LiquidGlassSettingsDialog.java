package app.igliquidglass.extension;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * Pure Android View bottom-sheet style live settings dialog for Instagram Liquid Glass.
 *
 * - Zero XML resources & zero ModalActivity hooks -> 100% conflict-free with Piko.
 * - Keeps the upper screen visible with minimal dim so every slider updates the live
 *   Instagram surfaces in real time.
 * - Exposes all 8 optical settings independently per surface (plus dedicated Magnifier Lens tab).
 */
public final class LiquidGlassSettingsDialog {

    private static final int TAB_LENS = -1;
    private static WeakReference<Dialog> activeDialogRef = new WeakReference<>(null);
    private static int selectedTabIndex = 0; // 0..GlassSurface.values().length-1, or TAB_LENS

    private LiquidGlassSettingsDialog() {
    }

    public static void show(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Dialog existing = activeDialogRef.get();
                if (existing != null && existing.isShowing()) {
                    return;
                }
                try {
                    Dialog dialog = buildDialog(activity);
                    activeDialogRef = new WeakReference<>(dialog);
                    dialog.show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static Dialog buildDialog(final Activity activity) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        final float density = activity.getResources().getDisplayMetrics().density;
        final boolean isDark = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        final int panelBg = isDark ? 0xEB151820 : 0xF0F7F9FD;
        final int cardBg = isDark ? 0xCC222634 : 0xE6FFFFFF;
        final int strokeCol = isDark ? 0x44FFFFFF : 0x33000000;
        final int textPrimary = isDark ? 0xFFF5F7FA : 0xFF12161F;
        final int textSecondary = isDark ? 0xFFAAB2C2 : 0xFF556074;
        final int accentColor = 0xFF3897F0;

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(density, 14), dp(density, 12), dp(density, 14), dp(density, 14));
        root.setBackground(roundRect(panelBg, strokeCol, dp(density, 24), dp(density, 1)));

        // Top drag handle pill
        View handle = new View(activity);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(density, 40), dp(density, 4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(density, 10);
        handle.setLayoutParams(handleLp);
        handle.setBackground(roundRect(isDark ? 0x55FFFFFF : 0x33000000, 0, dp(density, 2), 0));
        root.addView(handle);

        // Header bar
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(density, 8);
        header.setLayoutParams(headerLp);

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText("Instagram Liquid Glass");
        title.setTextColor(textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        TextView sub = new TextView(activity);
        sub.setText("個別サーフェス調整・リアルタイム反映 (Piko 非競合)");
        sub.setTextColor(textSecondary);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        titleCol.addView(sub);
        header.addView(titleCol);

        Switch masterSwitch = new Switch(activity);
        masterSwitch.setChecked(LiquidGlassConfig.isMasterEnabled());
        masterSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                LiquidGlassConfig.setMasterEnabled(isChecked);
            }
        });
        header.addView(masterSwitch);

        Button closeBtn = makePillButton(activity, "閉じる", isDark ? 0x33FFFFFF : 0x1A000000, textPrimary, density);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeLp.leftMargin = dp(density, 8);
        closeBtn.setLayoutParams(closeLp);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        header.addView(closeBtn);
        root.addView(header);

        // Surface selector chip bar (horizontal scroll)
        HorizontalScrollView chipScroll = new HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams chipScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipScrollLp.bottomMargin = dp(density, 10);
        chipScroll.setLayoutParams(chipScrollLp);

        final LinearLayout chipRow = new LinearLayout(activity);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(chipRow);
        root.addView(chipScroll);

        // Scrollable controls container
        ScrollView bodyScroll = new ScrollView(activity);
        int maxBodyHeight = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.46f);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxBodyHeight);
        bodyScroll.setLayoutParams(scrollLp);

        final LinearLayout bodyContainer = new LinearLayout(activity);
        bodyContainer.setOrientation(LinearLayout.VERTICAL);
        bodyScroll.addView(bodyContainer);
        root.addView(bodyScroll);

        // Rebuild tab chips and body on selection
        final Runnable[] renderAll = new Runnable[1];
        renderAll[0] = new Runnable() {
            @Override
            public void run() {
                chipRow.removeAllViews();
                GlassSurface[] surfaces = GlassSurface.values();
                for (int i = 0; i < surfaces.length; i++) {
                    final int idx = i;
                    boolean selected = (selectedTabIndex == idx);
                    Button chip = makePillButton(
                            activity,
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
                            renderAll[0].run();
                        }
                    });
                    chipRow.addView(chip);
                }

                if (LiquidGlassConfig.PATCH_MAGNIFIER_LENS_INSTALLED) {
                    boolean selected = (selectedTabIndex == TAB_LENS);
                    Button lensChip = makePillButton(
                            activity,
                            "拡大レンズ",
                            selected ? accentColor : cardBg,
                            selected ? Color.WHITE : textPrimary,
                            density
                    );
                    lensChip.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            selectedTabIndex = TAB_LENS;
                            renderAll[0].run();
                        }
                    });
                    chipRow.addView(lensChip);
                }

                bodyContainer.removeAllViews();
                if (selectedTabIndex == TAB_LENS && LiquidGlassConfig.PATCH_MAGNIFIER_LENS_INSTALLED) {
                    buildLensPanel(activity, bodyContainer, cardBg, strokeCol, textPrimary, textSecondary, density);
                } else {
                    int idx = Math.max(0, Math.min(surfaces.length - 1, selectedTabIndex));
                    buildSurfacePanel(
                            activity,
                            bodyContainer,
                            surfaces[idx],
                            cardBg,
                            strokeCol,
                            textPrimary,
                            textSecondary,
                            accentColor,
                            density,
                            renderAll[0]
                    );
                }

                // Global & footer card
                buildGlobalCard(activity, bodyContainer, cardBg, strokeCol, textPrimary, textSecondary, density, renderAll[0]);
            }
        };
        renderAll[0].run();

        dialog.setContentView(root);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawableResource(android.R.color.transparent);
            win.setGravity(Gravity.BOTTOM);
            win.setDimAmount(0.18f); // Low dim so live background glass stays clearly visible
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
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
            final Runnable rerender
    ) {
        final SurfaceOpticsConfig cfg = LiquidGlassConfig.getSurfaceConfig(surface);

        LinearLayout card = makeCard(ctx, cardBg, strokeCol, density);

        // Surface enable toggle
        addSwitchRow(ctx, card, surface.displayNameJa + " を Liquid Glass 化", cfg.enabled, textPrimary, density,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        cfg.enabled = isChecked;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // Per-surface preset buttons
        LinearLayout presetRow = new LinearLayout(ctx);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(density, 4);
        prLp.bottomMargin = dp(density, 8);
        presetRow.setLayoutParams(prLp);

        String[][] presets = {
                {"Clear", "clear"},
                {"Thick", "thick"},
                {"Subtle", "subtle"},
                {"Default", "default"}
        };
        for (final String[] pr : presets) {
            Button b = makePillButton(ctx, pr[0], (accentColor & 0x00FFFFFF) | 0x26000000, accentColor, density);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = dp(density, 4);
            b.setLayoutParams(blp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    LiquidGlassConfig.applyPresetToSurface(surface, pr[1]);
                    rerender.run();
                }
            });
            presetRow.addView(b);
        }
        card.addView(presetRow);

        // 1a. Transparency (Light mode)
        addSliderRow(ctx, card, "1. 透明度 (ライトモード)", Math.round(cfg.lightAlpha * 100f), 0, 85, "%",
                textPrimary, textSecondary, density, new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        cfg.lightAlpha = value / 100.0f;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 1b. Transparency (Dark mode)
        addSliderRow(ctx, card, "1. 透明度 (ダークモード)", Math.round(cfg.darkAlpha * 100f), 0, 85, "%",
                textPrimary, textSecondary, density, new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        cfg.darkAlpha = value / 100.0f;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 2. Blur radius (dp)
        addSliderRow(ctx, card, "2. ぼかし量 (Blur)", Math.round(cfg.blurRadiusDp), 0, 44, " dp",
                textPrimary, textSecondary, density, new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        cfg.blurRadiusDp = (float) value;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 3. Refraction strength (0.00 .. 2.00)
        addFloatSliderRow(ctx, card, "3. 歪み度 (屈折強度)", cfg.refractionStrength, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, density, new FloatConsumer() {
                    @Override
                    public void accept(float value) {
                        cfg.refractionStrength = value;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 4. Refraction displacement (0 .. 56 dp safety capped)
        addSliderRow(ctx, card, "4. 歪み度 (曲がり幅 / 上限56dp)", Math.round(cfg.refractionDispDp), 0, 56, " dp",
                textPrimary, textSecondary, density, new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        cfg.refractionDispDp = (float) value;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 5. Specular / glossy rim
        addFloatSliderRow(ctx, card, "5. 反射・光沢度 (立体リム)", cfg.specularIntensity, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, density, new FloatConsumer() {
                    @Override
                    public void accept(float value) {
                        cfg.specularIntensity = value;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 6. Fresnel edge glow
        addFloatSliderRow(ctx, card, "6. 縁の発光 (フレネル)", cfg.fresnelIntensity, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, density, new FloatConsumer() {
                    @Override
                    public void accept(float value) {
                        cfg.fresnelIntensity = value;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 7. Chromatic aberration strength
        addFloatSliderRow(ctx, card, "7. 虹色の色収差 (強度)", cfg.chromaticAberration, 0f, 2.0f, 0.05f, "",
                textPrimary, textSecondary, density, new FloatConsumer() {
                    @Override
                    public void accept(float value) {
                        cfg.chromaticAberration = value;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        // 8. Full 7-color spectrum dispersion toggle
        addSwitchRow(ctx, card, "8. 7色フルスペクトル分光 (OFF: 簡易RGB)", cfg.fullSpectrumChroma, textPrimary, density,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        cfg.fullSpectrumChroma = isChecked;
                        LiquidGlassConfig.updateSurfaceConfig(surface, cfg);
                    }
                });

        parent.addView(card);
    }

    private static void buildLensPanel(
            Context ctx,
            LinearLayout parent,
            int cardBg,
            int strokeCol,
            int textPrimary,
            int textSecondary,
            float density
    ) {
        LinearLayout card = makeCard(ctx, cardBg, strokeCol, density);

        addSwitchRow(ctx, card, "iOS 26 風 拡大レンズを有効化", LiquidGlassConfig.getLensEnabledPref(), textPrimary, density,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        LiquidGlassConfig.setLensEnabled(isChecked);
                    }
                });

        addSliderRow(ctx, card, "レンズサイズ", LiquidGlassConfig.getLensSizePercent(), 80, 160, "%",
                textPrimary, textSecondary, density, new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        LiquidGlassConfig.setLensSizePercent(value);
                    }
                });

        addSliderRow(ctx, card, "レンズぼかし量", Math.round(LiquidGlassConfig.getLensBlurDp()), 0, 32, " dp",
                textPrimary, textSecondary, density, new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        LiquidGlassConfig.setLensBlurDp((float) value);
                    }
                });

        addSliderRow(ctx, card, "レンズ透明度", LiquidGlassConfig.getLensAlphaPercent(), 0, 65, "%",
                textPrimary, textSecondary, density, new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        LiquidGlassConfig.setLensAlphaPercent(value);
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
            float density,
            final Runnable rerender
    ) {
        LinearLayout card = makeCard(ctx, cardBg, strokeCol, density);

        addSwitchRow(ctx, card, "公式 Floating Tab Bar を強制有効化 (再起動反映)",
                LiquidGlassConfig.getFloatingTabBarPref(), textPrimary, density,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        LiquidGlassConfig.setFloatingTabBarEnabled(isChecked);
                    }
                });

        addSwitchRow(ctx, card, "高フレームレート背景キャプチャ (60fps)",
                LiquidGlassConfig.isHighQualityBackdrop(), textPrimary, density,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        LiquidGlassConfig.setHighQualityBackdrop(isChecked);
                    }
                });

        if (LiquidGlassConfig.PATCH_FORCE_BOTTOM_NAV_INSTALLED) {
            addSwitchRow(ctx, card, "タブレット常時下部ナビバー (再起動反映)",
                    LiquidGlassConfig.isForceBottomNavBarActive(), textPrimary, density,
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                            LiquidGlassConfig.setForceBottomNavEnabled(isChecked);
                        }
                    });
        }

        Button resetBtn = makePillButton(ctx, "すべてのサーフェス設定を初期化", 0x26E53935, 0xFFE53935, density);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(density, 8);
        resetBtn.setLayoutParams(rlp);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LiquidGlassConfig.resetAllToDefaults();
                rerender.run();
            }
        });
        card.addView(resetBtn);

        TextView hint = new TextView(ctx);
        hint.setText("ヒント: 画面のどこでも3本指タップ、または下部ナビバー長押しでいつでもこの設定画面を開けます。");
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
            float density,
            CompoundButton.OnCheckedChangeListener listener
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(density, 4), 0, dp(density, 4));

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);

        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);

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
            float density,
            final IntConsumer onChanged
    ) {
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(0, dp(density, 4), 0, 0);

        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(textPrimary);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(lbl);

        final TextView val = new TextView(ctx);
        val.setText(current + suffix);
        val.setTextColor(textSecondary);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        header.addView(val);
        parent.addView(header);

        SeekBar sb = new SeekBar(ctx);
        sb.setMax(Math.max(1, max - min));
        sb.setProgress(Math.max(0, Math.min(max - min, current - min)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                val.setText(v + suffix);
                if (fromUser) {
                    onChanged.accept(v);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(sb);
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
            float density,
            final FloatConsumer onChanged
    ) {
        final int steps = Math.max(1, Math.round((max - min) / step));
        int initial = Math.max(0, Math.min(steps, Math.round((current - min) / step)));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(0, dp(density, 4), 0, 0);

        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(textPrimary);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(lbl);

        final TextView val = new TextView(ctx);
        val.setText(String.format(Locale.US, "%.2f%s", current, suffix));
        val.setTextColor(textSecondary);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        header.addView(val);
        parent.addView(header);

        SeekBar sb = new SeekBar(ctx);
        sb.setMax(steps);
        sb.setProgress(initial);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float v = min + progress * step;
                val.setText(String.format(Locale.US, "%.2f%s", v, suffix));
                if (fromUser) {
                    onChanged.accept(v);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(sb);
    }

    private static Button makePillButton(Context ctx, String text, int bg, int fg, float density) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(density, 12), dp(density, 7), dp(density, 12), dp(density, 7));
        b.setBackground(roundRect(bg, 0, dp(density, 18), 0));
        return b;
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

    private interface IntConsumer {
        void accept(int value);
    }

    private interface FloatConsumer {
        void accept(float value);
    }
}
