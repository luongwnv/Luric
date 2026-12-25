package com.example.akplayer.screens;

import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.OnlineItem;
import com.example.akplayer.online.PageCache;
import com.example.akplayer.online.Section;
import com.example.akplayer.online.YouTube;
import com.example.akplayer.playback.OnlineStore;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class LibraryScreen extends Screen {
    private final SectionFeed feed;
    private String category = "HOME", localView = "SONGS", query = "";
    private List<Section> homeSections;
    private boolean homeLoading, homeSilent, homeSkipCache;
    private static final String HOME_KEY = "home";
    private String homeError;
    private boolean homeStale;
    private String downloadSig = "";
    private Rows downloadRows;

    public LibraryScreen(ScreenHost host) {
        super(host);
        feed = new SectionFeed(host);
    }

    public String category() {
        return category;
    }

    public void setCategory(String value) {
        category = value;
    }

    public void clearQuery() {
        query = "";
    }

    public boolean isHomeStale() {
        return homeStale;
    }

    public void setHomeStale(boolean stale) {
        homeStale = stale;
    }

    @Override
    public void show() {
        nav.clearBackStack();
        nav.setCurrent(this);
        nav.external().setQueueOpen(false);
        nav.setEqualizerShown(false);
        nav.setAmpShown(false);
        nav.setExternalShown(false);
        nav.releaseExternal();
        nav.setPlayerShown(false);
        nav.base();
        nav.setHomeShown(true);
        boolean home = category.equals("HOME"), local = category.equals("LOCAL");
        ui.add(root(), homeHeader(this::showSearch), -1, 56);
        LinearLayout title = ui.row();
        title.setPadding(ui.dp(22), 0, ui.dp(22), 0);
        TextView lib = ui.text(home ? greeting() : countLabel(), 15, Palette.WHITE);
        lib.setLetterSpacing(.16f);
        ui.weighted(title, lib);
        PlayerIcon refresh = ui.iconAt("refresh", 1.1f, () -> {
        }, "Refresh");
        host.spinner.attach(refresh);
        refresh.setOnClickListener(v -> {
            if (home) reloadHome();
            else {
                host.spinner.start(refresh);
                host.library.refresh();
            }
        });
        ui.add(title, refresh, 40, 40);
        ui.add(root(), title, -1, 48);
        HorizontalScrollView tabScroll = new HorizontalScrollView(activity);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabrow = ui.row();
        tabrow.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        TextView selectedTab = null;
        for (String name : new String[]{"HOME", "DOWNLOADS", "PLAYLISTS", "FAVORITES", "LOCAL"}) {
            TextView t = ui.button(name, 14, () -> {
                category = name;
                query = "";
                show();
            });
            t.setTextColor(category.equals(name) ? Palette.WHITE : Palette.MUTED);
            t.setTypeface(null, Typeface.BOLD);
            t.setLetterSpacing(.08f);
            t.setPadding(ui.dp(12), 0, ui.dp(12), 0);
            ui.add(tabrow, t, -2, 44);
            if (category.equals(name)) selectedTab = t;
        }
        tabScroll.addView(tabrow);
        ui.add(root(), tabScroll, -1, 44);
        ui.divider(root());
        if (selectedTab != null) {
            TextView sel = selectedTab;
            tabScroll.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                public boolean onPreDraw() {
                    tabScroll.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (sel.getRight() <= tabScroll.getWidth()) return true;
                    tabScroll.scrollTo(sel.getRight() - tabScroll.getWidth() + ui.dp(12), 0);
                    return false;
                }
            });
        }
        LinearLayout actions = ui.row();
        actions.setPadding(ui.dp(16), 0, ui.dp(18), 0);
        if (home) {
            HorizontalScrollView chipScroll = new HorizontalScrollView(activity);
            chipScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = ui.row();
            ui.chip(chips, "MOODS & GENRES", false, () -> nav.openMoods());
            ui.chip(chips, "NEW RELEASES", false, () -> nav.openBrowse("FEmusic_new_releases", null, "New releases"));
            ui.chip(chips, "CHARTS", false, () -> nav.openBrowse("FEmusic_charts", null, "Charts"));
            chipScroll.addView(chips);
            actions.addView(chipScroll, new LinearLayout.LayoutParams(-1, -1));
        } else if (category.equals("PLAYLISTS")) {
            ui.iconChip(actions, "plus_bold", "NEW PLAYLIST", () -> host.playlists.namePlaylist("NEW PLAYLIST", "", "CREATE", name -> {
                String id = pb.store.createPlaylist(name, new ArrayList<>());
                nav.openPlaylist(id);
            }));
            actions.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
        } else {
            if (local || category.equals("DOWNLOADS")) {
                for (String v : new String[]{"SONGS", "ALBUMS", "ARTISTS"})
                    ui.chip(actions, v, localView.equals(v), () -> {
                        localView = v;
                        show();
                    });
                actions.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
            } else actions.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
            if ((local || category.equals("DOWNLOADS")) && !localView.equals("ARTISTS"))
                ui.add(actions, ui.icon("covers", true, () -> {
                    ArrayList<Song> list = filtered();
                    if (list.isEmpty()) return;
                    nav.navigate(localView.equals("ALBUMS") ? CoverFlowScreen.albums(host, groups(list, true)) : CoverFlowScreen.songs(host, list));
                }, "Browse covers"), 40, 48);
            LinearLayout playAll = ui.row();
            playAll.setGravity(Gravity.CENTER);
            PlayerIcon playAllIcon = ui.compactIcon("play", true, () -> {
            }, "Play all");
            playAllIcon.setClickable(false);
            ui.add(playAll, playAllIcon, 32, 48);
            TextView playAllLabel = ui.text("PLAY ALL", 13, Palette.WHITE);
            ui.add(playAll, playAllLabel, -2, 48);
            playAll.setContentDescription("Play all");
            playAll.setOnClickListener(v -> {
                ArrayList<Song> list = filtered();
                if (!list.isEmpty()) nav.playList(list, 0);
            });
            ui.add(actions, playAll, -2, 48);
        }
        ui.add(root(), actions, -1, 48);
        Rows.nowPlaying(pb.currentSong(), pb::isPlaying);
        Rows rows = new Rows(ui, images);
        downloadRows = category.equals("DOWNLOADS") ? rows : null;
        if (downloadRows != null && localView.equals("SONGS")) rows.setBadges(s -> {
            com.example.akplayer.playback.DownloadProbe.Info info = s.online() ? pb.downloadInfo(s, this::badgesRead) : pb.localInfo(s, this::badgesRead);
            return info == null ? null : info.badge();
        });
        if (home) fillOnlineHome(rows);
        else if (category.equals("PLAYLISTS")) renderPlaylists(rows);
        else renderList(rows);
        host.spinner.restore(home && homeLoading && !homeSilent);
        root().addView(rows.listView(), new LinearLayout.LayoutParams(-1, 0, 1));
        host.mini.showHome();
    }

    private String greeting() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h < 12 ? "GOOD MORNING" : h < 18 ? "GOOD AFTERNOON" : "GOOD EVENING";
    }

    private String countLabel() {
        if (category.equals("PLAYLISTS")) {
            int n = pb.store.playlists().size();
            return n + (n == 1 ? " PLAYLIST" : " PLAYLISTS");
        }
        if (category.equals("DOWNLOADS"))
            return pb.store.downloads().size() + " TRACKS  -  " + (pb.downloadedBytes() / (1024 * 1024)) + " MB";
        return filtered().size() + " TRACKS" + (query.isEmpty() ? "" : " - " + query);
    }

    private ArrayList<Song> filtered() {
        ArrayList<Song> out = new ArrayList<>();
        String q = query.toLowerCase(Locale.ROOT);
        if (category.equals("DOWNLOADS")) {
            for (Song s : pb.pendingDownloads()) out.add(s);
            for (Song s : pb.store.downloads()) {
                String all = (s.title + " " + s.artist + " " + s.album).toLowerCase(Locale.ROOT);
                if (all.contains(q)) out.add(s);
            }
            return out;
        }
        for (Song s : host.library.songs()) {
            if (category.equals("FAVORITES") && !host.library.favorites().contains("" + s.id))
                continue;
            String all = (s.title + " " + s.artist + " " + s.album).toLowerCase(Locale.ROOT);
            if (all.contains(q)) out.add(s);
        }
        if (category.equals("FAVORITES")) for (Song s : pb.store.favorites()) {
            String all = (s.title + " " + s.artist + " " + s.album).toLowerCase(Locale.ROOT);
            if (all.contains(q)) out.add(s);
        }
        return out;
    }

    private LinkedHashMap<String, ArrayList<Song>> groups(List<Song> list, boolean albums) {
        LinkedHashMap<String, ArrayList<Song>> groups = new LinkedHashMap<>();
        for (Song s : list) {
            if (albums) {
                groups.computeIfAbsent(s.album, k -> new ArrayList<>()).add(s);
                continue;
            }
            // A song can credit several artists separated by commas; list it under each one.
            boolean any = false;
            for (String name : (s.artist == null ? "" : s.artist).split(",")) {
                String key = name.trim();
                if (key.isEmpty()) continue;
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
                any = true;
            }
            if (!any) groups.computeIfAbsent(s.artist == null ? "" : s.artist, k -> new ArrayList<>()).add(s);
        }
        return groups;
    }

    private void renderList(Rows rows) {
        ArrayList<Song> list = filtered();
        if (list.isEmpty()) {
            rows.view(ui.message(category.equals("DOWNLOADS") ? "No downloads yet. Open a song's options and choose Download to keep it on this device." : host.library.songs().isEmpty() && category.equals("LOCAL") ? "No music found. Grant access and add music to your device." : "No results.", null, null));
            return;
        }
        boolean grouped = (category.equals("LOCAL") || category.equals("DOWNLOADS")) && !localView.equals("SONGS"), albums = localView.equals("ALBUMS");
        if (grouped) {
            LinkedHashMap<String, ArrayList<Song>> groups = groups(list, albums);
            if (albums) {
                ArrayList<Rows.Tile> tiles = new ArrayList<>();
                for (Map.Entry<String, ArrayList<Song>> e : groups.entrySet())
                    tiles.add(new Rows.Tile(e.getKey(), e.getValue().get(0).artist, e.getValue(), () -> nav.openGroup(e.getKey(), e.getValue())));
                boolean wide = activity.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
                rows.tiles(tiles, wide ? 4 : 2);
                return;
            }
            for (Map.Entry<String, ArrayList<Song>> e : groups.entrySet()) {
                Song s = e.getValue().get(0);
                int n = e.getValue().size();
                rows.item(e.getKey(), n + (n == 1 ? " track" : " tracks"), s, null, () -> nav.openGroup(e.getKey(), e.getValue()), null);
            }
        } else for (int i = 0; i < list.size(); i++) {
            final int index = i;
            Song s = list.get(i);
            String sub = s.artist + (s.album == null || s.album.isEmpty() ? "" : "  -  " + s.album);
            if (category.equals("DOWNLOADS") && s.online() && !pb.isDownloaded(s)) sub = downloadSub(s);
            rows.item(s.title, sub, s, null, () -> nav.tapSong(list, index), () -> host.songOptions.show(s));
        }
    }

    private final Runnable refreshBadges = () -> {
        if (downloadRows != null) downloadRows.notifyDataSetChanged();
    };

    private void badgesRead() {
        host.handler.removeCallbacks(refreshBadges);
        host.handler.postDelayed(refreshBadges, 200);
    }

    private String downloadSub(Song s) {
        Integer pct = pb.downloadProgress(s);
        if (pct != null) return "Downloading " + pct + "%";
        return pb.isAwaitingVerification(s) ? "Waiting for verification" : "Waiting to download";
    }

    private void renderPlaylists(Rows rows) {
        List<OnlineStore.Playlist> all = pb.store.playlists();
        if (all.isEmpty()) {
            rows.view(ui.message("No playlists yet. Tap New playlist, or choose Add to playlist in a song's options.", null, null));
            return;
        }
        for (OnlineStore.Playlist p : all) {
            Song cover = p.songs.isEmpty() ? null : p.songs.get(0);
            rows.item(p.name, p.songs.size() + (p.songs.size() == 1 ? " song" : " songs"), cover, null, () -> nav.openPlaylist(p.id), () -> host.playlists.playlistOptions(p.id));
        }
    }

    public void refreshHome() {
        if (host.drawers.isOpen()) homeStale = true;
        else show();
    }

    public void dropHome() {
        homeSections = null;
        homeError = null;
        homeSkipCache = true;
    }

    private void reloadHome() {
        homeSections = null;
        homeError = null;
        homeSkipCache = true;
        show();
    }

    private void fillOnlineHome(Rows rows) {
        host.handler.postDelayed(pb::warmOnline, 3000);
        List<Song> history = pb.store.history();
        if (homeSections == null && homeError == null && !homeSkipCache) {
            homeSections = PageCache.sections(HOME_KEY);
            if (homeSections != null) keepArt(homeSections);
            if (homeSections != null && !PageCache.isFresh(HOME_KEY)) loadHome(true);
        }
        if (homeSections == null) {
            if (homeError != null) {
                if (!history.isEmpty()) feed.songShelf(rows, "Recently played", history);
                rows.view(ui.message("Could not load music. Check the Wi-Fi connection.", "RETRY", this::reloadHome));
                return;
            }
            rows.view(host.skeletons.skeletonHome(!history.isEmpty()));
            loadHome(false);
            return;
        }
        if (homeSections.isEmpty()) {
            if (!history.isEmpty()) feed.songShelf(rows, "Recently played", history);
            return;
        }
        feed.sections(rows, homeSections.subList(0, 1), false);
        if (!history.isEmpty()) feed.songShelf(rows, "Recently played", history);
        feed.sections(rows, homeSections.subList(1, homeSections.size()), false);
    }

    private void loadHome(boolean silent) {
        if (homeLoading) return;
        homeLoading = true;
        homeSilent = silent;
        host.net.execute(() -> {
            List<Section> loaded = null;
            String err = null;
            boolean changed = false;
            try {
                loaded = withQuickPicks(YouTube.home());
                changed = PageCache.putSections(HOME_KEY, loaded);
                keepArt(loaded);
            } catch (Exception e) {
                err = e.getMessage();
            }
            List<Section> result = loaded;
            String error = err;
            boolean update = !silent || changed;
            host.handler.post(() -> {
                homeLoading = false;
                homeSkipCache = false;
                if (silent && result == null) return;
                if (update) {
                    homeSections = result;
                    homeError = result == null ? (error == null ? "error" : error) : null;
                }
                if (!silent && nav.isHomeShown() && category.equals("HOME")) refreshHome();
            });
        });
    }

    private void keepArt(List<Section> sections) {
        Map<String, String> urls = new LinkedHashMap<>();
        for (Section s : sections)
            for (OnlineItem item : s.items)
                if (item.thumbnail != null) urls.put(YouTube.sized(item.thumbnail, ui.dp(s.carousel && !s.rows ? 128 : 48)), OnlineItem.PLAYLIST.equals(item.type) ? item.browseId : null);
        for (Song s : pb.store.history())
            if (s.artUrl != null) urls.put(YouTube.sized(s.artUrl, ui.dp(128)), null);
        images.keepHomeArt(urls);
    }

    private List<Section> withQuickPicks(List<Section> home) {
        List<Song> history = pb.store.history();
        if (history.isEmpty()) return home;
        String seed = history.get(0).videoId;
        try {
            ArrayList<OnlineItem> picks = new ArrayList<>();
            for (OnlineItem item : YouTube.radio(seed, null)) {
                if (item.isPlayable() && !seed.equals(item.videoId)) picks.add(item);
                if (picks.size() == 20) break;
            }
            if (picks.size() < 4) return home;
            ArrayList<Section> out = new ArrayList<>();
            out.add(new Section("Quick picks", picks, true, true));
            out.addAll(home);
            return out;
        } catch (Exception e) {
            return home;
        }
    }

    private void showSearch() {
        if (category.equals("DOWNLOADS")) {
            nav.openDownloadSearch();
            return;
        }
        boolean local = category.equals("LOCAL");
        nav.openSearch("", local);
    }

    public void onDownloadsChanged() {
        if (category.equals("DOWNLOADS")) {
            StringBuilder sig = new StringBuilder();
            List<Song> pending = pb.pendingDownloads();
            for (Song d : pending) sig.append(d.videoId).append(',');
            sig.append(pb.store.downloads().size());
            String now = sig.toString();
            if (!now.equals(downloadSig) || downloadRows == null) {
                downloadSig = now;
                refreshHome();
                return;
            }
            boolean changed = false;
            for (Song d : pending) changed |= downloadRows.setSub(d, downloadSub(d));
            if (changed) downloadRows.notifyDataSetChanged();
        }
    }
}
