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
import androidx.media3.datasource.DefaultDataSource;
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
import com.example.akplayer.online.ExtensionManager;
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
 * The one player of the app, outliving the activity: everything on ExoPlayer, whose
 * output the FiiO firmware matches to the track, with MediaPlayer for local files
 * ExoPlayer cannot read. YouTube Music goes through a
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
    // A session restored from last run: the song to resume and where in it, consumed by the first play.
    private long restoreSeekMs;
    private String restoreKey;
    public static final int REPEAT_OFF = 0, REPEAT_ALL = 1, REPEAT_ONE = 2;
    public boolean shuffle, radio;
    public int repeatMode;
    private final java.util.Set<Song> shufflePlayed = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    public String error;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newFixedThreadPool(2, r -> new Thread(r, "crimson-playback"));
    private final Random random = new Random();
    private final SharedPreferences prefs;
    public final OnlineStore store;

    private MediaPlayer local;
    private boolean localReady, viaMediaPlayer;
    private ExoPlayer exo;
    private SimpleCache cache;
    private CacheDataSource.Factory cachedFactory, playerFactory;
    private DataSource.Factory sourceFactory;
    private SimpleCache downloads;
    private final ExecutorService downloader = Executors.newSingleThreadExecutor(r -> new Thread(r, "crimson-download"));
    private final java.util.LinkedHashMap<String, Song> pendingDownloads = new java.util.LinkedHashMap<>();
    // Downloads kept in the queue because they hit extension verification; resumed once it completes.
    private final java.util.LinkedHashMap<String, String> awaiting = new java.util.LinkedHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Integer> downloadPercent = new java.util.concurrent.ConcurrentHashMap<>();
    private long lastDownloadNotice;
    private int shuffleNext = -1;
    private int retries, decoderFailures;
    private ExoPlayer spareExo;
    private final ArrayList<Fader> fading = new ArrayList<>();
    private float fadeGain = 1f;
    private long fadeInMs, fadeInStart;
    private boolean fadeInPending;
    private static final long SKIP_OUT_MS = 800, SKIP_IN_MS = 120, PAUSE_FADE_MS = 250, RESUME_FADE_MS = 200, PAUSED_KEEP_MS = 20_000;
    private long holdUntil, closingSince;
    private boolean pausing;
    private final Runnable finishPause = this::finishPause;
    private int audioSession;
    private final ArrayList<GainSink> closing = new ArrayList<>();
    private final Runnable releaseHold = this::releaseHold;
    private final java.util.Map<ExoPlayer, GainSink> gains = new java.util.WeakHashMap<>();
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
            if (state == Player.STATE_ENDED && onExo()) onEnded();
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
        ExtensionManager.init(context);
        prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE);
        shuffle = prefs.getBoolean("shuffle", false);
        repeatMode = prefs.getInt("repeat_mode", REPEAT_OFF);
        store = new OnlineStore(context);
        StreamResolver.setMaxKbps(qualityKbps(quality()));
        StreamResolver.setAacOnly(prefs.getBoolean("aac_only", false));
        for (String id : prefs.getStringSet("aac_tracks", new java.util.HashSet<>()))
            StreamResolver.useAac(id);
        restoreSession();
        long startedAt = System.currentTimeMillis();
        downloader.execute(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            sweepExtensionFiles(startedAt);
            for (Song s : store.downloads())
                if (s.online() && !OfflineExtras.complete(context, s)) OfflineExtras.save(context, s);
        });
    }

    /** Remembers the queue, the current song and where it is, so the next launch can resume it. */
    public void saveSession() {
        if (queue.isEmpty() || current < 0 || current >= queue.size()) {
            prefs.edit().remove("session_queue").remove("session_current").remove("session_pos").remove("session_radio").apply();
            return;
        }
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (Song s : queue) arr.put(s.toJson());
            prefs.edit()
                    .putString("session_queue", arr.toString())
                    .putInt("session_current", current)
                    .putLong("session_pos", position())
                    .putBoolean("session_radio", radio)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private void restoreSession() {
        String saved = prefs.getString("session_queue", null);
        if (saved == null) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(saved);
            ArrayList<Song> restored = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) restored.add(Song.fromJson(arr.getJSONObject(i)));
            int idx = prefs.getInt("session_current", -1);
            if (restored.isEmpty() || idx < 0 || idx >= restored.size()) return;
            queue.addAll(restored);
            current = idx;
            radio = prefs.getBoolean("session_radio", false);
            restoreSeekMs = Math.max(0, prefs.getLong("session_pos", 0));
            restoreKey = queue.get(current).key();
        } catch (Exception ignored) {
        }
    }

    private String cacheKey(String videoId) {
        String saved = prefs.getString("dl_key_" + videoId, null);
        String source = videoId.startsWith("ext:") ? "ext:" : "yt:";
        return saved != null ? saved : source + videoId + (StreamResolver.needsAac(videoId) ? ":aac" : "");
    }

    private String cacheKey(String videoId, String qualityId) {
        String saved = prefs.getString("dl_key_" + videoId, null);
        if (saved != null) return saved;
        String source = videoId.startsWith("ext:") ? "ext:" : "yt:";
        return source + videoId + (StreamResolver.needsAac(videoId) ? ":aac" : "")
                + (qualityId == null || qualityId.isEmpty() ? "" : ":quality:" + qualityId);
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

    public String streamQuality(String videoId) {
        return videoId == null ? null : prefs.getString("stream_quality_" + videoId, null);
    }

    public void setStreamQuality(String videoId, String qualityId) {
        if (videoId == null || videoId.isEmpty() || qualityId == null || qualityId.isEmpty()) return;
        prefs.edit().putString("stream_quality_" + videoId, qualityId).apply();
        StreamResolver.invalidate(videoId);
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

    boolean onExo() {
        Song s = currentSong();
        return s != null && (s.online() || !viaMediaPlayer);
    }

    public int cycleRepeat() {
        repeatMode = (repeatMode + 1) % 3;
        prefs.edit().putInt("repeat_mode", repeatMode).apply();
        shuffleNext = -1;
        prefetchNext();
        changed();
        return repeatMode;
    }

    public boolean toggleShuffle() {
        shuffle = !shuffle;
        prefs.edit().putBoolean("shuffle", shuffle).apply();
        shufflePlayed.clear();
        Song now = currentSong();
        if (now != null) shufflePlayed.add(now);
        shuffleNext = -1;
        prefetchNext();
        changed();
        return shuffle;
    }

    public void playList(List<Song> list, int index) {
        radio = false;
        shufflePlayed.clear();
        if (!sameQueue(list)) {
            queue.clear();
            queue.addAll(list);
        }
        play(index);
    }

    private boolean sameQueue(List<Song> list) {
        if (list.size() != queue.size()) return false;
        for (int i = 0; i < list.size(); i++)
            if (!list.get(i).key().equals(queue.get(i).key())) return false;
        return true;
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
            if (shuffleNext < 0 || shuffleNext >= queue.size()) shuffleNext = pickShuffled();
            return shuffleNext;
        }
        return current + 1 < queue.size() ? current + 1 : (repeatMode == REPEAT_ALL ? 0 : -1);
    }

    // Every song once in random order; then start over only when repeating all.
    private int pickShuffled() {
        if (queue.size() == 1) return repeatMode == REPEAT_ALL ? 0 : -1;
        ArrayList<Integer> left = new ArrayList<>();
        for (int i = 0; i < queue.size(); i++)
            if (i != current && !shufflePlayed.contains(queue.get(i))) left.add(i);
        if (left.isEmpty()) {
            if (repeatMode != REPEAT_ALL) return -1;
            for (int i = 0; i < queue.size(); i++) if (i != current) left.add(i);
        }
        return left.get(random.nextInt(left.size()));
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

    // Like Apple Music: a manual skip quickly fades the playing song out, then the next one starts.
    public void play(int index) {
        boolean dip = isPlaying();
        if (dip) fadeOutCurrent(SKIP_OUT_MS);
        main.removeCallbacks(releaseHold);
        // The new song queues right behind the old one's fade on the same output, so there is no gap to wait out.
        holdUntil = dip ? SystemClock.uptimeMillis() + SKIP_OUT_MS + 60 : 0;
        play(index, 0);
    }

    private void waitHold(long ms) {
        holdUntil = SystemClock.uptimeMillis() + ms;
        main.postDelayed(releaseHold, ms);
    }

    private boolean holding() {
        return holdUntil > SystemClock.uptimeMillis();
    }

    private void releaseHold() {
        main.removeCallbacks(releaseHold);
        if (holdUntil == 0) return;
        long now = SystemClock.uptimeMillis();
        if (!fading.isEmpty()) {
            // Close the silent old song first and let the new one continue on its output.
            OutputPool.handover(1_500);
            for (Fader f : new ArrayList<>(fading)) {
                if (f.gain != null) closing.add(f.gain);
                f.finish();
            }
            closingSince = now;
        }
        if (!closing.isEmpty()) {
            boolean open = false;
            for (GainSink g : closing) open |= !g.closed();
            // The old output is released asynchronously; wait until it is parked so the new song reuses it.
            if ((open || !OutputPool.hasIdle()) && now - closingSince < 400) {
                waitHold(20);
                return;
            }
            closing.clear();
        }
        holdUntil = 0;
        if (onExo()) {
            if (exo != null) {
                GainSink gain = gains.get(exo);
                if (gain != null) gain.gate(false);
                exo.setPlayWhenReady(true);
            }
        } else if (local != null && localReady && !sleepExpired()) {
            try {
                if (!local.isPlaying()) local.start();
            } catch (IllegalStateException ignored) {
            }
        }
        changed();
    }

    private void play(int index, long fadeMs) {
        if (queue.isEmpty()) return;
        pausing = false;
        main.removeCallbacks(finishPause);
        boolean fade = fadeMs > 0 && isPlaying();
        if (fade) fadeOutCurrent(fadeMs);
        fadeInMs = fade ? fadeMs : 0;
        fadeInPending = fade;
        main.removeCallbacks(fadeInStep);
        fadeGain = fade ? 0f : 1f;
        current = (index + queue.size()) % queue.size();
        shuffleNext = -1;
        if (shufflePlayed.size() >= queue.size()) shufflePlayed.clear();
        shufflePlayed.add(queue.get(current));
        retries = 0;
        error = null;
        Song s = queue.get(current);
        viaMediaPlayer = false;
        GainSink next = gains.get(exo());
        if (next != null) next.gate(holding());
        playOnline(s);
        GainSink gain = gains.get(exo);
        if (gain != null) {
            gain.ramp(0f, 1f, fade ? fadeMs : SKIP_IN_MS);
            fadeGain = 1f;
            applyVolume();
        }
        startService();
        kickWatch();
        changed();
        saveSession();
    }

    private final class Fader implements Runnable {
        final ExoPlayer exoPlayer;
        final MediaPlayer mediaPlayer;
        final float from;
        final long length, start = SystemClock.uptimeMillis();
        final GainSink gain;

        Fader(ExoPlayer x, MediaPlayer m, float from, long length) {
            exoPlayer = x;
            mediaPlayer = m;
            this.from = from;
            this.length = Math.max(1, length);
            gain = x == null ? null : gains.get(x);
            if (gain != null) {
                long queued = gain.queuedMs();
                gain.ramp(Float.NaN, 0f, this.length);
                main.postDelayed(this, this.length + queued + 400);
            } else main.post(this);
        }

        @Override
        public void run() {
            if (gain != null) {
                finish();
                return;
            }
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
        if (onExo() && exo != null) {
            ExoPlayer old = exo;
            exo = null;
            old.removeListener(exoListener);
            old.removeAnalyticsListener(formatListener);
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
        GainSink gain = exo == null ? null : gains.get(exo);
        if (gain != null) {
            gain.gate(false);
            gain.set(1f);
            fadeInPending = false;
        }
        if (fadeGain < 1f) {
            main.removeCallbacks(fadeInStep);
            fadeInPending = false;
            fadeGain = 1f;
            applyVolume();
        }
    }

    private void startFadeIn() {
        fadeInPending = false;
        GainSink gain = onExo() && exo != null ? gains.get(exo) : null;
        if (gain != null) {
            fadeGain = 1f;
            applyVolume();
            return;
        }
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
        if (playing && cf > 0 && isReady() && !sleepAfterTrack && !sleepExpired() && repeatMode != REPEAT_ONE) {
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
                if (holding()) main.postDelayed(releaseHold, holdUntil - SystemClock.uptimeMillis());
                else if (!sleepExpired()) p.start();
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
        long startAt = restoreSeekMs > 0 && restoreKey != null && restoreKey.equals(s.key()) ? restoreSeekMs : 0;
        restoreSeekMs = 0;
        restoreKey = null;
        if (startAt > 0) player.setMediaSource(source(s), startAt);
        else player.setMediaSource(source(s));
        applyVolume();
        player.prepare();
        boolean hold = holding();
        player.setPlayWhenReady(!hold);
        if (hold) main.postDelayed(releaseHold, holdUntil - SystemClock.uptimeMillis());
        if (s.online()) store.played(s);
    }

    private androidx.media3.exoplayer.source.MediaSource source(Song s) {
        ensureCache();
        if (!s.online())
            return new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(new DefaultDataSource.Factory(context))
                    .createMediaSource(new MediaItem.Builder().setUri(s.uri).setMediaId(s.key()).build());
        Uri downloadedFile = downloadedFileUri(s);
        if (downloadedFile != null) {
            MediaItem item = new MediaItem.Builder().setUri(downloadedFile).setMediaId(s.videoId).build();
            return new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(FragmentIndex.wrap(new DefaultDataSource.Factory(context)))
                    .createMediaSource(item);
        }
        return new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(isDownloaded(s) ? FragmentIndex.wrap(playerFactory) : cachedFactory).createMediaSource(mediaItem(s));
    }

    private void warmSeekIndexes() {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST);
            SystemClock.sleep(5_000);
            for (Song s : store.downloads()) {
                if (!s.online()) continue;
                try {
                    prepareSeekIndex(s);
                } catch (Exception ignored) {
                }
                // Spread the disk reads out so they never compete with the song being played.
                SystemClock.sleep(250);
            }
        }, "seek-index");
        t.setDaemon(true);
        t.start();
    }

    private void prepareSeekIndex(Song s) {
        Uri file = downloadedFileUri(s);
        if (file != null) FragmentIndex.prepare(new DefaultDataSource.Factory(context), file, null);
        else FragmentIndex.prepare(playerFactory, mediaItem(s).localConfiguration.uri, cacheKey(s.videoId));
    }

    private Uri downloadedFileUri(Song s) {
        if (s == null || !s.online() || !isDownloaded(s) || downloads == null) return null;
        try {
            Uri redirected = androidx.media3.datasource.cache.ContentMetadata.getRedirectedUri(
                    downloads.getContentMetadata(cacheKey(s.videoId)));
            if (redirected == null || !"file".equalsIgnoreCase(redirected.getScheme())) return null;
            File extensionRoot = new File(context.getFilesDir(), "extension_data").getCanonicalFile();
            File file = new File(redirected.getPath()).getCanonicalFile();
            if (!file.getPath().startsWith(extensionRoot.getPath() + File.separator) || !file.isFile()) return null;
            if (cachedCompletely(cacheKey(s.videoId), file.length())) return null;
            return Uri.fromFile(file);
        } catch (Exception e) {
            android.util.Log.w("CrimsonPlayback", "Could not use downloaded extension file for " + s.videoId, e);
            return null;
        }
    }

    private boolean cachedCompletely(String key, long expected) {
        long length = androidx.media3.datasource.cache.ContentMetadata.getContentLength(downloads.getContentMetadata(key));
        return length > 0 && length == expected && downloads.isCached(key, 0, length);
    }

    private void sweepExtensionFiles(long before) {
        File[] extensions = new File(context.getFilesDir(), "extension_data").listFiles();
        if (extensions == null) return;
        ensureCache();
        java.util.Map<String, String> referenced = new java.util.HashMap<>();
        try {
            for (Song s : store.downloads()) {
                if (!s.online()) continue;
                String key = cacheKey(s.videoId);
                Uri uri = androidx.media3.datasource.cache.ContentMetadata.getRedirectedUri(downloads.getContentMetadata(key));
                if (uri != null && "file".equals(uri.getScheme()) && uri.getPath() != null)
                    referenced.put(new File(uri.getPath()).getCanonicalPath(), key);
            }
            for (File extension : extensions)
                for (String name : new String[]{"stream-cache", "download-cache"}) {
                    File[] files = new File(extension, name).listFiles();
                    if (files == null) continue;
                    for (File file : files) {
                        if (!file.isFile() || file.lastModified() >= before) continue;
                        String key = referenced.get(file.getCanonicalPath());
                        if (key == null || cachedCompletely(key, file.length())) file.delete();
                    }
                }
        } catch (Exception e) {
            android.util.Log.w("CrimsonPlayback", "Could not clean extension files", e);
        }
    }

    private MediaItem mediaItem(Song s) {
        StreamResolver.registerTrack(s.videoId, s.title, s.artist, s.duration);
        String selectedQuality = isDownloaded(s) ? null : streamQuality(s.videoId);
        Uri.Builder uri = Uri.parse(SCHEME + "://yt/" + s.videoId).buildUpon();
        if (selectedQuality != null) uri.appendQueryParameter("quality", selectedQuality);
        return new MediaItem.Builder()
                .setUri(uri.build())
                .setCustomCacheKey(selectedQuality == null ? cacheKey(s.videoId) : cacheKey(s.videoId, "playback:" + selectedQuality))
                .setMediaId(s.videoId)
                .build();
    }

    private void onEnded() {
        if (sleepAfterTrack) {
            sleepAfterTrack = false;
            pause();
            return;
        }
        if (repeatMode == REPEAT_ONE || (repeatMode == REPEAT_ALL && queue.size() == 1)) {
            play(current);
            return;
        }
        int next = upcomingIndex();
        if (next >= 0) play(next);
        else if (radio && currentSong() != null && currentSong().online()) startRadio(currentSong());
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
        main.removeCallbacks(releaseHold);
        holdUntil = 0;
        closing.clear();
        stopFades();
        if (onExo()) {
            GainSink gain = exo == null ? null : gains.get(exo);
            if (gain != null && exo.isPlaying() && !dsdConversion()) {
                // Fade out but keep the output running: the FiiO re-clocks, with a click, whenever a stopped output starts again.
                pausing = true;
                gain.ramp(Float.NaN, 0f, PAUSE_FADE_MS);
                main.removeCallbacks(finishPause);
                // As soon as the fade is written; what is still queued plays out on the running output.
                main.postDelayed(finishPause, PAUSE_FADE_MS + 40);
            } else if (exo != null) exo.pause();
        } else if (local != null && localReady) {
            try {
                local.pause();
            } catch (IllegalStateException ignored) {
            }
        }
        changed();
        saveSession();
    }

    // FiiO's PCM-to-DSD mode hisses on silence and fades, so there a pause stops the output outright, as before.
    private boolean dsdConversion() {
        boolean on;
        try {
            on = android.provider.Settings.System.getInt(context.getContentResolver(), "all2dsd_ctl_value", 0) != 0;
        } catch (RuntimeException e) {
            on = false;
        }
        return on;
    }

    private void finishPause() {
        if (!pausing) return;
        pausing = false;
        if (exo == null) return;
        OutputPool.softPause(PAUSED_KEEP_MS);
        exo.pause();
        changed();
    }

    void resume() {
        if (current < 0 && !queue.isEmpty()) {
            play(0);
            return;
        }
        if (onExo() && exo != null) {
            GainSink gain = gains.get(exo);
            if (pausing) {
                pausing = false;
                main.removeCallbacks(finishPause);
                if (gain != null) gain.ramp(Float.NaN, 1f, RESUME_FADE_MS);
                changed();
                return;
            }
            if (gain != null && !dsdConversion()) gain.ramp(0f, 1f, RESUME_FADE_MS);
        }
        if (onExo()) {
            if (exo != null) {
                if (exo.getPlaybackState() == Player.STATE_IDLE) exo.prepare();
                exo.play();
            } else if (currentSong() != null) {
                // A session restored at startup has nothing prepared yet: start the current song (from its saved spot).
                play(current);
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
        if (onExo()) {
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
        if (pausing) return false;
        if (holding() && currentSong() != null) return true;
        if (onExo())
            return exo != null && exo.getPlayWhenReady() && exo.getPlaybackState() != Player.STATE_ENDED && exo.getPlaybackState() != Player.STATE_IDLE;
        try {
            return local != null && localReady && local.isPlaying();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    public boolean isBusy() {
        return currentSong() != null && (isPlaying() || isLoading() || onExo() && exo != null && exo.getPlayWhenReady() && exo.getPlaybackState() == Player.STATE_READY);
    }

    boolean isLoading() {
        if (onExo()) return exo != null && exo.getPlaybackState() == Player.STATE_BUFFERING;
        return currentSong() != null && !localReady && error == null;
    }

    boolean isReady() {
        return onExo() ? exo != null && exo.getPlaybackState() == Player.STATE_READY : localReady;
    }

    public long position() {
        if (onExo()) return exo == null ? restoreSeekMs : Math.max(0, exo.getCurrentPosition());
        try {
            return local != null && localReady ? local.getCurrentPosition() : 0;
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    public long duration() {
        Song s = currentSong();
        if (onExo()) {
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
        return onExo() && exo != null ? exo.getBufferedPosition() : duration();
    }

    public String sourceLabel() {
        Song s = currentSong();
        if (s == null) return "";
        if (!s.online()) return orElse(withFormat("", localFormat(s)), "LOCAL AUDIO");
        Shown shown = shownFormat(s);
        if (isDownloaded(s)) {
            if (shown != null) return orElse(withFormat(downloadedQuality(s, shown), shown.format), "DOWNLOADED");
            DownloadProbe.Info info = downloadInfo(s, this::changed);
            return info == null ? "DOWNLOADED" : orElse(downloadedLabel(info), "DOWNLOADED");
        }
        if (error != null) return "ERROR";
        StreamResolver.Stream stream = StreamResolver.cached(s.videoId, streamQuality(s.videoId));
        if (shown == null && isLoading()) return "LOADING";
        if (stream == null) return shown != null || isReady() ? "CACHED" : "LOADING";
        if (shown == null) return "LOADING";
        java.util.regex.Matcher m = KBPS.matcher(stream.getLabel());
        int kbps = m.find() ? Integer.parseInt(m.group(1)) : 0;
        String tier = kbps >= 120 ? "HIGH" : kbps >= 80 ? "NORMAL" : kbps > 0 ? "LOW" : "HIGH";
        return withFormat((shown.codec != null ? shown.codec : shown.lossless ? losslessTier(shown.bits, shown.rate) : tier) + (kbps > 0 ? " " + kbps + "K" : ""), shown.format);
    }

    /** The quality of any song, or "" while it is still being read or when only playing it would tell. */
    public String qualityLabel(Song s) {
        DownloadProbe.Info info = s.online() ? downloadInfo(s, null) : localInfo(s, null);
        if (info != null) return downloadedLabel(info);
        Song now = currentSong();
        return now != null && now.key().equals(s.key()) ? sourceLabel() : "";
    }

    private static final java.util.regex.Pattern KBPS = java.util.regex.Pattern.compile("(\\d+)K");
    private volatile String outFormat;
    private volatile int outRate;
    private final java.util.Map<String, String> localFormats = new java.util.concurrent.ConcurrentHashMap<>();

    private static final class Shown {
        final boolean lossless;
        final String format;
        final String codec;
        final int bits, rate;

        Shown(boolean lossless, String format, String codec, int bits, int rate) {
            this.lossless = lossless;
            this.format = format;
            this.codec = codec;
            this.bits = bits;
            this.rate = rate;
        }
    }

    // Same rule as the Hi-Res badge on downloads.
    private static String losslessTier(int bits, int rate) {
        return bits > 16 || rate > 48000 ? "HI-RES" : "LOSSLESS";
    }

    private static String surroundCodec(String mime) {
        switch (mime) {
            case androidx.media3.common.MimeTypes.AUDIO_E_AC3_JOC:
            case androidx.media3.common.MimeTypes.AUDIO_AC4:
                return "DOLBY ATMOS";
            case androidx.media3.common.MimeTypes.AUDIO_E_AC3:
                return "DOLBY DIGITAL PLUS";
            case androidx.media3.common.MimeTypes.AUDIO_AC3:
                return "DOLBY DIGITAL";
            case androidx.media3.common.MimeTypes.AUDIO_TRUEHD:
                return "DOLBY TRUEHD";
            case androidx.media3.common.MimeTypes.AUDIO_DTS:
            case androidx.media3.common.MimeTypes.AUDIO_DTS_HD:
                return "DTS";
            default:
                return null;
        }
    }

    private static String channelLabel(int channels) {
        if (channels <= 0) return "";
        if (channels == 1) return "MONO ";
        if (channels == 2) return "STEREO ";
        return channels == 6 ? "5.1CH " : channels == 8 ? "7.1CH " : channels + "CH ";
    }

    private final java.util.Map<String, Shown> shownFormats = new java.util.concurrent.ConcurrentHashMap<>();

    // The player reports no format while switching or buffering, so the last one seen for the track is kept.
    private Shown shownFormat(Song s) {
        androidx.media3.common.Format f = exo == null || !isReady() ? null : exo.getAudioFormat();
        if (f == null || f.sampleMimeType == null) return shownFormats.get(s.videoId);
        int bits = HiResAudio.sourceBits(f);
        if (bits == 0) bits = encodingBits(f.pcmEncoding);
        if (bits == 0 && s.online()) {
            DownloadProbe.Info info = downloadInfos.get(s.videoId);
            if (info != null) bits = info.bits;
        }
        // Some decoders (FFmpeg on high-rate FLAC) leave the format's sample rate unset, so use the sink's real rate.
        int rate = f.sampleRate > 0 ? f.sampleRate : outRate;
        String format = bits > 0 && rate > 0 ? formatLabel(bits, rate) : outFormat;
        String m = f.sampleMimeType;
        String codec = surroundCodec(m);
        // A lossy surround stream has no bit depth; the decoder's float output would read as "32BIT".
        if (codec != null) format = (channelLabel(f.channelCount) + formatLabel(0, rate)).trim();
        Shown shown = new Shown(m.equals("audio/flac") || m.equals("audio/alac") || m.equals("audio/raw") || m.startsWith("audio/wav"), format, codec, bits, rate);
        shownFormats.put(s.videoId, shown);
        return shown;
    }

    private static String withFormat(String label, String format) {
        if (format == null || format.isEmpty()) return label;
        return label.isEmpty() ? format : label + "  -  " + format;
    }

    private static String orElse(String label, String fallback) {
        return label.isEmpty() ? fallback : label;
    }

    // The same label as while playing, but read from the file so a downloaded song shows its quality before it starts.
    private static String downloadedLabel(DownloadProbe.Info i) {
        boolean surround = i.codec != null && i.codec.startsWith("DOLBY");
        String tier = surround ? i.codec
                : i.lossless() ? losslessTier(i.bits, i.rate)
                : i.kbps >= 120 ? "HIGH" : i.kbps >= 80 ? "NORMAL" : i.kbps > 0 ? "LOW" : "";
        String quality = (tier + (i.kbps > 0 ? " " + i.kbps + "K" : "")).trim();
        String format = surround ? (channelLabel(i.channels) + formatLabel(0, i.rate)).trim() : formatLabel(i.bits, i.rate);
        return withFormat(quality, format);
    }

    private static String formatLabel(int bits, int sampleRate) {
        String khz = sampleRate <= 0 ? "" : (sampleRate % 1000 == 0 ? String.valueOf(sampleRate / 1000) : String.valueOf(Math.round(sampleRate / 100f) / 10f)) + "KHZ";
        return (bits > 0 ? bits + "BIT" + (khz.isEmpty() ? "" : " ") : "") + khz;
    }

    private static int encodingBits(int encoding) {
        switch (encoding) {
            case C.ENCODING_PCM_8BIT: return 8;
            case C.ENCODING_PCM_16BIT: return 16;
            case C.ENCODING_PCM_24BIT: return 24;
            case C.ENCODING_PCM_32BIT:
            case C.ENCODING_PCM_FLOAT: return 32;
            default: return 0;
        }
    }

    private String localFormat(Song s) {
        if (s.uri == null) return null;
        String key = s.uri.toString();
        String f = localFormats.get(key);
        if (f != null) return f;
        localFormats.put(key, "");
        worker.execute(() -> {
            String probed = probeLocal(s.uri);
            localFormats.put(key, probed);
            if (!probed.isEmpty()) main.post(this::changed);
        });
        return null;
    }

    private String probeLocal(Uri uri) {
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(context, uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat mf = ex.getTrackFormat(i);
                String mime = mf.getString(android.media.MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                int rate = mf.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE) ? mf.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) : 0;
                int bits = 0;
                if (mf.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING)) bits = pcmBits(mf.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING));
                if (bits == 0 && mf.containsKey("bits-per-sample")) bits = mf.getInteger("bits-per-sample");
                if (bits == 0 && mime.equals("audio/flac")) bits = flacBits(uri);
                long durationUs = mf.containsKey(android.media.MediaFormat.KEY_DURATION) ? mf.getLong(android.media.MediaFormat.KEY_DURATION) : 0;
                int kbps = fileKbps(uri, durationUs);
                boolean lossless = mime.equals("audio/flac") || mime.equals("audio/raw") || mime.equals("audio/alac");
                String tier = lossless ? losslessTier(bits, rate) : kbps >= 120 ? "HIGH" : kbps >= 80 ? "NORMAL" : kbps > 0 ? "LOW" : "";
                if (kbps > 0) tier += " " + kbps + "K";
                return withFormat(tier, formatLabel(bits, rate));
            }
        } catch (Exception ignored) {
        } finally {
            ex.release();
        }
        return "";
    }

    private int fileKbps(Uri uri, long durationUs) {
        if (durationUs <= 0) return 0;
        try (android.os.ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(uri, "r")) {
            return file == null || file.getStatSize() <= 0 ? 0 : (int) (file.getStatSize() * 8000 / durationUs);
        } catch (Exception e) {
            return 0;
        }
    }

    private static int pcmBits(int encoding) {
        switch (encoding) {
            case android.media.AudioFormat.ENCODING_PCM_8BIT: return 8;
            case android.media.AudioFormat.ENCODING_PCM_16BIT: return 16;
            case android.media.AudioFormat.ENCODING_PCM_FLOAT: return 32;
            default: return 0;
        }
    }

    private int flacBits(Uri uri) {
        try (java.io.InputStream in = context.getContentResolver().openInputStream(uri)) {
            byte[] b = new byte[22];
            int n = 0;
            while (in != null && n < b.length) {
                int r = in.read(b, n, b.length - n);
                if (r < 0) break;
                n += r;
            }
            if (n < 22 || b[0] != 'f' || b[1] != 'L' || b[2] != 'a' || b[3] != 'C') return 0;
            return (((b[20] & 1) << 4) | ((b[21] & 0xff) >> 4)) + 1;
        } catch (Exception e) {
            return 0;
        }
    }

    private final java.util.Map<String, Integer> downloadedKbps = new java.util.concurrent.ConcurrentHashMap<>();

    private String downloadedQuality(Song s, Shown shown) {
        String key = prefs.getString("dl_key_" + s.videoId, null);
        Integer kbps = downloadedKbps.get(s.videoId);
        if (kbps == null && key != null && downloads != null) {
            long bytes = downloads.getCachedBytes(key, 0, C.LENGTH_UNSET);
            long ms = exo != null && isReady() ? exo.getDuration() : C.TIME_UNSET;
            if (bytes > 0 && ms > 0 && ms != C.TIME_UNSET) {
                kbps = (int) (bytes * 8 / ms);
                downloadedKbps.put(s.videoId, kbps);
            }
        }
        if (kbps == null || kbps <= 0) return "";
        return (shown.codec != null ? shown.codec : shown.lossless ? losslessTier(shown.bits, shown.rate) : kbps >= 120 ? "HIGH" : kbps >= 80 ? "NORMAL" : "LOW") + " " + kbps + "K";
    }

    // ---- ExoPlayer ------------------------------------------------------------

    private final androidx.media3.exoplayer.analytics.AnalyticsListener formatListener = new androidx.media3.exoplayer.analytics.AnalyticsListener() {
        @Override
        public void onAudioTrackInitialized(EventTime t, androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig c) {
            // Float is only the output container, so it says nothing about the source's depth.
            outFormat = formatLabel(c.encoding == C.ENCODING_PCM_FLOAT ? 0 : encodingBits(c.encoding), c.sampleRate);
            outRate = c.sampleRate;
            changed();
        }
    };

    private ExoPlayer exo() {
        if (exo != null) return exo;
        warmOnline();
        ensureCache();
        if (spareExo != null) {
            exo = spareExo;
            spareExo = null;
            GainSink gain = gains.get(exo);
            if (gain != null) gain.set(1f);
        } else exo = buildExo();
        exo.setAudioAttributes(ATTRS, true);
        exo.setSkipSilenceEnabled(skipSilence());
        exo.addListener(exoListener);
        exo.addAnalyticsListener(formatListener);
        return exo;
    }

    private synchronized void ensureCache() {
        if (cache != null) return;
        StandaloneDatabaseProvider db = new StandaloneDatabaseProvider(context);
        cache = new SimpleCache(new File(context.getCacheDir(), "media"), new LeastRecentlyUsedCacheEvictor(cacheLimitBytes()), db);
        downloads = new SimpleCache(new File(context.getFilesDir(), "downloads"), new NoOpCacheEvictor(), db);
        FragmentIndex.init(new File(context.getFilesDir(), "seek_index"));
        OkHttpDataSource.Factory http = new OkHttpDataSource.Factory(Http.getClient());
        DataSource.Factory source = new DefaultDataSource.Factory(context, http);
        sourceFactory = source;
        ResolvingDataSource.Factory resolving = new ResolvingDataSource.Factory(source, spec -> {
            if (!SCHEME.equals(spec.uri.getScheme())) return spec;
            String id = spec.uri.getLastPathSegment();
            String quality = spec.uri.getQueryParameter("quality");
            StreamResolver.Stream stream = quality == null ? StreamResolver.resolve(id) : StreamResolver.resolve(id, quality);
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
        warmSeekIndexes();
    }

    private ExoPlayer buildExo() {
        DefaultLoadControl load = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(30_000, 5 * 60_000, 500, 2_000)
                .setTargetBufferBytes(24 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(true)
                .setBackBuffer(30_000, true)
                .build();
        GainSink[] gain = new GainSink[1];
        ExoPlayer player = new ExoPlayer.Builder(context, HiResAudio.renderers(context, () -> !skipSilence(), g -> gain[0] = g))
                .setMediaSourceFactory(new DefaultMediaSourceFactory(cachedFactory))
                .setLoadControl(load)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setPlaybackLooper(OutputPool.looper())
                .build();
        if (audioSession == 0) audioSession = androidx.media3.common.util.Util.generateAudioSessionIdV21(context);
        // One session for every player, so the next song can take over the previous song's output.
        player.setAudioSessionId(audioSession);
        if (gain[0] != null) gains.put(player, gain[0]);
        return player;
    }

    // ---- downloads ---------------------------------------------------------------

    public boolean isDownloaded(Song s) {
        return s != null && s.online() && prefs.contains("dl_key_" + s.videoId);
    }

    public void addLocalDownload(Song s) {
        if (s == null || s.online()) return;
        store.addDownload(s);
        changed();
    }

    public boolean isLocalPinned(Song s) {
        if (s == null || s.online()) return false;
        for (Song d : store.downloads())
            if (!d.online() && d.key().equals(s.key())) return true;
        return false;
    }

    public boolean isProbingLocal(Song s) {
        return s != null && !s.online() && localProbing.contains(s.key());
    }

    public DownloadProbe.Info localInfo(Song s, Runnable onReady) {
        if (s == null || s.online() || s.uri == null) return null;
        String k = s.key();
        DownloadProbe.Info info = localInfos.get(k);
        if (info != null) return info;
        if (localProbing.add(k)) worker.execute(() -> {
            DownloadProbe.Info found = null;
            try {
                found = probeLocal(s);
            } catch (Exception e) {
                android.util.Log.w("CrimsonPlayback", "Could not read local file " + k, e);
            }
            if (found != null) localInfos.put(k, found);
            localProbing.remove(k);
            if (onReady != null) main.post(onReady);
        });
        return null;
    }

    private DownloadProbe.Info probeLocal(Song s) throws java.io.IOException {
        File file = localFile(s);
        if (file == null || !file.isFile()) return null;
        long len = file.length();
        int window = 512 * 1024;
        byte[] head = readRange(file, 0, window);
        byte[] tail = len > window ? readRange(file, len - window, window) : new byte[0];
        return DownloadProbe.probe(head, tail, len, s.duration);
    }

    private File localFile(Song s) {
        if (s.uri == null) return null;
        try (android.database.Cursor c = context.getContentResolver().query(
                s.uri, new String[]{android.provider.MediaStore.Audio.Media.DATA}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String path = c.getString(0);
                if (path != null) return new File(path);
            }
        } catch (Exception ignored) {
        }
        return null;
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

    public boolean isAwaitingVerification(Song s) {
        if (s == null) return false;
        synchronized (awaiting) { return awaiting.containsKey(s.videoId); }
    }

    public void cancelAwaitingDownload(Song s) {
        if (s == null) return;
        boolean had;
        synchronized (awaiting) { had = awaiting.remove(s.videoId) != null; }
        if (!had) return;
        synchronized (pendingDownloads) { pendingDownloads.remove(s.videoId); }
        downloadPercent.remove(s.videoId);
        main.post(() -> {
            batchFailed++;
            downloadNotice(null, 0, true);
        });
        changed();
    }

    /** Re-run the downloads that were held for verification; called once verification completes. */
    public void resumeAwaitingDownloads() {
        List<String> ids;
        synchronized (awaiting) {
            if (awaiting.isEmpty()) return;
            ids = new ArrayList<>(awaiting.keySet());
        }
        ExtensionManager.allowVerificationPrompt();
        boolean any = false;
        for (String id : ids) {
            Song s;
            synchronized (pendingDownloads) { s = pendingDownloads.get(id); }
            String q;
            synchronized (awaiting) { q = awaiting.remove(id); }
            if (s == null) continue;
            any = true;
            warmOnline();
            downloader.execute(() -> runDownload(s, q));
        }
        if (any) {
            main.post(() -> downloadNotice(null, 0, true));
            changed();
        }
    }

    public void download(List<Song> songs) {
        download(songs, null);
    }

    public void download(List<Song> songs, String qualityId) {
        ExtensionManager.allowVerificationPrompt();
        int added = 0;
        for (Song s : songs) {
            if (!s.online() || isDownloaded(s)) continue;
            synchronized (pendingDownloads) {
                if (pendingDownloads.containsKey(s.videoId)) continue;
                pendingDownloads.put(s.videoId, s);
            }
            added++;
            warmOnline();
            downloader.execute(() -> runDownload(s, qualityId));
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
            boolean verifyWait;
            synchronized (awaiting) { verifyWait = !awaiting.isEmpty(); }
            int index = Math.min(batchTotal, batchDone + batchFailed + 1);
            int overall = batchTotal == 0 ? 0 : (int) (((batchDone + batchFailed) * 100L + pct) / batchTotal);
            b.setSmallIcon(R.drawable.stat_downloading)
                    .setContentTitle("Downloading " + index + " of " + batchTotal)
                    .setContentText(s == null ? (verifyWait ? "Waiting for verification" : "Waiting") : s.title + "  -  " + pct + "%")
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

    private void reportDownload(Song s, int pct) {
        Integer old = downloadPercent.get(s.videoId);
        if (old != null && pct <= old) return;
        downloadPercent.put(s.videoId, pct);
        long now = SystemClock.uptimeMillis();
        if (now - lastDownloadNotice > 700) {
            lastDownloadNotice = now;
            main.post(() -> {
                if (downloadPercent.containsKey(s.videoId)) downloadNotice(s, pct, false);
            });
            changed();
        }
    }

    private DataSource.Factory downloadUpstream(StreamResolver.Stream stream, boolean file) {
        Uri target = Uri.parse(stream.url);
        if (file) return () -> new ResolvingDataSource(sourceFactory.createDataSource(), new ResolvingDataSource.Resolver() {
            private Uri requested;

            @Override
            public DataSpec resolveDataSpec(DataSpec spec) {
                requested = spec.uri;
                return spec.withUri(target);
            }

            @Override
            public Uri resolveReportedUri(Uri uri) {
                return requested;
            }
        });
        return () -> new ChunkedDataSource(new ResolvingDataSource(sourceFactory.createDataSource(),
                spec -> spec.buildUpon().setUri(target).setHttpRequestHeaders(stream.headers).build()), ChunkedDataSource.CHUNK_BYTES, spec -> true);
    }

    private static void deleteDownloadTemp(StreamResolver.Stream stream) {
        if (stream == null) return;
        Uri uri = Uri.parse(stream.url);
        if (!"file".equals(uri.getScheme()) || uri.getPath() == null) return;
        File file = new File(uri.getPath());
        File parent = file.getParentFile();
        if (parent != null && "download-cache".equals(parent.getName())) file.delete();
    }

    private void runDownload(Song s, String qualityId) {
        boolean ok = false;
        StreamResolver.Stream stream = null;
        android.util.Log.d("CrimsonPlayback", "Download start " + s.videoId);
        try {
            ensureCache();
            StreamResolver.registerTrack(s.videoId, s.title, s.artist, s.duration);
            String key = cacheKey(s.videoId, qualityId);
            downloadPercent.put(s.videoId, 0);
            main.post(() -> downloadNotice(s, 0, true));
            changed();
            stream = StreamResolver.resolveForDownload(s.videoId, qualityId, f -> reportDownload(s, (int) (f * 95)));
            boolean file = "file".equals(Uri.parse(stream.url).getScheme());
            if (file) downloads.removeResource(key);
            Uri.Builder uri = Uri.parse(SCHEME + "://yt/" + s.videoId).buildUpon();
            if (qualityId != null && !qualityId.isEmpty()) uri.appendQueryParameter("quality", qualityId);
            DataSpec spec = new DataSpec.Builder().setUri(uri.build()).setKey(key).build();
            CacheDataSource target = new CacheDataSource.Factory().setCache(downloads)
                    .setUpstreamDataSourceFactory(downloadUpstream(stream, file)).createDataSourceForDownloading();
            new CacheWriter(target, spec, null, (length, done, fresh) -> {
                if (length <= 0) return;
                reportDownload(s, file ? 95 + (int) (done * 5 / length) : (int) (done * 100 / length));
            }).cache();
            prefs.edit().putString("dl_key_" + s.videoId, key).apply();
            store.addDownload(s);
            OfflineExtras.save(context, s);
            prepareSeekIndex(s);
            ok = true;
            android.util.Log.d("CrimsonPlayback", "Download done " + s.videoId);
        } catch (Exception e) {
            android.util.Log.w("CrimsonPlayback", "Download failed " + s.videoId, e);
        } finally {
            deleteDownloadTemp(stream);
        }
        boolean waitVerify = !ok && ExtensionManager.needsVerification();
        if (waitVerify) {
            synchronized (awaiting) { awaiting.put(s.videoId, qualityId); }
        } else {
            synchronized (pendingDownloads) { pendingDownloads.remove(s.videoId); }
            synchronized (awaiting) { awaiting.remove(s.videoId); }
        }
        downloadPercent.remove(s.videoId);
        final boolean done = ok;
        final boolean waiting = waitVerify;
        main.post(() -> {
            if (done) batchDone++;
            else if (!waiting) batchFailed++;
            downloadNotice(null, 0, true);
            if (waiting)
                com.example.akplayer.ui.Toasts.show(context,
                        "Waiting for verification - finish it in the browser and the download will continue",
                        android.widget.Toast.LENGTH_LONG);
            else if (!done)
                com.example.akplayer.ui.Toasts.show(context, "Download failed: " + s.title, android.widget.Toast.LENGTH_LONG);
        });
        changed();
    }

    private final java.util.Map<String, DownloadProbe.Info> downloadInfos = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> probing = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.Map<String, DownloadProbe.Info> localInfos = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> localProbing = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The downloaded file's format, read once in the background; onReady runs on the main thread when a read finishes. */
    public DownloadProbe.Info downloadInfo(Song s, Runnable onReady) {
        if (s == null || !isDownloaded(s)) return null;
        DownloadProbe.Info info = downloadInfos.get(s.videoId);
        if (info != null) return info;
        String saved = prefs.getString("dl_info_" + s.videoId, null);
        if (saved != null) {
            info = DownloadProbe.Info.decode(saved);
            if (info != null) downloadInfos.put(s.videoId, info);
            return info;
        }
        if (probing.add(s.videoId)) worker.execute(() -> {
            DownloadProbe.Info found = null;
            try {
                found = probeDownload(s);
            } catch (Exception e) {
                android.util.Log.w("CrimsonPlayback", "Could not read download " + s.videoId, e);
            }
            if (found != null) downloadInfos.put(s.videoId, found);
            if (isDownloaded(s)) prefs.edit().putString("dl_info_" + s.videoId, found == null ? "?" : found.encode()).apply();
            probing.remove(s.videoId);
            if (onReady != null) main.post(onReady);
        });
        return null;
    }

    public boolean isProbingDownload(Song s) {
        return s != null && probing.contains(s.videoId);
    }

    private DownloadProbe.Info probeDownload(Song s) throws java.io.IOException {
        ensureCache();
        String key = prefs.getString("dl_key_" + s.videoId, null);
        java.util.NavigableSet<androidx.media3.datasource.cache.CacheSpan> spans = key == null ? null : downloads.getCachedSpans(key);
        if (spans == null || spans.isEmpty()) return null;
        long bytes = 0;
        for (androidx.media3.datasource.cache.CacheSpan span : spans) bytes += span.length;
        androidx.media3.datasource.cache.CacheSpan first = spans.first(), last = spans.last();
        int window = 512 * 1024;
        byte[] head = first.position == 0 && first.file != null ? readRange(first.file, 0, window) : new byte[0];
        byte[] tail = last.file != null ? readRange(last.file, Math.max(0, last.length - window), window) : new byte[0];
        long duration = s.duration;
        if (duration <= 0 && spans.size() == 1 && first.file != null) {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            try {
                r.setDataSource(first.file.getAbsolutePath());
                String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (d != null) duration = Long.parseLong(d);
            } catch (RuntimeException ignored) {
            } finally {
                r.release();
            }
        }
        return DownloadProbe.probe(head, tail, bytes, duration);
    }

    private static byte[] readRange(File file, long offset, int max) throws java.io.IOException {
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(file, "r")) {
            long length = f.length();
            if (offset >= length) return new byte[0];
            byte[] out = new byte[(int) Math.min(max, length - offset)];
            f.seek(offset);
            f.readFully(out);
            return out;
        }
    }

    public void removeDownload(Song s) {
        if (!s.online()) {
            store.removeDownload(s);
            localInfos.remove(s.key());
            changed();
            return;
        }
        String key = prefs.getString("dl_key_" + s.videoId, null);
        prefs.edit().remove("dl_key_" + s.videoId).remove("dl_info_" + s.videoId).apply();
        downloadInfos.remove(s.videoId);
        shownFormats.remove(s.videoId);
        store.removeDownload(s);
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
        if (s != null && !s.online() && !viaMediaPlayer) {
            android.util.Log.w("CrimsonPlayback", "ExoPlayer cannot play this file, using MediaPlayer", e);
            viaMediaPlayer = true;
            if (exo != null) exo.stop();
            playLocal(s);
            changed();
            return;
        }
        if (s != null && s.online() && !s.videoId.startsWith("ext:") && !StreamResolver.needsAac(s.videoId) && e.errorCode >= PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && e.errorCode <= PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED) {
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
        boolean resolverUnavailable = cause instanceof StreamResolver.UnplayableException;
        boolean networkFailure = e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT;
        if (s != null && s.online() && retries < 2 && (refused || resolverUnavailable || networkFailure)) {
            retries++;
            StreamResolver.invalidate(s.videoId);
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
        if (onExo()) {
            if (exo == null) return;
            Double db = s.online() ? StreamResolver.loudnessDb(s.videoId) : null;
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
        MediaItem.LocalConfiguration item = mediaItem(next).localConfiguration;
        StreamResolver.prefetch(id, streamQuality(id));
        worker.execute(() -> {
            try {
                DataSpec spec = new DataSpec.Builder().setUri(item.uri).setKey(item.customCacheKey).setLength(PRECACHE_BYTES).build();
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
