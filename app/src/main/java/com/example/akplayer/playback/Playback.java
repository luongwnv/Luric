package com.example.akplayer.playback;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheWriter;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import com.example.akplayer.MainActivity;
import com.example.akplayer.PlayerWidget;
import com.example.akplayer.R;
import com.example.akplayer.online.ChunkedDataSource;
import com.example.akplayer.online.Http;
import com.example.akplayer.online.OnlineItem;
import com.example.akplayer.online.StreamResolver;
import com.example.akplayer.online.YouTube;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The one player of the app, outliving the activity: local files on MediaPlayer
 * (what the FiiO firmware decodes best), YouTube Music on ExoPlayer through a
 * resolve-on-open, chunked, cached data source, with the next song resolved and
 * its first megabyte cached while the current one plays.
 */
public final class Playback {
    public interface Listener {
        void onPlaybackChanged();
    }

    static final String SCHEME = "crimson";
    private static final long PRECACHE_BYTES = 1024 * 1024;
    private static Playback instance;

    public final ArrayList<Song> queue = new ArrayList<>();
    public int current = -1;
    public boolean shuffle, repeat, radio;
    public String error;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newFixedThreadPool(2, r -> new Thread(r, "crimson-playback"));
    private final Random random = new Random();
    private final SharedPreferences prefs;
    public final OnlineStore store;

