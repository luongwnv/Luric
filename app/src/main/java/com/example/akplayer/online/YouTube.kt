package com.example.akplayer.online

import com.example.akplayer.online.Parser.path
import com.example.akplayer.online.Parser.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object YouTube {
    private const val TAG = "YouTube"
    private const val MUSIC_BASE = "https://music.youtube.com/youtubei/v1"
    private const val YT_BASE = "https://www.youtube.com/youtubei/v1"
    private const val ORIGIN = "https://music.youtube.com"
    private const val WEB_REMIX_VERSION = "1.20260707.12.00"
    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

    const val FILTER_SONGS = "EgWKAQIIAWoQEAUQChAQEAQQAxAJEBUQEQ=="
    const val FILTER_VIDEOS = "EgWKAQIQAWoQEAUQChAQEAQQAxAJEBUQEQ=="
    const val FILTER_ALBUMS = "EgWKAQIYAWoQEAUQChAQEAQQAxAJEBUQEQ=="
    const val FILTER_ARTISTS = "EgWKAQIgAWoQEAUQChAQEAQQAxAJEBUQEQ=="
    const val FILTER_PLAYLISTS = "EgeKAQQoAEABahAQBRAKEBAQBBADEAkQFRAR"

    private val json = Json { ignoreUnknownKeys = true }
    private val JSON_TYPE = "application/json".toMediaType()

    @Volatile
    private var visitorData: String? = null
    private val pageCache = ConcurrentHashMap<String, Pair<Long, Page>>()
    private const val PAGE_TTL_MS = 10 * 60 * 1000L

    const val CHARTS = "FEmusic_charts"

    /** Country code for the charts, or null for the one YouTube picks. */
    @JvmStatic
    @Volatile
    var chartCountry: String? = null

    @JvmStatic
    @Volatile
    var chartCountries: List<ChartCountry> = emptyList()

    /** The country the last charts page was for, as YouTube reported it. */
    @JvmStatic
    @Volatile
    var chartShown: String? = null

    val language: String get() = Locale.getDefault().language.ifBlank { "en" }
    val region: String get() = Locale.getDefault().country.takeIf { it.length == 2 } ?: "US"

    @JvmStatic
    fun ensureVisitorData(refresh: Boolean = false): String? {
        if (!refresh && visitorData != null) return visitorData
        runCatching {
            val request = Request.Builder().url("https://www.youtube.com/sw.js_data")
                .header("User-Agent", WEB_USER_AGENT).build()
            Http.api.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                Regex("""Cg[A-Za-z0-9_%-]{40,}""").find(body)?.value
            }
        }.onFailure { TrackLog.w(TAG, "could not mint a visitor id: ${it.message}") }
            .getOrNull()?.let { visitorData = it }
        return visitorData
    }

    private fun music(
        endpoint: String,
        body: JsonObject.() -> Map<String, JsonElement>
    ): JsonObject {
        val visitor = visitorData
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", WEB_REMIX_VERSION)
                    put("hl", language)
                    put("gl", region)
                    visitor?.let { put("visitorData", it) }
                }
            }
        }
        val merged = JsonObject(payload + payload.body())
        val request = Request.Builder()
            .url("$MUSIC_BASE/$endpoint?prettyPrint=false")
            .post(merged.toString().toRequestBody(JSON_TYPE))
            .header("User-Agent", WEB_USER_AGENT)
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
            .apply { visitor?.let { header("X-Goog-Visitor-Id", it) } }
            .build()
        Http.api.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Server answered HTTP ${response.code}")
            return json.parseToJsonElement(response.body!!.string()) as JsonObject
        }
    }

    private fun args(vararg pairs: Pair<String, Any?>): Map<String, JsonElement> =
        pairs.mapNotNull { (k, v) ->
            when (v) {
                null -> null
                is String -> k to JsonPrimitive(v)
                is Boolean -> k to JsonPrimitive(v)
                is Number -> k to JsonPrimitive(v)
                else -> k to JsonPrimitive(v.toString())
            }
        }.toMap()

    @JvmStatic
    fun search(query: String, filter: String?): List<Section> {
        val response = music("search") { args("query" to query, "params" to filter) }
        return Parser.sections(response["contents"] ?: response)
    }

    @JvmStatic
    fun suggestions(input: String): List<String> {
        if (input.isBlank()) return emptyList()
        val response = music("music/get_search_suggestions") { args("input" to input) }
        return Parser.findAll(response, "searchSuggestionRenderer")
            .map { Parser.text(it["suggestion"]) }.filter { it.isNotBlank() }.distinct()
    }

    @JvmStatic
    fun home(): List<Section> {
        ensureVisitorData()
        val sections = ArrayList<Section>()
        runCatching { sections += homeFeed() }.onFailure { TrackLog.w(TAG, "home failed: ${it.message}") }
        runCatching {
            sections += browse(
                "FEmusic_charts",
                null
            ).sections.map { Section(it.title.ifBlank { "Charts" }, it.items, true, it.rows) }
        }
            .onFailure { TrackLog.w(TAG, "charts failed: ${it.message}") }
        if (sections.isEmpty()) throw IOException("Music service is unreachable")
        return sections.filter { s -> s.items.any { it.type != OnlineItem.CATEGORY } }
    }

    // The first home page holds only a few shelves; the rest arrive through continuations.
    private fun homeFeed(): List<Section> {
        var response = music("browse") { args("browseId" to "FEmusic_home") }
        val sections = ArrayList(Parser.sections(response["contents"] ?: response))
        repeat(HOME_PAGES) {
            val token = continuation(response) ?: return sections
            response = runCatching { music("browse") { args("continuation" to token) } }.getOrNull() ?: return sections
            sections += Parser.sections(response["continuationContents"] ?: return sections)
        }
        return sections
    }

    private const val HOME_PAGES = 6

    private fun continuation(response: JsonObject): String? {
        val root = response["continuationContents"] ?: response["contents"] ?: return null
        return Parser.find(root, "nextContinuationData", 0)?.let { Parser.findString(it, "continuation") }
            ?: Parser.find(root, "continuationCommand", 0)?.let { Parser.findString(it, "token") }
    }

    private fun readCountries(response: JsonObject) {
        val list = Parser.findAll(response, "musicMultiSelectMenuItemRenderer").mapNotNull { o ->
            val name = Parser.text(o["title"]).ifBlank { return@mapNotNull null }
            val key = o.str("formItemEntityKey") ?: return@mapNotNull null
            val raw = runCatching {
                String(java.util.Base64.getUrlDecoder().decode(key.replace("%3D", "").replace('+', '-').replace('/', '_')), Charsets.ISO_8859_1)
            }.getOrNull() ?: return@mapNotNull null
            Regex("""menu_\d+([A-Z]{2})""").find(raw)?.groupValues?.get(1)?.let { ChartCountry(name, it) }
        }.distinctBy { it.code }
        if (list.isEmpty()) return
        chartCountries = list
        val shown = Parser.find(response, "musicSortFilterButtonRenderer", 0)?.let { Parser.text(it["title"]) }
        chartShown = list.firstOrNull { it.name == shown }?.code ?: chartShown
    }

    @JvmStatic
    fun moods(): List<Section> = browse("FEmusic_moods_and_genres", null).sections

    /** The charts page with song charts from Apple added in front. */
    @JvmStatic
    fun charts(): Page {
        val page = browse(CHARTS, null)
        val country = chartCountry ?: chartShown ?: region
        val songs = runCatching { AppleCharts.section(country) }
            .onFailure { TrackLog.w(TAG, "song charts failed: ${it.message}") }.getOrNull() ?: return page
        return Page(page.title, page.subtitle, page.thumbnail, listOf(songs) + page.sections)
    }

    @JvmStatic
    fun browse(browseId: String, params: String?): Page {
        if (browseId.startsWith(AppleCharts.PREFIX)) {
            pageCache[browseId]?.takeIf { System.currentTimeMillis() - it.first < PAGE_TTL_MS }?.let { return it.second }
            return AppleCharts.page(browseId).also { pageCache[browseId] = System.currentTimeMillis() to it }
        }
        val country = if (browseId == CHARTS) chartCountry else null
        val key = "$browseId|$params" + (country?.let { "|$it" } ?: "")
        pageCache[key]?.takeIf { System.currentTimeMillis() - it.first < PAGE_TTL_MS }
            ?.let { return it.second }
        ensureVisitorData()
        val response = music("browse") {
            args("browseId" to browseId, "params" to params) + (country?.let {
                mapOf("formData" to buildJsonObject { putJsonArray("selectedValues") { add(it) } })
            } ?: emptyMap())
        }
        if (browseId == CHARTS) readCountries(response)
        val (title, subtitle, thumb) = Parser.header(response)
        var sections = Parser.sections(response["contents"] ?: response)
        if (browseId.startsWith("MPRE")) {
            val artist = Parser.headerArtist(response)
            sections = sections.map { s ->
                if (s.carousel) s else Section(
                    s.title,
                    s.items.map {
                        if (it.isPlayable) it.withDefaults(
                            thumb,
                            artist,
                            title,
                            browseId
                        ) else it
                    },
                    s.carousel,
                    s.rows,
                    s.moreBrowseId,
                    s.moreParams
                )
            }
        }
        val page = Page(title, subtitle, thumb, sections)
        pageCache[key] = System.currentTimeMillis() to page
        return page
    }

    @JvmStatic
    fun radio(videoId: String, playlistId: String?): List<OnlineItem> {
        ensureVisitorData()
        val response = music("next") {
            args(
                "videoId" to videoId,
                "playlistId" to (playlistId ?: "RDAMVM$videoId"),
                "isAudioOnly" to true,
                "enablePersistentPlaylistPanel" to true
            )
        }
        val panel = Parser.find(response, "playlistPanelRenderer", 0) ?: return emptyList()
        return Parser.sections(panel).flatMap { it.items }.filter { it.isPlayable }
    }

    @JvmStatic
    fun lyrics(videoId: String): Lyrics? {
        ensureVisitorData()
        val next = music("next") { args("videoId" to videoId, "isAudioOnly" to true) }
        val id = Regex("\"browseId\":\"(MPLYt[^\"]+)\"").find(next.toString())?.groupValues?.get(1)
            ?: return null
        val timed = runCatching {
            request("browse", PlayerClient.ANDROID_MUSIC) { put("browseId", id) }
                .path("contents", "elementRenderer", "newElement", "type", "componentType", "model", "timedLyricsModel", "lyricsData")
                ?.get("timedLyricsData") as? JsonArray
        }.onFailure { TrackLog.w(TAG, "timed lyrics failed: ${it.message}") }.getOrNull()
        val lines = timed.orEmpty().mapNotNull { it as? JsonObject }
        if (lines.isNotEmpty()) {
            val starts = lines.map { it.path("cueRange")?.str("startTimeMilliseconds")?.toLongOrNull() }
            val texts = lines.map { it.str("lyricLine").orEmpty() }
            val plain = texts.joinToString("\n")
            if (starts.all { it != null }) return Lyrics(
                texts.indices.map { LyricLine(starts[it]!!, texts[it]) }.sortedBy { it.timeMs },
                true,
                plain
            )
            return Lyrics(texts.map { LyricLine(-1, it) }, false, plain)
        }
        val page = music("browse") { args("browseId" to id) }
        val shelf = Parser.find(page, "musicDescriptionShelfRenderer", 0) ?: return null
        val runs = (shelf["description"] as? JsonObject)?.get("runs") as? JsonArray ?: return null
        val plain = runs.joinToString("") {
            ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content ?: ""
        }.takeIf { it.isNotBlank() } ?: return null
        return Lyrics(plain.lines().map { LyricLine(-1, it) }, false, plain)
    }

    class UnplayableException(val reason: String) : IOException("Track unavailable: $reason") {
        val looksLikeBotCheck: Boolean
            get() = !isAgeGate && listOf(
                "bot",
                "unusual traffic",
                "sign in",
                "login_required"
            ).any { reason.contains(it, true) }
        val isAgeGate: Boolean
            get() = listOf(
                "confirm your age",
                "age-restricted",
                "age restricted",
                "inappropriate for some users"
            ).any { reason.contains(it, true) }
        val isPermanent: Boolean
            get() = listOf(
                "not available in your country",
                "who has blocked it in your country",
                "removed by the uploader",
                "account associated with this video has been terminated",
                "private video",
                "members-only",
            ).any { reason.contains(it, true) }
    }

    private fun request(
        endpoint: String,
        client: PlayerClient,
        fields: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit
    ): JsonObject {
        val visitor = visitorData
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", client.clientName)
                    put("clientVersion", client.clientVersion)
                    client.osName?.let { put("osName", it) }
                    client.osVersion?.let { put("osVersion", it) }
                    client.deviceMake?.let { put("deviceMake", it) }
                    client.deviceModel?.let { put("deviceModel", it) }
                    client.androidSdkVersion?.let { put("androidSdkVersion", it.toInt()) }
                    put("hl", language)
                    put("gl", region)
                    visitor?.let { put("visitorData", it) }
                }
            }
            fields()
        }
        val base = if (client.usesMusicHost || endpoint != "player") MUSIC_BASE else YT_BASE
        val request = Request.Builder()
            .url("$base/$endpoint?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("User-Agent", client.userAgent)
            .header("X-YouTube-Client-Name", client.clientId)
            .header("X-YouTube-Client-Version", client.clientVersion)
            .apply {
                client.origin?.let { header("Origin", it) }
                client.referer?.let { header("Referer", it) }
                visitor?.let { header("X-Goog-Visitor-Id", it) }
            }
            .build()
        return Http.api.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("${client.clientName} answered HTTP ${r.code}")
            json.parseToJsonElement(r.body!!.string()) as JsonObject
        }
    }

    @JvmStatic
    fun player(videoId: String, client: PlayerClient): JsonObject {
        val response = request("player", client) {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val status = response.path("playabilityStatus")
        val state = status?.str("status")
        if (state != null && state != "OK") throw UnplayableException(status.str("reason") ?: state)
        return response
    }

    @JvmStatic
    fun sized(url: String?, px: Int): String? {
        if (url == null) return null
        if (url.contains("googleusercontent.com") || url.contains("ggpht.com")) {
            val slash = url.lastIndexOf('/')
            val eq = url.indexOf('=', slash + 1)
            val base = if (eq > slash) url.substring(0, eq) else url
            return "$base=w$px-h$px-p-l90-rj"
        }
        return url
    }
}
