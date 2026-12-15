package com.example.akplayer.online

import com.example.akplayer.online.Parser.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Song charts by country from Apple's public feeds, matched to YouTube Music for playback. */
object AppleCharts {
    const val PREFIX = "APPLE:"
    private const val TOP = 50
    private const val GENRE_TOP = 25

    private class Entry(val title: String, val artist: String, val art: String?)

    private val GENRES = listOf(
        14 to "Pop", 18 to "Hip-Hop/Rap", 15 to "R&B/Soul", 17 to "Dance",
        7 to "Electronic", 21 to "Rock", 20 to "Alternative", 51 to "K-Pop",
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val feeds = ConcurrentHashMap<String, Pair<Long, List<Entry>>>()
    private val matches = ConcurrentHashMap<String, OnlineItem>()
    private const val FEED_TTL_MS = 60 * 60 * 1000L

    /** A shelf of song charts for the country, or null when Apple has none. */
    fun section(country: String): Section? {
        val cc = country.lowercase()
        if (cc == "zz") return null
        val pool = Executors.newFixedThreadPool(4)
        try {
            val top = pool.submit<List<Entry>> { runCatching { top(cc) }.getOrDefault(emptyList()) }
            val genres = GENRES.map { (id, name) ->
                Triple(id, name, pool.submit<List<Entry>> { runCatching { genre(cc, id) }.getOrDefault(emptyList()) })
            }
            val items = ArrayList<OnlineItem>()
            top.get(20, TimeUnit.SECONDS).takeIf { it.isNotEmpty() }?.let {
                items += tile("${PREFIX}top:$cc", "Top Songs", it)
            }
            for ((id, name, f) in genres) {
                val list = runCatching { f.get(20, TimeUnit.SECONDS) }.getOrDefault(emptyList())
                if (list.size >= 5) items += tile("${PREFIX}genre:$cc:$id", "Top $name", list)
            }
            return if (items.isEmpty()) null else Section("Song charts", items, true)
        } finally {
            pool.shutdown()
        }
    }

    fun page(id: String): Page {
        val parts = id.removePrefix(PREFIX).split(":")
        val cc = parts.getOrNull(1) ?: throw IllegalArgumentException(id)
        val (entries, title) = when (parts[0]) {
            "top" -> top(cc) to "Top Songs"
            else -> {
                val gid = parts.getOrNull(2)?.toIntOrNull() ?: throw IllegalArgumentException(id)
                genre(cc, gid) to "Top " + (GENRES.firstOrNull { it.first == gid }?.second ?: "Songs")
            }
        }
        val items = match(entries)
        if (items.isEmpty()) throw java.io.IOException("No songs could be matched")
        return Page(title, "Chart", entries.firstOrNull()?.art, listOf(Section("", items, false)))
    }

    private fun tile(id: String, title: String, list: List<Entry>) = OnlineItem(
        OnlineItem.PLAYLIST, null, id, null, title, "Chart", null, null, null, null, 0, list.first().art, null
    )

    // Search runs a few at a time; songs YouTube Music cannot find are left out.
    private fun match(entries: List<Entry>): List<OnlineItem> {
        val pool = Executors.newFixedThreadPool(6)
        try {
            val jobs = entries.map { e -> pool.submit<OnlineItem?> { runCatching { find(e) }.getOrNull() } }
            return jobs.mapNotNull { runCatching { it.get(30, TimeUnit.SECONDS) }.getOrNull() }.distinctBy { it.videoId }
        } finally {
            pool.shutdown()
        }
    }

    private fun find(e: Entry): OnlineItem? {
        val key = "${e.title}|${e.artist}".lowercase()
        matches[key]?.let { return it }
        val hit = YouTube.search("${e.title} ${e.artist}", YouTube.FILTER_SONGS)
            .flatMap { it.items }.firstOrNull { it.isPlayable } ?: return null
        matches[key] = hit
        return hit
    }

    // The most-played feed is the better ranking but often answers empty; the store chart stands in for it.
    private fun top(cc: String) = cached("top:$cc") {
        runCatching { mostPlayed(cc) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: store(cc, null, TOP)
    }

    private fun mostPlayed(cc: String): List<Entry> {
        val feed = get("https://rss.marketingtools.apple.com/api/v2/$cc/music/most-played/$TOP/songs.json")["feed"] as? JsonObject
        return (feed?.get("results") as? JsonArray).orEmpty().mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            Entry(o.str("name") ?: return@mapNotNull null, o.str("artistName").orEmpty(), o.str("artworkUrl100")?.let(::bigArt))
        }.also { if (it.isEmpty()) throw java.io.IOException("Empty most-played feed") }
    }

    private fun genre(cc: String, id: Int) = cached("genre:$cc:$id") { store(cc, id, GENRE_TOP) }

    private fun store(cc: String, genre: Int?, limit: Int): List<Entry> {
        val feed = get("https://itunes.apple.com/$cc/rss/topsongs/limit=$limit" + (genre?.let { "/genre=$it" } ?: "") + "/json")["feed"] as? JsonObject
        val entry = feed?.get("entry")
        val list = when (entry) {
            is JsonArray -> entry.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(entry)
            else -> emptyList()
        }
        return list.mapNotNull { o ->
            val name = label(o["im:name"]) ?: return@mapNotNull null
            val art = (o["im:image"] as? JsonArray)?.lastOrNull()?.let { label(it) }?.let(::bigArt)
            Entry(name, label(o["im:artist"]).orEmpty(), art)
        }
    }

    private fun label(e: JsonElement?): String? = (e as? JsonObject)?.str("label")

    private fun bigArt(url: String) = url.replace(Regex("""/\d+x\d+bb\."""), "/600x600bb.")

    private fun cached(key: String, load: () -> List<Entry>): List<Entry> {
        feeds[key]?.takeIf { System.currentTimeMillis() - it.first < FEED_TTL_MS }?.let { return it.second }
        val list = load()
        if (list.isNotEmpty()) feeds[key] = System.currentTimeMillis() to list
        return list
    }

    // Apple's feeds now and then answer with an empty body, so try a few times.
    private fun get(url: String): JsonObject {
        var last: Exception? = null
        repeat(4) {
            try {
                Http.api.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val body = r.body?.string().orEmpty()
                    if (r.isSuccessful && body.isNotBlank()) return json.parseToJsonElement(body) as JsonObject
                }
            } catch (e: Exception) {
                last = e
            }
            Thread.sleep(400)
        }
        throw last ?: java.io.IOException("Empty answer from $url")
    }
}
