package com.groupride.app;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Quick messages to the group and what was said recently. */
final class MessagesPage implements Page {
    private final MainActivity a;
    private final Kit k;
    private final LinearLayout root, live, log;
    private final View empty;
    private String shownLog = "";

    MessagesPage(MainActivity a) {
        this.a = a;
        k = a.kit;
        empty = k.empty(R.drawable.ic_chat, "Message your group in one tap",
                "During a ride, everyone sees your message on their panel and hears it read aloud.",
                "Go to Ride", v -> a.open("ride"));

        live = k.pageColumn();
        live.addView(k.heading("Messages"));
        live.addView(k.muted("Everyone sees it on their panel and hears it."), k.below(2));
        TextView help = null;
        View left = null;
        LinearLayout grid = k.column();
        for (RideService.Quick q : RideService.QUICK) {
            boolean urgent = "help".equals(q.key);
            TextView b = k.button(q.label, q.icon, urgent ? Ui.DANGER : Ui.MUTED, v -> send(q));
            if (urgent) { help = b; continue; }
            if (left == null) { left = b; continue; }
            grid.addView(k.pair(left, b), k.below(8));
            left = null;
        }
        if (left != null) grid.addView(left, k.below(8));
        live.addView(grid, k.below(8));
        if (help != null) live.addView(help, k.below(16));
        live.addView(k.text("Recent", 17, Ui.FG, true), k.below(24));
        log = k.column();
        live.addView(log);

        root = k.column();
        root.addView(empty, k.fill());
        root.addView(k.scroll(live), k.fill());
    }

    private void send(RideService.Quick q) {
        RideService s = RideService.instance;
        if (s == null || !RideService.running()) return;
        s.sendQuickMessage(q.key, q.label);
        a.toast(s.isConnected() ? "Sent to the group: " + q.label : "You're offline. Only your latest message is sent when you reconnect.");
    }

    /** Messages from others that arrived since this page was last open. */
    static int unread() {
        RideService s = RideService.instance;
        if (s == null || !RideService.running()) return 0;
        int n = 0;
        for (RideService.QuickMsg q : s.messages) if (q.unread) n++;
        return n;
    }

    @Override public View view() { return root; }
    @Override public boolean back() { return false; }

    @Override
    public void update() {
        RideService s = RideService.instance;
        boolean run = s != null && RideService.running();
        Kit.show(empty, !run);
        Kit.show((View) live.getParent(), run);
        if (!run) return;
        long now = System.currentTimeMillis();
        StringBuilder key = new StringBuilder();
        for (RideService.QuickMsg q : s.messages) {
            q.unread = false;
            key.append(q.t).append(q.from).append(q.text).append(Fmt.ago(now - q.t)).append('|');
        }
        if (log.getChildCount() > 0 && key.toString().equals(shownLog)) return;
        shownLog = key.toString();
        log.removeAllViews();
        if (s.messages.isEmpty()) log.addView(k.muted("No messages yet."), k.below(8));
        for (int i = s.messages.size() - 1; i >= 0; i--) {
            RideService.QuickMsg q = s.messages.get(i);
            String ago = Fmt.ago(now - q.t);
            LinearLayout c = k.card();
            TextView t = k.text(q.name + ": " + q.text, 16, Ui.FG, false);
            t.setCompoundDrawables(Ui.icon(a, RideService.iconFor(q.key), "help".equals(q.key) ? Ui.ALERT : Ui.BANNER, 22), null, null, null);
            t.setCompoundDrawablePadding(k.dp(10));
            c.addView(t);
            c.addView(k.muted("now".equals(ago) ? "Just now" : ago + " ago"), k.below(2));
            log.addView(c, k.below(8));
        }
    }
}
