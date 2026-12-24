package com.groupride.app;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Before a ride: create one (shows a code to share) or join one (asks for the code).
 * During a ride: the riders and the actions for the whole ride.
 *
 * A created code is saved as "draftCode" the moment it is shown, so the code people were sent is
 * still the one used if Android restarts the screen. It becomes "code" when the ride starts.
 */
final class RidePage implements Page {
    private static final int HOME = 0, CREATE = 1, JOIN = 2;

    private final MainActivity a;
    private final Kit k;
    private final SharedPreferences p;
    private final LinearLayout root, before, home, create, join, during;
    private final TextView permNote, ridePermNote, nameError, codeTv, joinError, rejoinBtn;
    private final EditText nameEt, joinEt;
    private final TextView title, status, summary, problem, alone;
    private final LinearLayout ridersBox;
    private final ArrayList<Row> rows = new ArrayList<>();
    private int step;

    RidePage(MainActivity a) {
        this.a = a;
        k = a.kit;
        p = Prefs.get(a);
        step = p.getInt("rideStep", HOME);

        // ---- before a ride ----
        before = k.pageColumn();
        before.addView(k.heading("GroupRide"));
        before.addView(k.muted("See how far ahead or behind everyone is, on top of Google Maps."), k.below(4));

        permNote = permissionNote();
        before.addView(permNote, k.below(16));

        LinearLayout nameCard = k.card();
        nameCard.addView(k.muted("Your name"));
        nameEt = k.edit("Name the others will see", p.getString("name", ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameEt.setContentDescription("Your name");
        nameEt.setImeOptions(EditorInfo.IME_ACTION_DONE);
        nameCard.addView(nameEt);
        nameError = error();
        nameCard.addView(nameError);
        before.addView(nameCard, k.below(16));

        home = k.column();
        home.addView(k.primary("Create a ride", R.drawable.ic_add, v -> { if (nameOk()) go(CREATE); }), k.below(16));
        home.addView(k.button("Join a ride with a code", R.drawable.ic_link, v -> { if (nameOk()) go(JOIN); }), k.below(10));
        rejoinBtn = k.button("", R.drawable.ic_ride, v -> { if (nameOk()) a.startRide(p.getString("code", "")); });
        home.addView(rejoinBtn, k.below(10));
        before.addView(home);

        create = k.card();
        create.addView(k.muted("Send this code to your group. Everyone joins with it."));
        codeTv = k.text("", 32, Ui.FG, true);
        codeTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeTv.setGravity(Gravity.CENTER);
        codeTv.setTextIsSelectable(true);
        create.addView(codeTv, k.below(12));
        create.addView(k.button("Share code", R.drawable.ic_person_add, v -> a.shareCode(draft())), k.below(12));
        create.addView(k.primary("Start ride", R.drawable.ic_ride, v -> { if (a.canStart() && nameOk()) a.startRide(draft()); }), k.below(10));
        create.addView(k.button("Share live link (view only)", R.drawable.ic_map, v -> a.shareWatch(draft())), k.below(10));
        create.addView(k.button("Back", R.drawable.ic_back, v -> go(HOME)), k.below(10));
        before.addView(create, k.below(16));

        join = k.card();
        join.addView(k.muted("Trip code from the rider who created the ride"));
        joinEt = k.edit("8-letter code", p.getString("joinCode", ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        joinEt.setContentDescription("Trip code");
        joinEt.setTypeface(Typeface.MONOSPACE);
        joinEt.setTextSize(22);
        joinEt.setImeOptions(EditorInfo.IME_ACTION_GO);
        joinEt.setOnEditorActionListener((v, action, e) -> { joinRide(); return true; });
        join.addView(joinEt);
        joinError = error();
        join.addView(joinError);
        join.addView(k.primary("Join and start", R.drawable.ic_ride, v -> joinRide()), k.below(10));
        join.addView(k.button("Back", R.drawable.ic_back, v -> go(HOME)), k.below(10));
        before.addView(join, k.below(16));

        onType(nameEt, () -> { Kit.show(nameError, false); p.edit().putString("name", nameEt.getText().toString().trim()).apply(); });
        onType(joinEt, () -> { Kit.show(joinError, false); p.edit().putString("joinCode", joinEt.getText().toString()).apply(); });

        // ---- during a ride ----
        during = k.column();
        LinearLayout list = k.pageColumn();
        LinearLayout head = k.row();
        title = k.heading("");
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(title, k.share(false));
        status = k.text("", 14, Ui.AHEAD, true);
        status.setPadding(k.dp(8), 0, 0, 0);
        head.addView(status);
        list.addView(head);
        summary = k.muted("");
        list.addView(summary, k.below(2));
        problem = k.text("", 14, Ui.ALERT, false);
        list.addView(problem, k.below(8));
        ridePermNote = permissionNote();
        list.addView(ridePermNote, k.below(8));
        alone = k.muted("");
        list.addView(alone, k.below(16));
        ridersBox = k.column();
        list.addView(ridersBox, k.below(6));
        // Side by side in landscape, so the rider list keeps the full height.
        boolean wide = a.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (wide) during.setOrientation(LinearLayout.HORIZONTAL);
        during.addView(k.scroll(list), wide
                ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 3) : k.fill());

        LinearLayout actions = k.column();
        actions.setPadding(k.dp(16), k.dp(8), k.dp(16), k.dp(12));
        actions.addView(k.primary("Open Google Maps", R.drawable.ic_navigation, v -> a.openGoogleMaps()), k.below(0));
        actions.addView(k.pair(
                k.button("Invite", R.drawable.ic_person_add, v -> invite()),
                k.button("End ride", R.drawable.ic_stop, Ui.DANGER, v -> a.confirmEndRide())), k.below(8));
        if (wide) {
            actions.setGravity(Gravity.CENTER_VERTICAL);
            during.addView(k.scroll(actions), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 2));
        } else {
            during.addView(actions);
        }

        root = k.column();
        root.addView(k.scroll(before), k.fill());
        root.addView(during, k.fill());
    }

    private TextView permissionNote() {
        TextView t = k.button("", R.drawable.ic_warning, v -> a.open("permissions"));
        t.setTextColor(Ui.BANNER);
        t.setCompoundDrawables(Ui.icon(a, R.drawable.ic_warning, Ui.BANNER, 22), null, null, null);
        return t;
    }

    private void showMissing(TextView note, String when) {
        int missing = Permissions.missingRequired(a);
        String s = (missing == 1 ? "1 permission needed " : missing + " permissions needed ") + when;
        if (!s.contentEquals(note.getText())) {
            note.setText(s);
            note.setContentDescription(s);
        }
        Kit.show(note, missing > 0);
    }

    private TextView error() {
        TextView t = k.text("", 14, Ui.ALERT, false);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        t.setVisibility(View.GONE);
        return t;
    }

    private static void onType(EditText e, Runnable r) {
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int i, int n, int m) {}
            @Override public void onTextChanged(CharSequence s, int i, int n, int m) {}
            @Override public void afterTextChanged(Editable s) { r.run(); }
        });
    }

    /** Back to the first step, once a ride has started. */
    void reset() {
        step = HOME;
        joinEt.setText("");
        p.edit().remove("joinCode").remove("rideStep").apply();
    }

    private void go(int to) {
        step = to;
        p.edit().putInt("rideStep", to).apply();
        a.hideKeyboard();
        update();
    }

    private String draft() {
        String d = p.getString("draftCode", "");
        if (d.isEmpty()) {
            d = Crypto.newCode();
            p.edit().putString("draftCode", d).apply();
        }
        return d;
    }

    private boolean nameOk() {
        if (!nameEt.getText().toString().trim().isEmpty()) return true;
        nameError.setText("Enter your name so the others know who you are.");
        nameError.setVisibility(View.VISIBLE);
        nameEt.requestFocus();
        return false;
    }

    private void joinRide() {
        if (!a.canStart() || !nameOk()) return;
        String code = Crypto.normalize(joinEt.getText().toString());
        if (code.length() < 6) {
            joinError.setText("That code is too short. Check it with the rider who sent it.");
            joinError.setVisibility(View.VISIBLE);
            joinEt.requestFocus();
            return;
        }
        a.startRide(code);
    }

    private void invite() {
        RideService s = RideService.instance;
        if (s == null) return;
        String code = s.code();
        new android.app.AlertDialog.Builder(a)
                .setTitle("Trip code " + code)
                .setItems(new String[]{"Share code with a rider", "Share live link (view only)"}, (d, w) -> {
                    if (w == 0) a.shareCode(code);
                    else a.shareWatch(code);
                })
                .show();
    }

    @Override public View view() { return root; }

    @Override
    public boolean back() {
        if (RideService.running() || step == HOME) return false;
        go(HOME);
        return true;
    }

    @Override
    public void update() {
        RideService s = RideService.instance;
        boolean run = s != null && RideService.running();
        Kit.show((View) before.getParent(), !run);
        Kit.show(during, run);
        if (run) updateRide(s);
        else updateBefore();
    }

    private void updateBefore() {
        showMissing(permNote, "before you ride");
        String saved = p.getString("name", "");
        if (!nameEt.hasFocus() && !saved.equals(nameEt.getText().toString().trim())) nameEt.setText(saved);
        String last = p.getString("code", "");
        rejoinBtn.setText("Rejoin last ride (" + last + ")");
        Kit.show(rejoinBtn, !last.isEmpty());
        Kit.show(home, step == HOME);
        Kit.show(create, step == CREATE);
        Kit.show(join, step == JOIN);
        if (step == CREATE) codeTv.setText(draft());
    }

    private void updateRide(RideService s) {
        List<Rider> list = s.sortedOthers();
        String dest = s.destName();
        title.setText(dest != null ? dest : "Ride " + s.code());
        Rider me = s.me();
        String sum = list.isEmpty() ? "Only you so far" : (list.size() + 1) + " riders";
        if (me != null && me.remaining >= 0) sum += " · " + Fmt.dist(me.remaining) + " to go";
        summary.setText(sum);
        boolean online = s.isConnected(), gps = s.hasFreshGps();
        status.setText(!online ? "Offline" : !gps ? "No GPS" : "Live");
        status.setTextColor(!online ? Ui.ALERT : !gps ? Ui.BEHIND : Ui.AHEAD);
        problem.setText(!online ? "No connection to the group. It keeps retrying. Check mobile data, and turn off any VPN or Private DNS."
                : !gps ? "Waiting for your location. It works best outdoors." : "");
        Kit.show(problem, problem.length() > 0);
        showMissing(ridePermNote, "for this ride");
        alone.setText("Nobody else has joined yet. Tap Invite to send code " + s.code() + ".");
        Kit.show(alone, list.isEmpty());

        long now = System.currentTimeMillis();
        while (rows.size() < list.size()) {
            Row r = new Row();
            rows.add(r);
            ridersBox.addView(r.v, k.below(10));
        }
        for (int i = 0; i < rows.size(); i++) {
            boolean on = i < list.size();
            Kit.show(rows.get(i).v, on);
            if (on) rows.get(i).bind(list.get(i), now);
        }
    }

    /** Dot, name and detail on the left, gap on the right, call button at the end. */
    private final class Row {
        final LinearLayout v = k.row();
        final View dot = new View(a);
        final TextView name = k.text("", 17, Ui.FG, true), detail = k.muted(""),
                contact = k.muted(""), gap = k.text("", 18, Ui.FG, true), sub = k.text("", 13, Ui.FG, false);
        final ImageButton call = k.iconButton(R.drawable.ic_phone, "Call", null);
        String id, number;

        Row() {
            v.setBackground(Ui.pressable(a, Ui.CARD, 14));
            v.setPadding(k.dp(14), k.dp(10), k.dp(10), k.dp(10));
            v.setOnClickListener(x -> a.riderDialog(id));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(k.dp(12), k.dp(12));
            dl.rightMargin = k.dp(10);
            v.addView(dot, dl);
            LinearLayout left = k.column();
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            left.addView(name);
            left.addView(contact);
            left.addView(detail);
            v.addView(left, k.share(false));
            LinearLayout right = k.column();
            right.setGravity(Gravity.END);
            right.setPadding(k.dp(8), 0, k.dp(10), 0);
            right.addView(gap);
            right.addView(sub);
            v.addView(right);
            call.setOnClickListener(x -> {
                if (number != null) a.callNumber(number);
                else a.linkRider(id, name.getText().toString());
            });
            v.addView(call);
        }

        void bind(Rider r, long now) {
            id = r.id;
            number = Contacts.riderNumber(a, r.id, r.name);
            dot.setBackground(Ui.dot(r.color));
            name.setText(r.name);
            String cn = Contacts.riderContactName(a, r.id, r.name);
            contact.setText(cn == null ? "" : "Contact: " + cn);
            Kit.show(contact, cn != null);
            String d = Fmt.detail(r, now);
            if (r.battery > 30) d += " · battery " + r.battery + "%";   // detail() already has low ones
            detail.setText(d);
            detail.setTextColor(d.startsWith("STOPPED") || d.startsWith("last update") ? Ui.ALERT : Ui.FG_MUTED);
            int[] col = new int[1];
            String g = Fmt.gapMain(r.gap, col), s = Fmt.gapSub(r.gap);
            gap.setText(g);
            gap.setTextColor(col[0]);
            sub.setText(s);
            call.setImageResource(number != null ? R.drawable.ic_phone : R.drawable.ic_link);
            call.setContentDescription(number != null ? "Call " + r.name : "Link " + r.name + " to a phone contact");
            v.setContentDescription(r.name + (cn == null ? "" : ", contact " + cn) + ", " + g.replace("▲", "ahead").replace("▼", "behind") + ", " + s + ", " + d + ". More options.");
        }
    }
}
