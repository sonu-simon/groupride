package com.groupride.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Typeface;
import android.os.SystemClock;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Overlay;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * A small OpenStreetMap view with a coloured dot for every rider (and you).
 * It keeps everyone in view automatically; if you pan/zoom by hand it resumes auto-fit after 20 s.
 */
final class RidersMap {
    private static boolean configured;

    final MapView view;
    private final float dens;
    private Rider me;
    private List<Rider> others = new ArrayList<>();
    private long lastTouch = -100_000, lastFit = -100_000;
    private double[] regroup;

    void setRegroup(double[] ll) { regroup = ll; }

    static void configure(Context c) {
        if (configured) return;
        configured = true;
        Context app = c.getApplicationContext();
        Configuration.getInstance().load(app, Prefs.get(app));
        Configuration.getInstance().setUserAgentValue("GroupRide-Android/1.0");
        File base = new File(app.getCacheDir(), "osmdroid");
        Configuration.getInstance().setOsmdroidBasePath(base);
        Configuration.getInstance().setOsmdroidTileCache(new File(base, "tiles"));
    }

    RidersMap(Context c) {
        configure(c);
        dens = c.getResources().getDisplayMetrics().density;
        view = new MapView(c);
        view.setTileSource(TileSourceFactory.MAPNIK);
        view.setMultiTouchControls(true);
        view.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        view.setTilesScaledToDpi(true);
        view.setMinZoomLevel(4.0);
        view.setMaxZoomLevel(17.0);
        view.getController().setZoom(13.0);
        view.getController().setCenter(new GeoPoint(13.0827, 80.2707));
        view.getOverlays().add(new Dots());
        view.getOverlays().add(new CopyrightOverlay(c)); // OpenStreetMap credit, required by its licence
        view.setOnTouchListener((v, e) -> {
            lastTouch = SystemClock.uptimeMillis();
            // keep a surrounding ScrollView from stealing pan gestures
            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
    }

    void update(Rider me, List<Rider> others) {
        this.me = me;
        this.others = others;
        if (view.getWidth() == 0) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastTouch > 20_000 && (now - lastFit > 10_000 || someoneOutOfView())) {
            fit();
            lastFit = now;
        }
        view.invalidate();
    }

    private List<double[]> points() {
        List<double[]> pts = new ArrayList<>();
        long now = System.currentTimeMillis();
        if (me != null && me.trail.hasHead) pts.add(new double[]{me.trail.headLat, me.trail.headLon});
        for (Rider r : others)
            if (r.trail.hasHead && r.fixAge(now) < 30 * 60_000) pts.add(new double[]{r.trail.headLat, r.trail.headLon});
        if (regroup != null) pts.add(regroup);
        return pts;
    }

    private boolean someoneOutOfView() {
        BoundingBox bb = view.getBoundingBox();
        for (double[] p : points()) if (!bb.contains(p[0], p[1])) return true;
        return false;
    }

    private void fit() {
        List<double[]> pts = points();
        if (pts.isEmpty()) return;
        double n = -90, s = 90, e = -180, w = 180;
        for (double[] p : pts) {
            n = Math.max(n, p[0]);
            s = Math.min(s, p[0]);
            e = Math.max(e, p[1]);
            w = Math.min(w, p[1]);
        }
        if (Geo.dist(n, w, s, e) < 400) {
            view.getController().setZoom(16.0);
            view.getController().setCenter(new GeoPoint((n + s) / 2, (e + w) / 2));
        } else {
            view.zoomToBoundingBox(new BoundingBox(n, e, s, w).increaseByScale(1.25f), false, Math.round(28 * dens));
        }
    }

    void onResume() { view.onResume(); }
    void onPause() { view.onPause(); }
    void destroy() { view.onDetach(); }

    /** Draws the riders' dots and names. */
    private final class Dots extends Overlay {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Point pt = new Point();

        Dots() {
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(0xFFFFFFFF);
            ring.setStrokeWidth(2.5f * dens);
            label.setTextSize(12 * dens);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setTextAlign(Paint.Align.CENTER);
            label.setColor(0xFF111111);
            halo.set(label);
            halo.setStyle(Paint.Style.STROKE);
            halo.setStrokeWidth(3.5f * dens);
            halo.setColor(0xFFFFFFFF);
        }

        @Override
        public void draw(Canvas c, MapView mv, boolean shadow) {
            if (shadow) return;
            Projection pj = mv.getProjection();
            long now = System.currentTimeMillis();
            for (Rider r : others) {
                if (!r.trail.hasHead) continue;
                boolean stale = r.fixAge(now) > 60_000;
                dot(c, pj, r.trail.headLat, r.trail.headLon, r.color, r.name, stale);
            }
            if (regroup != null) flag(c, pj, regroup[0], regroup[1]);
            if (me != null && me.trail.hasHead) dot(c, pj, me.trail.headLat, me.trail.headLon, 0xFF2E7DFF, "You", false);
        }

        private void flag(Canvas c, Projection pj, double lat, double lon) {
            pj.toPixels(new GeoPoint(lat, lon), pt);
            float h = 26 * dens, w = 16 * dens;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(pt.x, pt.y);
            p.lineTo(pt.x, pt.y - h);
            p.lineTo(pt.x + w, pt.y - h + 6 * dens);
            p.lineTo(pt.x, pt.y - h + 12 * dens);
            fill.setColor(0xFFFFC857);
            fill.setAlpha(255);
            c.drawPath(p, fill);
            ring.setAlpha(255);
            Paint pole = new Paint(Paint.ANTI_ALIAS_FLAG);
            pole.setColor(0xFF111111);
            pole.setStrokeWidth(2.5f * dens);
            c.drawLine(pt.x, pt.y, pt.x, pt.y - h, pole);
            c.drawText("Regroup", pt.x + 4 * dens, pt.y - h - 4 * dens, halo);
            c.drawText("Regroup", pt.x + 4 * dens, pt.y - h - 4 * dens, label);
        }

        private void dot(Canvas c, Projection pj, double lat, double lon, int color, String name, boolean stale) {
            pj.toPixels(new GeoPoint(lat, lon), pt);
            float rad = 8 * dens;
            int alpha = stale ? 110 : 255;
            fill.setColor(color);
            fill.setAlpha(alpha);
            ring.setAlpha(alpha);
            c.drawCircle(pt.x, pt.y, rad, fill);
            c.drawCircle(pt.x, pt.y, rad, ring);
            float ty = pt.y - rad - 4 * dens;
            c.drawText(name, pt.x, ty, halo);
            c.drawText(name, pt.x, ty, label);
        }
    }
}
