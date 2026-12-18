package com.example.akplayer.playback;

import android.content.Context;

import com.example.akplayer.online.Http;
import com.example.akplayer.online.LyricLine;
import com.example.akplayer.online.Lyrics;
import com.example.akplayer.online.LyricsSource;
import com.example.akplayer.online.LyricsTranslator;
import com.example.akplayer.online.YouTube;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Request;
import okhttp3.Response;

/**
 * Artwork and lyrics kept next to a downloaded song so it shows them offline.
 */
public final class OfflineExtras {
    private static final Pattern VIDEO_THUMB = Pattern.compile("ytimg\\.com/vi(?:_webp)?/([\\w-]{11})/");

    private OfflineExtras() {
    }

    private static File dir(Context context) {
        File d = new File(context.getFilesDir(), "download_extras");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    public static File artFile(Context context, String videoId) {
        File f = new File(dir(context), videoId + ".jpg");
        return f.length() > 0 ? f : null;
    }

    private static File lyricsFile(Context context, String videoId) {
        return new File(dir(context), videoId + ".lyrics.json");
    }

    static boolean complete(Context context, Song s) {
        return artFile(context, s.videoId) != null && lyricsFile(context, s.videoId).exists();
    }

    static void save(Context context, Song s) {
        if (artFile(context, s.videoId) == null) saveArt(context, s);
        Lyrics lyrics = null;
        if (!lyricsFile(context, s.videoId).exists()) {
            try {
                lyrics = LyricsSource.find(s.videoId, s.title, s.artist, s.duration, LyricsSource.AUTO);
                saveLyrics(context, s.videoId, lyrics != null ? lyrics : new Lyrics(new ArrayList<>(), false, null), LyricsSource.AUTO);
            } catch (Exception ignored) {
            }
        } else {
            lyrics = lyrics(context, s.videoId);
        }
        pretranslate(context, lyrics);
    }

    // When the song is saved for offline and a translation language is on, translate now so it works offline later.
    private static void pretranslate(Context context, Lyrics lyrics) {
        if (lyrics == null || lyrics.lines.isEmpty()) return;
        String lang = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE)
                .getString("lyrics_translate_lang", "");
        if (lang == null || lang.isEmpty()) return;
        ArrayList<String> texts = new ArrayList<>(lyrics.lines.size());
        for (LyricLine line : lyrics.lines) texts.add(line.text);
        try {
            LyricsTranslator.translate(texts, lang, LyricsTranslator.dir(context.getFilesDir()));
        } catch (Throwable ignored) {
        }
    }

    static void delete(Context context, String videoId) {
        new File(dir(context), videoId + ".jpg").delete();
        lyricsFile(context, videoId).delete();
    }

    private static void saveArt(Context context, Song s) {
        if (s.artUrl == null) return;
        byte[] bytes = null;
        Matcher video = VIDEO_THUMB.matcher(s.artUrl);
        if (video.find()) bytes = fetch("https://i.ytimg.com/vi/" + video.group(1) + "/maxresdefault.jpg");
        if (bytes == null) bytes = fetch(YouTube.sized(s.artUrl, 544));
        if (bytes == null) return;
        write(new File(dir(context), s.videoId + ".jpg"), bytes);
    }

    private static byte[] fetch(String url) {
        try (Response r = Http.getClient().newCall(new Request.Builder().url(url).build()).execute()) {
            if (!r.isSuccessful() || r.body() == null) return null;
            byte[] b = r.body().bytes();
            return b.length > 0 ? b : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static void saveLyrics(Context context, String videoId, Lyrics lyrics, String source) {
        try {
            JSONObject o = new JSONObject();
            o.put("source", source);
            o.put("synced", lyrics.synced);
            if (lyrics.plain != null) o.put("plain", lyrics.plain);
            JSONArray lines = new JSONArray();
            for (LyricLine line : lyrics.lines) lines.put(new JSONArray().put(line.timeMs).put(line.text));
            o.put("lines", lines);
            write(lyricsFile(context, videoId), o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    public static String lyricsSource(Context context, String videoId) {
        JSONObject o = readLyrics(context, videoId);
        return o == null ? null : o.optString("source", LyricsSource.AUTO);
    }

    public static Lyrics lyrics(Context context, String videoId) {
        JSONObject o = readLyrics(context, videoId);
        if (o == null) return null;
        JSONArray a = o.optJSONArray("lines");
        if (a == null || a.length() == 0) return null;
        List<LyricLine> lines = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONArray l = a.optJSONArray(i);
            if (l != null) lines.add(new LyricLine(l.optLong(0, -1), l.optString(1, "")));
        }
        return new Lyrics(lines, o.optBoolean("synced"), o.has("plain") ? o.optString("plain") : null);
    }

    private static JSONObject readLyrics(Context context, String videoId) {
        File f = lyricsFile(context, videoId);
        if (!f.exists()) return null;
        try {
            return new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private static void write(File f, byte[] bytes) {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
        } catch (Exception e) {
            tmp.delete();
            return;
        }
        tmp.renameTo(f);
    }
}
