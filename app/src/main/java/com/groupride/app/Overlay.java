package com.groupride.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The floating panel shown on top of Google Maps.
 *
 *  ┌ ● LIVE      Bangalore · 212 km   [–] ┐  header (drag to move)
 *  │ [ message banner ]                    │
 *  │ ● Arun             ▲ 4.2 km           │  rider rows: name/detail left,
 *  │   52 km/h          4 min ahead        │  gap right (big, coloured + arrow)
 *  │ [ message grid | call grid | map ]    │  opened from the action bar
 *  │ [ Message ] [ Call ] [ Map ]          │  48dp+ glove-friendly buttons
 *  │ song title                            │
 *  └ Spotify ⇄        [⏮] [⏯] [⏭]         ┘
 */
final class Overlay {
    private final RideService svc;
    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private LinearLayout root, full, ridersBox, pillRow;
    private TextView pill, statusTv, destTv, titleTv, srcTv, emptyTv, bannerTv;
    private View statusDot, pillDot;
    private ImageButton playBtn;
    private TextView msgBtn, callBtn, mapBtn;
    private GridLayout msgPanel, callPanel;
    private LinearLayout regroupRow;
    private TextView regroupTv;
    private LinearLayout panelBox;
    private final ArrayList<Row> rows = new ArrayList<>();
    private boolean shown, collapsed, mapOpen;
    private RidersMap map;

    Overlay(RideService s) {
        svc = s;
        wm = (WindowManager) s.getSystemService(Context.WINDOW_SERVICE);
        SharedPreferences p = Prefs.get(s);
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = s.getResources().getDisplayMetrics();
        lp.x = p.getInt("ovx", dp(6));
        lp.y = p.getInt("ovy", (int) (dm.heightPixels * 0.28));
        collapsed = p.getBoolean("ovc", false);
        mapOpen = p.getBoolean("ovmap", false);
        build();
    }

    private int dp(float v) { return Ui.dp(svc, v); }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(svc);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private ImageButton iconButton(int icon, String label, float sizeDp, View.OnClickListener l) {
        ImageButton b = new ImageButton(svc);
        b.setImageResource(icon);
        b.setColorFilter(Ui.FG);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setBackground(Ui.pressable(svc, Ui.MUTED, sizeDp / 2));
        b.setContentDescription(label);
        b.setOnClickListener(l);
        int s = dp(sizeDp);
        b.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        return b;
    }

    private View dotView(float sizeDp) {
        View v = new View(svc);
        v.setBackground(Ui.dot(Ui.FG_MUTED));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        p.rightMargin = dp(8);
        v.setLayoutParams(p);
        return v;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams matchW() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weight1() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
    }

    private void build() {
        root = new LinearLayout(svc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.rounded(Ui.CARD, dp(16), Ui.BORDER, dp(1)));
        root.setPadding(dp(12), dp(4), dp(12), dp(10));
        root.setElevation(dp(6));

        full = new LinearLayout(svc);
        full.setOrientation(LinearLayout.VERTICAL);

        // ---- header: status (word + dot), destination, minimise ----
        LinearLayout header = new LinearLayout(svc);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(44));
        statusDot = dotView(10);
        statusTv = text("…", 12, Ui.FG_MUTED, true);
        statusTv.setLetterSpacing(0.06f);
        destTv = text("", 13, Ui.FG_MUTED, false);
        destTv.setSingleLine(true);
        destTv.setEllipsize(TextUtils.TruncateAt.END);
        destTv.setGravity(Gravity.END);
        destTv.setPadding(dp(8), 0, dp(8), 0);
        ImageButton min = iconButton(R.drawable.ic_minus, "Minimise panel", 40, v -> setCollapsed(true));
        header.addView(statusDot);
        header.addView(statusTv, wrap());
        header.addView(destTv, weight1());
        header.addView(min);
        header.setOnTouchListener(new Drag(null));
        full.addView(header);

