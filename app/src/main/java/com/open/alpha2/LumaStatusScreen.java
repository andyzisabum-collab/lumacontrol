package com.open.alpha2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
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
 * Native on-robot status screen styled to match the Luma Control 3.1 dark
 * liquid-glass web interface (replacing the legacy light Open Alpha2 screen).
 *
 * Uses pure Android framework Views/Drawables for full API 19+ compatibility.
 */
final class LumaStatusScreen {

    // Exact Luma Control 3.1 dark palette (mirrors assets/web/style.css)
    static final int BG_OBSIDIAN = 0xFF090B10;
    private static final int GLASS_TOP = 0x1EFFFFFF;
    private static final int GLASS_MID = 0x0BFFFFFF;
    private static final int GLASS_BOT = 0x880F172A;
    private static final int GLASS_RIM = 0x29FFFFFF;
    private static final int WELL_BG = 0xCC0D111A;
    private static final int WELL_BORDER = 0x3893C5FD;
    private static final int TILE_BG = 0x14FFFFFF;
    private static final int TILE_BORDER = 0x1FFFFFFF;
    private static final int TEXT_PRIMARY = 0xFFF5F7FA;
    private static final int TEXT_MUTED = 0xFF98A1B3;
    private static final int ACCENT_BLUE = 0xFF93C5FD;
    private static final int ACCENT_VIOLET = 0xFFC4B5FD;
    private static final int STATUS_OK = 0xFF86EFAC;
    private static final int STATUS_OK_BG = 0x1F86EFAC;
    private static final int STATUS_OK_BORDER = 0x5286EFAC;
    private static final int STATUS_WARN = 0xFFFCD34D;
    private static final int STATUS_ALERT = 0xFFFDA4AF;
    private static final int PILL_BLUE_BG = 0x2693C5FD;
    private static final int PILL_BLUE_BORDER = 0x5593C5FD;
    private static final int BTN_DARK_INK = 0xFF0B1220;

    final View rootView;
    final TextView panelLinkView;
    private final TextView sonarValueView;
    private final TextView pirValueView;
    private final TextView sensorModeView;

    LumaStatusScreen(Context context, String initialUrl, View.OnClickListener copyAction) {
        final float density = context.getResources().getDisplayMetrics().density;
        final Typeface lumaFont = loadLumaFont(context);
        final Typeface lumaBold = lumaFont != null ? Typeface.create(lumaFont, Typeface.BOLD) : Typeface.DEFAULT_BOLD;

        FrameLayout host = new FrameLayout(context);
        host.setBackgroundColor(BG_OBSIDIAN);

        // Ambient drifting-style radial glow backdrop matching web body::before
        host.addView(new AmbientGlowView(context), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Color.TRANSPARENT);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(density, 20), dp(density, 24), dp(density, 20), dp(density, 24));

        // ---- Top brand row: Luma orb + LUMA wordmark + control 3.1 + ONLINE pill ----
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(density, 18);
        header.setLayoutParams(headerLp);

        LumaOrbView orb = new LumaOrbView(context);
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(dp(density, 44), dp(density, 44));
        orbLp.rightMargin = dp(density, 12);
        header.addView(orb, orbLp);

