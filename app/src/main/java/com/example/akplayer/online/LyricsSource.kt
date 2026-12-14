package com.example.akplayer.online

import com.example.akplayer.online.Parser.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

object LyricsSource {
    private const val BASE = "https://lrclib.net/api"
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, Lyrics>()
    private val LINE = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val NONE = Lyrics(emptyList(), false, null)

    const val AUTO = "AUTO"
    const val YOUTUBE = "YOUTUBE"
    const val LRCLIB = "LRCLIB"

    @JvmStatic
    fun find(videoId: String?, title: String, artist: String?, durationMs: Long, source: String): Lyrics? {
        val youtube = if (source == LRCLIB || videoId == null) null else cache["yt|$videoId"]
            ?: runCatching { YouTube.lyrics(videoId) }
                .onFailure { TrackLog.w("Lyrics", "youtube failed", it) }
                .getOrNull()?.also { cache["yt|$videoId"] = it }
        val needLrclib = (source != YOUTUBE || videoId == null) && youtube?.synced != true
        val lrclib = if (!needLrclib) null else runCatching { find(title, artist, durationMs) }
            .onFailure { TrackLog.w("Lyrics", "lrclib failed", it) }.getOrNull()
        val picked = youtube?.takeIf { it.synced } ?: lrclib?.takeIf { it.synced } ?: youtube ?: lrclib
        TrackLog.d("Lyrics", "source=$source video=$videoId youtube=${youtube?.synced} lrclib=${lrclib?.synced} picked=${picked?.synced}")
        return picked
    }

    @JvmStatic
    fun find(title: String, artist: String?, durationMs: Long): Lyrics? {
        val key = "$title|$artist|${durationMs / 2000}"
        cache[key]?.let { return it.takeIf { l -> l !== NONE } }
        val cleanTitle = clean(title)
        val cleanArtist = artist?.split(",", "&", " x ", " feat", " ft.")?.firstOrNull()?.trim()
        val exact = runCatching {
            if (cleanArtist.isNullOrBlank()) null else {
                val url = "$BASE/get".toHttpUrl().newBuilder()
                    .addQueryParameter("track_name", cleanTitle)
                    .addQueryParameter("artist_name", cleanArtist)
                    .apply {
                        if (durationMs > 0) addQueryParameter(
                            "duration",
                            (durationMs / 1000).toString()
                        )
                    }
                    .build()
                fetch(url.toString())?.let { json.parseToJsonElement(it) as? JsonObject }
            }
        }.getOrNull()
        var loose = false
        val picked = exact?.takeIf { usable(it) } ?: runCatching {
            val url = "$BASE/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", listOfNotNull(cleanTitle, cleanArtist).joinToString(" "))
                .build()
            val results =
                fetch(url.toString())?.let { json.parseToJsonElement(it) as? JsonArray }.orEmpty()
                    .mapNotNull { it as? JsonObject }
            val target = durationMs / 1000.0
            fun gap(o: JsonObject) = if (target > 0) kotlin.math.abs(
                (o.str("duration")?.toDoubleOrNull() ?: 0.0) - target
            ) else 0.0

            val usableResults = results.filter { usable(it) }
            usableResults.sortedWith(compareByDescending<JsonObject> {
                !it.str("syncedLyrics").isNullOrBlank()
            }.thenBy { gap(it) })
                .firstOrNull { gap(it) < 8 }
                ?: usableResults.filter { gap(it) < 90 }.minByOrNull { gap(it) }
                    ?.also { loose = true }
        }.onFailure { TrackLog.w("Lyrics", "search failed", it) }.getOrNull()
        val lyrics = picked?.let {
            if (loose) unsynced(it) else parse(
                it.str("syncedLyrics"),
                it.str("plainLyrics")
            )
        }
        if (lyrics == null) TrackLog.d(
            "Lyrics",
            "miss title=$title artist=$artist duration=$durationMs exact=${exact != null}"
        )
        cache[key] = lyrics ?: NONE
        return lyrics
    }

    private fun unsynced(o: JsonObject): Lyrics? {
        val plain = o.str("plainLyrics")?.takeIf { it.isNotBlank() }
            ?: o.str("syncedLyrics")?.lines()?.joinToString("\n") { it.replace(LINE, "").trim() }
        return parse(null, plain)
    }

    private fun usable(o: JsonObject) =
        !o.str("syncedLyrics").isNullOrBlank() || !o.str("plainLyrics").isNullOrBlank()

    private fun fetch(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", "Luric/2.0").build()
        Http.api.newCall(request).execute()
            .use { r -> return if (r.isSuccessful) r.body?.string() else null }
    }

    private fun clean(title: String) = title
        .replace(
            Regex(
                """\s*[(\[](official|lyrics?|audio|mv|m/v|video|visualizer|hd|4k)[^)\]]*[)\]]""",
                RegexOption.IGNORE_CASE
            ), ""
        )
        .trim()

    @JvmStatic
    fun parse(synced: String?, plain: String?): Lyrics? {
        if (!synced.isNullOrBlank()) {
            val lines = ArrayList<LyricLine>()
            for (raw in synced.lines()) {
                val stamps = LINE.findAll(raw).toList()
                if (stamps.isEmpty()) continue
                val text = raw.substring(stamps.last().range.last + 1).trim()
                for (m in stamps) {
                    val frac = m.groupValues[3]
                    val ms = when (frac.length) {
                        0 -> 0; 1 -> frac.toInt() * 100; 2 -> frac.toInt() * 10; else -> frac.take(3)
                            .toInt()
                    }
                    lines += LyricLine(
                        m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + ms,
                        text
                    )
                }
            }
            lines.sortBy { it.timeMs }
            if (lines.isNotEmpty()) return Lyrics(lines, true, plain)
        }
        if (!plain.isNullOrBlank()) return Lyrics(
            plain.lines().map { LyricLine(-1, it) },
            false,
            plain
        )
        return null
    }
}
