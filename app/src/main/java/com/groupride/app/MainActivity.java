package com.groupride.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The app screen: four pages behind a bottom bar, plus what they share (ride start/stop, calls, contacts). */
public class MainActivity extends Activity implements RideService.UiListener {
    /** Intent extra: page to open, one of {@link #open}'s names. */
    static final String EXTRA_OPEN = "open";
    static final int REQ_OTHER = 2;
    private static final int REQ_LOC = 1, REQ_CALL = 3, REQ_PICK_RIDER = 10, REQ_PICK_FAV = 11;
    private static final int RIDE = 0, MAP = 1, MESSAGES = 2, SETTINGS = 3;
    private static final String[] TABS = {"Ride", "Map", "Messages", "Settings"};
    private static final int[] TAB_ICONS = {R.drawable.ic_ride, R.drawable.ic_map, R.drawable.ic_chat, R.drawable.ic_settings};

    Kit kit;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Page[] pages = new Page[4];
    private final TextView[] tabs = new TextView[4];
    private MapPage mapPage;
    private SettingsPage settings;
    private int tab;
    private String pendingRiderId, pendingRiderName, pendingCall, pendingStart;
    private boolean starting, askRationale;
    private long askedAt;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        kit = new Kit(this);
        if (b != null) {
            tab = b.getInt("tab");
            pendingRiderId = b.getString("linkId");
            pendingRiderName = b.getString("linkName");
            pendingStart = b.getString("start");
            pendingCall = b.getString("call");
        }
        pages[RIDE] = new RidePage(this);
        pages[MAP] = mapPage = new MapPage(this);
        pages[MESSAGES] = new MessagesPage(this);
        pages[SETTINGS] = settings = new SettingsPage(this, b == null ? "" : b.getString("settings"));

