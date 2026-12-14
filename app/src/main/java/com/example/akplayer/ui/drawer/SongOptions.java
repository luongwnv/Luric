package com.example.akplayer.ui.drawer;

import android.widget.LinearLayout;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.Song;

public final class SongOptions extends HostComponent {
    public SongOptions(ScreenHost host) {
        super(host);
    }

    public void show(Song s) {
        LinearLayout drawer = host.drawers.open(s.title);
        host.drawers.item(drawer, host.library.isFavorite(s) ? "Remove from favorites" : "Add to favorites", () -> {
            host.library.toggleFavorite(s);
            if (nav.isPlayerShown()) nav.showPlayer();
            else if (nav.isHomeShown()) nav.showLibrary();
        });
        host.drawers.item(drawer, "Play next", () -> {
            pb.playNext(s);
            host.toast("Plays next");
        });
        host.drawers.item(drawer, "Add to queue", () -> {
            pb.enqueue(s);
            host.toast("Added to queue");
        });
        host.drawers.item(drawer, "Add to playlist", () -> host.playlists.addToPlaylist(java.util.Collections.singletonList(s)));
        host.drawers.item(drawer, "Start radio", () -> {
            pb.startRadio(s);
            nav.openPlayer();
        });
        downloadItem(drawer, s);
        if (s.online() && s.albumBrowseId != null)
            host.drawers.item(drawer, "Go to album", () -> nav.openBrowse(s.albumBrowseId, null, s.album));
        if (s.online() && s.artistId != null)
            host.drawers.item(drawer, "Go to artist", () -> nav.openBrowse(s.artistId, null, s.artist));
    }

    public void downloadItem(LinearLayout drawer, Song s) {
        if (!s.online()) return;
        if (pb.isDownloaded(s)) host.drawers.item(drawer, "Remove download", () -> {
            pb.removeDownload(s);
            host.toast("Download removed");
            if (nav.isHomeShown()) nav.showLibrary();
        });
        else if (pb.isDownloading(s))
            host.drawers.item(drawer, "Downloading" + (pb.downloadProgress(s) == null ? "" : "  -  " + pb.downloadProgress(s) + "%"), () -> {
            });
        else host.drawers.item(drawer, "Download", () -> {
                pb.download(java.util.Collections.singletonList(s));
                host.toast("Downloading " + s.title);
            });
    }
}
