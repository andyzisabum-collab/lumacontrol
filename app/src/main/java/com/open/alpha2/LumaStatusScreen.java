package com.open.alpha2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Native on-robot status screen styled to match both Luma Control 3.1 web
 * interface themes (Dark Obsidian Glass & Light White/Golden-Orange Glass).
 *
 * Uses pure Android framework Views/Drawables for full API 19+ compatibility.
 */
final class LumaStatusScreen {

    // Exact Luma Control 3.1 dark palette (mirrors assets/web/style.css)
    static final int BG_OBSIDIAN = 0xFF090B10;
    private static final int DARK_BRAND_TOP = 0xE0242E4A;
    private static final int DARK_BRAND_MID = 0xEB13192A;
    private static final int DARK_BRAND_BOT = 0xF20D1220;
    private static final int DARK_BRAND_RIM = 0x3DBFD9FE;
    private static final int DARK_GLASS_TOP = 0x1EFFFFFF;
    private static final int DARK_GLASS_MID = 0x0BFFFFFF;
    private static final int DARK_GLASS_BOT = 0x880F172A;
    private static final int DARK_GLASS_RIM = 0x29FFFFFF;
    private static final int DARK_WELL_BG = 0xCC0D111A;
    private static final int DARK_WELL_BORDER = 0x3893C5FD;
    private static final int DARK_TILE_BG = 0x14FFFFFF;
    private static final int DARK_TILE_BORDER = 0x1FFFFFFF;
    private static final int DARK_TEXT_PRIMARY = 0xFFF5F7FA;
    private static final int DARK_TEXT_MUTED = 0xFF98A1B3;
    private static final int DARK_CONTROL_SUB = 0xE0BFDBFE;
    private static final int DARK_ACCENT_BLUE = 0xFF93C5FD;
    private static final int DARK_ACCENT_VIOLET = 0xFFC4B5FD;
    private static final int DARK_STATUS_OK = 0xFF86EFAC;
    private static final int DARK_STATUS_OK_BG = 0x1F86EFAC;
    private static final int DARK_STATUS_OK_BORDER = 0x5286EFAC;
    private static final int DARK_STATUS_WARN = 0xFFFCD34D;
    private static final int DARK_STATUS_ALERT = 0xFFFDA4AF;
    private static final int DARK_PILL_BG = 0x2693C5FD;
    private static final int DARK_PILL_BORDER = 0x5593C5FD;
    private static final int DARK_BTN_INK = 0xFF0B1220;
    private static final int DARK_FOOTER = 0x8898A1B3;

    // Exact Luma Control 3.1 light palette (mirrors html[data-theme="light"] in assets/web/style.css)
    static final int BG_LIGHT_CREAM = 0xFFFFF4E0;
    private static final int LIGHT_BRAND_TOP = 0xFFFBBF24;
    private static final int LIGHT_BRAND_MID = 0xFFF59E0B;
    private static final int LIGHT_BRAND_BOT = 0xFFEA580C;
    private static final int LIGHT_BRAND_RIM = 0xC7FFFFFF;
    private static final int LIGHT_GLASS_TOP = 0xC7FFFFFF;
    private static final int LIGHT_GLASS_MID = 0x8FFFFCF5;
    private static final int LIGHT_GLASS_BOT = 0x7AFFF1D6;
    private static final int LIGHT_GLASS_RIM = 0xEBFFFFFF;
    private static final int LIGHT_WELL_BG = 0xD4FFFFFF;
    private static final int LIGHT_WELL_BORDER = 0x55F59E0B;
    private static final int LIGHT_TILE_BG = 0xB8FFFFFF;
    private static final int LIGHT_TILE_BORDER = 0x48F59E0B;
    private static final int LIGHT_TEXT_PRIMARY = 0xFF3B2611;
    private static final int LIGHT_TEXT_MUTED = 0xFF84603C;
    private static final int LIGHT_CONTROL_SUB = 0xF2FFFBEB;
    private static final int LIGHT_ACCENT_AMBER = 0xFFC2410C;
    private static final int LIGHT_ACCENT_ORANGE = 0xFFEA580C;
    private static final int LIGHT_STATUS_OK = 0xFFC27803;
    private static final int LIGHT_STATUS_OK_BG = 0x26F59E0B;
    private static final int LIGHT_STATUS_OK_BORDER = 0x6BF59E0B;
    private static final int LIGHT_STATUS_WARN = 0xFFD97706;
    private static final int LIGHT_STATUS_ALERT = 0xFFDC2626;
    private static final int LIGHT_PILL_BG = 0xE0FFFFFF;
    private static final int LIGHT_PILL_BORDER = 0x6BF59E0B;
    private static final int LIGHT_BTN_INK = 0xFFFFFFFF;
    private static final int LIGHT_FOOTER = 0x9984603C;

