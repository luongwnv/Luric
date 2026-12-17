package com.example.akplayer.screens;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.AbsListView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.ChartCountry;
import com.example.akplayer.online.ExtensionManager;
import com.example.akplayer.online.OnlineItem;
import com.example.akplayer.online.Page;
import com.example.akplayer.online.YouTube;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Format;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class BrowseScreen extends Screen {
    private final SectionFeed feed;
    private final String browseId, params, fallbackTitle;

    public BrowseScreen(ScreenHost host, String browseId, String params, String fallbackTitle) {
        super(host);
        feed = new SectionFeed(host);
        this.browseId = browseId;
        this.params = params;
        this.fallbackTitle = fallbackTitle;
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        LinearLayout h = ui.row();
        ui.add(h, ui.icon("back", true, nav::back, "Back"), 55, 55);
        TextView label = ui.text(fallbackTitle == null ? "" : fallbackTitle, 18, Palette.WHITE);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        ui.weighted(h, label);
        PlayerIcon keep = ui.icon("plus", true, () -> {
        }, "Save as playlist");
        keep.setIconScale(0.8f);
        keep.setVisibility(View.GONE);
        ui.add(h, keep, 44, 55);
        PlayerIcon save = ui.icon("download", true, () -> {
        }, "Download all");
        save.setIconScale(0.85f);
        save.setVisibility(View.GONE);
        ui.add(h, save, 48, 55);
        PlayerIcon mix = ui.icon("shuffle", true, () -> {
        }, "Shuffle");
        mix.setIconScale(0.85f);
        mix.setVisibility(View.GONE);
        ui.add(h, mix, 48, 55);
        PlayerIcon radioIcon = ui.icon("radio", true, () -> {
        }, "Start radio");
        radioIcon.setIconScale(0.85f);
        radioIcon.setVisibility(View.GONE);
        ui.add(h, radioIcon, 48, 55);
        PlayerIcon play = ui.icon("play", true, () -> {
        }, "Play all");
        play.setIconScale(0.68f);
        play.setVisibility(View.INVISIBLE);
        ui.add(h, play, 52, 55);
        TextView country = null;
        if (YouTube.CHARTS.equals(browseId)) {
            country = ui.chipView(h, countryName(), false, this::pickCountry);
            country.setContentDescription("Chart country");
            ((LinearLayout.LayoutParams) country.getLayoutParams()).rightMargin = ui.dp(14);
        }
        TextView countryChip = country;
        ui.add(root(), h, -1, 56);
        ui.divider(root());
        Rows rows = new Rows(ui, images);
        ListView list = rows.listView();
        root().addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (pb.currentSong() != null) host.mini.show(false);
        String key = "browse|" + browseId + "|" + params + (YouTube.CHARTS.equals(browseId) ? "|song-charts|" + YouTube.getChartCountry() : "");
        host.cachedPage(key, () -> {
            if (YouTube.CHARTS.equals(browseId)) return YouTube.charts();
            if (browseId.startsWith("extbrowse:")) {
                Page page = ExtensionManager.browsePage(browseId);
                if (page == null) throw new IllegalStateException("Extension page could not be loaded");
                return page;
            }
            return YouTube.browse(browseId, params);
        }, page -> {
            rows.clear();
            if (countryChip != null) {
                saveCountries();
                countryChip.setText(countryName());
            }
            if (!page.title.isEmpty()) label.setText(page.title);
            List<OnlineItem> songItems = page.songs();
            ArrayList<Song> all = new ArrayList<>();
            for (OnlineItem i : songItems) all.add(Song.from(i));
            boolean artist = browseId.startsWith("UC") || ExtensionManager.isExtensionArtistBrowseId(browseId);
            String name = page.title.isEmpty() ? (fallbackTitle == null ? "Playlist" : fallbackTitle) : page.title;
            if (!all.isEmpty()) {
                play.setVisibility(View.VISIBLE);
                play.setOnClickListener(v -> nav.playList(all, 0));
            }
            if (!all.isEmpty() && artist) {
                mix.setVisibility(View.VISIBLE);
                mix.setOnClickListener(v -> {
                    ArrayList<Song> mixed = new ArrayList<>(all);
                    Collections.shuffle(mixed);
                    nav.playList(mixed, 0);
                });
                radioIcon.setVisibility(View.VISIBLE);
                radioIcon.setOnClickListener(v -> {
                    pb.startRadio(all.get(0));
                    nav.openPlayer();
                });
            }
            if (!all.isEmpty() && !artist) {
                keep.setVisibility(View.VISIBLE);
                keep.setOnClickListener(v -> {
                    String id = pb.store.createPlaylist(name, all);
                    host.toast("Saved to your playlists");
                    nav.openPlaylist(id);
                });
                save.setVisibility(View.VISIBLE);
                save.setOnClickListener(v -> {
                    if (host.hero.downloadedCount(all) < all.size()) {
                        host.songOptions.downloadAll(all, name, host.hero::update);
                    } else host.toast("Already downloaded");
                });
                host.hero.bind(save, all);
                host.hero.update();
            }
            if (page.thumbnail != null || !all.isEmpty())
                rows.view(artist ? artistHero(page, all) : hero(page, name, all));
            feed.sections(rows, page.sections, false, artist ? page.title : null);
            if (rows.isEmpty() || !artist && songItems.isEmpty() && page.sections.isEmpty())
                rows.view(ui.message("Nothing to show here.", null, null));
            rows.notifyDataSetChanged();
        }, () -> {
            rows.view(host.skeletons.skeletonBrowse(browseId));
            rows.notifyDataSetChanged();
        }, e -> {
            rows.clear();
            rows.view(ui.message("Could not load this page.", "RETRY", this::show));
            rows.notifyDataSetChanged();
        });
    }

    private View hero(Page page, String name, ArrayList<Song> songs) {
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(8));
        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView art = new ImageView(activity);
        art.setBackground(ui.shape(0xff29282a, 6));
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setClipToOutline(true);
        if (page.thumbnail != null || songs.isEmpty())
            images.loadUrl(art, page.thumbnail, ui.dp(128));
        else images.load(art, songs.get(0), ui.dp(128));
        ui.add(top, art, 128, 128);
        LinearLayout info = ui.column();
        info.setPadding(ui.dp(16), 0, 0, 0);
        TextView t = ui.text(page.title.isEmpty() ? name : page.title, 20, Palette.WHITE);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setMaxLines(3);
        t.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(info, t, -1, -2);
        String sub = page.subtitle;
        long total = 0;
        for (Song x : songs) total += x.duration;
        String extra = songs.isEmpty() ? "" : songs.size() + (songs.size() == 1 ? " song" : " songs") + (total > 0 ? "  -  " + Format.totalTime(total) : "");
        TextView st = ui.text(sub, 13, Palette.MUTED);
        st.setMaxLines(2);
        st.setEllipsize(TextUtils.TruncateAt.END);
        st.setPadding(0, ui.dp(6), 0, 0);
        if (!sub.isEmpty()) ui.add(info, st, -1, -2);
        TextView ct = ui.text(extra, 13, Palette.MUTED);
        ct.setPadding(0, ui.dp(2), 0, 0);
        if (!extra.isEmpty()) ui.add(info, ct, -1, -2);
        top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(top);
        box.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return box;
    }

    private View artistHero(Page page, ArrayList<Song> songs) {
        LinearLayout box = ui.column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(8));
        ImageView art = new ImageView(activity);
        art.setBackground(ui.oval(0xff29282a));
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setClipToOutline(true);
        images.loadUrl(art, page.thumbnail, ui.dp(150));
        ui.add(box, art, 150, 150);
        TextView t = ui.text(page.title, 24, Palette.WHITE);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, ui.dp(14), 0, 0);
        ui.add(box, t, -1, -2);
        if (!page.subtitle.isEmpty()) {
            TextView st = ui.text(page.subtitle, 13, Palette.MUTED);
            st.setGravity(Gravity.CENTER);
            st.setMaxLines(2);
            st.setEllipsize(TextUtils.TruncateAt.END);
            st.setPadding(0, ui.dp(4), 0, 0);
            ui.add(box, st, -1, -2);
        }
        box.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return box;
    }

    private List<ChartCountry> countries() {
        if (!YouTube.getChartCountries().isEmpty()) return YouTube.getChartCountries();
        ArrayList<ChartCountry> saved = new ArrayList<>();
        for (String line : host.prefs.getString(ScreenHost.CHART_COUNTRIES, "").split("\n")) {
            int tab = line.lastIndexOf('\t');
            if (tab > 0) saved.add(new ChartCountry(line.substring(0, tab), line.substring(tab + 1)));
        }
        return saved;
    }

    private void saveCountries() {
        StringBuilder b = new StringBuilder();
        for (ChartCountry c : YouTube.getChartCountries()) b.append(c.name).append('\t').append(c.code).append('\n');
        if (b.length() > 0) host.prefs.edit().putString(ScreenHost.CHART_COUNTRIES, b.toString()).apply();
    }

    private String selectedCountry() {
        String code = YouTube.getChartCountry();
        return code != null ? code : YouTube.getChartShown();
    }

    private String countryName() {
        String code = selectedCountry();
        for (ChartCountry c : countries()) if (c.code.equals(code)) return c.name.toUpperCase(java.util.Locale.ROOT);
        return "COUNTRY";
    }

    private void pickCountry() {
        List<ChartCountry> all = countries();
        if (all.isEmpty()) {
            host.toast("Countries are still loading");
            return;
        }
        String selected = selectedCountry();
        LinearLayout list = host.drawers.open("Chart country");
        for (ChartCountry c : all) {
            boolean on = c.code.equals(selected);
            TextView row = ui.text(c.name, 15, on ? Palette.PLAYER_TEXT : Palette.WHITE);
            if (on) row.setTypeface(null, Typeface.BOLD);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(24), 0, ui.dp(15), 0);
            row.setSingleLine();
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setOnClickListener(v -> host.drawers.close(() -> chooseCountry(c.code)));
            ui.add(list, row, -1, 54);
            ui.divider(list);
        }
    }

    private void chooseCountry(String code) {
        if (code.equals(selectedCountry())) return;
        host.prefs.edit().putString(ScreenHost.CHART_COUNTRY, code).apply();
        YouTube.setChartCountry(code);
        nav.library().dropHome();
        show();
    }
}
