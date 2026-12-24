package com.groupride.app;

import android.content.SharedPreferences;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

/** A menu of settings; each row opens its own page. */
final class SettingsPage implements Page {
    private final MainActivity a;
    private final Kit k;
    private final SharedPreferences p;
    private final ScrollView root;
    private String sub = "";          // "" = the menu
    private TextView connectionTv;
    private boolean renderedRunning;

    SettingsPage(MainActivity a, String sub) {
        this.a = a;
        k = a.kit;
        p = Prefs.get(a);
        root = new ScrollView(a);
        root.setFillViewport(true);
        this.sub = sub == null ? "" : sub;
        render();
    }

    String sub() { return sub; }

    void open(String name) {
        sub = name;
        a.hideKeyboard();
        render();
        root.scrollTo(0, 0);
    }

    @Override public View view() { return root; }

    @Override
    public boolean back() {
        if (sub.isEmpty()) return false;
        open("");
        return true;
    }

    /** Rebuilds what can change outside the page. Pages with a text field are left alone. */
    @Override
    public void update() {
        // A ride starting or ending locks or unlocks fields. Never rebuild under someone who is typing.
        if (renderedRunning != RideService.running() && !(root.findFocus() instanceof EditText)) render();
        if (connectionTv != null) connectionTv.setText(connection());
    }

    /** After returning from Android's own settings or a contact picker. */
    void refresh() {
        if (sub.isEmpty() || sub.equals("permissions") || sub.equals("favourites")) render();
    }

    void render() {
        connectionTv = null;
        renderedRunning = RideService.running();
        LinearLayout c = k.pageColumn();
        switch (sub) {
            case "profile": profile(c); break;
            case "alerts": alerts(c); break;
            case "favourites": favourites(c); break;
            case "permissions": permissions(c); break;
            case "advanced": advanced(c); break;
            default: sub = ""; menu(c);
        }
        root.removeAllViews();
        root.addView(c);
    }

    // ---------------- Menu ----------------

    private void menu(LinearLayout c) {
        c.addView(k.heading("Settings"));
        String name = p.getString("name", "");
        item(c, R.drawable.ic_person, "Profile", name.isEmpty() ? "Add your name" : name, Ui.FG_MUTED, "profile");
        double km = Prefs.gapAlertKm(a);
        item(c, R.drawable.ic_volume, "Alerts and voice", !p.getBoolean("voice", true) ? "Off"
                : km > 0 ? "Rider stopped, gap over " + trim(km) + " km" : "Rider stopped", Ui.FG_MUTED, "alerts");
        int n = Contacts.favourites(a).size();
        item(c, R.drawable.ic_star, "Favourite contacts", n == 0 ? "Call home from the panel" : n == 1 ? "1 contact" : n + " contacts", Ui.FG_MUTED, "favourites");
        int missing = Permissions.missingRequired(a);
        item(c, R.drawable.ic_shield, "Permissions", missing == 0 ? "Ready to ride" : missing + " needed",
                missing == 0 ? Ui.FG_MUTED : Ui.BANNER, "permissions");
        item(c, R.drawable.ic_server, "Advanced", "Server and connection", Ui.FG_MUTED, "advanced");
    }

    private void item(LinearLayout c, int icon, String title, String detail, int detailColor, String target) {
        LinearLayout r = k.row();
        r.setBackground(Ui.pressable(a, Ui.CARD, 14));
        r.setPadding(k.dp(16), k.dp(12), k.dp(12), k.dp(12));
        r.setMinimumHeight(k.dp(64));
        r.setOnClickListener(v -> open(target));
        LinearLayout tx = k.column();
        tx.addView(k.text(title, 16, Ui.FG, true));
        tx.addView(k.text(detail, 14, detailColor, false));
        r.addView(iconView(icon, Ui.LINK));
        r.addView(tx, k.share(false));
        r.addView(iconView(R.drawable.ic_chevron, Ui.FG_MUTED));
        c.addView(r, k.below(12));
    }

    private View iconView(int icon, int color) {
        android.widget.ImageView i = new android.widget.ImageView(a);
        i.setImageDrawable(Ui.icon(a, icon, color, 24));
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(k.dp(24), k.dp(24));
        lp.rightMargin = k.dp(14);
        i.setLayoutParams(lp);
        return i;
    }

    private void header(LinearLayout c, String title) {
        LinearLayout r = k.row();
        ImageButton b = k.iconButton(R.drawable.ic_back, "Back to settings", v -> back());
        r.addView(b);
        TextView t = k.heading(title);
        t.setPadding(k.dp(12), 0, 0, 0);
        r.addView(t, k.share(false));
        c.addView(r);
    }

    // ---------------- Pages ----------------