    private final float density;
    private boolean lightMode = false;

    final View rootView;
    final TextView panelLinkView;

    private final FrameLayout hostView;
    private final AmbientGlowView ambientGlowView;
    private final LinearLayout brandPill;
    private final LumaOrbView orbView;
    private final TextView wordmarkView;
    private final TextView controlLabelView;
    private final TextView versionPillView;
    private final LinearLayout onlinePill;
    private final View onlineDot;
    private final TextView onlineText;
    private final TextView subtitleView;
    private final LinearLayout urlCard;
    private final TextView urlLabelView;
    private final TextView tapHintView;
    private final Button copyBtn;
    private final LinearLayout sensorCard;
    private final TextView sensorLabelView;
    private final LinearLayout sonarTile;
    private final TextView sonarTileLabel;
    private final TextView sonarValueView;
    private final LinearLayout pirTile;
    private final TextView pirTileLabel;
    private final TextView pirValueView;
    private final LinearLayout modeTile;
    private final TextView modeTileLabel;
    private final TextView sensorModeView;
    private final TextView footerView;

    private String lastWallSensorMode = "sonar";
    private int lastSonarCm = -1;
    private int lastPirState = -1;

    LumaStatusScreen(Context context, String initialUrl, View.OnClickListener copyAction) {
        this.density = context.getResources().getDisplayMetrics().density;
        final Typeface lumaFont = loadLumaFont(context);
        final Typeface lumaBold = lumaFont != null ? Typeface.create(lumaFont, Typeface.BOLD) : Typeface.DEFAULT_BOLD;

        hostView = new FrameLayout(context);

        ambientGlowView = new AmbientGlowView(context);
        hostView.addView(ambientGlowView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Color.TRANSPARENT);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(density, 20), dp(density, 24), dp(density, 20), dp(density, 24));

        // ---- Top brand row: Liquid-glass LUMA pill + ONLINE pill ----
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(density, 18);
        header.setLayoutParams(headerLp);

        brandPill = new LinearLayout(context);
        brandPill.setOrientation(LinearLayout.HORIZONTAL);
        brandPill.setGravity(Gravity.CENTER_VERTICAL);
        brandPill.setPadding(dp(density, 10), dp(density, 8), dp(density, 14), dp(density, 8));
        LinearLayout.LayoutParams brandPillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brandPill.setLayoutParams(brandPillLp);

        orbView = new LumaOrbView(context);
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(dp(density, 38), dp(density, 38));
        orbLp.rightMargin = dp(density, 11);
        brandPill.addView(orbView, orbLp);

        LinearLayout brandStack = new LinearLayout(context);
        brandStack.setOrientation(LinearLayout.VERTICAL);

        wordmarkView = new TextView(context);
        wordmarkView.setText("LUMA");
        wordmarkView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        wordmarkView.setTextColor(Color.WHITE);
        wordmarkView.setTypeface(lumaBold);
        if (Build.VERSION.SDK_INT >= 21) {
            wordmarkView.setLetterSpacing(0.16f);
        }
        wordmarkView.setIncludeFontPadding(false);
        brandStack.addView(wordmarkView);

        LinearLayout subRow = new LinearLayout(context);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(0, dp(density, 2), 0, 0);

        controlLabelView = new TextView(context);
        controlLabelView.setText("control");
        controlLabelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        controlLabelView.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        if (Build.VERSION.SDK_INT >= 21) {
            controlLabelView.setLetterSpacing(0.10f);
        }
        subRow.addView(controlLabelView);

        versionPillView = new TextView(context);
        versionPillView.setText("3.1");
        versionPillView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        versionPillView.setTypeface(lumaBold);
        versionPillView.setPadding(dp(density, 6.5f), dp(density, 1.5f), dp(density, 6.5f), dp(density, 1.5f));
        LinearLayout.LayoutParams vpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vpLp.leftMargin = dp(density, 6);
        subRow.addView(versionPillView, vpLp);

