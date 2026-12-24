package com.groupride.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs for the whole ride (foreground service): reads GPS, shares it with the group, receives
 * the others' positions, computes gaps every second and drives the floating panel.
 * All state is touched on the main thread only.
 */
public class RideService extends Service implements RideLink.Listener, LocationListener {
    private static final String TAG = "GroupRide";
    static final String ACTION_START = "com.groupride.START";
    static final String ACTION_STOP = "com.groupride.STOP";
    private static final String CHANNEL = "ride";
    private static final int NOTIF_ID = 1;
    private static final long POS_INTERVAL = 4000, HEARTBEAT = 30_000, TRACK_INTERVAL = 120_000;
    private static final long FORGET_AFTER = 6 * 3600_000L;
    private static final int[] PALETTE = {0xFF4FC3F7, 0xFFF06292, 0xFFBA68C8, 0xFFFFD54F, 0xFF4DB6AC, 0xFFFF8A65, 0xFF9575CD, 0xFFAED581};

    static RideService instance;

    interface UiListener { void onRideUpdate(); }
    static UiListener uiListener;
    /** True while GroupRide's own screen is in front: the floating panel is hidden then. */
    static boolean appVisible;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private boolean running;
    private String myId, code;
    private Crypto crypto;
    private MultiLink link;
    private Rider me;
    private final LinkedHashMap<String, Rider> riders = new LinkedHashMap<>();
    private int nextColor;

    private boolean connected;
    private String linkDetail = "Connecting to server…";
    private long lastPosPub, lastTrackPub, lastGpsFix, lastNotif;
    private float lastAccuracy = -1;

    JSONObject dest;
    private Trail route;
    private String routeKey, routeStatus = "";

