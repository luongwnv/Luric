package com.example.akplayer.playback;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Favorites, downloads, playlists and listening history, kept as JSON in preferences.
 */
public final class OnlineStore {
    private static final int HISTORY_LIMIT = 60;
    private final SharedPreferences prefs;
    private final java.util.Map<String, List<Song>> parsed = new java.util.HashMap<>();

    OnlineStore(Context context) {
        prefs = context.getSharedPreferences("online_store", Context.MODE_PRIVATE);
    }

    public List<Song> favorites() {
        return read("favorites");
    }

    public List<Song> history() {
        return read("history");
    }

    boolean isFavorite(Song s) {
        for (Song f : favorites()) if (f.videoId.equals(s.videoId)) return true;
        return false;
    }

    void toggleFavorite(Song s) {
        List<Song> list = favorites();
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--)
            if (list.get(i).videoId.equals(s.videoId)) {
                list.remove(i);
                removed = true;
            }
        if (!removed) list.add(0, s);
        write("favorites", list);
    }

    public List<Song> downloads() {
        return read("downloads");
    }

    void addDownload(Song s) {
        List<Song> list = downloads();
        for (int i = list.size() - 1; i >= 0; i--)
            if (list.get(i).videoId.equals(s.videoId)) list.remove(i);
        list.add(0, s);
        write("downloads", list);
    }

    void removeDownload(String videoId) {
        List<Song> list = downloads();
        for (int i = list.size() - 1; i >= 0; i--)
            if (list.get(i).videoId.equals(videoId)) list.remove(i);
        write("downloads", list);
    }

    void played(Song s) {
        List<Song> list = history();
        for (int i = list.size() - 1; i >= 0; i--)
            if (list.get(i).videoId.equals(s.videoId)) list.remove(i);
        list.add(0, s);
        while (list.size() > HISTORY_LIMIT) list.remove(list.size() - 1);
        write("history", list);
    }

    public static final class Playlist {
        public String id, name;
        public final ArrayList<Song> songs = new ArrayList<>();
    }

    public List<Playlist> playlists() {
        ArrayList<Playlist> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs.getString("playlists", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                Playlist p = new Playlist();
                p.id = o.getString("id");
                p.name = o.optString("name", "Playlist");
                JSONArray songs = o.optJSONArray("songs");
                if (songs != null) for (int j = 0; j < songs.length(); j++) {
                    Song s = Song.fromJson(songs.getJSONObject(j));
                    if (s.videoId != null || s.uri != null) p.songs.add(s);
                }
                out.add(p);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    public Playlist playlist(String id) {
        for (Playlist p : playlists()) if (p.id.equals(id)) return p;
        return null;
    }

    public String createPlaylist(String name, List<Song> songs) {
        List<Playlist> all = playlists();
        Playlist p = new Playlist();
        p.id = java.util.UUID.randomUUID().toString();
        p.name = name;
        for (Song s : songs) if (!contains(p, s)) p.songs.add(s);
        all.add(0, p);
        writePlaylists(all);
        return p.id;
    }

    public int addToPlaylist(String id, List<Song> songs) {
        List<Playlist> all = playlists();
        int added = 0;
        for (Playlist p : all)
            if (p.id.equals(id)) for (Song s : songs)
                if (!contains(p, s)) {
                    p.songs.add(s);
                    added++;
                }
        writePlaylists(all);
        return added;
    }

    public void editPlaylist(String id, java.util.function.Consumer<Playlist> edit) {
        List<Playlist> all = playlists();
        for (Playlist p : all) if (p.id.equals(id)) edit.accept(p);
        writePlaylists(all);
    }

    public void deletePlaylist(String id) {
        List<Playlist> all = playlists();
        for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).id.equals(id)) all.remove(i);
        writePlaylists(all);
    }

    private static boolean contains(Playlist p, Song s) {
        for (Song x : p.songs) if (x.key().equals(s.key())) return true;
        return false;
    }

    private void writePlaylists(List<Playlist> all) {
        JSONArray array = new JSONArray();
        try {
            for (Playlist p : all) {
                JSONArray songs = new JSONArray();
                for (Song s : p.songs) songs.put(s.toJson());
                array.put(new JSONObject().put("id", p.id).put("name", p.name).put("songs", songs));
            }
        } catch (JSONException ignored) {
        }
        prefs.edit().putString("playlists", array.toString()).apply();
    }

    private synchronized List<Song> read(String key) {
        List<Song> cached = parsed.get(key);
        if (cached != null) return new ArrayList<>(cached);
        ArrayList<Song> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < array.length(); i++) {
                Song s = Song.fromJson(array.getJSONObject(i));
                if (s.videoId != null) out.add(s);
            }
        } catch (JSONException ignored) {
        }
        parsed.put(key, new ArrayList<>(out));
        return out;
    }

    private synchronized void write(String key, List<Song> list) {
        parsed.put(key, new ArrayList<>(list));
        JSONArray array = new JSONArray();
        for (Song s : list) array.put(s.toJson());
        prefs.edit().putString(key, array.toString()).apply();
    }
}
