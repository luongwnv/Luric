package com.example.akplayer.ui.drawer;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.ui.Palette;

import java.util.Locale;

public final class SleepTimer extends HostComponent {
    public SleepTimer(ScreenHost host) {
        super(host);
    }

    public void show(Runnable back) {
        LinearLayout list = host.drawers.page("SLEEP TIMER", back);
        String current = pb.sleepLabel();
        if (current != null) {
            TextView info = ui.text("Stops in " + current.toLowerCase(Locale.ROOT), 14, Palette.MUTED);
            info.setPadding(ui.dp(24), ui.dp(14), ui.dp(24), ui.dp(10));
            ui.add(list, info, -1, -2);
            ui.divider(list);
        }
        host.drawers.item(list, "Off", () -> {
            pb.setSleepTimer(0);
            host.toast("Sleep timer off");
        });
        for (int m : new int[]{15, 30, 45, 60, 90})
            host.drawers.item(list, m + " minutes", () -> {
                pb.setSleepTimer(m);
                host.toast("Stops in " + m + " minutes");
            });
        host.drawers.item(list, "End of current track", () -> {
            pb.setSleepTimer(-1);
            host.toast("Stops after this track");
        });
    }
}