        // ---- banner for the latest quick message (tap to dismiss) ----
        bannerTv = text("", 15, Ui.ON_BANNER, true);
        bannerTv.setBackground(Ui.pressable(svc, Ui.BANNER, 10));
        bannerTv.setMinHeight(dp(48));
        bannerTv.setGravity(Gravity.CENTER_VERTICAL);
        bannerTv.setPadding(dp(12), dp(8), dp(12), dp(8));
        bannerTv.setCompoundDrawablePadding(dp(10));
        bannerTv.setVisibility(View.GONE);
        bannerTv.setOnClickListener(v -> svc.dismissBanner());
        LinearLayout.LayoutParams bnl = matchW();
        bnl.bottomMargin = dp(6);
        full.addView(bannerTv, bnl);

        // ---- regroup point (when one is set) ----
        regroupRow = new LinearLayout(svc);
        regroupRow.setOrientation(LinearLayout.HORIZONTAL);
        regroupRow.setGravity(Gravity.CENTER_VERTICAL);
        regroupRow.setBackground(Ui.rounded(Ui.MUTED, dp(10), Ui.BANNER, dp(2)));
        regroupRow.setPadding(dp(10), dp(6), dp(6), dp(6));
        regroupTv = text("", 14, Ui.FG, true);
        regroupTv.setCompoundDrawables(Ui.icon(svc, R.drawable.ic_flag, Ui.BANNER, 22), null, null, null);
        regroupTv.setCompoundDrawablePadding(dp(8));
        regroupTv.setGravity(Gravity.CENTER_VERTICAL);
        regroupRow.addView(regroupTv, weight1());
        TextView go = Ui.button(svc, "Go", 0, Ui.PRIMARY, Ui.FG, 15);
        go.setGravity(Gravity.CENTER);
        go.setMinWidth(dp(64));
        go.setContentDescription("Navigate to the regroup point");
        go.setOnClickListener(v -> svc.navigateToRegroup());
        regroupRow.addView(go, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)));
        regroupRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams rgl = matchW();
        rgl.bottomMargin = dp(6);
        full.addView(regroupRow, rgl);

        // ---- riders ----
        ridersBox = new LinearLayout(svc);
        ridersBox.setOrientation(LinearLayout.VERTICAL);
        emptyTv = text("", 14, Ui.FG_MUTED, false);
        emptyTv.setPadding(0, dp(6), 0, dp(6));
        ridersBox.addView(emptyTv);
        full.addView(ridersBox);

        // ---- panel area (messages / calls / map) ----
        panelBox = new LinearLayout(svc);
        panelBox.setOrientation(LinearLayout.VERTICAL);
        msgPanel = grid();
        callPanel = grid();
        msgPanel.setVisibility(View.GONE);
        callPanel.setVisibility(View.GONE);
        panelBox.addView(msgPanel, matchW());
        panelBox.addView(callPanel, matchW());
        full.addView(panelBox, matchW());
        if (mapOpen) attachMap();

        // ---- action bar ----
        LinearLayout actions = new LinearLayout(svc);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(6), 0, dp(2));
        msgBtn = actionButton("Message", R.drawable.ic_chat, v -> togglePanel(msgPanel));
        callBtn = actionButton("Call", R.drawable.ic_phone, v -> togglePanel(callPanel));
        mapBtn = actionButton("Map", R.drawable.ic_map, v -> setMapOpen(!mapOpen));
        actions.addView(msgBtn, actionLp(false));
        actions.addView(callBtn, actionLp(true));
        actions.addView(mapBtn, actionLp(true));
        full.addView(actions, matchW());

        View div = new View(svc);
        div.setBackgroundColor(Ui.BORDER);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        dl.topMargin = dp(8);
        dl.bottomMargin = dp(6);
        full.addView(div, dl);

        // ---- music ----
        titleTv = text("", 13, Ui.FG, false);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        titleTv.setMarqueeRepeatLimit(-1);
        titleTv.setHorizontallyScrolling(true);
        titleTv.setSelected(true);
        titleTv.setOnClickListener(v -> svc.music().openApp());
        full.addView(titleTv, matchW());

        LinearLayout ctr = new LinearLayout(svc);
        ctr.setOrientation(LinearLayout.HORIZONTAL);
        ctr.setGravity(Gravity.CENTER_VERTICAL);
        ctr.setPadding(0, dp(6), 0, 0);
        srcTv = text("", 13, Ui.SPOTIFY, true);
        srcTv.setMinHeight(dp(48));
        srcTv.setGravity(Gravity.CENTER_VERTICAL);
        srcTv.setOnClickListener(v -> svc.music().cycle());
        ctr.addView(srcTv, weight1());
        ImageButton prev = iconButton(android.R.drawable.ic_media_previous, "Previous track", 52, v -> svc.music().prev());
        playBtn = iconButton(android.R.drawable.ic_media_play, "Play or pause", 52, v -> { svc.music().playPause(); svc.updateSoon(); });
        ImageButton next = iconButton(android.R.drawable.ic_media_next, "Next track", 52, v -> svc.music().next());
        ctr.addView(prev);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(dp(52), dp(52));
        gap.leftMargin = dp(10);
        ctr.addView(playBtn, gap);
        ctr.addView(next, new LinearLayout.LayoutParams(gap));
        full.addView(ctr, matchW());

        // ---- collapsed bubble ----
        pillRow = new LinearLayout(svc);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        pillRow.setGravity(Gravity.CENTER_VERTICAL);
        pillRow.setMinimumHeight(dp(48));
        pillRow.setPadding(0, dp(4), 0, dp(0));
        pillDot = dotView(10);
        pill = text("", 16, Ui.FG, true);
        pillRow.addView(pillDot);
        pillRow.addView(pill, wrap());
        pillRow.setContentDescription("GroupRide. Tap to expand.");
        pillRow.setOnTouchListener(new Drag(() -> setCollapsed(false)));

        root.addView(full, new LinearLayout.LayoutParams(dp(276), LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(pillRow, wrap());
        applyCollapsed();
        styleToggles();
    }

    /** Action-bar button: icon above its label so the label never truncates. */
    private TextView actionButton(String label, int icon, View.OnClickListener l) {
        TextView b = Ui.button(svc, label, 0, Ui.MUTED, Ui.FG, 13);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(4), dp(6), dp(4), dp(6));
        b.setCompoundDrawables(null, Ui.icon(svc, icon, Ui.FG, 22), null, null);
        b.setCompoundDrawablePadding(dp(2));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams actionLp(boolean gapLeft) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(60), 1);
        if (gapLeft) p.leftMargin = dp(8);
        return p;
    }

    private GridLayout grid() {
        GridLayout g = new GridLayout(svc);
        g.setColumnCount(2);
        g.setPadding(0, dp(2), 0, dp(4));
        return g;
    }

    private GridLayout.LayoutParams cell() {
        GridLayout.LayoutParams p = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
        p.width = 0;
        p.setMargins(dp(3), dp(4), dp(3), dp(4));
        return p;
    }

    // ---------------- panels ----------------

    private void togglePanel(GridLayout which) {
        boolean openMsg = which == msgPanel && msgPanel.getVisibility() != View.VISIBLE;
        boolean openCall = which == callPanel && callPanel.getVisibility() != View.VISIBLE;
        if (openCall) rebuildCallPanel();
        if (openMsg) rebuildMsgPanel();
        msgPanel.setVisibility(openMsg ? View.VISIBLE : View.GONE);
        callPanel.setVisibility(openCall ? View.VISIBLE : View.GONE);
        styleToggles();
    }

    private void styleToggles() {
        styleToggle(msgBtn, msgPanel.getVisibility() == View.VISIBLE);
        styleToggle(callBtn, callPanel.getVisibility() == View.VISIBLE);
        styleToggle(mapBtn, mapOpen);
    }

    private void styleToggle(TextView b, boolean on) {
        b.setBackground(Ui.pressable(svc, on ? Ui.PRIMARY : Ui.MUTED, 10));
        b.setSelected(on);
        if (android.os.Build.VERSION.SDK_INT >= 30) b.setStateDescription(on ? "open" : "closed");
    }

    private void rebuildMsgPanel() {
        msgPanel.removeAllViews();
        for (RideService.Quick q : RideService.QUICK) {
            TextView b = Ui.button(svc, q.label, q.icon, Ui.MUTED, Ui.FG, 14);
            b.setOnClickListener(v -> {
                svc.sendQuickMessage(q.key, q.label);
                togglePanel(null);
            });
            msgPanel.addView(b, cell());
        }
        TextView here = Ui.button(svc, "Regroup here", R.drawable.ic_flag, Ui.MUTED, Ui.BANNER, 14);
        here.setContentDescription("Set a regroup point at my location");
        here.setOnClickListener(v -> {
            String err = svc.setRegroupHere();
            if (err != null) android.widget.Toast.makeText(svc, err, android.widget.Toast.LENGTH_SHORT).show();
            togglePanel(null);
        });
        msgPanel.addView(here, cell());
        if (svc.regroupActive()) {
            TextView clr = Ui.button(svc, "Clear regroup", R.drawable.ic_minus, Ui.MUTED, Ui.FG_MUTED, 14);
            clr.setOnClickListener(v -> { svc.clearRegroup(); togglePanel(null); });
            msgPanel.addView(clr, cell());
        }
    }

    private void rebuildCallPanel() {
        callPanel.removeAllViews();
        for (Rider r : svc.sortedOthers()) {
            String num = Contacts.riderNumber(svc, r.id, r.name);
            TextView b;
            if (num != null) {
                b = Ui.button(svc, r.name, R.drawable.ic_phone, Ui.MUTED, Ui.FG, 14);
                b.setContentDescription("Call " + r.name);
                b.setOnClickListener(v -> { Contacts.call(svc, num); togglePanel(null); });
            } else {
                b = Ui.button(svc, "Link " + r.name, R.drawable.ic_link, Ui.MUTED, Ui.FG_MUTED, 14);
                b.setContentDescription("Link " + r.name + " to a contact");
                b.setOnClickListener(v -> { openAppToLink(r); togglePanel(null); });
            }
            callPanel.addView(b, cell());
        }
        List<Contacts.Entry> favs = Contacts.favourites(svc);
        for (Contacts.Entry f : favs) {
            TextView b = Ui.button(svc, f.label, R.drawable.ic_star, Ui.MUTED, Ui.FG, 14);
            b.setContentDescription("Call " + f.label);
            b.setOnClickListener(v -> { Contacts.call(svc, f.number); togglePanel(null); });
            callPanel.addView(b, cell());
        }
        if (favs.isEmpty()) {
            TextView b = Ui.button(svc, "Favourites", R.drawable.ic_add, Ui.MUTED, Ui.FG_MUTED, 14);
            b.setContentDescription("Add favourite contacts in the app");
            b.setOnClickListener(v -> {
                openApp(new Intent(svc, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN, "favourites"));
                togglePanel(null);
            });
            callPanel.addView(b, cell());
        }
    }

    private void openAppToLink(Rider r) {
        Intent i = new Intent(svc, MainActivity.class);
        i.putExtra("linkRider", r.id);
        i.putExtra("linkName", r.name);
        openApp(i);
    }

    private void openApp(Intent i) {
        if (i == null) i = new Intent(svc, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { svc.startActivity(i); } catch (Exception ignored) {}
    }

    private void attachMap() {
        if (map == null) map = new RidersMap(svc);
        if (map.view.getParent() == null) {
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220));
            ml.topMargin = dp(6);
            ml.bottomMargin = dp(2);
            panelBox.addView(map.view, ml);
        }
        map.view.setVisibility(View.VISIBLE);
        map.onResume();
    }

    private void setMapOpen(boolean open) {
        mapOpen = open;
        Prefs.get(svc).edit().putBoolean("ovmap", open).apply();
        if (open) {
            attachMap();
        } else if (map != null) {
            map.view.setVisibility(View.GONE);
            map.onPause();
        }
        styleToggles();
        update();
    }

    void destroy() {
        hide();
        if (map != null) map.destroy();
        map = null;
    }

    private void setCollapsed(boolean c) {
        collapsed = c;
        Prefs.get(svc).edit().putBoolean("ovc", c).apply();
        applyCollapsed();
        update();
    }

    private void applyCollapsed() {
        full.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        pillRow.setVisibility(collapsed ? View.VISIBLE : View.GONE);
        root.setPadding(dp(12), dp(collapsed ? 2 : 4), dp(collapsed ? 14 : 12), dp(collapsed ? 2 : 10));
    }

    boolean isShown() { return shown; }

    void show() {
        if (shown || !Settings.canDrawOverlays(svc)) return;
        try {
            wm.addView(root, lp);
            shown = true;
            if (mapOpen && map != null) map.onResume();
            update();
        } catch (Exception e) {
            shown = false;
        }
    }

    void hide() {
        if (!shown) return;
        if (map != null) map.onPause();
        try { wm.removeView(root); } catch (Exception ignored) {}
        shown = false;
    }

    // ---------------- per-second update ----------------

    void update() {
        if (!shown) return;
        long now = System.currentTimeMillis();
        List<Rider> list = svc.sortedOthers();

        int sc;
        String st;
        if (!svc.isConnected()) { sc = Ui.ALERT; st = "OFFLINE"; }
        else if (!svc.hasFreshGps()) { sc = Ui.BEHIND; st = "NO GPS"; }
        else { sc = Ui.AHEAD; st = "LIVE"; }
        statusDot.setBackground(Ui.dot(sc));
        pillDot.setBackground(Ui.dot(sc));
        statusTv.setText(st);
        statusTv.setTextColor(sc);
        destTv.setText(svc.destSummary());

        while (rows.size() < list.size()) {
            Row r = new Row();
            rows.add(r);
            ridersBox.addView(r.v, matchW());
        }
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (i < list.size()) {
                r.v.setVisibility(View.VISIBLE);
                r.bind(list.get(i), now);
            } else {
                r.v.setVisibility(View.GONE);
            }
        }
        if (list.isEmpty()) {
            emptyTv.setVisibility(View.VISIBLE);
            emptyTv.setText(svc.isConnected() ? "Waiting for others · code " + svc.code() : svc.linkDetail());
        } else {
            emptyTv.setVisibility(View.GONE);
        }

        if (svc.regroupActive()) {
            org.json.JSONObject g = svc.regroup;
            Rider me = svc.me();
            String d = me != null && me.regroupDist >= 0 ? Fmt.dist(me.regroupDist) + " away" : "";
            regroupTv.setText("Regroup: " + g.optString("name") + (d.isEmpty() ? "" : "\n" + d));
            regroupRow.setVisibility(View.VISIBLE);
        } else {
            regroupRow.setVisibility(View.GONE);
        }

        RideService.QuickMsg q = svc.banner();
        if (q == null) {
            bannerTv.setVisibility(View.GONE);
        } else {
            String t;
            if (q.mine) t = (q.queued ? "Sending when online: " : "Sent: ") + q.text;
            else t = q.name + ": " + q.text + "  · " + Fmt.ago(now - q.t);
            bannerTv.setText(t);
            bannerTv.setCompoundDrawables(Ui.icon(svc, RideService.iconFor(q.key), Ui.ON_BANNER, 24), null, null, null);
            bannerTv.setContentDescription(t + ". Tap to dismiss.");
            bannerTv.setVisibility(View.VISIBLE);
        }

        CharSequence pt = Fmt.pill(list, now);
        if (q != null && !q.mine) {
            SpannableStringBuilder sb = new SpannableStringBuilder(q.name + ": " + q.text + "   ");
            sb.setSpan(new ForegroundColorSpan(Ui.BANNER), 0, sb.length(), 0);
            sb.append(pt);
            pt = sb;
        }
        pill.setText(pt);
        if (mapOpen && map != null && !collapsed) {
            map.setRegroup(svc.regroupActive() ? new double[]{svc.regroup.optDouble("la"), svc.regroup.optDouble("lo")} : null);
            map.update(svc.me(), list);
        }
        updateMusic();
    }

    void updateMusic() {
        if (!shown) return;
        MusicControl m = svc.music();
        String t = m.title();
        if (!t.contentEquals(titleTv.getText())) titleTv.setText(t);
        srcTv.setText(m.source());
        boolean playing = m.isPlaying();
        playBtn.setImageResource(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        playBtn.setContentDescription(playing ? "Pause" : "Play");
    }

    /** One rider: colour dot + name/detail on the left, gap value + time on the right. */
    private final class Row {
        final LinearLayout v;
        final View dot;
        final TextView name, detail, gap, sub;

        Row() {
            v = new LinearLayout(svc);
            v.setOrientation(LinearLayout.HORIZONTAL);
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setMinimumHeight(dp(52));
            v.setPadding(0, dp(4), 0, dp(4));
            dot = dotView(12);
            LinearLayout left = new LinearLayout(svc);
            left.setOrientation(LinearLayout.VERTICAL);
            name = text("", 16, Ui.FG, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            detail = text("", 13, Ui.FG_MUTED, false);
            detail.setSingleLine(true);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            left.addView(name);
            left.addView(detail);
            LinearLayout right = new LinearLayout(svc);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.END);
            gap = text("", 18, Ui.FG, true);
            gap.setGravity(Gravity.END);
            sub = text("", 13, Ui.FG, false);
            sub.setGravity(Gravity.END);
            right.addView(gap);
            right.addView(sub);
            v.addView(dot);
            v.addView(left, weight1());
            LinearLayout.LayoutParams rl = wrap();
            rl.leftMargin = dp(8);
            v.addView(right, rl);
        }

        void bind(Rider r, long now) {
            dot.setBackground(Ui.dot(r.color));
            name.setText(r.name);
            String d = Fmt.detail(r, now);
            detail.setText(d);
            boolean alarm = d.startsWith("STOPPED") || d.startsWith("last update");
            detail.setTextColor(alarm ? Ui.ALERT : Ui.FG_MUTED);
            int[] c = new int[1];
            String g = Fmt.gapMain(r.gap, c);
            gap.setText(g);
            gap.setTextColor(c[0]);
            String s = Fmt.gapSub(r.gap);
            sub.setText(s);
            v.setContentDescription(r.name + ", " + g.replace("▲", "ahead").replace("▼", "behind") + ", " + s + ", " + d);
        }
    }

    /** Drag the window around; a tap without movement runs onTap. */
    private final class Drag implements View.OnTouchListener {
        private final Runnable onTap;
        private float sx, sy;
        private int ox, oy;
        private boolean moved;

        Drag(Runnable onTap) { this.onTap = onTap; }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    sx = e.getRawX();
                    sy = e.getRawY();
                    ox = lp.x;
                    oy = lp.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                    if (!moved && Math.hypot(dx, dy) > dp(8)) moved = true;
                    if (moved) {
                        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
                        lp.x = clamp(ox + (int) dx, 0, Math.max(0, dm.widthPixels - root.getWidth()));
                        lp.y = clamp(oy + (int) dy, 0, Math.max(0, dm.heightPixels - root.getHeight()));
                        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (moved) Prefs.get(svc).edit().putInt("ovx", lp.x).putInt("ovy", lp.y).apply();
                    else if (onTap != null) { v.performClick(); onTap.run(); }
                    return true;
                default:
                    return false;
            }
        }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