    private MediaPlayer local;
    private boolean localReady;
    private ExoPlayer exo;
    private SimpleCache cache;
    private CacheDataSource.Factory cachedFactory, playerFactory, downloadFactory;
    private SimpleCache downloads;
    private final ExecutorService downloader = Executors.newSingleThreadExecutor(r -> new Thread(r, "crimson-download"));
    private final java.util.LinkedHashMap<String, Song> pendingDownloads = new java.util.LinkedHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Integer> downloadPercent = new java.util.concurrent.ConcurrentHashMap<>();
    private long lastDownloadNotice;
    private int shuffleNext = -1;
    private int retries, decoderFailures;
    private ExoPlayer spareExo;
    private final ArrayList<Fader> fading = new ArrayList<>();
    private float fadeGain = 1f;
    private long fadeInMs, fadeInStart;
    private boolean fadeInPending;
    private static final long MANUAL_FADE_MS = 700;
    private static final AudioAttributes ATTRS = new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build();
    private final Runnable watch = this::watchEnd;
    private final Runnable fadeInStep = this::fadeInStep;
    private final Player.Listener exoListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY) {
                retries = 0;
                error = null;
                if (fadeInPending) startFadeIn();
                else applyVolume();
                prefetchNext();
            }
            if (state == Player.STATE_ENDED && isOnline()) onEnded();
            changed();
        }

        @Override
        public void onIsPlayingChanged(boolean playing) {
            kickWatch();
            changed();
        }

        @Override
        public void onPlayerError(PlaybackException e) {
            onOnlineError(e);
        }
    };
    private long sleepAt;
    private boolean sleepAfterTrack;
    private final Runnable sleep = this::onSleep;

    public static synchronized Playback get(Context context) {
        if (instance == null) instance = new Playback(context.getApplicationContext());
        return instance;
    }

    private Playback(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE);
        store = new OnlineStore(context);
        StreamResolver.setMaxKbps(qualityKbps(quality()));
        StreamResolver.setAacOnly(prefs.getBoolean("aac_only", false));
        for (String id : prefs.getStringSet("aac_tracks", new java.util.HashSet<>()))
            StreamResolver.useAac(id);
        downloader.execute(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            for (Song s : store.downloads())
                if (!OfflineExtras.complete(context, s)) OfflineExtras.save(context, s);
        });
    }

    private String cacheKey(String videoId) {
        String saved = prefs.getString("dl_key_" + videoId, null);
        return saved != null ? saved : "yt:" + videoId + (StreamResolver.needsAac(videoId) ? ":aac" : "");
    }

    /**
     * Spins up the PoToken WebView and player config only once streaming is actually wanted.
     */
    public void warmOnline() {
        StreamResolver.init(context);
    }

    // ---- settings ------------------------------------------------------------

    static final String[] QUALITIES = {"HIGH", "NORMAL", "LOW"};

    public String quality() {
        return prefs.getString("quality", "HIGH");
    }

    public void setQuality(String value) {
        prefs.edit().putString("quality", value).apply();
        StreamResolver.setMaxKbps(qualityKbps(value));
    }

    private static int qualityKbps(String q) {
        return "LOW".equals(q) ? 64 : "NORMAL".equals(q) ? 128 : 999;
    }

    public boolean normalize() {
        return prefs.getBoolean("normalize", true);
    }

    public void setNormalize(boolean on) {
        prefs.edit().putBoolean("normalize", on).apply();
        applyVolume();
    }

    public static final int[] CROSSFADES = {0, 3, 6, 9, 12};

    public int crossfadeSeconds() {
        return prefs.getInt("crossfade_s", 6);
    }

    public void setCrossfadeSeconds(int s) {
        prefs.edit().putInt("crossfade_s", s).apply();
    }

    public boolean skipSilence() {
        return prefs.getBoolean("skip_silence", false);
    }

    public void setSkipSilence(boolean on) {
        prefs.edit().putBoolean("skip_silence", on).apply();
        if (exo != null) exo.setSkipSilenceEnabled(on);
    }

    // ---- listeners -----------------------------------------------------------

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void changed() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(this::changed);
            return;
        }
        for (Listener l : listeners) l.onPlaybackChanged();
        try {
            PlayerWidget.refresh(context);
        } catch (RuntimeException e) {
            android.util.Log.w("CrimsonPlayback", "Widget update failed", e);
        }
    }

    // ---- queue ---------------------------------------------------------------

    public Song currentSong() {
        return current >= 0 && current < queue.size() ? queue.get(current) : null;
    }

    boolean isOnline() {
        Song s = currentSong();
        return s != null && s.online();
    }

    public void playList(List<Song> list, int index) {
        radio = false;
        queue.clear();
        queue.addAll(list);
        play(index);
    }

    public void playNext(Song s) {
        if (current < 0) {
            playList(java.util.Collections.singletonList(s), 0);
            return;
        }
        queue.add(current + 1, s);
        shuffleNext = -1;
        changed();
    }

    public void enqueue(Song s) {
        queue.add(s);
        if (current < 0) play(queue.size() - 1);
        else changed();
    }

    /**
     * SimpMusic's song radio: play the seed now and fill the queue with YouTube Music's up next.
     */
    public void startRadio(Song seed) {
        Song playing = currentSong();
        boolean already = playing != null && seed.online() && seed.videoId.equals(playing.videoId);
        if (!already) playList(java.util.Collections.singletonList(seed), 0);
        radio = true;
        final String seedId = seed.online() ? seed.videoId : null;
        worker.execute(() -> {
            List<OnlineItem> items;
            try {
                items = seedId != null ? YouTube.radio(seedId, null) : radioForLocal(seed);
            } catch (Exception e) {
                error = "Could not load radio";
                changed();
                return;
            }
            main.post(() -> {
                Song now = currentSong();
                if (now == null) return;
                ArrayList<Song> rest = new ArrayList<>();
                for (OnlineItem item : items)
                    if (item.videoId != null && (now.videoId == null || !item.videoId.equals(now.videoId)))
                        rest.add(Song.from(item));
                while (queue.size() > current + 1) queue.remove(queue.size() - 1);
                queue.addAll(rest);
                shuffleNext = -1;
                prefetchNext();
                changed();
            });
        });
    }

    private List<OnlineItem> radioForLocal(Song seed) throws Exception {
        List<com.example.akplayer.online.Section> found = YouTube.search(seed.title + " " + seed.artist, YouTube.FILTER_SONGS);
        for (com.example.akplayer.online.Section s : found)
            for (OnlineItem item : s.items)
                if (item.videoId != null) return YouTube.radio(item.videoId, null);
        return new ArrayList<>();
    }

    int upcomingIndex() {
        if (queue.isEmpty()) return -1;
        if (shuffle) {
            if (shuffleNext < 0 || shuffleNext >= queue.size())
                shuffleNext = queue.size() == 1 ? 0 : (current + 1 + random.nextInt(queue.size() - 1)) % queue.size();
            return shuffleNext;
        }
        return current + 1 < queue.size() ? current + 1 : (repeat ? 0 : -1);
    }

    public void next() {
        int index = upcomingIndex();
        if (index < 0) index = (current + 1) % Math.max(1, queue.size());
        play(index);
    }

    public void previous() {
        if (position() > 4000) {
            seekTo(0);
            return;
        }
        play(current - 1);
    }

    // ---- playing ---------------------------------------------------------------

    public void play(int index) {
        play(index, Math.min(MANUAL_FADE_MS, crossfadeSeconds() * 1000L));
    }

    private void play(int index, long fadeMs) {
        if (queue.isEmpty()) return;
        boolean fade = fadeMs > 0 && isPlaying();
        if (fade) fadeOutCurrent(fadeMs);
        fadeInMs = fade ? fadeMs : 0;
        fadeInPending = fade;
        main.removeCallbacks(fadeInStep);
        fadeGain = fade ? 0f : 1f;
        current = (index + queue.size()) % queue.size();
        shuffleNext = -1;
        retries = 0;
        error = null;
        Song s = queue.get(current);
        if (s.online()) playOnline(s);
        else playLocal(s);
        startService();
        kickWatch();
        changed();
    }

    private final class Fader implements Runnable {
        final ExoPlayer exoPlayer;
        final MediaPlayer mediaPlayer;
        final float from;
        final long length, start = SystemClock.uptimeMillis();

        Fader(ExoPlayer x, MediaPlayer m, float from, long length) {
            exoPlayer = x;
            mediaPlayer = m;
            this.from = from;
            this.length = Math.max(1, length);
            main.post(this);
        }

        @Override
        public void run() {
            float t = Math.min(1f, (SystemClock.uptimeMillis() - start) / (float) length);
            float g = from * (float) Math.cos(t * Math.PI / 2);
            try {
                if (exoPlayer != null) exoPlayer.setVolume(g);
                else mediaPlayer.setVolume(g, g);
            } catch (IllegalStateException e) {
                t = 1f;
            }
            if (t >= 1f) finish();
            else main.postDelayed(this, 30);
        }

        void finish() {
            main.removeCallbacks(this);
            fading.remove(this);
            if (exoPlayer != null) {
                exoPlayer.stop();
                exoPlayer.clearMediaItems();
                exoPlayer.setVolume(1f);
                if (spareExo == null && exo != exoPlayer) spareExo = exoPlayer;
                else if (exo != exoPlayer) exoPlayer.release();
            } else {
                try {
                    mediaPlayer.release();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void fadeOutCurrent(long ms) {
        if (isOnline() && exo != null) {
            ExoPlayer old = exo;
            exo = null;
            old.removeListener(exoListener);
            old.setAudioAttributes(ATTRS, false);
            fading.add(new Fader(old, null, old.getVolume(), ms));
        } else if (local != null && localReady) {
            MediaPlayer old = local;
            local = null;
            localReady = false;
            old.setOnCompletionListener(null);
            old.setOnSeekCompleteListener(null);
            old.setOnErrorListener((p, what, extra) -> true);
            fading.add(new Fader(null, old, fadeGain, ms));
        }
    }

    private void stopFades() {
        for (Fader f : new ArrayList<>(fading)) f.finish();
        if (fadeGain < 1f) {
            main.removeCallbacks(fadeInStep);
            fadeInPending = false;
            fadeGain = 1f;
            applyVolume();
        }
    }

    private void startFadeIn() {
        fadeInPending = false;
        if (fadeInMs <= 0) {
            fadeGain = 1f;
            applyVolume();
            return;
        }
        fadeInStart = SystemClock.uptimeMillis();
        main.removeCallbacks(fadeInStep);
        fadeInStep();
    }

    private void fadeInStep() {
        float t = Math.min(1f, (SystemClock.uptimeMillis() - fadeInStart) / (float) Math.max(1, fadeInMs));
        fadeGain = (float) Math.sin(t * Math.PI / 2);
        applyVolume();
        if (t < 1f) main.postDelayed(fadeInStep, 30);
    }

    private void kickWatch() {
        main.removeCallbacks(watch);
        if (current >= 0) main.post(watch);
    }

    private void watchEnd() {
        main.removeCallbacks(watch);
        if (current < 0) return;
        boolean playing = isPlaying();
        long cf = crossfadeSeconds() * 1000L;
        if (playing && cf > 0 && isReady() && !sleepAfterTrack && !sleepExpired() && !(repeat && queue.size() == 1)) {
            long d = duration(), left = d - position();
            if (d > cf * 2 + 5000 && left <= cf) {
                int next = upcomingIndex();
                if (next >= 0 && next != current && !gapless(currentSong(), queue.get(next))) {
                    play(next, Math.max(1000, left));
                    return;
                }
            }
        }
        main.postDelayed(watch, playing ? 200 : 1000);
    }

    private boolean gapless(Song a, Song b) {
        return !shuffle && a != null && b != null && !a.online() && !b.online() && a.album != null && !a.album.isEmpty() && a.album.equals(b.album) && a.albumId == b.albumId;
    }

    private void playLocal(Song s) {
        if (exo != null) exo.stop();
        try {
            if (local == null) {
                local = new MediaPlayer();
                local.setOnSeekCompleteListener(p -> changed());
                local.setOnErrorListener((p, what, extra) -> {
                    localReady = false;
                    error = "Could not play this file";
                    changed();
                    return true;
                });
                local.setOnCompletionListener(p -> onEnded());
            }
            localReady = false;
            local.reset();
            local.setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build());
            local.setDataSource(context, s.uri);
            local.setOnPreparedListener(p -> {
                localReady = true;
                if (fadeInPending) startFadeIn();
                else applyVolume();
                if (!sleepExpired()) p.start();
                changed();
                prefetchNext();
            });
            local.prepareAsync();
        } catch (Exception e) {
            android.util.Log.e("CrimsonPlayback", "Local playback failed", e);
            error = "Could not play this file";
        }
    }

    private void playOnline(Song s) {
        if (local != null) {
            try {
                local.reset();
            } catch (IllegalStateException ignored) {
            }
            localReady = false;
        }
        ExoPlayer player = exo();
        player.setMediaSource(source(s));
        applyVolume();
        player.prepare();
        player.setPlayWhenReady(true);
        store.played(s);
    }

    private androidx.media3.exoplayer.source.MediaSource source(Song s) {
        ensureCache();
        return new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(isDownloaded(s) ? playerFactory : cachedFactory).createMediaSource(mediaItem(s));
    }

    private MediaItem mediaItem(Song s) {
        return new MediaItem.Builder()
                .setUri(Uri.parse(SCHEME + "://yt/" + s.videoId))
                .setCustomCacheKey(cacheKey(s.videoId))
                .setMediaId(s.videoId)
                .build();
    }

    private void onEnded() {
        if (sleepAfterTrack) {
            sleepAfterTrack = false;
            pause();
            return;
        }
        if (repeat && queue.size() == 1) {
            play(current);
            return;
        }
        int next = upcomingIndex();
        if (next >= 0) play(next);
        else if (radio && isOnline()) startRadio(currentSong());
        else {
            seekTo(0);
            pause();
        }
    }

    public void toggle() {
        if (isPlaying()) pause();
        else resume();
    }

    void pause() {
        stopFades();
        if (isOnline()) {
            if (exo != null) exo.pause();
        } else if (local != null && localReady) {
            try {
                local.pause();
            } catch (IllegalStateException ignored) {
            }
        }
        changed();
    }

    void resume() {
        if (current < 0 && !queue.isEmpty()) {
            play(0);
            return;
        }
        if (isOnline()) {
            if (exo != null) {
                if (exo.getPlaybackState() == Player.STATE_IDLE) exo.prepare();
                exo.play();
            }
        } else if (local != null && localReady) {
            try {
                local.start();
            } catch (IllegalStateException ignored) {
            }
        } else if (currentSong() != null) play(current);
        startService();
        kickWatch();
        changed();
    }

    public void seekTo(long ms) {
        if (isOnline()) {
            if (exo != null) exo.seekTo(ms);
        } else if (local != null && localReady) {
            try {
                local.seekTo((int) ms);
            } catch (IllegalStateException ignored) {
            }
        }
        changed();
    }

    public boolean isPlaying() {
        if (isOnline())
            return exo != null && exo.getPlayWhenReady() && exo.getPlaybackState() != Player.STATE_ENDED && exo.getPlaybackState() != Player.STATE_IDLE;
        try {
            return local != null && localReady && local.isPlaying();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    boolean isLoading() {
        if (isOnline()) return exo != null && exo.getPlaybackState() == Player.STATE_BUFFERING;
        return currentSong() != null && !localReady && error == null;
    }

    boolean isReady() {
        return isOnline() ? exo != null && exo.getPlaybackState() == Player.STATE_READY : localReady;
    }

    public long position() {
        if (isOnline()) return exo == null ? 0 : Math.max(0, exo.getCurrentPosition());
        try {
            return local != null && localReady ? local.getCurrentPosition() : 0;
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    public long duration() {
        Song s = currentSong();
        if (isOnline()) {
            long d = exo == null ? C.TIME_UNSET : exo.getDuration();
            return d == C.TIME_UNSET || d <= 0 ? (s == null ? 0 : s.duration) : d;
        }
        try {
            return local != null && localReady ? local.getDuration() : (s == null ? 0 : s.duration);
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    public long buffered() {
        return isOnline() && exo != null ? exo.getBufferedPosition() : duration();
    }

    public String sourceLabel() {
        Song s = currentSong();
        if (s == null) return "";
        if (!s.online()) return "LOCAL AUDIO";
        if (isDownloaded(s)) return "DOWNLOADED";
        if (error != null) return "STREAMING  -  ERROR";
        StreamResolver.Stream stream = StreamResolver.cached(s.videoId);
        if (isLoading() && !isReady()) return "STREAMING  -  LOADING";
        if (stream == null) return isReady() ? "STREAMING  -  CACHED" : "STREAMING  -  LOADING";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)K").matcher(stream.getLabel());
        int kbps = m.find() ? Integer.parseInt(m.group(1)) : 0;
        String tier = kbps >= 120 ? "HIGH" : kbps >= 80 ? "NORMAL" : kbps > 0 ? "LOW" : "HIGH";
        return "STREAMING  -  " + tier + (kbps > 0 ? " " + kbps + "K" : "");
    }

    // ---- ExoPlayer ------------------------------------------------------------

    private ExoPlayer exo() {
        if (exo != null) return exo;
        warmOnline();
        ensureCache();
        if (spareExo != null) {
            exo = spareExo;
            spareExo = null;
        } else exo = buildExo();
        exo.setAudioAttributes(ATTRS, true);
        exo.setSkipSilenceEnabled(skipSilence());
        exo.addListener(exoListener);
        return exo;
    }

    private synchronized void ensureCache() {
        if (cache != null) return;
        StandaloneDatabaseProvider db = new StandaloneDatabaseProvider(context);
        cache = new SimpleCache(new File(context.getCacheDir(), "media"), new LeastRecentlyUsedCacheEvictor(cacheLimitBytes()), db);
        downloads = new SimpleCache(new File(context.getFilesDir(), "downloads"), new NoOpCacheEvictor(), db);
        OkHttpDataSource.Factory http = new OkHttpDataSource.Factory(Http.getClient());
        ResolvingDataSource.Factory resolving = new ResolvingDataSource.Factory(http, spec -> {
            if (!SCHEME.equals(spec.uri.getScheme())) return spec;
            String id = spec.uri.getLastPathSegment();
            StreamResolver.Stream stream = StreamResolver.resolve(id);
            return spec.buildUpon().setUri(Uri.parse(stream.url)).setHttpRequestHeaders(stream.headers).build();
        });
        DataSource.Factory pieces = () -> new ChunkedDataSource(resolving.createDataSource(), ChunkedDataSource.CHUNK_BYTES, spec -> true);
        cachedFactory = new CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(pieces)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        playerFactory = new CacheDataSource.Factory()
                .setCache(downloads)
                .setUpstreamDataSourceFactory(cachedFactory)
                .setCacheWriteDataSinkFactory(null)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        downloadFactory = new CacheDataSource.Factory().setCache(downloads).setUpstreamDataSourceFactory(pieces);
    }

    private ExoPlayer buildExo() {
        DefaultLoadControl load = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(30_000, 5 * 60_000, 500, 2_000)
                .setTargetBufferBytes(24 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(true)
                .setBackBuffer(30_000, true)
                .build();
        return new ExoPlayer.Builder(context)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(cachedFactory))
                .setLoadControl(load)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
    }

    // ---- downloads ---------------------------------------------------------------

    public boolean isDownloaded(Song s) {
        return s != null && s.online() && prefs.contains("dl_key_" + s.videoId);
    }

    public Integer downloadProgress(Song s) {
        return s == null || !s.online() ? null : downloadPercent.get(s.videoId);
    }

    public boolean isDownloading(Song s) {
        synchronized (pendingDownloads) {
            return s != null && s.online() && pendingDownloads.containsKey(s.videoId);
        }
    }

    public List<Song> pendingDownloads() {
        synchronized (pendingDownloads) {
            return new ArrayList<>(pendingDownloads.values());
        }
    }

    public void download(List<Song> songs) {
        int added = 0;
        for (Song s : songs) {
            if (!s.online() || isDownloaded(s)) continue;
            synchronized (pendingDownloads) {
                if (pendingDownloads.containsKey(s.videoId)) continue;
                pendingDownloads.put(s.videoId, s);
            }
            added++;
            warmOnline();
            downloader.execute(() -> runDownload(s));
        }
        if (added > 0) {
            batchTotal += added;
            downloadNotice(null, 0, true);
            changed();
        }
    }

    private int batchTotal, batchDone, batchFailed;
    private long lastNotify;
    private static final int DOWNLOAD_NOTIFICATION = 31;

    private void downloadNotice(Song s, int pct, boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastNotify < 500) return;
        lastNotify = now;
        android.app.NotificationManager nm = context.getSystemService(android.app.NotificationManager.class);
        if (android.os.Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("downloads") == null) {
            android.app.NotificationChannel ch = new android.app.NotificationChannel("downloads", "Downloads", android.app.NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        android.app.Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26 ? new android.app.Notification.Builder(context, "downloads") : new android.app.Notification.Builder(context);
        android.content.Intent open = new android.content.Intent(context, MainActivity.class).setAction(MainActivity.SHOW_DOWNLOADS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        b.setContentIntent(android.app.PendingIntent.getActivity(context, 7, open, android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT))
                .setShowWhen(false).setOnlyAlertOnce(true).setColor(0xffc8bda7);
        int left;
        synchronized (pendingDownloads) {
            left = pendingDownloads.size();
        }
        if (left > 0) {
            int index = Math.min(batchTotal, batchDone + batchFailed + 1);
            int overall = batchTotal == 0 ? 0 : (int) (((batchDone + batchFailed) * 100L + pct) / batchTotal);
            b.setSmallIcon(R.drawable.stat_downloading)
                    .setContentTitle("Downloading " + index + " of " + batchTotal)
                    .setContentText(s == null ? "Waiting" : s.title + "  -  " + pct + "%")
                    .setProgress(100, overall, s == null)
                    .setOngoing(true);
        } else {
            batchTotal = 0;
            batchDone = 0;
            batchFailed = 0;
            nm.cancel(DOWNLOAD_NOTIFICATION);
            return;
        }
        nm.notify(DOWNLOAD_NOTIFICATION, b.build());
    }

    private void runDownload(Song s) {
        boolean ok = false;
        android.util.Log.d("CrimsonPlayback", "Download start " + s.videoId);
        try {
            ensureCache();
            String key = "yt:" + s.videoId + (StreamResolver.needsAac(s.videoId) ? ":aac" : "");
            downloadPercent.put(s.videoId, 0);
            main.post(() -> downloadNotice(s, 0, true));
            changed();
            DataSpec spec = new DataSpec.Builder().setUri(Uri.parse(SCHEME + "://yt/" + s.videoId)).setKey(key).build();
            new CacheWriter(downloadFactory.createDataSourceForDownloading(), spec, null, (length, done, fresh) -> {
                if (length <= 0) return;
                int pct = (int) (done * 100 / length);
                Integer old = downloadPercent.put(s.videoId, pct);
                long now = SystemClock.uptimeMillis();
                if ((old == null || old != pct) && now - lastDownloadNotice > 700) {
                    lastDownloadNotice = now;
                    main.post(() -> downloadNotice(s, pct, false));
                    changed();
                }
            }).cache();
            prefs.edit().putString("dl_key_" + s.videoId, key).apply();
            store.addDownload(s);
            OfflineExtras.save(context, s);
            ok = true;
            android.util.Log.d("CrimsonPlayback", "Download done " + s.videoId);
        } catch (Exception e) {
            android.util.Log.w("CrimsonPlayback", "Download failed " + s.videoId, e);
        }
        synchronized (pendingDownloads) {
            pendingDownloads.remove(s.videoId);
        }
        downloadPercent.remove(s.videoId);
        final boolean done = ok;
        main.post(() -> {
            if (done) batchDone++;
            else batchFailed++;
            downloadNotice(null, 0, true);
            if (!done)
                android.widget.Toast.makeText(context, "Download failed: " + s.title, android.widget.Toast.LENGTH_SHORT).show();
        });
        changed();
    }

    public void removeDownload(Song s) {
        String key = prefs.getString("dl_key_" + s.videoId, null);
        prefs.edit().remove("dl_key_" + s.videoId).apply();
        store.removeDownload(s.videoId);
        OfflineExtras.delete(context, s.videoId);
        changed();
        if (key != null) worker.execute(() -> {
            ensureCache();
            downloads.removeResource(key);
        });
    }

    public long downloadedBytes() {
        ensureCache();
        return downloads.getCacheSpace();
    }

    long cacheLimitBytes() {
        return prefs.getLong("cache_mb", 1024) * 1024 * 1024;
    }

    public long cacheUsedBytes() {
        if (cache != null) return cache.getCacheSpace();
        long total = 0;
        File[] files = new File(context.getCacheDir(), "media").listFiles();
        if (files != null) for (File f : files) {
            File[] inner = f.isDirectory() ? f.listFiles() : new File[]{f};
            if (inner != null) for (File x : inner) total += x.length();
        }
        return total;
    }

    public void clearCache() {
        worker.execute(() -> {
            ensureCache();
            for (String key : new ArrayList<>(cache.getKeys())) {
                Song s = currentSong();
                if (s == null || !key.equals(cacheKey(s.videoId))) cache.removeResource(key);
            }
            changed();
        });
    }

    private void onOnlineError(PlaybackException e) {
        Song s = currentSong();
        Throwable cause = e.getCause();
        if (s != null && s.online() && !StreamResolver.needsAac(s.videoId) && e.errorCode >= PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && e.errorCode <= PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED) {
            // The FiiO M11s Opus decoder rejects some streams: retry the track in AAC, and switch for good if it keeps happening.
            StreamResolver.useAac(s.videoId);
            java.util.Set<String> saved = new java.util.HashSet<>(prefs.getStringSet("aac_tracks", new java.util.HashSet<>()));
            if (saved.size() < 500 && saved.add(s.videoId))
                prefs.edit().putStringSet("aac_tracks", saved).apply();
            if (++decoderFailures >= 3) {
                StreamResolver.setAacOnly(true);
                prefs.edit().putBoolean("aac_only", true).apply();
                StreamResolver.forgetAll();
            }
            long at = Math.max(0, exo.getCurrentPosition());
            exo.setMediaSource(source(s));
            exo.prepare();
            exo.seekTo(at);
            exo.play();
            return;
        }
        boolean refused = cause instanceof HttpDataSource.InvalidResponseCodeException
                && ((HttpDataSource.InvalidResponseCodeException) cause).responseCode / 100 == 4;
        if (s != null && s.online() && retries < 2 && (refused || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)) {
            retries++;
            if (refused) StreamResolver.invalidate(s.videoId);
            long at = exo.getCurrentPosition();
            exo.prepare();
            exo.seekTo(at);
            exo.play();
            return;
        }
        error = cause instanceof StreamResolver.UnplayableException ? "This song is unavailable" : "Could not play this song";
        changed();
        if (upcomingIndex() >= 0) main.postDelayed(() -> {
            if (error != null && currentSong() == s) next();
        }, 1500);
    }

    private void applyVolume() {
        Song s = currentSong();
        if (s != null && s.online()) {
            if (exo == null) return;
            Double db = StreamResolver.loudnessDb(s.videoId);
            float volume = 1f;
            if (normalize() && db != null && db > 0) volume = (float) Math.pow(10, -db / 20);
            exo.setVolume(volume * fadeGain);
        } else if (local != null) {
            try {
                local.setVolume(fadeGain, fadeGain);
            } catch (IllegalStateException ignored) {
            }
        }
    }

    /**
     * OpenTune's read-ahead: the next song's URL resolved and its start already on disk.
     */
    private void prefetchNext() {
        int index = upcomingIndex();
        if (index < 0 || index >= queue.size() || index == current) return;
        Song next = queue.get(index);
        if (!next.online() || isDownloaded(next)) return;
        exo();
        final String id = next.videoId;
        StreamResolver.prefetch(id);
        worker.execute(() -> {
            try {
                DataSpec spec = new DataSpec.Builder().setUri(Uri.parse(SCHEME + "://yt/" + id)).setKey(cacheKey(id)).setLength(PRECACHE_BYTES).build();
                new CacheWriter(cachedFactory.createDataSourceForDownloading(), spec, null, null).cache();
            } catch (Exception ignored) {
            }
        });
    }

    // ---- sleep timer ------------------------------------------------------------

    public void setSleepTimer(int minutes) {
        main.removeCallbacks(sleep);
        sleepAfterTrack = minutes < 0;
        sleepAt = minutes > 0 ? SystemClock.elapsedRealtime() + minutes * 60_000L : 0;
        if (minutes > 0) main.postDelayed(sleep, minutes * 60_000L);
        changed();
    }

    public String sleepLabel() {
        if (sleepAfterTrack) return "End of track";
        if (sleepAt == 0) return null;
        long left = Math.max(0, sleepAt - SystemClock.elapsedRealtime()) / 60_000 + 1;
        return left + " min";
    }

    private boolean sleepExpired() {
        return sleepAt != 0 && SystemClock.elapsedRealtime() >= sleepAt;
    }

    private void onSleep() {
        sleepAt = 0;
        pause();
    }

    // ---- service ---------------------------------------------------------------

    private void startService() {
        try {
            context.startService(new Intent(context, PlaybackService.class));
        } catch (RuntimeException e) {
            android.util.Log.w("CrimsonPlayback", "Could not start playback service", e);
        }
    }

    void release() {
        main.removeCallbacks(watch);
        stopFades();
        if (spareExo != null) {
            spareExo.release();
            spareExo = null;
        }
        if (local != null) {
            local.release();
            local = null;
            localReady = false;
        }
        if (exo != null) {
            exo.release();
            exo = null;
        }
        current = -1;
        changed();
    }
}