    private Overlay overlay;
    private MusicControl music;
    private Alerts alerts;
    private PowerManager.WakeLock wakeLock;
    private LocationManager lm;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            onTick();
            main.postDelayed(this, 1000);
        }
    };
    private final Runnable soon = () -> { if (overlay != null) overlay.updateMusic(); };

    static boolean running() { return instance != null && instance.running; }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopRide();
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;
        try {
            startForegroundCompat(buildNotification("Starting…"));
        } catch (Exception e) {
            // e.g. restarted in background without location permission
            Log.w(TAG, "cannot start foreground", e);
            stopSelf();
            return START_NOT_STICKY;
        }
        begin();
        return START_STICKY;
    }

    private void startForegroundCompat(Notification n) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        else startForeground(NOTIF_ID, n);
    }

    private void begin() {
        instance = this;
        running = true;
        prefs = Prefs.get(this);
        myId = Prefs.riderId(this);
        code = Crypto.normalize(prefs.getString("code", ""));
        crypto = new Crypto(code);
        me = new Rider(myId);
        me.name = prefs.getString("name", "Me");

        music = new MusicControl(this, () -> { if (overlay != null) overlay.updateMusic(); });
        alerts = new Alerts(this);
        overlay = new Overlay(this);
        overlay.show();

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GroupRide:ride");
        wakeLock.acquire(14 * 3600_000L);

        startLocation();

        String savedG = prefs.getString("regroup_" + crypto.room, null);
        if (savedG != null) {
            try {
                JSONObject g = new JSONObject(savedG);
                if (System.currentTimeMillis() - g.optLong("t") < 12 * 3600_000L) regroup = g;
            } catch (Exception ignored) {}
        }
        String saved = prefs.getString("dest_" + crypto.room, null);
        if (saved != null) {
            try { applyDest(new JSONObject(saved), false); } catch (Exception ignored) {}
        }

        String broker = prefs.getString("broker", Prefs.DEFAULT_BROKER).trim();
        if (broker.isEmpty()) broker = Prefs.DEFAULT_BROKER;
        try {
            String clientId = "gr-" + myId.substring(0, 8) + "-" + Long.toHexString(System.nanoTime() & 0xffffff);
            link = new MultiLink(broker, crypto, Crypto.forWatch(Crypto.watchCode(code)), clientId, main, this);
            link.connect();
        } catch (Exception e) {
            Log.w(TAG, "bad broker", e);
            linkDetail = "Bad server address: " + broker;
        }
        main.post(tick);
    }

    void stopRide() {
        running = false;
        main.removeCallbacks(tick);
        if (lm != null) {
            try { lm.removeUpdates(this); } catch (Exception ignored) {}
        }
        if (link != null) link.close();
        if (overlay != null) overlay.destroy();
        if (music != null) music.release();
        if (alerts != null) alerts.shutdown();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if (instance == this) instance = null;
        notifyUi();
    }

    @Override
    public void onDestroy() {
        if (running) stopRide();
        io.shutdownNow();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    // ---------------- Location ----------------

    private void startLocation() {
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            if (lm.getAllProviders().contains(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 0, this, Looper.getMainLooper());
            if (lm.getAllProviders().contains(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10000, 0, this, Looper.getMainLooper());
        } catch (SecurityException e) {
            Log.w(TAG, "location", e);
        }
    }

    @Override
    public void onLocationChanged(Location l) {
        if (!running) return;
        long now = System.currentTimeMillis();
        boolean gps = LocationManager.GPS_PROVIDER.equals(l.getProvider());
        if (!gps && now - lastGpsFix < 20_000) return;   // prefer GPS when we have it
        float acc = l.hasAccuracy() ? l.getAccuracy() : 50;
        if (acc > 60 && me.trail.hasHead && now - me.trail.headT < 60_000) return; // skip poor fixes
        if (me.trail.hasHead) {
            // ignore GPS glitches that would mean riding faster than 250 km/h
            long dt = now - me.trail.headT;
            double jump = Geo.dist(me.trail.headLat, me.trail.headLon, l.getLatitude(), l.getLongitude());
            if (dt > 0 && dt < 120_000 && jump > 200 && jump / (dt / 1000.0) > 70) return;
        }
        if (gps) lastGpsFix = now;
        lastAccuracy = acc;
        me.trail.addFix(l.getLatitude(), l.getLongitude(), now);
        me.speed = l.hasSpeed() ? l.getSpeed() : 0;
        me.lastHeard = now;
        if (now - lastPosPub >= POS_INTERVAL) publishPos(now);
    }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}

    // ---------------- Publishing ----------------

    private void publishPos(long now) {
        if (link == null || !me.trail.hasHead) return;
        try {
            JSONObject o = new JSONObject();
            o.put("n", me.name);
            o.put("la", me.trail.headLat);
            o.put("lo", me.trail.headLon);
            o.put("sp", Math.round(me.speed * 10) / 10.0);
            o.put("t", me.trail.headT);
            if (me.remaining >= 0) o.put("rem", Math.round(me.remaining));
            int bat = batteryPercent();
            if (bat >= 0) o.put("b", bat);
            link.publish("p/" + myId, o, true);
            lastPosPub = now;
        } catch (Exception e) {
            Log.w(TAG, "pos", e);
        }
    }

    private void publishTrack(long now) {
        if (link == null) return;
        // Re-share the destination too: not every relay keeps messages for late joiners.
        if (dest != null) link.publish("d", dest, true);
        if (regroup != null) link.publish("g", regroup, true);
        if (me.trail.n == 0) { lastTrackPub = now; return; }
        try {
            JSONObject o = TrackCodec.encode(me.trail, now);
            if (o == null) return;
            o.put("n", me.name);
            link.publish("t/" + myId, o, true);
            lastTrackPub = now;
        } catch (Exception e) {
            Log.w(TAG, "track", e);
        }
    }

    // ---------------- Incoming ----------------

    private Rider rider(String id) {
        Rider r = riders.get(id);
        if (r == null) {
            r = new Rider(id);
            r.color = PALETTE[nextColor++ % PALETTE.length];
            riders.put(id, r);
        }
        return r;
    }

    @Override
    public void onLinkMessage(String kind, String id, JSONObject o) {
        long now = System.currentTimeMillis();
        try {
            if (o == null) {
                // Saved message deleted on the server: that rider has been removed.
                if ("p".equals(kind) && !id.equals(myId)) riders.remove(id);
                onTick();
                return;
            }
            switch (kind) {
                case "m":
                    onQuickMessage(id, o, now);
                    break;
                case "g":
                    applyRegroup(o, false);
                    break;
                case "p": {
                    if (id.isEmpty() || id.equals(myId)) return;
                    long t = o.getLong("t");
                    if (now - t > FORGET_AFTER) return;
                    Long removed = removedAt.get(id);
                    if (removed != null) {
                        if (t <= removed) return;   // hidden by the user until they send something new
                        removedAt.remove(id);
                    }
                    Rider r = rider(id);
                    r.name = o.optString("n", r.name);
                    r.lastHeard = now;
                    if (!r.trail.hasHead || t > r.trail.headT) {
                        r.trail.addFix(o.getDouble("la"), o.getDouble("lo"), t);
                        r.speed = o.optDouble("sp", 0);
                        r.battery = o.optInt("b", -1);
                    }
                    break;
                }
                case "t": {
                    if (id.isEmpty()) return;
                    if (id.equals(myId)) {
                        // Our own retained track: restores our trail after an app restart.
                        TrackCodec.mergeInto(me.trail, o);
                        return;
                    }
                    if (now - o.optLong("t0", 0) > FORGET_AFTER + TrackCodec.WINDOW_MS) return;
                    if (removedAt.containsKey(id)) return;
                    Rider r = rider(id);
                    r.name = o.optString("n", r.name);
                    TrackCodec.mergeInto(r.trail, o);
                    break;
                }
                case "d":
                    applyDest(o, false);
                    break;
                default:
                    break;
            }
        } catch (Exception e) {
            Log.w(TAG, "message " + kind, e);
        }
        onTick();
    }

    @Override
    public void onLinkStatus(boolean c, String detail) {
        boolean was = connected;
        connected = c;
        linkDetail = detail;
        if (c && !was) {
            long now = System.currentTimeMillis();
            publishPos(now);
            main.postDelayed(() -> { if (running) publishTrack(System.currentTimeMillis()); }, 2000);
        }
        onTick();
    }

    private int batteryPercent() {
        try {
            android.os.BatteryManager bm = (android.os.BatteryManager) getSystemService(BATTERY_SERVICE);
            int v = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return v > 0 && v <= 100 ? v : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** Link family can open in a browser to follow the ride (read-only). */
    String watchLink() {
        return Prefs.VIEWER_URL + "#w=" + Crypto.watchCode(code);
    }

    // ---------------- Regroup point ----------------

    JSONObject regroup; // {name, la, lo, by, t, on}

    boolean regroupActive() { return regroup != null && regroup.optBoolean("on"); }

    private double regroupDistOf(Rider r) {
        if (!regroupActive() || !r.trail.hasHead) return -1;
        return Geo.dist(r.trail.headLat, r.trail.headLon, regroup.optDouble("la"), regroup.optDouble("lo"));
    }

    /** Regroup at my current spot (name filled in from the map shortly after). */
    String setRegroupHere() {
        if (!me.trail.hasHead) return "Waiting for your GPS location — try again in a moment";
        final double la = me.trail.headLat, lo = me.trail.headLon;
        String err = setRegroup(me.name + "'s location", la, lo);
        io.execute(() -> {
            try {
                String nice = RouteApi.reverse(la, lo);
                if (nice != null) main.post(() -> {
                    if (regroupActive() && regroup.optDouble("la") == la && regroup.optDouble("lo") == lo) setRegroup(nice, la, lo);
                });
            } catch (Exception ignored) {}
        });
        return err;
    }

    String setRegroup(String name, double la, double lo) {
        try {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("la", la);
            o.put("lo", lo);
            o.put("by", me.name);
            o.put("t", System.currentTimeMillis());
            o.put("on", true);
            applyRegroup(o, true);
            if (link != null) link.publish("g", o, true);
            return null;
        } catch (Exception e) {
            return "Could not set regroup point";
        }
    }

    void clearRegroup() {
        try {
            JSONObject o = new JSONObject();
            o.put("on", false);
            o.put("by", me.name);
            o.put("t", System.currentTimeMillis());
            applyRegroup(o, true);
            if (link != null) link.publish("g", o, true);
        } catch (Exception ignored) {}
    }

    private void applyRegroup(JSONObject o, boolean mine) throws Exception {
        if (regroup != null && o.optLong("t") <= regroup.optLong("t")) return; // same or older (other server)
        boolean wasOn = regroupActive();
        String oldName = wasOn ? regroup.optString("name") : null;
        regroup = o;
        prefs.edit().putString("regroup_" + crypto.room, o.toString()).apply();
        QuickMsg q = new QuickMsg();
        q.key = "regroup";
        q.t = o.optLong("t");
        q.from = mine ? myId : "regroup";
        q.mine = mine;
        q.unread = !mine;
        q.name = mine ? "You" : o.optString("by", "Rider");
        if (o.optBoolean("on")) {
            boolean rename = wasOn && o.optString("name").length() > 0 && !o.optString("name").equals(oldName)
                    && System.currentTimeMillis() - o.optLong("t") < 60_000;
            q.text = "Regroup at " + o.optString("name");
            if (!rename || !mine) addMessage(q);
            if (!mine && System.currentTimeMillis() - o.optLong("t") < MSG_MAX_AGE) {
                if (alerts != null) alerts.sayAlways(o.optString("by", "A rider") + " set a regroup point: " + o.optString("name"));
                notifyMessage(q);
            }
        } else if (wasOn) {
            q.text = "Regroup point cleared";
            addMessage(q);
        }
        onTick();
    }

    /** Opens Google Maps navigation to the regroup point. */
    void navigateToRegroup() {
        if (!regroupActive()) return;
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("google.navigation:q="
                + regroup.optDouble("la") + "," + regroup.optDouble("lo") + "&mode=l"));
        i.setPackage("com.google.android.apps.maps");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception e) { Log.w(TAG, "maps", e); }
    }

    // ---------------- Riders: remove ----------------

    private final java.util.HashMap<String, Long> removedAt = new java.util.HashMap<>();

    /** Hides a rider (e.g. a stale one) until they send a new position. */
    void removeRider(String id) {
        removedAt.put(id, System.currentTimeMillis());
        riders.remove(id);
        onTick();
    }

    Rider findRider(String id) { return riders.get(id); }

    // ---------------- Quick messages ----------------

    static final class Quick {
        final String key, label;
        final int icon;
        Quick(String key, String label, int icon) { this.key = key; this.label = label; this.icon = icon; }
    }

    static final Quick[] QUICK = {
            new Quick("fuel", "Petrol break", R.drawable.ic_fuel),
            new Quick("tea", "Tea break", R.drawable.ic_cafe),
            new Quick("food", "Food break", R.drawable.ic_food),
            new Quick("wc", "Restroom", R.drawable.ic_wc),
            new Quick("wait", "Wait for me", R.drawable.ic_hand),
            new Quick("slow", "Slow down", R.drawable.ic_slow),
            new Quick("ok", "All good", R.drawable.ic_thumb),
            new Quick("help", "Need help", R.drawable.ic_warning)};

    static int iconFor(String key) {
        if ("regroup".equals(key)) return R.drawable.ic_flag;
        for (Quick q : QUICK) if (q.key.equals(key)) return q.icon;
        return R.drawable.ic_chat;
    }

    private static final long MSG_MAX_AGE = 10 * 60_000, BANNER_MS = 2 * 60_000;
    private static final String MSG_CHANNEL = "msgs";

    static final class QuickMsg {
        String from, name, key, text;
        long t;
        boolean mine, queued, unread;
    }

    final ArrayList<QuickMsg> messages = new ArrayList<>();
    private final java.util.HashMap<String, Long> lastMsgT = new java.util.HashMap<>();
    private long bannerDismissedT;

    void sendQuickMessage(String key, String text) {
        if (link == null) return;
        long now = System.currentTimeMillis();
        try {
            JSONObject o = new JSONObject();
            o.put("n", me.name);
            o.put("k", key);
            o.put("x", text);
            o.put("t", now);
            link.publish("m/" + myId, o, true); // kept on the server so riders reconnecting get it
            QuickMsg q = new QuickMsg();
            q.from = myId; q.name = "You"; q.key = key; q.text = text; q.t = now; q.mine = true;
            q.queued = !link.isConnected();
            addMessage(q);
        } catch (Exception e) {
            Log.w(TAG, "msg", e);
        }
        onTick();
    }

    private void onQuickMessage(String id, JSONObject o, long now) throws Exception {
        if (id.isEmpty() || id.equals(myId)) return;
        long t = o.getLong("t");
        if (now - t > MSG_MAX_AGE) return;
        Long last = lastMsgT.get(id);
        if (last != null && t <= last) return;       // same message via another server
        lastMsgT.put(id, t);
        QuickMsg q = new QuickMsg();
        q.from = id;
        q.name = o.optString("n", "Rider");
        q.key = o.optString("k", "msg");
        q.text = o.optString("x", "");
        q.t = t;
        q.unread = true;
        addMessage(q);
        if (alerts != null) alerts.sayAlways(q.name + " says: " + q.text);
        notifyMessage(q);
    }

    private void addMessage(QuickMsg q) {
        messages.add(q);
        while (messages.size() > 20) messages.remove(0);
    }

    /** The message to show on the panel's banner, or null. */
    QuickMsg banner() {
        if (messages.isEmpty()) return null;
        QuickMsg q = messages.get(messages.size() - 1);
        long now = System.currentTimeMillis();
        if (now - q.t > BANNER_MS || q.t <= bannerDismissedT) return null;
        if (q.queued && link != null && link.isConnected()) q.queued = false;
        return q;
    }

    void dismissBanner() {
        QuickMsg q = banner();
        if (q != null) bannerDismissedT = q.t;
        onTick();
    }

    private void notifyMessage(QuickMsg q) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm.getNotificationChannel(MSG_CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(MSG_CHANNEL, "Messages from riders", NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }
            PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN, "messages"),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, MSG_CHANNEL)
                    .setSmallIcon(iconFor(q.key))
                    .setContentTitle(q.name + ": " + q.text)
                    .setContentText("GroupRide message")
                    .setAutoCancel(true)
                    .setTimeoutAfter(MSG_MAX_AGE)
                    .setContentIntent(open)
                    .build();
            nm.notify(1000 + (q.from.hashCode() & 0xffff), n);
        } catch (Exception e) {
            Log.w(TAG, "notify", e);
        }
    }

    // ---------------- Destination & route ----------------

    /** Called from the app screen. Returns an error message or null. */
    String setDestination(String name, double lat, double lon) {
        if (!me.trail.hasHead) return "Waiting for your GPS location — try again in a moment";
        try {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("dla", lat);
            o.put("dlo", lon);
            o.put("ola", me.trail.headLat);
            o.put("olo", me.trail.headLon);
            o.put("by", me.name);
            o.put("t", System.currentTimeMillis());
            applyDest(o, true);
            if (link != null) link.publish("d", o, true);
            return null;
        } catch (Exception e) {
            return "Could not set destination";
        }
    }

    private void applyDest(JSONObject o, boolean force) throws Exception {
        if (!force && dest != null && o.optLong("t") <= dest.optLong("t")) return;
        dest = o;
        prefs.edit().putString("dest_" + crypto.room, o.toString()).apply();
        String key = String.format(Locale.US, "%.5f,%.5f;%.5f,%.5f",
                o.getDouble("ola"), o.getDouble("olo"), o.getDouble("dla"), o.getDouble("dlo"));
        if (key.equals(routeKey) && route != null) return;
        routeKey = key;
        if (key.equals(prefs.getString("route_key", null))) {
            String geo = prefs.getString("route_geo", null);
            if (geo != null) {
                route = RouteApi.trailFromGeometry(geo);
                routeStatus = "";
                return;
            }
        }
        route = null;
        routeStatus = "Getting route…";
        final double ola = o.getDouble("ola"), olo = o.getDouble("olo"), dla = o.getDouble("dla"), dlo = o.getDouble("dlo");
        fetchRoute(key, ola, olo, dla, dlo, 0);
    }

    private void fetchRoute(String key, double ola, double olo, double dla, double dlo, int attempt) {
        io.execute(() -> {
            try {
                String geo = RouteApi.routeGeometry(ola, olo, dla, dlo);
                Trail t = RouteApi.trailFromGeometry(geo);
                main.post(() -> {
                    if (!key.equals(routeKey)) return;
                    route = t;
                    routeStatus = "";
                    prefs.edit().putString("route_key", key).putString("route_geo", geo).apply();
                });
            } catch (Exception e) {
                Log.w(TAG, "route", e);
                main.post(() -> {
                    if (!key.equals(routeKey) || !running) return;
                    routeStatus = "Route unavailable (will retry)";
                    if (attempt < 20) main.postDelayed(() -> fetchRoute(key, ola, olo, dla, dlo, attempt + 1), 30_000);
                });
            }
        });
    }

    // ---------------- Tick ----------------

    private void onTick() {
        if (!running) return;
        long now = System.currentTimeMillis();
        List<Rider> others = sortedOthersInternal(now);
        for (Rider r : others) r.gap = GapEngine.compute(me.trail, r.trail, route);
        me.remaining = remainingOf(me);
        me.regroupDist = regroupDistOf(me);
        for (Rider r : others) r.regroupDist = regroupDistOf(r);
        for (Rider r : others) r.remaining = remainingOf(r);

        if (alerts != null) alerts.check(others, now);

        if (connected) {
            if (now - lastPosPub >= HEARTBEAT) publishPos(now);
            if (now - lastTrackPub >= TRACK_INTERVAL) publishTrack(now);
        }

        if (overlay != null) {
            if (appVisible) {
                if (overlay.isShown()) overlay.hide();
            } else {
                if (!overlay.isShown()) overlay.show();
                overlay.update();
            }
        }
        if (now - lastNotif > 10_000) {
            lastNotif = now;
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.notify(NOTIF_ID, buildNotification(Fmt.plain(sortedOthers())));
        }
        notifyUi();
    }

    private double remainingOf(Rider r) {
        if (route == null || route.n < 2 || !r.trail.hasHead) return -1;
        Trail.Match m = route.matchNearest(r.trail.headLat, r.trail.headLon, GapEngine.ROUTE_TH);
        return m == null ? -1 : Math.max(0, route.length() - m.cumAt);
    }

    private List<Rider> sortedOthersInternal(long now) {
        ArrayList<Rider> list = new ArrayList<>();
        for (Rider r : riders.values()) {
            if (r.trail.hasHead && now - r.trail.headT < FORGET_AFTER) list.add(r);
        }
        return list;
    }

    /** Other riders, the furthest ahead first, then the ones behind. */
    List<Rider> sortedOthers() {
        List<Rider> list = sortedOthersInternal(System.currentTimeMillis());
        Collections.sort(list, (a, b) -> Double.compare(rank(b), rank(a)));
        return list;
    }

    private static double rank(Rider r) {
        GapEngine.Gap g = r.gap;
        if ("trail".equals(g.method) || "route".equals(g.method)) return g.dir * g.meters;
        if ("together".equals(g.method)) return 0;
        return -1e9; // unknown at the bottom
    }

    private void notifyUi() {
        UiListener l = uiListener;
        if (l != null) l.onRideUpdate();
    }

    void updateSoon() {
        main.removeCallbacks(soon);
        main.postDelayed(soon, 400);
    }

    // ---------------- Accessors for UI ----------------

    MusicControl music() { return music; }
    boolean isConnected() { return connected; }
    String linkDetail() { return linkDetail; }
    String code() { return code; }
    String routeStatus() { return routeStatus; }
    Rider me() { return me; }
    boolean hasFreshGps() { return me != null && me.fixAge(System.currentTimeMillis()) < 15_000; }

    void ensureOverlay() {
        if (overlay != null && !appVisible) overlay.show();
        if (music != null) music.refresh();
    }

    String destName() {
        if (dest == null) return null;
        String n = dest.optString("name", "Destination");
        int c = n.indexOf(',');
        return c > 0 ? n.substring(0, c) : n;
    }

    String destSummary() {
        String n = destName();
        if (n == null) return "";
        if (!routeStatus.isEmpty()) return n;
        return me.remaining >= 0 ? n + " · " + Fmt.dist(me.remaining) : n;
    }

    String statusText() {
        StringBuilder sb = new StringBuilder();
        sb.append(connected ? "● " + linkDetail : "○ " + linkDetail + "\nIf this persists: switch Wi-Fi/mobile data or join a friend's hotspot, and turn off any VPN or Private DNS (Settings → Network → Private DNS → Automatic).");
        if (me == null || !me.trail.hasHead) sb.append("  ·  waiting for GPS…");
        else if (!hasFreshGps()) sb.append("  ·  GPS signal weak");
        else sb.append(String.format(Locale.US, "  ·  GPS ±%d m · %d km/h", Math.round(lastAccuracy), Math.round(me.speed * 3.6)));
        if (dest != null) {
            sb.append("\nDestination: ").append(destName());
            if (dest.optString("by").length() > 0) sb.append(" (set by ").append(dest.optString("by")).append(")");
            if (!routeStatus.isEmpty()) sb.append(" — ").append(routeStatus);
            else if (me.remaining >= 0) sb.append(" — ").append(Fmt.dist(me.remaining)).append(" to go");
        }
        return sb.toString();
    }

    // ---------------- Notification ----------------

    private Notification buildNotification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Ride in progress", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RideService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ride)
                .setContentTitle("GroupRide · trip " + (code == null ? "" : code))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop ride", stop).build());
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }
}