        LinearLayout root = kit.column();
        root.setBackgroundColor(Ui.BG);
        FrameLayout content = new FrameLayout(this);
        for (Page p : pages) content.addView(p.view());
        root.addView(content, kit.fill());
        View line = new View(this);
        line.setBackgroundColor(Ui.BORDER);
        root.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, kit.dp(1)));
        root.addView(bottomBar());
        setContentView(root);
        select(tab);
        if (b == null) handleIntent(getIntent());
    }

    private LinearLayout bottomBar() {
        LinearLayout bar = kit.row();
        bar.setBackgroundColor(Ui.CARD);
        for (int i = 0; i < TABS.length; i++) {
            final int n = i;
            TextView t = kit.text(TABS[i], 12, Ui.FG_MUTED, true);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setMinHeight(kit.dp(60));
            t.setPadding(0, kit.dp(8), 0, kit.dp(6));
            t.setCompoundDrawablePadding(kit.dp(2));
            t.setBackground(Ui.pressable(this, Ui.CARD, 0));
            t.setOnClickListener(v -> {
                if (n == SETTINGS && tab == SETTINGS) settings.open("");   // tap again: back to the menu
                select(n);
            });
            tabs[i] = t;
            bar.addView(t, kit.share(false));
        }
        return bar;
    }

    private void select(int n) {
        boolean changed = n != tab;
        if (changed) hideKeyboard();
        tab = n;
        for (int i = 0; i < pages.length; i++) Kit.show(pages[i].view(), i == n);
        if (n == SETTINGS && changed) settings.render();
        onRideUpdate();
    }

    private void styleTabs() {
        int unread = tab == MESSAGES ? 0 : MessagesPage.unread();
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == tab, badge = i == MESSAGES && unread > 0;
            int color = on ? Ui.LINK : badge ? Ui.BANNER : Ui.FG_MUTED;
            String label = badge ? "Messages (" + unread + ")" : TABS[i];
            if (tabs[i].getCurrentTextColor() == color && label.contentEquals(tabs[i].getText()) && tabs[i].getTag() != null) continue;
            tabs[i].setTag(label);
            tabs[i].setText(label);
            tabs[i].setTextColor(color);
            tabs[i].setSelected(on);
            tabs[i].setCompoundDrawables(null, Ui.icon(this, TAB_ICONS[i], color, 24), null, null);
        }
    }

    /** Opens a page by name: ride, map, messages, settings, or a settings page such as "permissions". */
    void open(String name) {
        switch (name) {
            case "ride": select(RIDE); break;
            case "map": select(MAP); break;
            case "messages": select(MESSAGES); break;
            default:
                settings.open("settings".equals(name) ? "" : name);
                select(SETTINGS);
        }
    }

    @Override
    public void onBackPressed() {
        if (pages[tab].back()) return;
        if (tab != RIDE) select(RIDE);
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("tab", tab);
        b.putString("settings", settings.sub());
        b.putString("linkId", pendingRiderId);
        b.putString("linkName", pendingRiderName);
        b.putString("start", pendingStart);
        b.putString("call", pendingCall);
    }

    @Override
    protected void onResume() {
        super.onResume();
        RideService.uiListener = this;
        RideService.appVisible = true;
        mapPage.map.onResume();
        RideService s = RideService.instance;
        if (s != null) s.ensureOverlay();
        settings.refresh();
        onRideUpdate();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (RideService.uiListener == this) RideService.uiListener = null;
        mapPage.map.onPause();
    }

    /** Not in onPause: a permission dialog only pauses the app, and the panel would cover it and block its buttons. */
    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations()) return;   // rotating: the app is back at once, so don't flash the panel
        RideService.appVisible = false;
        RideService s = RideService.instance;
        if (s != null) s.ensureOverlay();
    }

    @Override
    protected void onDestroy() {
        mapPage.destroy();
        super.onDestroy();
    }

    @Override
    public void onRideUpdate() {
        pages[tab].update();
        styleTabs();
    }

    // ---------------- Ride ----------------

    /** False while a ride is starting or running; check before making or validating a code. */
    boolean canStart() { return !starting && !RideService.running(); }

    /** Starts sharing with this code, asking for location first if needed. */
    void startRide(String code) {
        // A second tap must not replace the code of the ride that is starting or running.
        if (!canStart()) return;
        hideKeyboard();
        if (!Permissions.location(this)) {
            pendingStart = code;
            askLocation();
            return;
        }
        pendingStart = null;
        Prefs.get(this).edit()
                .putString("code", Crypto.normalize(code))
                .remove("draftCode").remove("joinCode").remove("rideStep")
                .apply();
        // Leave the Create or Join step now: an update before the service is up must not make a new code.
        ((RidePage) pages[RIDE]).reset();
        starting = true;
        startForegroundService(new Intent(this, RideService.class).setAction(RideService.ACTION_START));
        h.postDelayed(() -> {
            starting = false;   // if the service didn't come up, the user can try again
            if (!isDestroyed()) onRideUpdate();
        }, 2000);
    }

    void confirmEndRide() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("End your ride?")
                .setMessage("You stop sharing your location, and the panel closes. The others keep riding.")
                .setPositiveButton("End ride", (d, w) -> {
                    startService(new Intent(this, RideService.class).setAction(RideService.ACTION_STOP));
                    h.postDelayed(this::onRideUpdate, 300);
                })
                .setNegativeButton("Keep riding", null)
                .show();
    }

    void shareCode(String code) {
        share("Join my GroupRide trip. Trip code: " + code, "Share trip code");
    }

    /** Read-only link for family: opens in any browser, can't join or send messages. */
    void shareWatch(String code) {
        share("Follow our bike ride live on the map, no app needed: " + Prefs.VIEWER_URL + "#w=" + Crypto.watchCode(code), "Share live link");
    }

    private void share(String text, String title) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, title));
    }

    void openGoogleMaps() {
        RideService s = RideService.instance;
        JSONObject d = s != null ? s.dest : null;
        maps(d != null ? "google.navigation:q=" + d.optDouble("dla") + "," + d.optDouble("dlo") + "&mode=l" : "geo:0,0");
    }

    private void maps(String uri) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
        i.setPackage("com.google.android.apps.maps");
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            toast("Google Maps isn't installed on this phone");
        }
    }

    // ---------------- Riders and calls ----------------

    void riderDialog(String id) {
        RideService s = RideService.instance;
        Rider r = s == null ? null : s.findRider(id);
        if (r == null) return;
        String num = Contacts.riderNumber(this, r.id, r.name);
        String cn = Contacts.riderContactName(this, r.id, r.name);
        List<String> items = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        if (num != null) {
            items.add("Call " + (cn != null ? cn : r.name));
            acts.add(() -> callNumber(num));
        }
        items.add(num == null ? "Link " + r.name + " to a phone contact" : "Change linked contact");
        acts.add(() -> linkRider(r.id, r.name));
        if (r.trail.hasHead) {
            items.add("Navigate to " + r.name);
            acts.add(() -> maps("google.navigation:q=" + r.trail.headLat + "," + r.trail.headLon + "&mode=l"));
        }
        items.add("Remove from list");
        acts.add(() -> { s.removeRider(r.id); toast(r.name + " removed. They come back if they send a new location."); });
        new android.app.AlertDialog.Builder(this)
                .setTitle(r.name)
                .setItems(items.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .show();
    }

    void linkRider(String id, String name) {
        pendingRiderId = id;
        pendingRiderName = name;
        toast("Pick a contact for " + name);
        pickContact(REQ_PICK_RIDER);
    }

    void pickFavourite() { pickContact(REQ_PICK_FAV); }

    private void pickContact(int req) {
        try {
            startActivityForResult(Contacts.pickIntent(), req);
        } catch (Exception e) {
            toast("No contacts app found");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        String[] c = Contacts.readPicked(this, data.getData());
        if (c == null) { toast("Couldn't read that contact"); return; }
        if (requestCode == REQ_PICK_RIDER && pendingRiderId != null) {
            Contacts.linkRider(this, pendingRiderId, pendingRiderName, c[0], c[1]);
            toast(pendingRiderName + " is linked to " + c[0]);
            pendingRiderId = null;
            onRideUpdate();
        } else if (requestCode == REQ_PICK_FAV) {
            EditText label = kit.edit("Label, such as Home", c[0], InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Favourite: " + c[0])
                    .setView(label)
                    .setPositiveButton("Save", (d, w) -> {
                        String l = label.getText().toString().trim();
                        Contacts.addFavourite(this, l.isEmpty() ? c[0] : l, c[1]);
                        settings.refresh();
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        }
    }

    void callNumber(String num) {
        if (!Contacts.canCallDirectly(this)) {
            pendingCall = num;
            requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_CALL);
            return;
        }
        Contacts.call(this, num);
    }

    // ---------------- Intents and permissions ----------------

    private void handleIntent(Intent i) {
        if (i == null) return;
        String page = i.getStringExtra(EXTRA_OPEN), rider = i.getStringExtra("linkRider");
        i.removeExtra(EXTRA_OPEN);
        i.removeExtra("linkRider");
        if (page != null) open(page);
        if (rider != null) linkRider(rider, i.getStringExtra("linkName"));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    void askLocation() {
        ask(REQ_LOC, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    /** Requests permissions, noting what is needed to tell a permanent denial from a dismissed dialog. */
    void ask(int req, String... perms) {
        askRationale = shouldShowRequestPermissionRationale(perms[0]);
        askedAt = SystemClock.elapsedRealtime();
        requestPermissions(perms, req);
    }

    /**
     * True if Android will not ask for this permission again. It reports the same for a dialog that
     * was only dismissed, so also require that it was refused before, or that no dialog had time to show.
     */
    private boolean blocked(String perm) {
        return checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED
                && !shouldShowRequestPermissionRationale(perm)
                && (askRationale || SystemClock.elapsedRealtime() - askedAt < 500);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CALL && pendingCall != null) {
            Contacts.call(this, pendingCall); // direct call if granted, dialer otherwise
            pendingCall = null;
        }
        if (requestCode == REQ_LOC && pendingStart != null && grantResults.length > 0) {
            String code = pendingStart;
            pendingStart = null;
            if (Permissions.location(this)) {
                startRide(code);
            } else {
                toast("A ride needs your precise location. Allow it here, or in App info.");
                open("permissions");
            }
        }
        // Call keeps falling back to the dialer; elsewhere "Allow" must still lead somewhere.
        if (requestCode != REQ_CALL && grantResults.length > 0 && blocked(permissions[0])) {
            toast("Android won't ask again. Allow it in App info, under Permissions.");
            Permissions.openAppInfo(this);
        }
        settings.refresh();
        onRideUpdate();
    }

    // ---------------- Small helpers ----------------

    void hideKeyboard() {
        View f = getCurrentFocus();
        if (f == null) return;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(f.getWindowToken(), 0);
        f.clearFocus();
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
