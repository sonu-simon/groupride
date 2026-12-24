package com.groupride.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/** The permissions the app uses. Only the ones a ride really needs count as required. */
final class Permissions {
    static final class Item {
        final String title, why;
        final boolean required, granted;
        final Runnable ask;
        Item(String title, String why, boolean required, boolean granted, Runnable ask) {
            this.title = title; this.why = why; this.required = required; this.granted = granted; this.ask = ask;
        }
    }

    private Permissions() {}

    static boolean location(Context c) { return has(c, Manifest.permission.ACCESS_FINE_LOCATION); }

    private static boolean has(Context c, String perm) {
        return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    static int missingRequired(MainActivity a) {
        int n = 0;
        for (Item i : list(a)) if (i.required && !i.granted) n++;
        return n;
    }

    static List<Item> list(MainActivity a) {
        Uri pkg = Uri.parse("package:" + a.getPackageName());
        List<Item> out = new ArrayList<>();
        out.add(new Item("Location", "Shares where you are with the group. Choose Precise.", true, location(a), a::askLocation));
        out.add(new Item("Display over other apps", "Shows the floating panel on top of Google Maps.", true, Settings.canDrawOverlays(a),
                () -> open(a, new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))));
        PowerManager pm = (PowerManager) a.getSystemService(Context.POWER_SERVICE);
        out.add(new Item("No battery restrictions", "Stops Android from closing the app in the middle of a ride.", true,
                pm.isIgnoringBatteryOptimizations(a.getPackageName()),
                () -> open(a, new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))));
        if (Build.VERSION.SDK_INT >= 33) {
            out.add(new Item("Notifications", "Shows ride status and messages from riders.", true, has(a, Manifest.permission.POST_NOTIFICATIONS),
                    () -> a.ask(MainActivity.REQ_OTHER, Manifest.permission.POST_NOTIFICATIONS)));
        }
        out.add(new Item("Phone calls", "Calls riders and favourites in one tap. Without it, the dialer opens.", false, Contacts.canCallDirectly(a),
                () -> a.ask(MainActivity.REQ_OTHER, Manifest.permission.CALL_PHONE)));
        out.add(new Item("Notification access for music", "Shows song names and controls Spotify or YouTube Music.", false, MusicControl.hasAccess(a),
                () -> open(a, new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        return out;
    }

    static void openAppInfo(MainActivity a) {
        open(a, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName())));
    }

    private static void open(MainActivity a, Intent i) {
        try {
            a.startActivity(i);
        } catch (Exception e) {
            a.toast("Open Settings, Apps, GroupRide to allow this");
        }
    }
}
