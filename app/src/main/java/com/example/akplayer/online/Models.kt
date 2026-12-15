package com.example.akplayer.online

class OnlineItem(
    @JvmField val type: String,
    @JvmField val videoId: String?,
    @JvmField val browseId: String?,
    @JvmField val params: String?,
    @JvmField val title: String,
    @JvmField val subtitle: String,
    @JvmField val artist: String?,
    @JvmField val artistId: String?,
    @JvmField val album: String?,
    @JvmField val albumId: String?,
    @JvmField val durationMs: Long,
    @JvmField val thumbnail: String?,
    @JvmField val playlistId: String?,
) {
    val isPlayable: Boolean get() = videoId != null

    fun withDefaults(
        thumb: String?,
        artistName: String?,
        albumTitle: String?,
        albumBrowseId: String?
    ) = OnlineItem(
        type, videoId, browseId, params, title, subtitle,
        artist ?: artistName, artistId, album ?: albumTitle, albumId ?: albumBrowseId, durationMs,
        thumbnail ?: thumb, playlistId,
    )

    companion object {
        const val SONG = "SONG"
        const val VIDEO = "VIDEO"
        const val ALBUM = "ALBUM"
        const val ARTIST = "ARTIST"
        const val PLAYLIST = "PLAYLIST"
        const val CATEGORY = "CATEGORY"
    }
}

class ChartCountry(@JvmField val name: String, @JvmField val code: String)

class Section @JvmOverloads constructor(
    @JvmField val title: String,
    @JvmField val items: List<OnlineItem>,
    @JvmField val carousel: Boolean,
    @JvmField val rows: Boolean = false,
    @JvmField val moreBrowseId: String? = null,
    @JvmField val moreParams: String? = null
)

class Page(
    @JvmField val title: String,
    @JvmField val subtitle: String,
    @JvmField val thumbnail: String?,
    @JvmField val sections: List<Section>,
) {
    fun songs(): List<OnlineItem> = sections.flatMap { it.items }.filter { it.isPlayable }
}

class LyricLine(@JvmField val timeMs: Long, @JvmField val text: String)

class Lyrics(
    @JvmField val lines: List<LyricLine>,
    @JvmField val synced: Boolean,
    @JvmField val plain: String?
) {
    fun indexAt(positionMs: Long): Int {
        if (!synced || lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                found = mid; lo = mid + 1
            } else hi = mid - 1
        }
        return found
    }
}
