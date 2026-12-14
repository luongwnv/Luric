package com.example.akplayer.screens;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.Section;
import com.example.akplayer.online.YouTube;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;
import java.util.List;

public final class SearchResultsScreen extends Screen {
    private static final String[] FILTER_NAMES = {"ALL", "SONGS", "VIDEOS", "ALBUMS", "ARTISTS", "PLAYLISTS"};
    private static final String[] FILTERS = {null, YouTube.FILTER_SONGS, YouTube.FILTER_VIDEOS, YouTube.FILTER_ALBUMS, YouTube.FILTER_ARTISTS, YouTube.FILTER_PLAYLISTS};
    private final SectionFeed feed;
    private final String query;
    private final int filter;

    public SearchResultsScreen(ScreenHost host, String query, int filter) {
        super(host);
        feed = new SectionFeed(host);
        this.query = query;
        this.filter = filter;
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        LinearLayout h = ui.row();
        ui.add(h, ui.icon("back", true, nav::back, "Back"), 55, 55);
        TextView label = ui.text(query, 18, Palette.WHITE);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setOnClickListener(v -> nav.openOnlineSearch(query));
        ui.weighted(h, label);
        ui.add(h, ui.icon("search", true, () -> nav.openOnlineSearch(query), "Search"), 48, 48);
        ui.add(root(), h, -1, 56);
        HorizontalScrollView tabs = new HorizontalScrollView(activity);
        tabs.setHorizontalScrollBarEnabled(false);
        LinearLayout tabrow = ui.row();
        tabrow.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        for (int i = 0; i < FILTER_NAMES.length; i++) {
            final int f = i;
            TextView t = ui.button(FILTER_NAMES[i], 13, () -> {
                if (f != filter) nav.showResults(query, f);
            });
            t.setTextColor(f == filter ? Palette.WHITE : Palette.MUTED);
            t.setTypeface(null, Typeface.BOLD);
            t.setLetterSpacing(.08f);
            t.setPadding(ui.dp(12), 0, ui.dp(12), 0);
            ui.add(tabrow, t, -2, 44);
        }
        tabs.addView(tabrow);
        ui.add(root(), tabs, -1, 44);
        ui.divider(root());
        Rows rows = new Rows(ui, images);
        ListView list = rows.listView();
        root().addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (pb.currentSong() != null) host.mini.show(false);
        String key = filter + "|" + query;
        List<Section> hit = host.searchCache.get(key);
        if (hit != null) {
            fillResults(rows, hit, filter);
            rows.notifyDataSetChanged();
            return;
        }
        rows.view(host.skeletons.skeletonList(8));
        rows.notifyDataSetChanged();
        host.async(() -> YouTube.search(query, FILTERS[filter]), result -> {
            host.searchCache.put(key, result);
            rows.clear();
            fillResults(rows, result, filter);
            rows.notifyDataSetChanged();
        }, e -> {
            rows.clear();
            rows.view(ui.message("Search failed. Check the connection.", "RETRY", this::show));
            rows.notifyDataSetChanged();
        });
    }

    private void fillResults(Rows rows, List<Section> result, int filter) {
        if (result.isEmpty()) {
            rows.view(ui.message("No results.", null, null));
            return;
        }
        ArrayList<Section> flat = new ArrayList<>();
        for (Section s : result) flat.add(new Section(filter == 0 ? s.title : "", s.items, false));
        feed.sections(rows, flat, true);
    }
}
