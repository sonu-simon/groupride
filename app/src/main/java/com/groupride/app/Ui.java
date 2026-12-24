package com.groupride.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.TextView;

/**
 * Design tokens + small view helpers shared by the floating panel and the app screen.
 * Palette: high-contrast dark "signage" palette (readable in sunlight over a map).
 * All text colours below are >= 4.5:1 on CARD; status colours are paired with text/arrows,
 * never used as the only signal. Touch targets are >= 48dp (glove-friendly).
 */
final class Ui {
    static final int BG = 0xFF020617;
    static final int CARD = 0xFF0E1223;
    static final int MUTED = 0xFF1A1E2F;      // chip / secondary button fill
    static final int BORDER = 0xFF334155;
    static final int FG = 0xFFF8FAFC;         // primary text
    static final int FG_MUTED = 0xFF94A3B8;   // secondary text (~7:1 on CARD)
    static final int PRIMARY = 0xFF2563EB;    // white text on it: 5.2:1
    static final int LINK = 0xFF60A5FA;       // selected tab, text links (~7:1 on CARD)
    static final int AHEAD = 0xFF4ADE80;
    static final int BEHIND = 0xFFFBBF24;
    static final int ALERT = 0xFFF87171;
    static final int INFO = 0xFF22D3EE;
    static final int BANNER = 0xFFFFC857;
    static final int ON_BANNER = 0xFF111111;
    static final int DANGER = 0xFFDC2626;
    static final int SPOTIFY = 0xFF1ED760;

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(int fill, float radiusPx, int stroke, int strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        if (strokePx > 0) g.setStroke(strokePx, stroke);
        return g;
    }

    /** Rounded fill with a ripple for pressed feedback. */
    static Drawable pressable(Context c, int fill, float radiusDp) {
        GradientDrawable shape = rounded(fill, dp(c, radiusDp), 0, 0);
        GradientDrawable mask = rounded(0xFFFFFFFF, dp(c, radiusDp), 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape, mask);
    }

    static Drawable icon(Context c, int res, int color, float sizeDp) {
        Drawable d = c.getDrawable(res).mutate();
        d.setTint(color);
        int s = dp(c, sizeDp);
        d.setBounds(0, 0, s, s);
        return d;
    }

    /** A >=48dp button: icon on the left + bold label, ripple feedback. */
    static TextView button(Context c, String label, int iconRes, int fill, int fg, float textSp) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextSize(textSp);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        if (iconRes != 0) {
            b.setCompoundDrawables(icon(c, iconRes, fg, 22), null, null, null);
            b.setCompoundDrawablePadding(dp(c, 10));
        }
        b.setBackground(pressable(c, fill, 10));
        b.setClickable(true);
        b.setFocusable(true);
        b.setContentDescription(label);
        return b;
    }

    static GradientDrawable dot(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }
}
