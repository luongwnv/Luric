package com.example.akplayer.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.widget.Toast;

import com.example.akplayer.online.Page;
import com.example.akplayer.online.PageCache;
import com.example.akplayer.online.ExtensionManager;
import com.example.akplayer.online.YouTube;
import com.example.akplayer.online.Section;
import com.example.akplayer.playback.ImageLoader;
import com.example.akplayer.playback.LocalLibrary;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.screens.HeroDownload;
import com.example.akplayer.screens.MiniPlayer;
import com.example.akplayer.ui.RefreshSpinner;
import com.example.akplayer.ui.Shelves;
import com.example.akplayer.ui.Skeletons;
import com.example.akplayer.ui.Ui;
import com.example.akplayer.ui.drawer.Drawers;
import com.example.akplayer.ui.drawer.ExtensionsPage;
import com.example.akplayer.ui.drawer.MenuDrawer;
import com.example.akplayer.ui.drawer.PlaylistDialogs;
import com.example.akplayer.ui.drawer.QueueDrawer;
import com.example.akplayer.ui.drawer.SettingsDrawer;
import com.example.akplayer.ui.drawer.SleepTimer;
import com.example.akplayer.ui.drawer.SongOptions;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class ScreenHost {
    public final Activity activity;
    public final SharedPreferences prefs;
    public final Handler handler = new Handler();
    public final ExecutorService net = Executors.newFixedThreadPool(2);
    public final ExecutorService search = Executors.newCachedThreadPool();
    public final Playback pb;
    public final ImageLoader images;
    public final Ui ui;
    public final Navigator nav;
    public final LocalLibrary library;
    public final RefreshSpinner spinner = new RefreshSpinner();
    public final Skeletons skeletons;
    public final Drawers drawers;
    public final HeroDownload hero;
    public final MiniPlayer mini;
    public final MenuDrawer menu;
    public final QueueDrawer queue;
    public final SongOptions songOptions;
    public final SleepTimer sleepTimer;
    public final SettingsDrawer settings;
    public final ExtensionsPage extensions;
    public final PlaylistDialogs playlists;
    public final Shelves shelves;
    public final LinkedHashMap<String, List<Section>> searchCache = new LinkedHashMap<String, List<Section>>(16, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<Section>> e) {
            return size() > 12;
        }
    };

    public static final String CHART_COUNTRY = "chart_country", CHART_COUNTRIES = "chart_countries";

    public ScreenHost(Activity activity) {
        this.activity = activity;
        // Named outright: getPreferences() would pick another file when opened through the home entry.
        prefs = activity.getSharedPreferences("MainActivity", 0);
        PageCache.init(activity);
        ExtensionManager.init(activity);
        YouTube.setChartCountry(prefs.getString(CHART_COUNTRY, null));
        pb = Playback.get(activity);
        images = ImageLoader.get(activity);
        ui = new Ui(activity);
        nav = new Navigator(this);
        library = new LocalLibrary(activity, prefs, pb, handler, nav::onLocalLibraryLoaded);
        skeletons = new Skeletons(ui);
        drawers = new Drawers(this);
        hero = new HeroDownload(this);
        mini = new MiniPlayer(this);
        menu = new MenuDrawer(this);
        queue = new QueueDrawer(this);
        songOptions = new SongOptions(this);
        sleepTimer = new SleepTimer(this);
        settings = new SettingsDrawer(this);
        extensions = new ExtensionsPage(this);
        playlists = new PlaylistDialogs(this);
        shelves = new Shelves(ui, images, songOptions::show);
        nav.createScreens();
    }

    public void toast(String s) {
        com.example.akplayer.ui.Toasts.show(activity, s, Toast.LENGTH_SHORT);
    }

    // Android 13+ hides download and equalizer notifications until the user allows them.
    public void askNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        String permission = android.Manifest.permission.POST_NOTIFICATIONS;
        if (activity.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            activity.requestPermissions(new String[]{permission}, NOTIFICATION_REQUEST);
    }

    public static final int NOTIFICATION_REQUEST = 8;

    public void cachedPage(String key, Callable<Page> load, Consumer<Page> render, Runnable loading, Consumer<Exception> failed) {
        cached(PageCache.page(key), PageCache.isFresh(key), load, v -> PageCache.putPage(key, v), render, loading, failed);
    }

    public void cachedSections(String key, Callable<List<Section>> load, Consumer<List<Section>> render, Runnable loading, Consumer<Exception> failed) {
        cached(PageCache.sections(key), PageCache.isFresh(key), load, v -> PageCache.putSections(key, v), render, loading, failed);
    }

    private <T> void cached(T hit, boolean fresh, Callable<T> load, java.util.function.Predicate<T> save, Consumer<T> render, Runnable loading, Consumer<Exception> failed) {
        if (hit != null) render.accept(hit);
        else loading.run();
        if (hit != null && fresh) return;
        async(() -> {
            T value = load.call();
            return save.test(value) || hit == null ? value : null;
        }, value -> {
            if (value != null) render.accept(value);
        }, e -> {
            if (hit == null) failed.accept(e);
        });
    }

    public <T> void async(Callable<T> load, Consumer<T> done, Consumer<Exception> failed) {
        async(net, load, done, failed);
    }

    public <T> void async(java.util.concurrent.Executor on, Callable<T> load, Consumer<T> done, Consumer<Exception> failed) {
        int token = nav.token();
        on.execute(() -> {
            try {
                T value = load.call();
                handler.post(() -> {
                    if (token == nav.token() && !activity.isDestroyed()) done.accept(value);
                });
            } catch (Exception e) {
                android.util.Log.w("CrimsonOnline", "Request failed", e);
                handler.post(() -> {
                    if (token == nav.token() && !activity.isDestroyed()) failed.accept(e);
                });
            }
        });
    }
}
