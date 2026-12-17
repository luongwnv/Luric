package com.example.akplayer.playback;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class LocalLibrary {
    public static final int PERMISSION_REQUEST = 7;
    private final Activity activity;
    private final SharedPreferences prefs;
    private final Playback pb;
    private final Handler handler;
    private final Runnable onLoaded;
    private final ArrayList<Song> songs = new ArrayList<>();
    private final Set<String> favorites = new HashSet<>();
    private static final Pattern AUDIO_FILE = Pattern.compile(".+\\.(flac|mp3|m4a|aac|wav|ogg|opus)", Pattern.CASE_INSENSITIVE);
    private final ExecutorService libraryWorker = Executors.newSingleThreadExecutor();
    private int libraryGeneration;

    public LocalLibrary(Activity activity, SharedPreferences prefs, Playback pb, Handler handler, Runnable onLoaded) {
        this.activity = activity;
        this.prefs = prefs;
        this.pb = pb;
        this.handler = handler;
        this.onLoaded = onLoaded;
    }

    public List<Song> songs() {
        return songs;
    }

    public Set<String> favorites() {
        return favorites;
    }

    public void loadFavorites() {
        favorites.addAll(prefs.getStringSet("favorites", new HashSet<>()));
    }

    public void request() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
            activity.requestPermissions(new String[]{permission}, PERMISSION_REQUEST);
        else load();
    }

    public void refresh() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
            activity.requestPermissions(new String[]{permission}, PERMISSION_REQUEST);
        else load(true);
    }

    public void load() {
        load(false);
    }

    private void scanNewFiles() {
        Set<String> indexed = new HashSet<>();
        try (Cursor c = activity.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, new String[]{MediaStore.Audio.Media.DATA}, null, null, null)) {
            if (c != null) while (c.moveToNext()) indexed.add(c.getString(0));
        }
        ArrayList<String> found = new ArrayList<>();
        findAudio(Environment.getExternalStorageDirectory(), 0, found);
        found.removeAll(indexed);
        if (found.isEmpty()) return;
        CountDownLatch scanned = new CountDownLatch(found.size());
        MediaScannerConnection.scanFile(activity.getApplicationContext(), found.toArray(new String[0]), null, (path, uri) -> scanned.countDown());
        try {
            scanned.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void findAudio(File dir, int depth, List<String> out) {
        File[] files = depth > 8 ? null : dir.listFiles();
        if (files == null || new File(dir, ".nomedia").exists()) return;
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (!(depth == 0 && name.equals("Android"))) findAudio(f, depth + 1, out);
            } else if (AUDIO_FILE.matcher(name).matches()) out.add(f.getAbsolutePath());
        }
    }

    private void load(boolean rescan) {
        final int generation = ++libraryGeneration;
        libraryWorker.execute(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            if (rescan) try {
                scanNewFiles();
            } catch (Exception e) {
                android.util.Log.w("CrimsonLibrary", "Could not scan for new music", e);
            }
            ArrayList<Song> loaded = new ArrayList<>();
            boolean failed = false;
            String[] cols = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATA};
            try (Cursor c = activity.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, MediaStore.Audio.Media.IS_MUSIC + " != 0", null, MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC")) {
                if (c != null) while (c.moveToNext()) {
                    Song song = new Song();
                    song.id = c.getLong(0);
                    song.title = c.getString(1);
                    song.artist = clean(c.getString(2));
                    song.album = clean(c.getString(3));
                    song.albumId = c.getLong(4);
                    song.duration = c.getLong(5);
                    song.uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id);
                    String path = c.getString(6);
                    if (path == null || new File(path).exists()) loaded.add(song);
                }
            } catch (Exception e) {
                failed = true;
                android.util.Log.w("CrimsonLibrary", "Could not read music library", e);
            }
            final boolean error = failed;
            handler.post(() -> {
                if (activity.isDestroyed() || generation != libraryGeneration) return;
                if (error) {
                    Toast.makeText(activity, "Could not read the music library", Toast.LENGTH_LONG).show();
                    return;
                }
                songs.clear();
                songs.addAll(loaded);
                if (rescan) Toast.makeText(activity, loaded.size() + (loaded.size() == 1 ? " song" : " songs") + " on this device", Toast.LENGTH_SHORT).show();
                onLoaded.run();
            });
        });
    }

    private String clean(String s) {
        return s == null || s.equals("<unknown>") ? "Unknown" : s;
    }

    public boolean isFavorite(Song s) {
        return s.online() ? pb.store.isFavorite(s) : favorites.contains("" + s.id);
    }

    public void toggleFavorite(Song s) {
        if (s.online()) {
            pb.store.toggleFavorite(s);
            return;
        }
        String id = "" + s.id;
        if (!favorites.add(id)) favorites.remove(id);
        prefs.edit().putStringSet("favorites", new HashSet<>(favorites)).apply();
    }

    public void release() {
        libraryGeneration++;
        libraryWorker.shutdownNow();
    }
}
