package com.example.akplayer.screens;

import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.OnlineStore;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Format;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;
import java.util.Collections;

public final class PlaylistScreen extends Screen {
    private final String id;

    public PlaylistScreen(ScreenHost host, String id) {
        super(host);
        this.id = id;
    }

    @Override
    public void show() {
        OnlineStore.Playlist p = pb.store.playlist(id);
        if (p == null) {
            nav.back();
            return;
        }
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        LinearLayout h = ui.row();
        ui.add(h, ui.icon("back", true, nav::back, "Back"), 55, 55);
        TextView label = ui.text(p.name, 18, Palette.WHITE);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        ui.weighted(h, label);
        boolean anyOnline = false;
        for (Song x : p.songs) if (x.online()) anyOnline = true;
        PlayerIcon dl = ui.icon("download", true, () -> {
            if (host.hero.downloadedCount(p.songs) < p.songs.size()) {
                pb.download(p.songs);
                host.toast("Downloading " + p.name);
                host.hero.update();
            } else host.toast("Already downloaded");
        }, "Download all");
        dl.setIconScale(0.85f);
        if (anyOnline && !p.songs.isEmpty()) ui.add(h, dl, 48, 55);
        PlayerIcon more = ui.icon("more", true, () -> host.playlists.playlistOptions(id), "Playlist options");
        ui.add(h, more, 48, 55);
        ui.add(root(), h, -1, 56);
        ui.divider(root());
        long total = 0;
        for (Song s : p.songs) total += s.duration;
        LinearLayout info = ui.row();
        info.setPadding(ui.dp(16), 0, ui.dp(16), 0);
        if (anyOnline && !p.songs.isEmpty()) {
            host.hero.bind(dl, p.songs);
            host.hero.update();
        }
        if (!p.songs.isEmpty()) {
            ui.chip(info, "PLAY", true, () -> nav.playList(p.songs, 0));
            ui.chip(info, "SHUFFLE", false, () -> {
                ArrayList<Song> mixed = new ArrayList<>(p.songs);
                Collections.shuffle(mixed);
                nav.playList(mixed, 0);
            });
        }
        TextView count = ui.text(p.songs.size() + (p.songs.size() == 1 ? " song" : " songs") + (total > 0 ? "  -  " + Format.totalTime(total) : ""), 13, Palette.MUTED);
        count.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ui.weighted(info, count);
        ui.add(root(), info, -1, 56);
        Rows rows = new Rows(ui, images);
        if (p.songs.isEmpty())
            rows.view(ui.message("This playlist is empty. Open a song's options and choose Add to playlist.", null, null));
        for (int i = 0; i < p.songs.size(); i++) {
            final int n = i;
            Song s = p.songs.get(i);
            rows.item(s.title, s.artist + (s.online() ? "" : "  -  On this device"), s, null, () -> nav.tapSong(p.songs, n), () -> host.playlists.playlistSongOptions(id, n, s));
        }
        root().addView(rows.listView(), new LinearLayout.LayoutParams(-1, 0, 1));
        if (pb.currentSong() != null) host.mini.show(false);
    }
}
