package com.example.akplayer.online

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal object Parser {

    private val SKIP = setOf(
        "menu", "overlay", "frameworkUpdates", "responseContext", "microformat", "trackingParams",
        "playerOverlays", "badges", "accessibility", "thumbnail", "thumbnailRenderer", "buttons",
    )
    private val TYPE_LABELS = setOf(
        "song",
        "video",
        "album",
        "single",
        "ep",
        "artist",
        "playlist",
        "episode",
        "podcast",
        "profile",
        "station",
        "bài hát",
        "video nhạc",
        "đĩa đơn",
        "nghệ sĩ",
        "danh sách phát",
    )
    private val DURATION = Regex("""^\d{1,2}(:\d{2}){1,2}$""")
    private val COUNT = Regex("""^[\d.,]+\s*[KMBkmbN]?\s+\S+.*$""")
    private val ENTITY = Regex("""&#(\d+);""")
    private val SOURCE = Regex("""^YouTube(\s.*)?$""", RegexOption.IGNORE_CASE)

    private class Builder(val title: String, val carousel: Boolean) {
        val items = mutableListOf<OnlineItem>()
        var rows = false
        var more: JsonObject? = null
    }

    fun sections(root: JsonElement): List<Section> {
        val out = mutableListOf<Builder>()
        walk(root, null, out)
        val seen = HashSet<String>()
        return out.mapNotNull { b ->
            val items = b.items.filter {
                seen.add(
                    b.title + "|" + (it.videoId ?: (it.browseId + "|" + it.params + "|" + it.title))
                )
            }
            if (items.isEmpty()) null else Section(
                b.title,
                items,
                b.carousel,
                b.carousel && b.rows,
                b.more?.str("browseId"),
                b.more?.str("params")
            )
        }
    }

    private fun walk(e: JsonElement?, current: Builder?, out: MutableList<Builder>) {
        when (e) {
            is JsonArray -> e.forEach { walk(it, current, out) }
            is JsonObject -> for ((k, v) in e) {
                if (k in SKIP) continue
                val o = v as? JsonObject
                when (k) {
                    "musicCarouselShelfRenderer" -> {
                        val b = Builder(
                            text(
                                o.path(
                                    "header",
                                    "musicCarouselShelfBasicHeaderRenderer",
                                    "title"
                                )
                            ), true
                        )
                        b.more = o.path(
                            "header",
                            "musicCarouselShelfBasicHeaderRenderer",
                            "moreContentButton",
                            "buttonRenderer",
                            "navigationEndpoint",
                            "browseEndpoint"
                        )
                        out += b
                        walk(o?.get("contents"), b, out)
                    }

                    "musicShelfRenderer", "musicPlaylistShelfRenderer" -> {
                        val b = Builder(text(o?.get("title")), false)
                        b.more = o.path("bottomEndpoint", "browseEndpoint") ?: titleBrowse(o)
                        out += b
                        walk(o?.get("contents"), b, out)
                    }

                    "gridRenderer" -> {
                        val b =
                            Builder(text(o.path("header", "gridHeaderRenderer", "title")), false)
                        out += b
                        walk(o?.get("items"), b, out)
                    }

                    "musicCardShelfRenderer" -> {
                        val b = Builder("", false)
                        out += b
                        val top = card(o)
                        top?.let { b.items += it }
                        walk(o?.get("contents"), b, out)
                        if (top?.type == OnlineItem.ARTIST) {
                            val named = b.items.map {
                                if (it.isPlayable && it.artistId == null) it.copyArtist(
                                    top.title,
                                    top.browseId
                                ) else it
                            }
                            b.items.clear(); b.items += named
                        }
                    }

                    "musicResponsiveListItemRenderer" -> listItem(o)?.let {
                        val b = target(current, out); b.items += it; b.rows = true
                    }

                    "musicTwoRowItemRenderer" -> twoRow(o)?.let { target(current, out).items += it }
                    "playlistPanelVideoRenderer" -> panel(o)?.let {
                        target(
                            current,
                            out
                        ).items += it
                    }

                    "musicNavigationButtonRenderer" -> category(o)?.let {
                        target(
                            current,
                            out
                        ).items += it
                    }

                    else -> walk(v, current, out)
                }
            }

            else -> Unit
        }
    }

    private fun target(current: Builder?, out: MutableList<Builder>): Builder {
        if (current != null) return current
        val last = out.lastOrNull()
        if (last != null && last.title.isEmpty() && !last.carousel) return last
        return Builder("", false).also { out += it }
    }

    private fun listItem(r: JsonObject?): OnlineItem? {
        r ?: return null
        val columns = (r["flexColumns"] as? JsonArray).orEmpty().map {
            runs(it.path("musicResponsiveListItemFlexColumnRenderer", "text"))
        }
        val titleRuns = columns.firstOrNull().orEmpty()
        val title = decode(titleRuns.joinToString("") { it.str("text").orEmpty() })
        if (title.isBlank()) return null
        val rest = columns.drop(1).filter { it.isNotEmpty() }
        val subRuns = rest.flatMapIndexed { i, col -> if (i == 0) col else listOf(sep()) + col }
        val watch =
            titleRuns.firstNotNullOfOrNull { it.path("navigationEndpoint", "watchEndpoint") }
                ?: r.path(
                    "overlay",
                    "musicItemThumbnailOverlayRenderer",
                    "content",
                    "musicPlayButtonRenderer",
                    "playNavigationEndpoint",
                    "watchEndpoint"
                )
        val videoId = r.path("playlistItemData")?.str("videoId") ?: watch?.str("videoId")
        val browse = r.path("navigationEndpoint", "browseEndpoint")
        var duration = text(
            (r["fixedColumns"] as? JsonArray)?.firstOrNull()
                .path("musicResponsiveListItemFixedColumnRenderer", "text")
        )
        if (!DURATION.matches(duration)) duration =
            subRuns.map { it.str("text").orEmpty().trim() }.lastOrNull { DURATION.matches(it) }
                .orEmpty()
        return build(
            videoId,
            watch,
            browse,
            title,
            subRuns,
            thumbs(r["thumbnail"]),
            parseDuration(duration)
        )
    }

    private fun twoRow(r: JsonObject?): OnlineItem? {
        r ?: return null
        val title = text(r["title"])
        if (title.isBlank()) return null
        val nav = r["navigationEndpoint"] as? JsonObject
        val watch = nav?.path("watchEndpoint")
        val browse = nav?.path("browseEndpoint")
        return build(
            watch?.str("videoId"),
            watch,
            browse,
            title,
            runs(r["subtitle"]),
            thumbs(r["thumbnailRenderer"]),
            0
        )
    }

    private fun panel(r: JsonObject?): OnlineItem? {
        r ?: return null
        val videoId = r.str("videoId") ?: return null
        val title = text(r["title"])
        val byline = runs(r["longBylineText"]).ifEmpty { runs(r["shortBylineText"]) }
        return build(
            videoId,
            r.path("navigationEndpoint", "watchEndpoint"),
            null,
            title,
            byline,
            thumbs(r["thumbnail"]),
            parseDuration(text(r["lengthText"]))
        )
    }

    private fun category(r: JsonObject?): OnlineItem? {
        r ?: return null
        val browse = r.path("clickCommand", "browseEndpoint") ?: return null
        val title = text(r["buttonText"])
        return OnlineItem(
            OnlineItem.CATEGORY,
            null,
            browse.str("browseId"),
            browse.str("params"),
            title,
            "",
            null,
            null,
            null,
            null,
            0,
            null,
            null
        )
    }

    private fun card(r: JsonObject?): OnlineItem? {
        r ?: return null
        val titleRuns = runs(r["title"])
        val title = titleRuns.joinToString("") { it.str("text").orEmpty() }
        if (title.isBlank()) return null
        val nav = titleRuns.firstNotNullOfOrNull { it["navigationEndpoint"] as? JsonObject }
            ?: r.path("onTap")
        val watch = nav?.path("watchEndpoint")
        val browse = nav?.path("browseEndpoint")
        return build(
            watch?.str("videoId"),
            watch,
            browse,
            title,
            runs(r["subtitle"]),
            thumbs(r["thumbnail"]),
            0
        )
    }

    private fun build(
        videoId: String?, watch: JsonObject?, browse: JsonObject?, title: String,
        subRuns: List<JsonObject>, thumbnail: String?, durationMs: Long,
    ): OnlineItem? {
        val browseId = browse?.str("browseId")
        if (videoId == null && browseId == null) return null
        val pageType = browse?.path(
            "browseEndpointContextSupportedConfigs",
            "browseEndpointContextMusicConfig"
        )?.str("pageType").orEmpty()
        val videoType =
            watch?.path("watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig")
                ?.str("musicVideoType").orEmpty()
        val type = when {
            videoId != null -> if (videoType.endsWith("_OMV") || videoType.endsWith("_UGC")) OnlineItem.VIDEO else OnlineItem.SONG
            pageType.endsWith("ALBUM") || browseId!!.startsWith("MPRE") -> OnlineItem.ALBUM
            pageType.endsWith("ARTIST") || pageType.endsWith("USER_CHANNEL") || browseId.startsWith(
                "UC"
            ) -> OnlineItem.ARTIST

            else -> OnlineItem.PLAYLIST
        }
        val artistRuns = subRuns.filter { run ->
            val id = run.path("navigationEndpoint", "browseEndpoint")?.str("browseId").orEmpty()
            id.startsWith("UC") || id.startsWith("FEmusic_library_privately_owned_artist")
        }
        val albumRun = subRuns.firstOrNull {
            it.path("navigationEndpoint", "browseEndpoint")?.str("browseId")
                ?.startsWith("MPRE") == true
        }
        val parts = decode(subRuns.joinToString("") { it.str("text").orEmpty() })
            .split(" \u2022 ", " \u00b7 ").map { it.trim() }.filter { it.isNotEmpty() }
        val cleaned = parts.filterIndexed { i, p ->
            !(i == 0 && p.lowercase() in TYPE_LABELS) && !SOURCE.matches(p)
        }
        val artist = decode(artistRuns.joinToString(", ") { it.str("text").orEmpty() }).ifBlank {
            if (videoId != null) cleaned.firstOrNull { !DURATION.matches(it) && !COUNT.matches(it) } else null
        }
        val playlistId = watch?.str("playlistId")
        return OnlineItem(
            type,
            videoId,
            browseId,
            browse?.str("params"),
            title,
            cleaned.joinToString("  -  "),
            artist,
            artistRuns.firstOrNull()?.path("navigationEndpoint", "browseEndpoint")?.str("browseId"),
            albumRun?.str("text"),
            albumRun?.path("navigationEndpoint", "browseEndpoint")?.str("browseId"),
            durationMs,
            thumbnail,
            playlistId,
        )
    }

    private val HEADERS = listOf(
        "musicResponsiveHeaderRenderer",
        "musicImmersiveHeaderRenderer",
        "musicVisualHeaderRenderer",
        "musicDetailHeaderRenderer",
        "musicEditablePlaylistDetailHeaderRenderer",
        "musicHeaderRenderer",
    )

    fun header(root: JsonElement): Triple<String, String, String?> {
        val h = HEADERS.firstNotNullOfOrNull { find(root, it, 0) } ?: return Triple("", "", null)
        val title = text(h["title"])
        val strap = text(h["straplineTextOne"])
        val sub = text(h["subtitle"])
        val subtitle = listOf(strap, sub).flatMap { it.split(" \u2022 ") }.map { it.trim() }
            .filter { it.isNotBlank() && !SOURCE.matches(it) }.joinToString("  -  ")
        return Triple(title, subtitle, largestThumb(h))
    }

    fun headerArtist(root: JsonElement): String? {
        val h = find(root, "musicResponsiveHeaderRenderer", 0) ?: return null
        return text(h["straplineTextOne"]).ifBlank { null }
    }

    fun find(e: JsonElement?, key: String, depth: Int): JsonObject? {
        if (depth > 18) return null
        return when (e) {
            is JsonObject -> (e[key] as? JsonObject) ?: e.values.firstNotNullOfOrNull {
                find(
                    it,
                    key,
                    depth + 1
                )
            }

            is JsonArray -> e.firstNotNullOfOrNull { find(it, key, depth + 1) }
            else -> null
        }
    }

    fun findAll(
        e: JsonElement?,
        key: String,
        out: MutableList<JsonObject> = mutableListOf()
    ): MutableList<JsonObject> {
        when (e) {
            is JsonObject -> for ((k, v) in e) {
                if (k == key && v is JsonObject) out += v else findAll(v, key, out)
            }

            is JsonArray -> e.forEach { findAll(it, key, out) }
            else -> Unit
        }
        return out
    }

    fun findString(e: JsonElement?, key: String): String? = when (e) {
        is JsonObject -> (e[key] as? JsonPrimitive)?.contentOrNull
            ?: e.values.firstNotNullOfOrNull { findString(it, key) }

        is JsonArray -> e.firstNotNullOfOrNull { findString(it, key) }
        else -> null
    }

    private fun largestThumb(e: JsonElement?): String? {
        val lists = mutableListOf<JsonArray>()
        fun collect(x: JsonElement?) {
            when (x) {
                is JsonObject -> for ((k, v) in x) {
                    if (k == "thumbnails" && v is JsonArray) lists += v else collect(v)
                }

                is JsonArray -> x.forEach { collect(it) }
                else -> Unit
            }
        }
        collect(e)
        return lists.flatten().mapNotNull { it as? JsonObject }
            .maxByOrNull { (it.str("width")?.toIntOrNull() ?: 0) }?.str("url")
    }

    private fun thumbs(e: JsonElement?): String? = largestThumb(e)

    fun runs(e: JsonElement?): List<JsonObject> =
        ((e as? JsonObject)?.get("runs") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    fun text(e: JsonElement?): String {
        val o = e as? JsonObject ?: return ""
        val r = runs(o)
        val raw = if (r.isNotEmpty()) r.joinToString("") {
            it.str("text").orEmpty()
        } else o.str("simpleText").orEmpty()
        return decode(raw)
    }

    fun decode(s: String): String = if (!s.contains("&#")) s else ENTITY.replace(s) { m ->
        m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
    }

    private fun OnlineItem.copyArtist(name: String, id: String?) = OnlineItem(
        type,
        videoId,
        browseId,
        params,
        title,
        subtitle,
        name,
        id,
        album,
        albumId,
        durationMs,
        thumbnail,
        playlistId,
    )

    private fun sep() = JsonObject(mapOf("text" to JsonPrimitive(" • ")))

    fun parseDuration(s: String): Long {
        if (!DURATION.matches(s.trim())) return 0
        return s.trim().split(":").fold(0L) { acc, p -> acc * 60 + (p.toLongOrNull() ?: 0) } * 1000
    }

    fun JsonElement?.path(vararg keys: String): JsonObject? {
        var cur: JsonElement? = this
        for (k in keys) cur = (cur as? JsonObject)?.get(k) ?: return null
        return cur as? JsonObject
    }

    private fun titleBrowse(o: JsonObject?): JsonObject? =
        ((o?.get("title") as? JsonObject)?.get("runs") as? JsonArray)?.firstNotNullOfOrNull {
            it.path(
                "navigationEndpoint",
                "browseEndpoint"
            )
        }

    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
