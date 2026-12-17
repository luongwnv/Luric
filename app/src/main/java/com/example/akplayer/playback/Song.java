package com.example.akplayer.playback;

import android.net.Uri;

import com.example.akplayer.online.OnlineItem;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * One playable track: a local file (uri) or an online provider track (videoId).
 */
public final class Song {
    public long id, albumId, duration;
    public String title, artist, album;
    Uri uri;
    public String videoId, artUrl, artistId, albumBrowseId;

    public boolean online() {
        return videoId != null;
    }

    public String key() {
        return online() ? (videoId.startsWith("ext:") ? videoId : "yt:" + videoId) : String.valueOf(id);
    }

    public static Song from(OnlineItem item) {
        Song s = new Song();
        s.videoId = item.videoId;
        s.title = item.title;
        s.artist = item.artist != null ? item.artist : "Unknown artist";
        s.album = item.album != null ? item.album : "";
        s.duration = item.durationMs;
        s.artUrl = item.thumbnail;
        s.artistId = item.artistId;
        s.albumBrowseId = item.albumId;
        s.id = item.videoId == null ? 0 : item.videoId.hashCode();
        return s;
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("v", videoId).put("t", title).put("a", artist).put("al", album).put("d", duration)
                    .put("art", artUrl).put("aid", artistId).put("alid", albumBrowseId);
            if (videoId == null)
                o.put("id", id).put("albid", albumId).put("u", uri == null ? null : uri.toString());
        } catch (JSONException ignored) {
        }
        return o;
    }

    static Song fromJson(JSONObject o) {
        Song s = new Song();
        s.videoId = o.optString("v", null);
        s.title = o.optString("t", "");
        s.artist = o.optString("a", "Unknown artist");
        s.album = o.optString("al", "");
        s.duration = o.optLong("d", 0);
        s.artUrl = o.isNull("art") ? null : o.optString("art", null);
        s.artistId = o.isNull("aid") ? null : o.optString("aid", null);
        s.albumBrowseId = o.isNull("alid") ? null : o.optString("alid", null);
        s.id = s.videoId == null ? o.optLong("id", 0) : s.videoId.hashCode();
        s.albumId = o.optLong("albid", 0);
        String u = o.isNull("u") ? null : o.optString("u", null);
        if (u != null) s.uri = Uri.parse(u);
        return s;
    }
}