    private void profile(LinearLayout c) {
        header(c, "Profile");
        LinearLayout d = k.card();
        d.addView(k.muted("Your name"));
        EditText e = k.edit("Name the others will see", p.getString("name", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        e.setContentDescription("Your name");
        boolean run = RideService.running();
        e.setEnabled(!run);
        d.addView(e);
        d.addView(k.muted(run ? "End the ride to change your name." : "Saved as you type."), k.below(4));
        onText(e, s -> p.edit().putString("name", s.trim()).apply());
        c.addView(d, k.below(16));
    }

    private void alerts(LinearLayout c) {
        header(c, "Alerts and voice");
        LinearLayout d = k.card();
        Switch sw = new Switch(a);
        sw.setText("Spoken alerts");
        sw.setTextSize(16);
        sw.setTextColor(Ui.FG);
        sw.setMinHeight(k.dp(48));
        sw.setChecked(p.getBoolean("voice", true));
        sw.setOnCheckedChangeListener((v, on) -> p.edit().putBoolean("voice", on).apply());
        d.addView(sw);
        d.addView(k.muted("Says when a rider stops, their battery is low, or the gap gets too big. Messages from riders are always read aloud."));
        c.addView(d, k.below(16));

        LinearLayout g = k.card();
        g.addView(k.muted("Alert when a gap is over (km)"));
        EditText e = k.edit("5", p.getString("gapKm", "5"), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setContentDescription("Gap alert distance in kilometres");
        g.addView(e);
        TextView note = k.muted("Set 0 to turn off gap alerts.");
        g.addView(note, k.below(4));
        onText(e, s -> {
            boolean ok;
            try { ok = Double.parseDouble(s.trim()) >= 0; } catch (NumberFormatException x) { ok = false; }
            note.setText(ok ? "Set 0 to turn off gap alerts." : "Enter a number, such as 5. Your last value is still in use.");
            note.setTextColor(ok ? Ui.FG_MUTED : Ui.ALERT);
            if (ok) p.edit().putString("gapKm", s.trim()).apply();
        });
        c.addView(g, k.below(12));
    }

    private void favourites(LinearLayout c) {
        header(c, "Favourite contacts");
        c.addView(k.muted("They appear under Call on the floating panel. Numbers stay on this phone."), k.below(12));
        List<Contacts.Entry> favs = Contacts.favourites(a);
        for (int i = 0; i < favs.size(); i++) {
            Contacts.Entry f = favs.get(i);
            final int idx = i;
            LinearLayout d = k.card();
            d.addView(k.text(f.label, 16, Ui.FG, true));
            d.addView(k.muted(f.number));
            d.addView(k.pair(
                    k.button("Call", R.drawable.ic_phone, v -> a.callNumber(f.number)),
                    k.button("Remove", R.drawable.ic_minus, v -> new android.app.AlertDialog.Builder(a)
                            .setTitle("Remove " + f.label + "?")
                            .setMessage("It will no longer appear on the Call panel.")
                            .setPositiveButton("Remove", (x, w) -> { Contacts.removeFavourite(a, idx); render(); })
                            .setNegativeButton("Cancel", null)
                            .show())), k.below(10));
            c.addView(d, k.below(12));
        }
        c.addView(k.primary("Add a favourite", R.drawable.ic_add, v -> a.pickFavourite()), k.below(16));
    }

    private void permissions(LinearLayout c) {
        header(c, "Permissions");
        List<Permissions.Item> all = Permissions.list(a);
        c.addView(k.text("Needed for a ride", 17, Ui.FG, true), k.below(20));
        for (Permissions.Item i : all) if (i.required) permission(c, i);
        c.addView(k.text("Optional", 17, Ui.FG, true), k.below(24));
        for (Permissions.Item i : all) if (!i.required) permission(c, i);
        c.addView(k.muted("If Android says \"Restricted setting\", open App info, tap the three dots at the top right, choose Allow restricted settings, then try again."), k.below(16));
        c.addView(k.button("App info", R.drawable.ic_settings, v -> Permissions.openAppInfo(a)), k.below(8));
    }

    private void permission(LinearLayout c, Permissions.Item i) {
        LinearLayout d = k.card();
        LinearLayout r = k.row();
        r.addView(k.text(i.title, 16, Ui.FG, true), k.share(false));
        r.addView(k.text(i.granted ? "✓ Allowed" : i.required ? "Needed" : "Off", 14,
                i.granted ? Ui.AHEAD : i.required ? Ui.BANNER : Ui.FG_MUTED, true));
        d.addView(r);
        d.addView(k.muted(i.why), k.below(2));
        if (!i.granted) {
            TextView b = i.required ? k.primary("Allow", 0, v -> i.ask.run()) : k.button("Allow", 0, v -> i.ask.run());
            b.setContentDescription("Allow " + i.title);
            d.addView(b, k.below(10));
        }
        c.addView(d, k.below(10));
    }

    private void advanced(LinearLayout c) {
        header(c, "Advanced");
        LinearLayout d = k.card();
        d.addView(k.muted("Server"));
        EditText e = k.edit(Prefs.DEFAULT_BROKER, p.getString("broker", Prefs.DEFAULT_BROKER), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setContentDescription("Server address");
        boolean run = RideService.running();
        e.setEnabled(!run);
        d.addView(e);
        d.addView(k.muted(run ? "End the ride to change the server."
                : "Most groups never need to change this. All riders must use the same server."), k.below(4));
        onText(e, s -> p.edit().putString("broker", s.trim()).apply());
        if (!run) d.addView(k.button("Use the default server", 0, v -> e.setText(Prefs.DEFAULT_BROKER)), k.below(10));
        c.addView(d, k.below(16));

        LinearLayout s = k.card();
        s.addView(k.text("Connection", 16, Ui.FG, true));
        connectionTv = k.muted(connection());
        s.addView(connectionTv, k.below(4));
        c.addView(s, k.below(12));
    }

    private static String connection() {
        RideService s = RideService.instance;
        return s == null || !RideService.running() ? "Not connected. It connects when a ride starts." : s.statusText();
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static void onText(EditText e, Consumer<String> f) {
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int i, int n, int m) {}
            @Override public void onTextChanged(CharSequence s, int i, int n, int m) {}
            @Override public void afterTextChanged(Editable s) { f.accept(s.toString()); }
        });
    }
}
