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

    protected void pageHeader(String title, Runnable action) {
        playerHeader(title, nav::showLibrary, action == null ? null : ui.iconAt("refresh", 1.1f, action, "Refresh"));
    }

    /** The big player's header: logo on the left, a small centered title, one action on the right. */
    protected void playerHeader(String title, Runnable back, View action) {
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        ui.add(header, ui.icon("logo", true, back, "Back"), 48, 48);
        TextView heading = ui.text(title.toUpperCase(java.util.Locale.ROOT), 14, Palette.PLAYER_TEXT);
        heading.setGravity(Gravity.CENTER);
        heading.setSingleLine();
        heading.setLetterSpacing(.05f);
        ui.weighted(header, heading);
        ui.add(header, action != null ? action : new View(activity), 48, 48);
        ui.add(root(), header, -1, 48);
    }
}
