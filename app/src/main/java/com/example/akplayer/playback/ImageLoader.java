package com.example.akplayer.playback;

import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import com.example.akplayer.R;
import com.example.akplayer.online.Http;
import com.example.akplayer.online.YouTube;

import java.io.File;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import okhttp3.Cache;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Decodes artwork off the main thread at the size it is shown, with memory and disk caches.
 */
public final class ImageLoader {
    private static ImageLoader instance;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "crimson-art");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });
    private final LruCache<String, Bitmap> memory;
    private final OkHttpClient http;
    private final File homeArt;
    private final ExecutorService saver = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "crimson-art-saver");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    // Artwork addresses never change their picture, so an expired copy is as good as a new one.
    private static final okhttp3.CacheControl ANY_AGE = new okhttp3.CacheControl.Builder()
            .maxStale(365, java.util.concurrent.TimeUnit.DAYS).build();

    public static synchronized ImageLoader get(Context context) {
        if (instance == null) instance = new ImageLoader(context.getApplicationContext());
        return instance;
    }

    private ImageLoader(Context context) {
        this.context = context;
        homeArt = new File(context.getFilesDir(), "home_art");
        int kb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 8);
        memory = new LruCache<String, Bitmap>(kb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
        // Short timeouts and one connection per request, so a stalled image cannot hold up the rest.
        http = Http.getClient().newBuilder()
                .cache(new Cache(new File(context.getCacheDir(), "art"), 64L * 1024 * 1024))
                .protocols(java.util.Collections.singletonList(okhttp3.Protocol.HTTP_1_1))
                .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
                .build();
    }

    public static String key(Song s, int px) {
        if (s == null) return null;
        if (s.online()) return s.artUrl == null ? null : YouTube.sized(s.artUrl, px) + "@" + px;
        return "local:" + (s.uri != null ? s.uri : s.albumId) + "@" + px;
    }

    public void load(ImageView view, Song s, int px) {
        bind(view, key(s, px), () -> decode(s, px));
    }

    public void loadFull(ImageView view, Song s, int px) {
        String key = key(s, px);
        bind(view, key == null ? null : key + "#full", () -> s.online() ? online(s, px, false) : decode(s, px));
    }

    public void loadUrl(ImageView view, String url, int px) {
        String sized = YouTube.sized(url, px);
        bind(view, sized == null ? null : sized + "@" + px, () -> fetch(sized, px, true));
    }

    public void bitmap(Song s, int px, Consumer<Bitmap> done) {
        String key = key(s, px);
        if (key == null) {
            done.accept(null);
            return;
        }
        Bitmap hit = memory.get(key);
        if (hit != null) {
            done.accept(hit);
            return;
        }
        workers.execute(() -> {
            Bitmap b = decode(s, px);
            if (b != null) memory.put(key, b);
            main.post(() -> done.accept(b));
        });
    }

    /** Keeps the saved Home's artwork on disk by address, with the playlist to borrow a cover from if it is gone. */
    public void keepHomeArt(java.util.Map<String, String> art) {
        saver.execute(() -> {
            homeArt.mkdirs();
            java.util.Set<String> wanted = new java.util.HashSet<>();
            boolean complete = true;
            for (java.util.Map.Entry<String, String> e : art.entrySet()) {
                String url = e.getKey();
                File file = homeFile(url);
                wanted.add(file.getName());
                if (file.exists()) continue;
                byte[] bytes = request(url);
                if (bytes == GONE && e.getValue() != null) bytes = firstCover(e.getValue());
                if (bytes == null || !write(file, bytes)) complete = false;
            }
            File[] old = homeArt.listFiles();
            if (complete && old != null) for (File f : old) if (!wanted.contains(f.getName())) f.delete();
        });
    }

    private byte[] firstCover(String playlist) {
        try {
            for (com.example.akplayer.online.Section s : YouTube.browse(playlist, null).sections)
                for (com.example.akplayer.online.OnlineItem item : s.items)
                    if (item.thumbnail != null) return request(YouTube.sized(item.thumbnail, 256));
            return GONE;
        } catch (Exception e) {
            return null;
        }
    }

    private File homeFile(String url) {
        return new File(homeArt, okio.ByteString.encodeUtf8(url).sha1().hex());
    }

    private static boolean write(File file, byte[] bytes) {
        File part = new File(file.getPath() + ".part");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
            out.write(bytes);
        } catch (Exception e) {
            part.delete();
            return false;
        }
        return part.renameTo(file);
    }

    private interface Decoder {
        Bitmap run();
    }

    private void bind(ImageView view, String key, Decoder decoder) {
        view.setTag(R.id.art_key, key);
        if (key == null) {
            view.setImageDrawable(null);
            return;
        }
        Bitmap hit = memory.get(key);
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        view.setImageDrawable(null);
        run(view, key, decoder, 0);
    }

    // A failed download is retried a few times, since a busy start-up can drop some of them.
    private void run(ImageView view, String key, Decoder decoder, int attempt) {
        workers.execute(() -> {
            if (!key.equals(view.getTag(R.id.art_key))) return;
            Bitmap b = null;
            try {
                b = decoder.run();
            } catch (Throwable e) {
                android.util.Log.w("Art", "decode failed " + key, e);
            }
            if (b == null) {
                android.util.Log.w("Art", "no image (try " + (attempt + 1) + ") " + key);
                if (attempt < RETRIES && !key.startsWith("local:"))
                    main.postDelayed(() -> {
                        if (key.equals(view.getTag(R.id.art_key))) run(view, key, decoder, attempt + 1);
                    }, 1500L << attempt);
                return;
            }
            memory.put(key, b);
            Bitmap result = b;
            main.post(() -> {
                if (key.equals(view.getTag(R.id.art_key))) view.setImageBitmap(result);
            });
        });
    }

    private static final int RETRIES = 3;

    // An empty file records a song without embedded art, so its file is not opened again.
    private static void keep(File file, Bitmap b) {
        File dir = file.getParentFile();
        if (dir != null) dir.mkdirs();
        File part = new File(file.getPath() + ".part");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
            if (b != null) b.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } catch (Exception e) {
            part.delete();
            return;
        }
        if (!part.renameTo(file)) part.delete();
    }

    private Bitmap decode(Song s, int px) {
        if (s.online()) return online(s, px, true);
        File saved = s.uri == null ? null : new File(context.getCacheDir(), "local-art/" + s.id + "-" + px + ".jpg");
        Bitmap embedded = null;
        if (saved != null && saved.exists()) {
            if (saved.length() > 0) embedded = BitmapFactory.decodeFile(saved.getPath());
        } else {
            embedded = embedded(s, px);
            if (saved != null) keep(saved, embedded);
        }
        if (embedded != null) return embedded;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                Uri album = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, s.albumId);
                return context.getContentResolver().loadThumbnail(album, new Size(px, px), null);
            }
            Uri art = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), s.albumId);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(art)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            BitmapFactory.Options options = sampled(bounds, px);
            try (InputStream in = context.getContentResolver().openInputStream(art)) {
                return BitmapFactory.decodeStream(in, null, options);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private Bitmap embedded(Song s, int px) {
        if (s.uri == null) return null;
        android.media.MediaMetadataRetriever retriever = new android.media.MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, s.uri);
            byte[] bytes = retriever.getEmbeddedPicture();
            if (bytes == null) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, sampled(bounds, px));
            return b == null ? null : square(b);
        } catch (Exception e) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    private Bitmap online(Song s, int px, boolean crop) {
        File saved = OfflineExtras.artFile(context, s.videoId);
        if (saved != null) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(saved.getPath(), bounds);
            Bitmap b = BitmapFactory.decodeFile(saved.getPath(), sampled(bounds, px));
            if (b != null) {
                boolean video = s.artUrl != null && s.artUrl.contains("ytimg.com");
                return shape(video ? trimBars(b) : b, crop);
            }
        }
        return fetch(YouTube.sized(s.artUrl, px), px, crop);
    }

    private Bitmap fetch(String url, int px, boolean crop) {
        if (url == null) return null;
        java.util.regex.Matcher video = java.util.regex.Pattern.compile("ytimg\\.com/vi(?:_webp)?/([\\w-]{11})/(?:hq|sd|mq)?default").matcher(url);
        if (px >= 300 && video.find()) {
            Bitmap sharp = download("https://i.ytimg.com/vi/" + video.group(1) + "/maxresdefault.jpg", px);
            if (sharp != null) return shape(trimBars(sharp), crop);
        }
        Bitmap b = download(url, px);
        return b == null ? null : shape(url.contains("ytimg.com") ? trimBars(b) : b, crop);
    }

    private Bitmap download(String url, int px) {
        File saved = homeFile(url);
        if (saved.exists()) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(saved.getPath(), bounds);
            Bitmap b = BitmapFactory.decodeFile(saved.getPath(), sampled(bounds, px));
            if (b != null) return b;
        }
        byte[] bytes = request(url);
        if (bytes == null || bytes == GONE) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, sampled(bounds, px));
    }

    // Saved as an empty file, so a picture the server no longer has is not asked for again.
    private static final byte[] GONE = new byte[0];

    private byte[] request(String url) {
        try (Response response = http.newCall(new Request.Builder().url(url).cacheControl(ANY_AGE).build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                android.util.Log.w("Art", "HTTP " + response.code() + " " + url);
                return response.code() == 404 || response.code() == 410 ? GONE : null;
            }
            return response.body().bytes();
        } catch (Exception e) {
            android.util.Log.w("Art", "download failed " + url + ": " + e);
            return null;
        }
    }

    private static Bitmap shape(Bitmap b, boolean crop) {
        return crop ? square(b) : b;
    }

    private static Bitmap square(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        if (w == h) return b;
        int side = Math.min(w, h);
        return Bitmap.createBitmap(b, (w - side) / 2, (h - side) / 2, side, side);
    }

    // Video thumbnails often carry black letterbox bars above and below the frame.
    private static Bitmap trimBars(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int top = 0, bottom = 0;
        while (top < h / 4 && darkRow(b, top)) top++;
        while (bottom < h / 4 && darkRow(b, h - 1 - bottom)) bottom++;
        int bar = Math.min(top, bottom);
        if (bar < h / 50) return b;
        return Bitmap.createBitmap(b, 0, bar, w, h - bar * 2);
    }

    private static boolean darkRow(Bitmap b, int y) {
        int w = b.getWidth(), step = Math.max(1, w / 64), samples = 0, dark = 0;
        for (int x = 0; x < w; x += step) {
            int c = b.getPixel(x, y);
            samples++;
            if (((c >> 16) & 0xff) <= 32 && ((c >> 8) & 0xff) <= 32 && (c & 0xff) <= 32) dark++;
        }
        return dark * 5 >= samples * 4;
    }

    private static BitmapFactory.Options sampled(BitmapFactory.Options bounds, int px) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px)
            sample *= 2;
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return options;
    }
}
