package com.example.akplayer.app;

import android.graphics.Typeface;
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
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0);
        ui.add(header, ui.icon("back", true, nav::showLibrary, "Back to library"), 40, 48);
        TextView heading = ui.text(title, 28, Palette.WHITE);
        heading.setGravity(Gravity.CENTER);
        heading.setSingleLine();
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setLetterSpacing(-0.025f);
        ui.weighted(header, heading);
        if (action != null) ui.add(header, ui.iconAt("refresh", 1.1f, action, "Refresh"), 40, 48);
        else ui.add(header, new View(activity), 40, 48);
        ui.add(root(), header, -1, 56);
    }
}
