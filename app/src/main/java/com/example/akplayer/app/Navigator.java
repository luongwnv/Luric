package com.example.akplayer.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ListView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.example.akplayer.playback.Playback;
import com.example.akplayer.playback.Song;
import com.example.akplayer.screens.AmpScreen;
import com.example.akplayer.screens.BrowseScreen;
import com.example.akplayer.screens.EqualizerScreen;
import com.example.akplayer.screens.ExternalScreen;
import com.example.akplayer.screens.GroupScreen;
import com.example.akplayer.screens.LibraryScreen;
import com.example.akplayer.screens.MoodsScreen;
import com.example.akplayer.screens.PlayerScreen;
import com.example.akplayer.screens.PlaylistScreen;
import com.example.akplayer.screens.SearchResultsScreen;
import com.example.akplayer.screens.SearchScreen;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.Ui;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class Navigator {
    private final ScreenHost host;
    private final Activity activity;
    private final Ui ui;
    private final Playback pb;
    private final ArrayDeque<Screen> backStack = new ArrayDeque<>();
    private Screen currentScreen;
    private String shownKey;
    private final java.util.Map<String, int[]> scrollPositions = new java.util.LinkedHashMap<String, int[]>() {
        protected boolean removeEldestEntry(java.util.Map.Entry<String, int[]> e) {
            return size() > 60;
        }
    };
    private LinearLayout root, navigation;
    private FrameLayout screen;
    private int screenToken, navInset;
    private boolean backdrop;
    private boolean full, homeScreen, externalScreen, eqScreen, ampScreen, resumedOnce, freshHome;
    private LibraryScreen library;
    private PlayerScreen player;
    private ExternalScreen external;
    private EqualizerScreen equalizer;
    private AmpScreen amp;
    private final Runnable tick = new Runnable() {
        public void run() {
            host.mini.tick();
            player.updateProgress();
            player.updateLyrics();
            maybeAutoDim();
            host.handler.postDelayed(this, full || externalScreen || player.dimVisible() ? (player.lyricsVisible() || player.dimVisible() ? 200 : 500) : 1000);
        }
    };

    private void maybeAutoDim() {
        int autoSec = host.prefs.getInt("dim_auto_seconds", 0);
        if (autoSec > 0 && !player.dimVisible() && !externalScreen && !host.drawers.isOpen() && pb.isPlaying()
                && pb.currentSong() != null
                && com.example.akplayer.online.UserActivity.touchedOnce()
                && com.example.akplayer.online.UserActivity.quietFor(autoSec * 1000L)) {
            player.showDim();
        }
    }

    Navigator(ScreenHost host) {
        this.host = host;
        this.activity = host.activity;
        this.ui = host.ui;
        this.pb = host.pb;
    }

    void createScreens() {
        library = new LibraryScreen(host);
        player = new PlayerScreen(host);
        external = new ExternalScreen(host);
        equalizer = new EqualizerScreen(host);
        amp = new AmpScreen(host);
    }

    public LibraryScreen library() {
        return library;
    }

    public PlayerScreen player() {
        return player;
    }

    public ExternalScreen external() {
        return external;
    }

    public EqualizerScreen equalizer() {
        return equalizer;
    }

    public LinearLayout base() {
        host.hero.clear();
        host.spinner.capture();
        host.drawers.reset();
        saveScroll();
        screenToken++;
        shownKey = scrollKey(currentScreen);
        if (freshHome) {
            scrollPositions.remove(shownKey);
            host.shelves.resetScroll();
        }
        restoreScroll(shownKey, screenToken);
        homeScreen = false;
        host.mini.reset();
        player.resetViews();
        screen = new FrameLayout(activity);
        screen.setBackgroundColor(Palette.BG);
        backdrop = false;
        activity.getWindow().setStatusBarColor(Palette.BG);
        LinearLayout shell = ui.column();
        root = ui.column();
        shell.addView(root, new LinearLayout.LayoutParams(-1, 0, 1));
        navigation = ui.row();
        navigation.setBackgroundColor(Palette.NAV);
        navigation.setGravity(Gravity.TOP);
        ui.weighted(navigation, ui.icon("home", true, this::goHome, "Home"));
        ui.weighted(navigation, ui.icon("back", true, this::back, "Back"));
        for (int i = 0; i < navigation.getChildCount(); i++) {
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) navigation.getChildAt(i).getLayoutParams();
            p.height = ui.dp(48);
        }
        navigation.setPadding(0, 0, 0, navInset);
        shell.addView(navigation, new LinearLayout.LayoutParams(-1, ui.dp(48) + navInset));
        screen.addView(shell, new FrameLayout.LayoutParams(-1, -1));
        screen.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom;
            if (Build.VERSION.SDK_INT >= 30)
                bottom = insets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom;
            else {
                int stable = insets.getStableInsetBottom(), sys = insets.getSystemWindowInsetBottom();
                bottom = stable > 0 ? stable : (sys <= ui.dp(64) ? sys : navInset);
            }
            int sysBottom = insets.getSystemWindowInsetBottom();
            boolean keyboard = sysBottom > bottom + ui.dp(80);
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(), keyboard ? sysBottom : 0);
            navigation.setVisibility(keyboard ? View.GONE : View.VISIBLE);
            int barColor = backdrop || bottom > 0 && bottom < ui.dp(32) ? Color.TRANSPARENT : Palette.NAV;
            if (activity.getWindow().getNavigationBarColor() != barColor)
                activity.getWindow().setNavigationBarColor(barColor);
            if (bottom != navInset || navigation.getPaddingBottom() != bottom) {
                navInset = bottom;
                navigation.setPadding(0, 0, 0, bottom);
                navigation.getLayoutParams().height = ui.dp(48) + bottom;
                navigation.requestLayout();
                host.drawers.applyBottomInset(bottom);
            }
            return insets;
        });
        activity.setContentView(screen);
        activity.getWindow().setBackgroundDrawable(null);
        return root;
    }

    /** Fills the whole screen, system bars included, until the next screen is built. */
    public void setBackdrop(android.graphics.drawable.Drawable drawable) {
        backdrop = true;
        screen.setBackground(drawable);
        navigation.setBackground(null);
        activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
        activity.getWindow().setNavigationBarColor(Color.TRANSPARENT);
    }

    public LinearLayout root() {
        return root;
    }

    public FrameLayout frame() {
        return screen;
    }

    public int navInset() {
        return navInset;
    }

    public int token() {
        return screenToken;
    }

    public void setCurrent(Screen screen) {
        currentScreen = screen;
    }

    private String scrollKey(Screen s) {
        if (s == null) return null;
        return System.identityHashCode(s) + (s instanceof LibraryScreen ? "|" + ((LibraryScreen) s).category() : "");
    }

    private static AbsListView mainList(View v) {
        if (v instanceof AbsListView) return (AbsListView) v;
        if (!(v instanceof ViewGroup)) return null;
        AbsListView best = null;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            AbsListView l = mainList(g.getChildAt(i));
            if (l != null && (best == null || l.getHeight() > best.getHeight())) best = l;
        }
        return best;
    }

    private void saveScroll() {
        AbsListView list = root == null || shownKey == null ? null : mainList(root);
        if (list == null || list.getChildCount() == 0) return;
        scrollPositions.put(shownKey, new int[]{list.getFirstVisiblePosition(), list.getChildAt(0).getTop() - list.getPaddingTop()});
    }

    private void restoreScroll(String key, int token) {
        int[] pos = key == null ? null : scrollPositions.get(key);
        if (pos == null || pos[0] == 0 && pos[1] >= 0) return;
        Runnable retry = new Runnable() {
            int tries;

            public void run() {
                if (token != screenToken || applyScroll(pos)) return;
                if (++tries < 40) host.handler.postDelayed(this, 75);
            }
        };
        // Scroll before the rebuilt screen's first frame, so it never flashes at the top.
        android.view.ViewTreeObserver observer = activity.getWindow().getDecorView().getViewTreeObserver();
        observer.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                android.view.ViewTreeObserver o = activity.getWindow().getDecorView().getViewTreeObserver();
                if (o.isAlive()) o.removeOnPreDrawListener(this);
                if (token != screenToken) return true;
                AbsListView list = mainList(root);
                boolean moved = list != null && list.getFirstVisiblePosition() == 0 && applyScroll(pos);
                if (!moved) host.handler.post(retry);
                return !moved;
            }
        });
    }

    private boolean applyScroll(int[] pos) {
        AbsListView list = mainList(root);
        if (list != null && list.getFirstVisiblePosition() > 0) return true;
        if (list == null || list.getAdapter() == null || list.getAdapter().getCount() <= pos[0]) return false;
        if (list instanceof ListView) ((ListView) list).setSelectionFromTop(pos[0], pos[1]);
        else list.setSelection(pos[0]);
        return true;
    }

    public void navigate(Screen next) {
        if (currentScreen != null) backStack.push(currentScreen);
        next.show();
    }

    public void clearBackStack() {
        backStack.clear();
    }

    public void back() {
        if (host.drawers.isOpen()) {
            host.drawers.back();
            return;
        }
        if (currentScreen instanceof com.example.akplayer.screens.AppsScreen
                && ((com.example.akplayer.screens.AppsScreen) currentScreen).closeSearch()) return;
        if (currentScreen instanceof SearchScreen || currentScreen instanceof SearchResultsScreen) {
            while (!backStack.isEmpty() && (backStack.peek() instanceof SearchScreen || backStack.peek() instanceof SearchResultsScreen))
                backStack.pop();
            if (backStack.isEmpty()) showLibrary();
            else backStack.pop().show();
            return;
        }
        if (!backStack.isEmpty()) {
            full = false;
            externalScreen = false;
            external.release();
            backStack.pop().show();
            return;
        }
        if (full || externalScreen || ampScreen || eqScreen || !homeScreen) showLibrary();
        else if (!HomeLauncher.isDefault(activity)) activity.moveTaskToBack(true);
    }

    public void showLibrary() {
        library.show();
    }

    // Rebuilds the visible screen in place (e.g. after a rotation) so each gets its orientation layout.
    public void onAppsViewChanged() {
        if (currentScreen instanceof com.example.akplayer.screens.AppsScreen)
            ((com.example.akplayer.screens.AppsScreen) currentScreen).onViewChanged();
    }

    public void relayout() {
        if (host.drawers.isOpen()) host.drawers.close();
        if (currentScreen != null) currentScreen.show();
        else showLibrary();
    }

    public void showCategory(String category) {
        library.setCategory(category);
        library.show();
    }

    // The Home button opens Home afresh: at the top with every section back at its start.
    public void goHome() {
        AbsListView list = homeScreen && !full && currentScreen == library && library.category().equals("HOME") ? mainList(root) : null;
        if (list != null) {
            // Already on Home: glide smoothly back to the top and slide each section to its start.
            host.shelves.resetScroll();
            scrollPositions.remove(scrollKey(currentScreen));
            slideSectionsToStart(list);
            if (list instanceof ListView) ((ListView) list).smoothScrollToPositionFromTop(0, 0, 260);
            else list.smoothScrollToPosition(0);
            AbsListView settled = list;
            host.handler.postDelayed(() -> slideSectionsToStart(settled), 300);
            return;
        }
        freshHome = true;
        showCategory("HOME");
        freshHome = false;
    }

    private void slideSectionsToStart(AbsListView list) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child instanceof android.widget.HorizontalScrollView) ((android.widget.HorizontalScrollView) child).smoothScrollTo(0, 0);
        }
    }

    public void showPlayer() {
        player.show();
    }

    public void openPlayer() {
        navigate(player);
    }

    public void showExternal() {
        external.show();
    }

    public void showEqualizer() {
        equalizer.show();
    }

    public void showAmp() {
        amp.show();
    }

    public void openApps() {
        navigate(new com.example.akplayer.screens.AppsScreen(host));
    }

    public void openMoods() {
        navigate(new MoodsScreen(host));
    }

    public void openBrowse(String browseId, String params, String title) {
        navigate(new BrowseScreen(host, browseId, params, title));
    }

    public void openPlaylist(String id) {
        navigate(new PlaylistScreen(host, id));
    }

    public void showPlaylist(String id) {
        new PlaylistScreen(host, id).show();
    }

    public void openGroup(String name, ArrayList<Song> songs) {
        navigate(new GroupScreen(host, name, songs));
    }

    public void openSearch(String initial, boolean local) {
        navigate(new SearchScreen(host, initial, local));
    }

    public void openDownloadSearch() {
        navigate(new SearchScreen(host, "", true, true));
    }

    public void openOnlineSearch(String initial) {
        host.drawers.close(() -> openSearch(initial, false));
    }

    public void openResults(String query, int filter) {
        navigate(new SearchResultsScreen(host, query, filter));
    }

    public void showResults(String query, int filter) {
        new SearchResultsScreen(host, query, filter).show();
    }

    public boolean isCurrent(Song s) {
        Song c = pb.currentSong();
        return c != null && s != null && c.key().equals(s.key());
    }

    public void tapSong(List<Song> list, int index) {
        if (index < 0 || index >= list.size()) return;
        Song selected = list.get(index);
        if (isCurrent(selected)) {
            openPlayer();
            return;
        }
        if (!selected.online()) {
            playList(list, index);
            return;
        }
        if (!pb.isDownloaded(selected) && !com.example.akplayer.online.ExtensionManager.canPlayDirectly(selected.videoId)) {
            if (pb.isDownloading(selected)) host.toast("Downloading " + selected.title);
            else host.songOptions.showDownloadQualities(selected);
            return;
        }
        if (!pb.isDownloaded(selected) && !com.example.akplayer.online.ExtensionManager.playbackQualities(selected.videoId).isEmpty()) {
            host.songOptions.showPlaybackQualities(selected, quality -> {
                pb.setStreamQuality(selected.videoId, quality);
                playList(list, index);
            });
            return;
        }
        playList(list, index);
    }

    public void playList(List<Song> list, int index) {
        boolean busy = pb.isBusy();
        pb.playList(new ArrayList<>(list), index);
        if (!busy) openPlayer();
    }

    public boolean isPlayerShown() {
        return full;
    }

    public void setPlayerShown(boolean shown) {
        full = shown;
    }

    public boolean isHomeShown() {
        return homeScreen;
    }

    public void setHomeShown(boolean shown) {
        homeScreen = shown;
    }

    public boolean isExternalShown() {
        return externalScreen;
    }

    public void setExternalShown(boolean shown) {
        externalScreen = shown;
    }

    public boolean isEqualizerShown() {
        return eqScreen;
    }

    public void setEqualizerShown(boolean shown) {
        eqScreen = shown;
    }

    public void setAmpShown(boolean shown) {
        ampScreen = shown;
    }

    public void releaseExternal() {
        external.release();
    }

    public void onPlaybackChanged() {
        if (activity.isDestroyed()) return;
        host.hero.update();
        com.example.akplayer.ui.Rows.nowPlaying(pb.currentSong(), pb::isPlaying);
        if (homeScreen && !full) library.onDownloadsChanged();
        Song s = pb.currentSong();
        player.reportError();
        if (full) {
            if (s == null) {
                if (player.dimVisible()) return;
                showLibrary();
                return;
            }
            if (!s.key().equals(player.shownKey())) {
                if (player.dimVisible()) {
                    player.updateLyrics();
                    return;
                }
                if (!host.drawers.isOpen()) showPlayer();
                return;
            }
            player.refreshControls();
        } else if (host.mini.showsLocal() && s != null) {
            host.mini.update(s);
        } else if (homeScreen && !host.mini.hasBar() && s != null && !host.drawers.isOpen())
            showLibrary();
    }

    public void onResume() {
        equalizer.refreshFromService();
        if (eqScreen) showEqualizer();
        else if (externalScreen) showExternal();
        else if (full && pb.currentSong() != null) {
            if (!player.dimVisible() && !pb.currentSong().key().equals(player.shownKey())) showPlayer();
            else onPlaybackChanged();
        } else if (homeScreen && resumedOnce && !library.category().equals("ONLINE")) showLibrary();
        resumedOnce = true;
    }

    public void drawerClosed(Runnable after) {
        if (after != null) after.run();
        else if (full && pb.currentSong() != null && !pb.currentSong().key().equals(player.shownKey()))
            showPlayer();
        else if (library.isHomeStale() && homeScreen && !full) showLibrary();
        library.setHomeStale(false);
    }

    public void onLocalLibraryLoaded() {
        if (homeScreen && !library.category().equals("HOME")) library.refreshHome();
    }

    public void startTicking() {
        host.handler.post(tick);
    }

    public void stopTicking() {
        host.handler.removeCallbacks(tick);
    }
}
