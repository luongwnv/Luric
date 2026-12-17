package com.example.akplayer.screens;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.view.View;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.ExtensionManager;
import com.example.akplayer.online.Section;
import com.example.akplayer.online.YouTube;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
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
        feed.showSource = true;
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
        List<ExtensionManager.InstalledExtension> searchProviders = ExtensionManager.searchProviders();
        String selectedProvider = ExtensionManager.selectedSearchProvider();
        ui.add(h, ui.compactIcon("down", true,
                () -> showSearchProviderDrawer(searchProviders, selectedProvider),
                "Search source: " + searchProviderName(selectedProvider, searchProviders)), 40, 48);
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
        String key = filter + "|" + selectedProvider + "|" + query;
        List<Section> hit = host.searchCache.get(key);
        if (hit != null) {
            fillResults(rows, hit, filter);
            rows.notifyDataSetChanged();
            return;
        }
        rows.view(host.skeletons.skeletonList(8));
        rows.notifyDataSetChanged();
        ArrayList<String> sources = new ArrayList<>();
        if ("default".equals(selectedProvider)) sources.add(null);
        else if ("all".equals(selectedProvider)) {
            sources.add(null);
            for (ExtensionManager.InstalledExtension extension : searchProviders) sources.add(extension.getId());
        } else sources.add(selectedProvider);
        ArrayList<Section> found = new ArrayList<>();
        int[] pending = {sources.size()}, failed = {0};
        for (String source : sources) {
            host.async(host.search, () -> searchSource(source), result -> {
                found.addAll(result);
                sourceFinished(rows, key, found, --pending[0], failed[0]);
            }, e -> {
                failed[0]++;
                sourceFinished(rows, key, found, --pending[0], failed[0]);
            });
        }
    }

    private List<Section> searchSource(String source) throws Exception {
        long start = android.os.SystemClock.elapsedRealtime();
        List<Section> result = source == null ? YouTube.search(query, FILTERS[filter])
                : ExtensionManager.searchSections(query, FILTERS[filter], source);
        android.util.Log.d("CrimsonSearch", (source == null ? "youtube" : source) + " answered in " + (android.os.SystemClock.elapsedRealtime() - start) + "ms");
        return result;
    }

    private void sourceFinished(Rows rows, String key, List<Section> found, int pending, int failed) {
        if (pending == 0 && failed == 0) host.searchCache.put(key, new ArrayList<>(found));
        if (found.isEmpty() && pending > 0) return;
        rows.clear();
        if (found.isEmpty() && failed > 0)
            rows.view(ui.message("Search failed. Check the connection.", "RETRY", this::show));
        else {
            fillResults(rows, found, filter);
            if (pending > 0) rows.view(ui.message("Searching other sources...", null, null));
        }
        rows.notifyDataSetChanged();
    }

    private String searchProviderName(String providerId, List<ExtensionManager.InstalledExtension> providers) {
        if ("all".equals(providerId)) return "All sources";
        if ("default".equals(providerId)) return "Default";
        for (ExtensionManager.InstalledExtension extension : providers)
            if (extension.getId().equals(providerId)) return extension.getName();
        return "All sources";
    }

    private void showSearchProviderDrawer(List<ExtensionManager.InstalledExtension> providers, String selected) {
        LinearLayout options = host.drawers.open("Search source");
        host.drawers.choice(options, "All sources",
                "YouTube and every enabled extension", "all".equals(selected),
                () -> selectSearchProvider("all", selected));
        host.drawers.choice(options, "Default",
                "YouTube Music only, no extensions", "default".equals(selected),
                () -> selectSearchProvider("default", selected));
        for (ExtensionManager.InstalledExtension provider : providers) {
            String id = provider.getId();
            String detail = provider.getDescription() == null || provider.getDescription().trim().isEmpty()
                    ? "Extension search source" : provider.getDescription();
            host.drawers.choice(options, provider.getName(), detail, id.equals(selected),
                    () -> selectSearchProvider(id, selected));
        }
    }

    private void selectSearchProvider(String id, String selected) {
        if (id.equals(selected)) return;
        ExtensionManager.setSelectedSearchProvider(id);
        host.searchCache.clear();
        nav.showResults(query, filter);
    }

    private void fillResults(Rows rows, List<Section> result, int filter) {
        if (result.isEmpty()) {
            rows.view(ui.message("No results.", null, null));
            return;
        }
        ArrayList<Section> flat = new ArrayList<>();
        for (Section s : result) flat.add(new Section(filter == 0 ? s.title : "", s.items, false));
        feed.sections(rows, flat, false);
    }
}
