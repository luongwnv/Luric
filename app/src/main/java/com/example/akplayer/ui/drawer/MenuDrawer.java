package com.example.akplayer.ui.drawer;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.HomeLauncher;
import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.ui.Palette;

public final class MenuDrawer extends HostComponent {
    public MenuDrawer(ScreenHost host) {
        super(host);
    }

    public void show() {
        LinearLayout list = host.drawers.open(host.drawers.appName());
        host.drawers.item(list, "Home", () -> {
            nav.showCategory("HOME");
        });
        if (HomeLauncher.isEnabled(host.activity)) host.drawers.item(list, "Apps", nav::openApps);
        host.drawers.item(list, "Local music", () -> {
            nav.showCategory("LOCAL");
        });
        host.drawers.item(list, "Favorites", () -> {
            nav.showCategory("FAVORITES");
        });
        host.drawers.item(list, "Playlists", () -> {
            nav.showCategory("PLAYLISTS");
        });
        host.drawers.item(list, "Downloads", () -> {
            nav.showCategory("DOWNLOADS");
        });
        host.drawers.item(list, "Search", () -> nav.openOnlineSearch(""));
        host.drawers.item(list, "Queue", host.queue::show);
        host.drawers.item(list, "Sleep timer" + (pb.sleepLabel() == null ? "" : "  -  " + pb.sleepLabel()), host.sleepTimer::show);
        host.drawers.item(list, "Playing from other apps", nav::showExternal);
        host.drawers.item(list, "Equalizer", nav::showEqualizer);
        host.drawers.item(list, "AMP", nav::showAmp);
        host.drawers.item(list, "Settings", host.settings::show);
        host.drawers.item(list, "Refresh library", host.library::request);
        host.drawers.item(list, "About", () -> {
            LinearLayout about = host.drawers.open("ABOUT");
            TextView info = ui.text("Luric is an independent music player made for Hi-Res players.", 14, Palette.MUTED);
            info.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), 0);
            ui.add(about, info, -1, -2);
            ui.add(about, new android.view.View(host.activity), -1, 12);
            ui.divider(about);
            aboutRow(about, "Created by", "luongwnv", null);
            aboutRow(about, "GitHub", "github.com/luongwnv", "https://github.com/luongwnv");
        });
    }

    private void aboutRow(LinearLayout list, String label, String value, String url) {
        LinearLayout row = ui.column();
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(24), 0, ui.dp(15), 0);
        row.addView(ui.text(label, 13, Palette.MUTED));
        row.addView(ui.text(value, 15, url != null ? Palette.PLAYER_TEXT : Palette.WHITE));
        if (url != null) row.setOnClickListener(v -> {
            try {
                host.activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            } catch (Exception e) {
                com.example.akplayer.ui.Toasts.show(host.activity, url, android.widget.Toast.LENGTH_LONG);
            }
        });
        ui.add(list, row, -1, 62);
        ui.divider(list);
    }
}
