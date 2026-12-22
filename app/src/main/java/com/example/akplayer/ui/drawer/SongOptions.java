package com.example.akplayer.ui.drawer;

import android.widget.LinearLayout;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.ExtensionManager;
import com.example.akplayer.playback.Song;

import java.util.List;
import java.util.function.Consumer;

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
        if (pb.isDownloaded(s) || pb.isLocalPinned(s)) fileInfo(drawer, s);
    }

    public void fileInfo(LinearLayout drawer, Song s) {
        boolean local = !s.online() && pb.isLocalPinned(s);
        if (!pb.isDownloaded(s) && !local) {
            streamInfo(drawer, s);
            return;
        }
        ui.divider(drawer);
        android.widget.TextView title = ui.text("FILE INFO", 12, com.example.akplayer.ui.Palette.MUTED);
        title.setLetterSpacing(.12f);
        title.setPadding(ui.dp(24), ui.dp(10), ui.dp(24), ui.dp(6));
        drawer.addView(title, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout info = new LinearLayout(ui.context());
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(0, 0, 0, ui.dp(4));
        drawer.addView(info, new LinearLayout.LayoutParams(-1, -2));
        infoRow(info, "Reading file...", "");
        Runnable fill = new Runnable() {
            public void run() {
                com.example.akplayer.playback.DownloadProbe.Info i = local ? pb.localInfo(s, this) : pb.downloadInfo(s, this);
                if (i == null && (local ? pb.isProbingLocal(s) : pb.isProbingDownload(s))) return;
                info.removeAllViews();
                if (i == null) infoRow(info, "Unknown file format", "");
                else for (String[] row : i.details()) infoRow(info, row[0], row[1]);
            }
        };
        fill.run();
    }

    // The current online song has no local file; show what the player reports it is decoding right now.
    private void streamInfo(LinearLayout drawer, Song s) {
        if (!s.online() || pb.currentSong() == null || !s.key().equals(pb.currentSong().key())) return;
        String label = pb.sourceLabel();
        if (label == null || label.isEmpty() || "LOADING".equals(label) || "ERROR".equals(label)) return;
        ui.divider(drawer);
        android.widget.TextView title = ui.text("NOW PLAYING", 12, com.example.akplayer.ui.Palette.MUTED);
        title.setLetterSpacing(.12f);
        title.setPadding(ui.dp(24), ui.dp(10), ui.dp(24), ui.dp(6));
        drawer.addView(title, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout info = new LinearLayout(ui.context());
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(0, 0, 0, ui.dp(4));
        drawer.addView(info, new LinearLayout.LayoutParams(-1, -2));
        String[] parts = label.split("  -  ", 2);
        String quality = parts[0];
        String bitrate = "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\s*(\\d+)K$").matcher(quality);
        if (m.find()) {
            bitrate = String.format(java.util.Locale.US, "%,d kbps", Integer.parseInt(m.group(1)));
            quality = quality.substring(0, m.start()).trim();
        }
        infoRow(info, "Quality", quality);
        if (parts.length > 1) infoRow(info, "Format", parts[1]);
        if (!bitrate.isEmpty()) infoRow(info, "Bitrate", bitrate);
    }

    private void infoRow(LinearLayout parent, String label, String value) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(24), ui.dp(5), ui.dp(24), ui.dp(5));
        row.addView(ui.text(label, 14, com.example.akplayer.ui.Palette.MUTED), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(ui.text(value, 14, com.example.akplayer.ui.Palette.WHITE), new LinearLayout.LayoutParams(-2, -2));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    public void downloadItem(LinearLayout drawer, Song s) {
        if (!s.online()) {
            if (pb.isLocalPinned(s)) host.drawers.item(drawer, "Remove from downloads", () -> {
                pb.removeDownload(s);
                host.toast("Removed from downloads");
                if (nav.isHomeShown()) nav.showLibrary();
            });
            else host.drawers.item(drawer, "Add to downloads", () -> {
                pb.addLocalDownload(s);
                host.toast("Added to downloads");
            });
            return;
        }
        if (pb.isDownloaded(s)) host.drawers.item(drawer, "Remove download", () -> {
            pb.removeDownload(s);
            host.toast("Download removed");
            if (nav.isHomeShown()) nav.showLibrary();
        });
        else if (pb.isAwaitingVerification(s))
            host.drawers.item(drawer, "Waiting for verification  -  cancel", () -> {
                pb.cancelAwaitingDownload(s);
                host.toast("Download cancelled");
                host.drawers.close();
            });
        else if (pb.isDownloading(s))
            host.drawers.item(drawer, "Downloading" + (pb.downloadProgress(s) == null ? "" : "  -  " + pb.downloadProgress(s) + "%"), () -> {
            });
        else host.drawers.item(drawer, "Download", () -> {
                showDownloadQualities(s);
            });
    }

    public void showDownloadQualities(Song song) {
        LinearLayout page = host.drawers.page("Download quality", () -> show(song));
        qualityChoices(page, song, "Choose a quality", ExtensionManager.downloadQualities(song.videoId), null, id -> {
            host.askNotifications();
            pb.download(java.util.Collections.singletonList(song), id);
            host.toast("Downloading " + song.title);
        });
    }

    public void downloadAll(List<Song> songs, String name, Runnable started) {
        java.util.ArrayList<Song> extension = new java.util.ArrayList<>(), other = new java.util.ArrayList<>();
        for (Song s : songs)
            if (s.online() && !pb.isDownloaded(s)) (s.videoId.startsWith("ext:") ? extension : other).add(s);
        Consumer<String> start = id -> {
            host.askNotifications();
            pb.download(other);
            pb.download(extension, id);
            host.toast("Downloading " + name);
            if (started != null) started.run();
        };
        if (extension.isEmpty()) {
            start.accept(null);
            return;
        }
        LinearLayout page = host.drawers.open("Download quality");
        fillQualities(page, "Choose a quality", songs.size() == 1 ? "1 song" : songs.size() + " songs",
                ExtensionManager.downloadQualities(extension.get(0).videoId), null, null, start);
    }

    public void showPlaybackQualities(Song song, Consumer<String> onSelected) {
        LinearLayout page = host.drawers.open("Playback quality");
        qualityChoices(page, song, "Choose a quality for playback", ExtensionManager.playbackQualities(song.videoId), pb.streamQuality(song.videoId), onSelected);
    }

    private void qualityChoices(LinearLayout page, Song song, String heading, List<ExtensionManager.DownloadQuality> options, String selected, Consumer<String> onSelected) {
        if (song.videoId == null || !song.videoId.startsWith("ext:")) {
            fillQualities(page, heading, "", options, selected, null, onSelected);
            return;
        }
        showQualityLoading(page);
        host.drawers.cancelTimeout();
        boolean[] settled = {false};
        Consumer<ExtensionManager.TrackQualities> settle = info -> {
            if (settled[0]) return;
            settled[0] = true;
            if (!page.isAttachedToWindow()) return;
            fillQualities(page, heading, info == null ? "" : "This track: " + info.getLabel(), options, selected, info, onSelected);
            host.drawers.resetTimeout();
        };
        host.handler.postDelayed(() -> settle.accept(null), 12_000);
        host.async(host.search, () -> ExtensionManager.trackQualities(song.videoId), settle::accept, e -> settle.accept(null));
    }

    private void showQualityLoading(LinearLayout page) {
        page.removeAllViews();
        android.widget.ProgressBar spinner = new android.widget.ProgressBar(activity);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(com.example.akplayer.ui.Palette.PLAYER_TEXT));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32));
        size.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        size.topMargin = ui.dp(48);
        page.addView(spinner, size);
        android.widget.TextView label = ui.text("Checking available quality...", 13, com.example.akplayer.ui.Palette.MUTED);
        label.setGravity(android.view.Gravity.CENTER);
        ui.add(page, label, -1, 56);
    }

    private void fillQualities(LinearLayout page, String heading, String status, List<ExtensionManager.DownloadQuality> options, String selected, ExtensionManager.TrackQualities info, Consumer<String> onSelected) {
        page.removeAllViews();
        host.drawers.choice(page, heading, status, null);
        for (ExtensionManager.DownloadQuality quality : options) {
            String id = quality.getId();
            boolean available = info == null || !KNOWN_QUALITIES.contains(id) || info.getAvailable().contains(id);
            host.drawers.choice(page, quality.getLabel(), available ? quality.getDescription() : "Not available for this track",
                    available && id.equals(selected), available ? () -> onSelected.accept(id) : null);
            if (!available) page.getChildAt(page.getChildCount() - 2).setAlpha(.38f);
        }
    }

    private static final List<String> KNOWN_QUALITIES = java.util.Arrays.asList("DOLBY_ATMOS", "HI_RES_LOSSLESS", "LOSSLESS", "HIGH", "LOW");
}
