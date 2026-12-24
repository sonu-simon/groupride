package com.groupride.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** View builders shared by the app's pages. */
final class Kit {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    final Context c;

    Kit(Context c) { this.c = c; }

    int dp(float v) { return Ui.dp(c, v); }

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView muted(String s) { return text(s, 14, Ui.FG_MUTED, false); }

    TextView heading(String s) {
        TextView t = text(s, 24, Ui.FG, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        return t;
    }

    EditText edit(String hint, String value, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{Ui.FG_MUTED, Ui.FG}));
        e.setHintTextColor(Ui.FG_MUTED);
        e.setMinHeight(dp(48));
        return e;
    }

    TextView button(String s, int icon, View.OnClickListener l) { return button(s, icon, Ui.MUTED, l); }

    TextView primary(String s, int icon, View.OnClickListener l) { return button(s, icon, Ui.PRIMARY, l); }

    /** Centred label; wraps to a second line rather than being cut off. */
    TextView button(String s, int icon, int fill, View.OnClickListener l) {
        TextView b = Ui.button(c, s, icon, fill, Ui.FG, 15);
        b.setSingleLine(false);
        b.setMaxLines(2);
        if (icon == 0) b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        return b;
    }

    ImageButton iconButton(int icon, String label, View.OnClickListener l) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(icon);
        b.setColorFilter(Ui.FG);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setBackground(Ui.pressable(c, Ui.MUTED, 24));
        b.setContentDescription(label);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        return b;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout card() {
        LinearLayout l = column();
        l.setBackground(Ui.rounded(Ui.CARD, dp(16), Ui.BORDER, dp(1)));
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        return l;
    }

    /** Page padding around a scrolling column. */
    LinearLayout pageColumn() {
        LinearLayout l = column();
        l.setPadding(dp(16), dp(16), dp(16), dp(24));
        return l;
    }

    ScrollView scroll(View child) {
        ScrollView s = new ScrollView(c);
        s.setFillViewport(true);
        s.addView(child);
        return s;
    }

    /** Full width, with a gap above. */
    LinearLayout.LayoutParams below(float gapDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(gapDp);
        return p;
    }

    /** Equal share of a row, with a gap on the left for every item after the first. */
    LinearLayout.LayoutParams share(boolean gapLeft) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, WRAP, 1);
        if (gapLeft) p.leftMargin = dp(8);
        return p;
    }

    LinearLayout.LayoutParams fill() { return new LinearLayout.LayoutParams(MATCH, 0, 1); }

    LinearLayout pair(View a, View b) {
        LinearLayout r = row();
        r.addView(a, share(false));
        r.addView(b, share(true));
        return r;
    }

    /** Centred message with a way forward, for a page that has nothing to show yet. */
    LinearLayout empty(int icon, String title, String body, String action, View.OnClickListener l) {
        LinearLayout e = column();
        e.setGravity(Gravity.CENTER);
        e.setPadding(dp(32), dp(24), dp(32), dp(24));
        ImageView i = new ImageView(c);
        i.setImageDrawable(Ui.icon(c, icon, Ui.FG_MUTED, 48));
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        e.addView(i, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = text(title, 18, Ui.FG, true);
        t.setGravity(Gravity.CENTER);
        e.addView(t, below(12));
        TextView b = muted(body);
        b.setGravity(Gravity.CENTER);
        e.addView(b, below(6));
        e.addView(primary(action, 0, l), below(20));
        return e;
    }

    static void show(View v, boolean on) { v.setVisibility(on ? View.VISIBLE : View.GONE); }
}
