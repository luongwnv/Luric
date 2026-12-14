package com.example.akplayer.screens;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;

public final class GroupScreen extends Screen {
    private final String name;
    private final ArrayList<Song> list;

    public GroupScreen(ScreenHost host, String name, ArrayList<Song> list) {
        super(host);
        this.name = name;
        this.list = list;
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        LinearLayout h = ui.row();
        ui.add(h, ui.icon("back", true, nav::back, "Back"), 55, 55);
        TextView label = ui.text(name, 18, Palette.WHITE);
        label.setSingleLine();
        ui.weighted(h, label);
        ui.add(h, ui.iconAt("play", 0.68f, () -> nav.playList(list, 0), "Play"), 55, 55);
        ui.add(root(), h, -1, 56);
        ui.divider(root());
        Rows rows = new Rows(ui, images);
        for (int i = 0; i < list.size(); i++) {
            final int n = i;
            Song s = list.get(i);
            rows.item(s.title, s.artist, s, null, () -> nav.tapSong(list, n), () -> host.songOptions.show(s));
        }
        root().addView(rows.listView(), new LinearLayout.LayoutParams(-1, 0, 1));
        if (pb.currentSong() != null) host.mini.show(false);
    }
}
