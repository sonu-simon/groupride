package com.groupride.app;

import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Everyone on a map, place search (destination or regroup point) and the active regroup point. */
final class MapPage implements Page {
    private final MainActivity a;
    private final Kit k;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final LinearLayout root, live, body, results, regroupActions;
    private final View empty;
    private final ScrollView resultsScroll;
    private final EditText searchEt;
    private final TextView destTv, regroupTv, here;
    final RidersMap map;
    private int searchNo;
    private boolean closed;

    MapPage(MainActivity a) {
        this.a = a;
        k = a.kit;
        empty = k.empty(R.drawable.ic_map, "The map opens with your ride",
                "Start or join a ride to see everyone here, set a destination or pick a regroup point.",
                "Go to Ride", v -> a.open("ride"));

        live = k.column();
        LinearLayout sr = k.row();
        sr.setPadding(k.dp(12), k.dp(8), k.dp(12), k.dp(8));
        searchEt = k.edit("Search for a place", "", InputType.TYPE_CLASS_TEXT);
        searchEt.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchEt.setOnEditorActionListener((v, act, e) -> { search(); return true; });
        sr.addView(searchEt, k.share(false));
        sr.addView(k.iconButton(R.drawable.ic_search, "Search", v -> search()));
        live.addView(sr);

        results = k.column();
        results.setPadding(k.dp(12), 0, k.dp(12), k.dp(12));
        resultsScroll = k.scroll(results);
        live.addView(resultsScroll, k.fill());

        // Side by side in landscape, so the map keeps a usable height.
        boolean wide = a.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        body = k.column();
        if (wide) body.setOrientation(LinearLayout.HORIZONTAL);
        map = new RidersMap(a);
        body.addView(map.view, wide
                ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 3) : k.fill());

        LinearLayout panel = k.column();
        panel.setPadding(k.dp(16), k.dp(12), k.dp(16), k.dp(12));
        destTv = k.muted("");
        destTv.setCompoundDrawables(Ui.icon(a, R.drawable.ic_navigation, Ui.LINK, 20), null, null, null);
        destTv.setCompoundDrawablePadding(k.dp(8));
        panel.addView(destTv);
        regroupTv = k.text("", 15, Ui.FG, false);
        regroupTv.setCompoundDrawables(Ui.icon(a, R.drawable.ic_flag, Ui.BANNER, 20), null, null, null);
        regroupTv.setCompoundDrawablePadding(k.dp(8));
        panel.addView(regroupTv, k.below(8));
        here = k.button("Regroup at my location", R.drawable.ic_flag, v -> regroupHere());
        panel.addView(here, k.below(10));
        regroupActions = k.pair(
                k.primary("Navigate", R.drawable.ic_navigation, v -> {
                    RideService s = RideService.instance;
                    if (s != null) s.navigateToRegroup();
                }),
                k.button("Clear", R.drawable.ic_minus, v -> confirmClear()));
        panel.addView(regroupActions, k.below(10));
        if (wide) {
            body.addView(k.scroll(panel), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 2));
        } else {
            body.addView(panel);
        }
        live.addView(body, k.fill());
        Kit.show(resultsScroll, false);

        root = k.column();
        root.addView(empty, k.fill());
        root.addView(live, k.fill());
    }

    @Override public View view() { return root; }

    @Override
    public boolean back() {
        if (resultsScroll.getVisibility() != View.VISIBLE) return false;
        closeResults();
        return true;
    }

    @Override
    public void update() {
        RideService s = RideService.instance;
        boolean run = s != null && RideService.running();
        Kit.show(empty, !run);
        Kit.show(live, run);
        if (!run) {
            if (resultsScroll.getVisibility() == View.VISIBLE) closeResults();
            return;
        }
        List<Rider> others = s.sortedOthers();
        Rider me = s.me();
        boolean rg = s.regroupActive();
        map.setRegroup(rg ? new double[]{s.regroup.optDouble("la"), s.regroup.optDouble("lo")} : null);
        map.update(me, others);

        String dest = s.destSummary();
        String route = s.routeStatus();
        destTv.setText(dest.isEmpty() ? "No destination yet. Search above to set one for everyone."
                : !route.isEmpty() ? dest + "\n" + route
                : dest + (me != null && me.remaining >= 0 ? " to go" : ""));
        if (rg) {
            regroupTv.setText("Regroup at " + s.regroup.optString("name") + "\nSet by " + s.regroup.optString("by")
                    + (me != null && me.regroupDist >= 0 ? " · " + Fmt.dist(me.regroupDist) + " from you" : ""));
        }
        Kit.show(regroupTv, rg);
        Kit.show(regroupActions, rg);
        Kit.show(here, !rg);
    }

    private void regroupHere() {
        RideService s = RideService.instance;
        if (s == null) return;
        String err = s.setRegroupHere();
        a.toast(err != null ? err : "Regroup point shared with the group");
        update();
    }

    private void confirmClear() {
        new android.app.AlertDialog.Builder(a)
                .setTitle("Clear the regroup point?")
                .setMessage("It disappears for everyone in the group.")
                .setPositiveButton("Clear", (d, w) -> {
                    RideService s = RideService.instance;
                    if (s != null) s.clearRegroup();
                    update();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------------- Place search ----------------

    private void search() {
        String q = searchEt.getText().toString().trim();
        if (q.isEmpty()) return;
        a.hideKeyboard();
        final int no = ++searchNo;
        showNote("Searching…", Ui.FG_MUTED);
        io.execute(() -> {
            try {
                List<RouteApi.Place> res = RouteApi.search(q);
                h.post(() -> { if (!closed && no == searchNo) showResults(res); });
            } catch (Exception e) {
                h.post(() -> { if (!closed && no == searchNo) showNote("Search didn't work. Check your connection and try again.", Ui.ALERT); });
            }
        });
    }

    private void openResults() {
        results.removeAllViews();
        results.addView(k.button("Back to map", R.drawable.ic_back, v -> closeResults()), k.below(0));
        Kit.show(resultsScroll, true);
        Kit.show(body, false);
    }

    private void closeResults() {
        searchNo++;
        results.removeAllViews();
        Kit.show(resultsScroll, false);
        Kit.show(body, true);
    }

    private void showNote(String s, int color) {
        openResults();
        results.addView(k.text(s, 15, color, false), k.below(16));
    }

    private void showResults(List<RouteApi.Place> res) {
        if (res.isEmpty()) {
            showNote("No places found. Try a town or landmark name.", Ui.FG_MUTED);
            return;
        }
        openResults();
        for (RouteApi.Place pl : res) {
            TextView b = k.button(pl.full, 0, v -> choose(pl));
            b.setMaxLines(Integer.MAX_VALUE);   // the end of an address tells places apart
            results.addView(b, k.below(8));
        }
    }

    private void choose(RouteApi.Place pl) {
        new android.app.AlertDialog.Builder(a)
                .setTitle(pl.name)
                .setItems(new String[]{"Set as destination", "Set as regroup point"}, (d, w) -> {
                    RideService s = RideService.instance;
                    if (s == null || !RideService.running()) return;
                    String err = w == 0 ? s.setDestination(pl.name, pl.lat, pl.lon) : s.setRegroup(pl.name, pl.lat, pl.lon);
                    if (err != null) { a.toast(err); return; }
                    searchEt.setText("");
                    closeResults();
                    a.toast(w == 0 ? "Destination shared with the group" : "Regroup point shared with the group");
                    update();
                })
                .show();
    }

    void destroy() {
        closed = true;
        io.shutdownNow();
        map.destroy();
    }
}