        LinearLayout brandStack = new LinearLayout(context);
        brandStack.setOrientation(LinearLayout.VERTICAL);
        brandStack.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView wordmark = new TextView(context);
        wordmark.setText("LUMA");
        wordmark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23);
        wordmark.setTextColor(TEXT_PRIMARY);
        wordmark.setTypeface(lumaBold);
        if (Build.VERSION.SDK_INT >= 21) {
            wordmark.setLetterSpacing(0.14f);
        }
        wordmark.setIncludeFontPadding(false);
        brandStack.addView(wordmark);

        LinearLayout subRow = new LinearLayout(context);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(0, dp(density, 2), 0, 0);

        TextView controlLabel = new TextView(context);
        controlLabel.setText("control");
        controlLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        controlLabel.setTextColor(TEXT_MUTED);
        controlLabel.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        if (Build.VERSION.SDK_INT >= 21) {
            controlLabel.setLetterSpacing(0.08f);
        }
        subRow.addView(controlLabel);

        TextView versionPill = new TextView(context);
        versionPill.setText("3.1");
        versionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        versionPill.setTextColor(ACCENT_BLUE);
        versionPill.setTypeface(lumaBold);
        versionPill.setPadding(dp(density, 7), dp(density, 1.5f), dp(density, 7), dp(density, 1.5f));
        versionPill.setBackground(makeRounded(density, PILL_BLUE_BG, PILL_BLUE_BORDER, 99f));
        LinearLayout.LayoutParams vpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vpLp.leftMargin = dp(density, 6);
        subRow.addView(versionPill, vpLp);

        brandStack.addView(subRow);
        header.addView(brandStack);

        LinearLayout onlinePill = new LinearLayout(context);
        onlinePill.setOrientation(LinearLayout.HORIZONTAL);
        onlinePill.setGravity(Gravity.CENTER_VERTICAL);
        onlinePill.setPadding(dp(density, 10), dp(density, 5), dp(density, 10), dp(density, 5));
        onlinePill.setBackground(makeRounded(density, STATUS_OK_BG, STATUS_OK_BORDER, 99f));

        View dot = new View(context);
        dot.setBackground(makeRounded(density, STATUS_OK, 0, 99f));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(density, 7), dp(density, 7));
        dotLp.rightMargin = dp(density, 6);
        onlinePill.addView(dot, dotLp);

        TextView onlineText = new TextView(context);
        onlineText.setText("ONLINE");
        onlineText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        onlineText.setTextColor(STATUS_OK);
        onlineText.setTypeface(lumaBold);
        if (Build.VERSION.SDK_INT >= 21) {
            onlineText.setLetterSpacing(0.08f);
        }
        onlinePill.addView(onlineText);
        header.addView(onlinePill);

        content.addView(header);

        // ---- Subtitle ----
        TextView subtitle = new TextView(context);
        subtitle.setText("Open this address in a browser on the same Wi-Fi network");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subtitle.setTextColor(TEXT_MUTED);
        subtitle.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        subtitle.setLineSpacing(dp(density, 2), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = dp(density, 16);
        subtitle.setLayoutParams(subLp);
        content.addView(subtitle);

        // ---- Main frosted-glass Panel URL card ----
        LinearLayout urlCard = makeGlassCard(context, density);

        TextView urlLabel = makeSectionLabel(context, density, lumaBold, "CONTROL PANEL URL");
        urlCard.addView(urlLabel);

        panelLinkView = new TextView(context);
        panelLinkView.setText(initialUrl);
        panelLinkView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        panelLinkView.setTextColor(ACCENT_BLUE);
        panelLinkView.setTypeface(lumaBold);
        panelLinkView.setGravity(Gravity.CENTER);
        panelLinkView.setPadding(dp(density, 14), dp(density, 18), dp(density, 14), dp(density, 18));
        panelLinkView.setBackground(makeRounded(density, WELL_BG, WELL_BORDER, 14f));
        panelLinkView.setLineSpacing(dp(density, 3), 1f);
        panelLinkView.setContentDescription("Luma Control URL, tap to copy");
        panelLinkView.setOnClickListener(copyAction);
        urlCard.addView(panelLinkView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        btnRow.setPadding(0, dp(density, 12), 0, 0);

        TextView tapHint = new TextView(context);
        tapHint.setText("Tap URL or button to copy");
        tapHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tapHint.setTextColor(TEXT_MUTED);
        tapHint.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        tapHint.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnRow.addView(tapHint);

        Button copyBtn = makeLumaPrimaryButton(context, density, lumaBold, "Copy URL");
        copyBtn.setContentDescription("Copy Luma Control URL");
        copyBtn.setOnClickListener(copyAction);
        btnRow.addView(copyBtn);

        urlCard.addView(btnRow);
        content.addView(urlCard);

        // ---- Live safety sensor telemetry card (500 ms UI refresh when visible) ----
        LinearLayout sensorCard = makeGlassCard(context, density);
        sensorCard.addView(makeSectionLabel(context, density, lumaBold, "LIVE WALL SENSORS · 0.5S SYNC"));

        LinearLayout tilesRow = new LinearLayout(context);
        tilesRow.setOrientation(LinearLayout.HORIZONTAL);
        tilesRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sonarValueView = addMiniTile(context, density, lumaBold, lumaFont, tilesRow, "SONAR", "-- cm", ACCENT_BLUE, true);
        pirValueView = addMiniTile(context, density, lumaBold, lumaFont, tilesRow, "PIR", "STANDBY", TEXT_MUTED, true);
        sensorModeView = addMiniTile(context, density, lumaBold, lumaFont, tilesRow, "MODE", "SONAR", ACCENT_VIOLET, false);

        sensorCard.addView(tilesRow);
        content.addView(sensorCard);

        // ---- Subtle bottom brand note ----
        TextView footer = new TextView(context);
        footer.setText("Luma Control 3.1 · Dark Glass Interface");
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        footer.setTextColor(0x8898A1B3);
        footer.setGravity(Gravity.CENTER);
        footer.setTypeface(lumaFont != null ? lumaFont : Typeface.DEFAULT);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footLp.topMargin = dp(density, 4);
        content.addView(footer, footLp);

        scrollView.addView(content);
        host.addView(scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        this.rootView = host;
    }

    /** Updates the live Sonar / PIR / Mode mini-tiles on the robot's screen. */
    void updateSensors(String wallSensorMode, int sonarCm, int pirState) {
        String mode = wallSensorMode == null ? "sonar" : wallSensorMode;
        if ("pir".equals(mode)) {
            sensorModeView.setText("PIR");
            sensorModeView.setTextColor(ACCENT_VIOLET);
            sonarValueView.setText("OFF");
            sonarValueView.setTextColor(TEXT_MUTED);
        } else if ("camera".equals(mode)) {
            sensorModeView.setText("CAM ONLY");
            sensorModeView.setTextColor(TEXT_MUTED);
            sonarValueView.setText("OFF");
            sonarValueView.setTextColor(TEXT_MUTED);
        } else {
            sensorModeView.setText("SONAR");
            sensorModeView.setTextColor(ACCENT_BLUE);
            if (sonarCm > 0) {
                sonarValueView.setText(sonarCm + " cm");
                if (sonarCm <= 40) {
                    sonarValueView.setTextColor(STATUS_ALERT);
                } else if (sonarCm <= 60) {
                    sonarValueView.setTextColor(STATUS_WARN);
                } else {
                    sonarValueView.setTextColor(STATUS_OK);
                }
            } else if (sonarCm == 0) {
                sonarValueView.setText("CLEAR");
                sonarValueView.setTextColor(STATUS_OK);
            } else {
                sonarValueView.setText("-- cm");
                sonarValueView.setTextColor(ACCENT_BLUE);
            }
        }

        if ("pir".equals(mode)) {
            if (pirState == 1) {
                pirValueView.setText("MOTION");
                pirValueView.setTextColor(STATUS_ALERT);
            } else if (pirState == 0) {
                pirValueView.setText("CLEAR");
                pirValueView.setTextColor(STATUS_OK);
            } else {
                pirValueView.setText("ARMED");
                pirValueView.setTextColor(STATUS_WARN);
            }
        } else {
            pirValueView.setText("OFF");
            pirValueView.setTextColor(TEXT_MUTED);
        }
    }

    private static TextView addMiniTile(Context context, float density, Typeface bold, Typeface regular,
                                        LinearLayout parent, String label, String initialVal,
                                        int valueColor, boolean addEndMargin) {
        LinearLayout tile = new LinearLayout(context);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(density, 10), dp(density, 10), dp(density, 10), dp(density, 10));
        tile.setBackground(makeRounded(density, TILE_BG, TILE_BORDER, 12f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (addEndMargin) lp.rightMargin = dp(density, 8);
        tile.setLayoutParams(lp);

        TextView lbl = new TextView(context);
        lbl.setText(label);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        lbl.setTextColor(TEXT_MUTED);
        lbl.setTypeface(bold);
        if (Build.VERSION.SDK_INT >= 21) lbl.setLetterSpacing(0.10f);
        tile.addView(lbl);

        TextView val = new TextView(context);
        val.setText(initialVal);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        val.setTextColor(valueColor);
        val.setTypeface(bold != null ? bold : (regular != null ? regular : Typeface.DEFAULT_BOLD));
        val.setSingleLine(true);
        val.setPadding(0, dp(density, 4), 0, 0);
        tile.addView(val);

        parent.addView(tile);
        return val;
    }

    private static LinearLayout makeGlassCard(Context context, float density) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{GLASS_TOP, GLASS_MID, GLASS_BOT});
        bg.setCornerRadius(dp(density, 18f));
        bg.setStroke(Math.max(1, dp(density, 1f)), GLASS_RIM);
        card.setBackground(bg);
        card.setPadding(dp(density, 16), dp(density, 15), dp(density, 16), dp(density, 15));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(density, 14);
        card.setLayoutParams(lp);
        return card;
    }

    private static TextView makeSectionLabel(Context context, float density, Typeface bold, String text) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        label.setTextColor(TEXT_MUTED);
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
        b.setTextColor(BTN_DARK_INK);
        b.setTypeface(bold);
        b.setMinWidth(dp(density, 48));
        b.setMinHeight(dp(density, 48));
        b.setMinimumWidth(dp(density, 48));
        b.setMinimumHeight(dp(density, 48));
        b.setPadding(dp(density, 18), dp(density, 10), dp(density, 18), dp(density, 10));
        b.setBackground(primaryButtonBg(density));
        if (Build.VERSION.SDK_INT >= 21) {
            b.setBackgroundTintList(null);
            b.setStateListAnimator(null);
            b.setElevation(0f);
        }
        return b;
    }

    private static Drawable primaryButtonBg(float density) {
        StateListDrawable states = new StateListDrawable();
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

    /** Soft obsidian radial-glow backdrop mirroring Luma Control 3.1 dark mode CSS. */
    private static final class AmbientGlowView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int lastW = -1;
        private int lastH = -1;
        private RadialGradient glowBlue;
        private RadialGradient glowViolet;
        private RadialGradient glowCyan;

        AmbientGlowView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (w != lastW || h != lastH) {
                lastW = w;
                lastH = h;
                float rMax = Math.max(w, h);
                glowBlue = new RadialGradient(
                        w * 0.14f, h * 0.10f, rMax * 0.62f,
                        new int[]{0x3293C5FD, 0x0093C5FD}, null, Shader.TileMode.CLAMP);
                glowViolet = new RadialGradient(
                        w * 0.86f, h * 0.22f, rMax * 0.56f,
                        new int[]{0x28C4B5FD, 0x00C4B5FD}, null, Shader.TileMode.CLAMP);
                glowCyan = new RadialGradient(
                        w * 0.50f, h * 0.94f, rMax * 0.60f,
                        new int[]{0x1D38BDF8, 0x0038BDF8}, null, Shader.TileMode.CLAMP);
            }
            canvas.drawColor(BG_OBSIDIAN);
            paint.setShader(glowBlue);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(glowViolet);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(glowCyan);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        }
    }

    /** Crisp Canvas rendering of the Luma Control 3.1 orb emblem with halo and 4-point sparkle. */
    private static final class LumaOrbView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path star = new Path();
        private int lastSize = -1;
        private RadialGradient orbGrad;

        LumaOrbView(Context context) {
            super(context);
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

            if (size != lastSize) {
                lastSize = size;
                orbGrad = new RadialGradient(
                        cx - r * 0.22f, cy - r * 0.26f, r * 1.15f,
                        new int[]{0xFFFFFFFF, 0xFFCFE3FF, 0xFF7C98F8, 0xFF3B4B8C},
                        new float[]{0f, 0.42f, 0.84f, 1f},
                        Shader.TileMode.CLAMP);
            }

            // Outer translucent halo ring
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, size * 0.03f));
            paint.setColor(0x58BFDBFE);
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
