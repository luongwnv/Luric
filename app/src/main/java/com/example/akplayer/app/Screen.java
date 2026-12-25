package com.example.akplayer.app;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.ui.Palette;

public abstract class Screen extends HostComponent {
    protected Screen(ScreenHost host) {
        super(host);
    }

    public abstract void show();

    protected LinearLayout root() {
        return nav.root();
    }

    /** Home's header: menu, centered logo, search. */
    protected View homeHeader(Runnable search) {
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0);
        ui.add(header, ui.icon("hamburger", true, host.menu::show, "Menu"), 40, 48);
        View logo = ui.icon("logo", true, () -> {
        }, "Luric");
        logo.setClickable(false);
        ui.weighted(header, logo);
        ui.add(header, ui.icon("search", true, search, "Search"), 40, 48);
        return header;
    }

    protected void pageHeader(String title, Runnable action) {
        playerHeader(title, action == null ? null : ui.iconAt("refresh", 1.1f, action, "Refresh"));
    }

    /** The big player's header: logo (opens the menu) on the left, a small centered title, one action on the right. */
    protected void playerHeader(String title, View action) {
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        ui.add(header, ui.icon("logo-menu", true, host.menu::show, "Menu"), 48, 48);
        TextView heading = ui.text(title.toUpperCase(java.util.Locale.ROOT), 14, Palette.PLAYER_TEXT);
        heading.setGravity(Gravity.CENTER);
        heading.setSingleLine();
        heading.setLetterSpacing(.05f);
        ui.weighted(header, heading);
        ui.add(header, action != null ? action : new View(activity), 48, 48);
        ui.add(root(), header, -1, 48);
    }
}