        brandStack.addView(subRow);
        brandPill.addView(brandStack);
        header.addView(brandPill);

        View spacer = new View(context);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        onlinePill = new LinearLayout(context);
        onlinePill.setOrientation(LinearLayout.HORIZONTAL);
        onlinePill.setGravity(Gravity.CENTER_VERTICAL);
        onlinePill.setPadding(dp(density, 10), dp(density, 5), dp(density, 10), dp(density, 5));

        onlineDot = new View(context);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(density, 7), dp(density, 7));
        dotLp.rightMargin = dp(density, 6);
        onlinePill.addView(onlineDot, dotLp);

        onlineText = new TextView(context);
        onlineText.setText("ONLINE");
        onlineText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        onlineText.setTypeface(lumaBold);
        if (Build.VERSION.SDK_INT >= 21) {
            onlineText.setLetterSpacing(0.08f);
        }
        onlinePill.addView(onlineText);
        header.addView(onlinePill);

        content.addView(header);

        // ---- Subtitle ----
        subtitleView = new TextView(context);
        subtitleView.setText("Open this address in a browser on the same Wi-Fi network");
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subtitleView.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        subtitleView.setLineSpacing(dp(density, 2), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = dp(density, 16);
        subtitleView.setLayoutParams(subLp);
        content.addView(subtitleView);

        // ---- Main frosted-glass Panel URL card ----
        urlCard = makeGlassCard(context, density);

        urlLabelView = makeSectionLabel(context, density, lumaBold, "CONTROL PANEL URL");
        urlCard.addView(urlLabelView);

        panelLinkView = new TextView(context);
        panelLinkView.setText(initialUrl);
        panelLinkView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        panelLinkView.setTypeface(lumaBold);
        panelLinkView.setGravity(Gravity.CENTER);
        panelLinkView.setPadding(dp(density, 14), dp(density, 18), dp(density, 14), dp(density, 18));
        panelLinkView.setLineSpacing(dp(density, 3), 1f);
        panelLinkView.setContentDescription("Luma Control URL, tap to copy");
        panelLinkView.setOnClickListener(copyAction);
        urlCard.addView(panelLinkView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        btnRow.setPadding(0, dp(density, 12), 0, 0);

        tapHintView = new TextView(context);
        tapHintView.setText("Tap URL or button to copy");
        tapHintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tapHintView.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        tapHintView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnRow.addView(tapHintView);

        copyBtn = makeLumaPrimaryButton(context, density, lumaBold, "Copy URL");
        copyBtn.setContentDescription("Copy Luma Control URL");
        copyBtn.setOnClickListener(copyAction);
        btnRow.addView(copyBtn);

        urlCard.addView(btnRow);
        content.addView(urlCard);

        // ---- Live safety sensor telemetry card (500 ms UI refresh when visible) ----
        sensorCard = makeGlassCard(context, density);
        sensorLabelView = makeSectionLabel(context, density, lumaBold, "LIVE WALL SENSORS · 0.5S SYNC");
        sensorCard.addView(sensorLabelView);

        LinearLayout tilesRow = new LinearLayout(context);
        tilesRow.setOrientation(LinearLayout.HORIZONTAL);
        tilesRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        MiniTile sonar = addMiniTile(context, density, lumaBold, lumaFont, tilesRow, "SONAR", "-- cm", true);
        sonarTile = sonar.container;
        sonarTileLabel = sonar.label;
        sonarValueView = sonar.value;

        MiniTile pir = addMiniTile(context, density, lumaBold, lumaFont, tilesRow, "PIR", "STANDBY", true);
        pirTile = pir.container;
        pirTileLabel = pir.label;
        pirValueView = pir.value;

        MiniTile mode = addMiniTile(context, density, lumaBold, lumaFont, tilesRow, "MODE", "SONAR", false);
        modeTile = mode.container;
        modeTileLabel = mode.label;
        sensorModeView = mode.value;

        sensorCard.addView(tilesRow);
        content.addView(sensorCard);

        // ---- Subtle bottom brand note ----
        footerView = new TextView(context);
        footerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        footerView.setGravity(Gravity.CENTER);
        footerView.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footLp.topMargin = dp(density, 4);
        content.addView(footerView, footLp);

        scrollView.addView(content);
        hostView.addView(scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        this.rootView = hostView;
        setTheme("dark");
    }

    /** Switches the entire on-robot status screen between Dark and Light Luma Control themes. */
    void setTheme(String theme) {
        boolean light = "light".equals(theme);
        this.lightMode = light;

        hostView.setBackgroundColor(light ? BG_LIGHT_CREAM : BG_OBSIDIAN);
        ambientGlowView.setLightMode(light);
        orbView.setLightMode(light);

        // Brand pill (exact match to web header lockup)
        GradientDrawable brandBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                light
                        ? new int[]{LIGHT_BRAND_TOP, LIGHT_BRAND_MID, LIGHT_BRAND_BOT}
                        : new int[]{DARK_BRAND_TOP, DARK_BRAND_MID, DARK_BRAND_BOT});
        brandBg.setCornerRadius(dp(density, 18f));
        brandBg.setStroke(Math.max(1, dp(density, 1f)), light ? LIGHT_BRAND_RIM : DARK_BRAND_RIM);
        brandPill.setBackground(brandBg);

        wordmarkView.setTextColor(Color.WHITE);
        controlLabelView.setTextColor(light ? LIGHT_CONTROL_SUB : DARK_CONTROL_SUB);
        versionPillView.setTextColor(light ? LIGHT_ACCENT_AMBER : DARK_ACCENT_BLUE);
        versionPillView.setBackground(makeRounded(density,
                light ? LIGHT_PILL_BG : DARK_PILL_BG,
                light ? LIGHT_PILL_BORDER : DARK_PILL_BORDER,
                99f));

        // Online pill
        onlinePill.setBackground(makeRounded(density,
                light ? LIGHT_STATUS_OK_BG : DARK_STATUS_OK_BG,
                light ? LIGHT_STATUS_OK_BORDER : DARK_STATUS_OK_BORDER,
                99f));
        onlineDot.setBackground(makeRounded(density, light ? LIGHT_STATUS_OK : DARK_STATUS_OK, 0, 99f));
        onlineText.setTextColor(light ? LIGHT_STATUS_OK : DARK_STATUS_OK);

        // Text hierarchy
        int muted = light ? LIGHT_TEXT_MUTED : DARK_TEXT_MUTED;
        subtitleView.setTextColor(muted);
        urlLabelView.setTextColor(muted);
        sensorLabelView.setTextColor(muted);
        tapHintView.setTextColor(muted);
        sonarTileLabel.setTextColor(muted);
        pirTileLabel.setTextColor(muted);
        modeTileLabel.setTextColor(muted);

        // Glass cards
        GradientDrawable urlCardBg = makeGlassDrawable(density, light);
        urlCard.setBackground(urlCardBg);
        GradientDrawable sensorCardBg = makeGlassDrawable(density, light);
        sensorCard.setBackground(sensorCardBg);

        // URL well
        panelLinkView.setTextColor(light ? LIGHT_ACCENT_AMBER : DARK_ACCENT_BLUE);
        panelLinkView.setBackground(makeRounded(density,
                light ? LIGHT_WELL_BG : DARK_WELL_BG,
                light ? LIGHT_WELL_BORDER : DARK_WELL_BORDER,
                14f));

        // Primary Copy URL button
        copyBtn.setTextColor(light ? LIGHT_BTN_INK : DARK_BTN_INK);
        copyBtn.setBackground(primaryButtonBg(density, light));

        // Sensor tiles
        int tileBg = light ? LIGHT_TILE_BG : DARK_TILE_BG;
        int tileBorder = light ? LIGHT_TILE_BORDER : DARK_TILE_BORDER;
        sonarTile.setBackground(makeRounded(density, tileBg, tileBorder, 12f));
        pirTile.setBackground(makeRounded(density, tileBg, tileBorder, 12f));
        modeTile.setBackground(makeRounded(density, tileBg, tileBorder, 12f));

        // Footer
        footerView.setText(light
                ? "Luma Control 3.1 · Light Glass Interface"
                : "Luma Control 3.1 · Dark Glass Interface");
        footerView.setTextColor(light ? LIGHT_FOOTER : DARK_FOOTER);

        // Re-apply theme-aware colors to current live sensor readings immediately
        updateSensors(lastWallSensorMode, lastSonarCm, lastPirState);
    }

    boolean isLightMode() {
        return lightMode;
    }

    /** Updates the live Sonar / PIR / Mode mini-tiles on the robot's screen. */
    void updateSensors(String wallSensorMode, int sonarCm, int pirState) {
        String mode = wallSensorMode == null ? "sonar" : wallSensorMode;
        this.lastWallSensorMode = mode;
        this.lastSonarCm = sonarCm;
        this.lastPirState = pirState;

        int muted = lightMode ? LIGHT_TEXT_MUTED : DARK_TEXT_MUTED;
        int accentMain = lightMode ? LIGHT_ACCENT_AMBER : DARK_ACCENT_BLUE;
        int accentMode = lightMode ? LIGHT_ACCENT_ORANGE : DARK_ACCENT_VIOLET;
        int ok = lightMode ? LIGHT_STATUS_OK : DARK_STATUS_OK;
        int warn = lightMode ? LIGHT_STATUS_WARN : DARK_STATUS_WARN;
        int alert = lightMode ? LIGHT_STATUS_ALERT : DARK_STATUS_ALERT;

        if ("pir".equals(mode)) {
            sensorModeView.setText("PIR");
            sensorModeView.setTextColor(accentMode);
            sonarValueView.setText("OFF");
            sonarValueView.setTextColor(muted);
        } else if ("camera".equals(mode)) {
            sensorModeView.setText("CAM ONLY");
            sensorModeView.setTextColor(muted);
            sonarValueView.setText("OFF");
            sonarValueView.setTextColor(muted);
        } else {
            sensorModeView.setText("SONAR");
            sensorModeView.setTextColor(accentMain);
            if (sonarCm > 0) {
                sonarValueView.setText(sonarCm + " cm");
                if (sonarCm <= 40) {
                    sonarValueView.setTextColor(alert);
                } else if (sonarCm <= 60) {
                    sonarValueView.setTextColor(warn);
                } else {
                    sonarValueView.setTextColor(ok);
                }
            } else if (sonarCm == 0) {
                sonarValueView.setText("CLEAR");
                sonarValueView.setTextColor(ok);
            } else {
                sonarValueView.setText("-- cm");
                sonarValueView.setTextColor(accentMain);
            }
        }

        if ("pir".equals(mode)) {
            if (pirState == 1) {
                pirValueView.setText("MOTION");
                pirValueView.setTextColor(alert);
            } else if (pirState == 0) {
                pirValueView.setText("CLEAR");
                pirValueView.setTextColor(ok);
            } else {
                pirValueView.setText("ARMED");
                pirValueView.setTextColor(warn);
            }
        } else {
            pirValueView.setText("OFF");
            pirValueView.setTextColor(muted);
        }
    }

    private static final class MiniTile {
        final LinearLayout container;
        final TextView label;
        final TextView value;

        MiniTile(LinearLayout container, TextView label, TextView value) {
            this.container = container;
            this.label = label;
            this.value = value;
        }
    }

    private static MiniTile addMiniTile(Context context, float density, Typeface bold, Typeface regular,
                                        LinearLayout parent, String label, String initialVal,
                                        boolean addEndMargin) {
        LinearLayout tile = new LinearLayout(context);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(density, 10), dp(density, 10), dp(density, 10), dp(density, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (addEndMargin) lp.rightMargin = dp(density, 8);
        tile.setLayoutParams(lp);

        TextView lbl = new TextView(context);
        lbl.setText(label);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        lbl.setTypeface(bold);
        if (Build.VERSION.SDK_INT >= 21) lbl.setLetterSpacing(0.10f);
        tile.addView(lbl);

        TextView val = new TextView(context);
        val.setText(initialVal);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        val.setTypeface(bold != null ? bold : (regular != null ? regular : Typeface.DEFAULT_BOLD));
        val.setSingleLine(true);
        val.setPadding(0, dp(density, 4), 0, 0);
        tile.addView(val);

        parent.addView(tile);
        return new MiniTile(tile, lbl, val);
    }

    private static LinearLayout makeGlassCard(Context context, float density) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(density, 16), dp(density, 15), dp(density, 16), dp(density, 15));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(density, 14);
        card.setLayoutParams(lp);
        return card;
    }

    private static GradientDrawable makeGlassDrawable(float density, boolean light) {
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                light
                        ? new int[]{LIGHT_GLASS_TOP, LIGHT_GLASS_MID, LIGHT_GLASS_BOT}
                        : new int[]{DARK_GLASS_TOP, DARK_GLASS_MID, DARK_GLASS_BOT});
        bg.setCornerRadius(dp(density, 18f));
        bg.setStroke(Math.max(1, dp(density, 1f)), light ? LIGHT_GLASS_RIM : DARK_GLASS_RIM);
        return bg;
    }

    private static TextView makeSectionLabel(Context context, float density, Typeface bold, String text) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        label.setTypeface(bold);
        if (Build.VERSION.SDK_INT >= 21) {
            label.setLetterSpacing(0.11f);
        }
        label.setPadding(0, 0, 0, dp(density, 10));
        return label;
    }

    private static Button makeLumaPrimaryButton(Context context, float density, Typeface bold, String text) {
        Button b = new Button(context);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(bold);
        b.setMinWidth(dp(density, 48));
        b.setMinHeight(dp(density, 48));
        b.setMinimumWidth(dp(density, 48));
        b.setMinimumHeight(dp(density, 48));
        b.setPadding(dp(density, 18), dp(density, 10), dp(density, 18), dp(density, 10));
        if (Build.VERSION.SDK_INT >= 21) {
            b.setBackgroundTintList(null);
            b.setStateListAnimator(null);
            b.setElevation(0f);
        }
        return b;
    }

    private static Drawable primaryButtonBg(float density, boolean light) {
        StateListDrawable states = new StateListDrawable();
        if (light) {
            GradientDrawable pressed = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFFFCD34D, 0xFFFB923C, 0xFFEA580C});
            pressed.setCornerRadius(dp(density, 99f));
            pressed.setStroke(Math.max(1, dp(density, 1f)), 0xCCFFFFFF);

            GradientDrawable normal = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFFFBBF24, 0xFFF59E0B, 0xFFEA580C});
            normal.setCornerRadius(dp(density, 99f));
            normal.setStroke(Math.max(1, dp(density, 1f)), 0xB8FFFFFF);

            states.addState(new int[]{android.R.attr.state_pressed}, pressed);
            states.addState(new int[]{}, normal);
        } else {
            GradientDrawable pressed = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xFFDBE7FA, 0xFFC6D7F4});
            pressed.setCornerRadius(dp(density, 99f));
            pressed.setStroke(Math.max(1, dp(density, 1f)), 0x99FFFFFF);

            GradientDrawable normal = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xFFFFFFFF, 0xFFE5EDFB});
            normal.setCornerRadius(dp(density, 99f));
            normal.setStroke(Math.max(1, dp(density, 1f)), 0xAAFFFFFF);

            states.addState(new int[]{android.R.attr.state_pressed}, pressed);
            states.addState(new int[]{}, normal);
        }
        return states;
    }

    private static GradientDrawable makeRounded(float density, int fillColor, int strokeColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(dp(density, radiusDp));
        if (strokeColor != 0) d.setStroke(Math.max(1, dp(density, 1f)), strokeColor);
        return d;
    }

    private static Typeface loadLumaFont(Context context) {
        try {
            return Typeface.createFromAsset(context.getAssets(), "web/fonts/plus_jakarta_sans.ttf");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int dp(float density, float value) {
        return Math.round(value * density);
    }

    /** Soft radial-glow backdrop mirroring Luma Control 3.1 dark & light mode CSS. */
    private static final class AmbientGlowView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean lightMode = false;
        private int lastW = -1;
        private int lastH = -1;
        private boolean lastMode = false;
        private LinearGradient lightBase;
        private RadialGradient glow1;
        private RadialGradient glow2;
        private RadialGradient glow3;
        private RadialGradient glowPearl;

        AmbientGlowView(Context context) {
            super(context);
        }

        void setLightMode(boolean light) {
            if (this.lightMode != light) {
                this.lightMode = light;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (w != lastW || h != lastH || lightMode != lastMode) {
                lastW = w;
                lastH = h;
                lastMode = lightMode;
                float rMax = Math.max(w, h);
                if (lightMode) {
                    lightBase = new LinearGradient(
                            0, 0, w, h,
                            new int[]{0xFFFFFDF9, 0xFFFFF4E0, 0xFFFFEBD0},
                            new float[]{0f, 0.44f, 1f},
                            Shader.TileMode.CLAMP);
                    glow1 = new RadialGradient(
                            w * 0.12f, h * 0.08f, rMax * 0.56f,
                            new int[]{0x4DFB923C, 0x00FB923C}, null, Shader.TileMode.CLAMP);
                    glow2 = new RadialGradient(
                            w * 0.88f, h * 0.18f, rMax * 0.54f,
                            new int[]{0x52FBBF24, 0x00FBBF24}, null, Shader.TileMode.CLAMP);
                    glow3 = new RadialGradient(
                            w * 0.50f, h * 0.94f, rMax * 0.58f,
                            new int[]{0x38F97316, 0x00F97316}, null, Shader.TileMode.CLAMP);
                    glowPearl = new RadialGradient(
                            w * 0.72f, h * 0.52f, rMax * 0.40f,
                            new int[]{0xE0FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
                } else {
                    lightBase = null;
                    glow1 = new RadialGradient(
                            w * 0.14f, h * 0.10f, rMax * 0.62f,
                            new int[]{0x3293C5FD, 0x0093C5FD}, null, Shader.TileMode.CLAMP);
                    glow2 = new RadialGradient(
                            w * 0.86f, h * 0.22f, rMax * 0.56f,
                            new int[]{0x28C4B5FD, 0x00C4B5FD}, null, Shader.TileMode.CLAMP);
                    glow3 = new RadialGradient(
                            w * 0.50f, h * 0.94f, rMax * 0.60f,
                            new int[]{0x1D38BDF8, 0x0038BDF8}, null, Shader.TileMode.CLAMP);
                    glowPearl = null;
                }
            }
            if (lightMode && lightBase != null) {
                paint.setShader(lightBase);
                canvas.drawRect(0, 0, w, h, paint);
            } else {
                canvas.drawColor(BG_OBSIDIAN);
            }
            paint.setShader(glow1);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(glow2);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(glow3);
            canvas.drawRect(0, 0, w, h, paint);
            if (glowPearl != null) {
                paint.setShader(glowPearl);
                canvas.drawRect(0, 0, w, h, paint);
            }
            paint.setShader(null);
        }
    }

    /** Crisp Canvas rendering of the Luma Control 3.1 orb emblem (blue in dark, sunlit yellow in light). */
    private static final class LumaOrbView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path star = new Path();
        private boolean lightMode = false;
        private int lastSize = -1;
        private boolean lastMode = false;
        private RadialGradient orbGrad;

        LumaOrbView(Context context) {
            super(context);
        }

        void setLightMode(boolean light) {
            if (this.lightMode != light) {
                this.lightMode = light;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            int size = Math.round(Math.min(w, h));
            if (size <= 0) return;
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = size * 0.5f;

            if (size != lastSize || lightMode != lastMode) {
                lastSize = size;
                lastMode = lightMode;
                if (lightMode) {
                    // Sunlit light-yellow radial gradient matching lumaOrbSunM in index.html
                    orbGrad = new RadialGradient(
                            cx, cy, r * 0.70f,
                            new int[]{0xFFFFFEF5, 0xFFFEF9C3, 0xFFFDE68A, 0xFFFCD34D, 0xFFF59E0B},
                            new float[]{0f, 0.32f, 0.64f, 0.88f, 1f},
                            Shader.TileMode.CLAMP);
                } else {
                    orbGrad = new RadialGradient(
                            cx - r * 0.22f, cy - r * 0.26f, r * 1.15f,
                            new int[]{0xFFFFFFFF, 0xFFCFE3FF, 0xFF7C98F8, 0xFF3B4B8C},
                            new float[]{0f, 0.42f, 0.84f, 1f},
                            Shader.TileMode.CLAMP);
                }
            }

            // Outer translucent halo ring
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, size * 0.03f));
            paint.setColor(lightMode ? 0x94FFFBEB : 0x58BFDBFE);
            canvas.drawCircle(cx, cy, r * 0.90f, paint);

            // Inner glowing sphere
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(orbGrad);
            canvas.drawCircle(cx, cy, r * 0.64f, paint);

            // 4-point star sparkle matching web SVG emblem
            float sx = cx - r * 0.18f;
            float sy = cy - r * 0.19f;
            float sr = r * 0.19f;
            float si = sr * 0.26f;
            star.reset();
            star.moveTo(sx, sy - sr);
            star.quadTo(sx + si, sy - si, sx + sr, sy);
            star.quadTo(sx + si, sy + si, sx, sy + sr);
            star.quadTo(sx - si, sy + si, sx - sr, sy);
            star.quadTo(sx - si, sy - si, sx, sy - sr);
            star.close();
            paint.setShader(null);
            paint.setColor(0xEBFFFFFF);
            canvas.drawPath(star, paint);
        }
    }
}
