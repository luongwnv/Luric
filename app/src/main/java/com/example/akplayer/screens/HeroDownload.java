package com.example.akplayer.screens;

import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;

import java.util.List;

public final class HeroDownload {
    private final Playback pb;
    private PlayerIcon heroDownload;
    private List<Song> heroSongs;

    public HeroDownload(ScreenHost host) {
        pb = host.pb;
    }

    public void bind(PlayerIcon icon, List<Song> songs) {
        heroDownload = icon;
        heroSongs = songs;
    }

    public void clear() {
        heroDownload = null;
    }

    public int downloadedCount(List<Song> list) {
        int n = 0;
        for (Song x : list) if (!x.online() || pb.isDownloaded(x)) n++;
        return n;
    }

    public void update() {
        if (heroDownload == null || heroSongs == null) return;
        int total = heroSongs.size(), done = downloadedCount(heroSongs), busy = 0;
        for (Song x : heroSongs) if (pb.isDownloading(x)) busy++;
        heroDownload.setIcon(done >= total ? "done" : "download");
        heroDownload.setColor(busy > 0 ? Palette.PLAYER_DIM : Palette.PLAYER_TEXT);
        heroDownload.setContentDescription(done >= total ? "Downloaded" : busy > 0 ? "Downloading " + done + " of " + total : "Download all");
    }
}
