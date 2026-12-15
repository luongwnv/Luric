package com.example.akplayer.online

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Last loaded copy of online pages, kept on disk so a page opens at once and refreshes quietly.
 */
object PageCache {
    private const val FRESH_MS = 10 * 60 * 1000L
    private var dir: File? = null
    private val memory = object : LinkedHashMap<String, Entry>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 40
    }

    private class Entry(val json: String, val savedAt: Long)

    @JvmStatic
    fun init(context: Context) {
        if (dir == null) dir = File(context.filesDir, "page_cache").apply { mkdirs() }
    }

    @JvmStatic
    fun page(key: String): Page? = entry(key)?.let { runCatching { readPage(JSONObject(it.json)) }.getOrNull() }

    @JvmStatic
    fun sections(key: String): List<Section>? = entry(key)?.let { runCatching { readSections(JSONArray(it.json)) }.getOrNull() }

    @JvmStatic
    fun isFresh(key: String): Boolean = entry(key)?.let { System.currentTimeMillis() - it.savedAt < FRESH_MS } ?: false

    /** Saves the page and says whether it differs from the copy that was there. */
    @JvmStatic
    fun putPage(key: String, page: Page): Boolean = put(key, writePage(page).toString())

    @JvmStatic
    fun putSections(key: String, sections: List<Section>): Boolean = put(key, writeSections(sections).toString())

    @Synchronized
    private fun entry(key: String): Entry? {
        memory[key]?.let { return it }
        val f = file(key) ?: return null
        if (!f.exists()) return null
        val e = runCatching { Entry(f.readText(), f.lastModified()) }.getOrNull() ?: return null
        memory[key] = e
        return e
    }

    @Synchronized
    private fun put(key: String, json: String): Boolean {
        val old = entry(key)
        val e = Entry(json, System.currentTimeMillis())
        memory[key] = e
        file(key)?.let { f ->
            runCatching {
                val tmp = File(f.path + ".tmp")
                tmp.writeText(json)
                tmp.renameTo(f)
            }
        }
        return old?.json != json
    }

    private fun file(key: String): File? {
        val d = dir ?: return null
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(d, "$hash.json")
    }

    private fun writePage(p: Page) = JSONObject()
        .put("title", p.title).put("subtitle", p.subtitle).putOpt("thumbnail", p.thumbnail)
        .put("sections", writeSections(p.sections))

    private fun readPage(o: JSONObject) = Page(
        o.optString("title"), o.optString("subtitle"), o.str("thumbnail"), readSections(o.getJSONArray("sections"))
    )

    private fun writeSections(list: List<Section>) = JSONArray().apply {
        for (s in list) put(
            JSONObject().put("title", s.title).put("carousel", s.carousel).put("rows", s.rows)
                .putOpt("moreBrowseId", s.moreBrowseId).putOpt("moreParams", s.moreParams)
                .put("items", JSONArray().apply { for (i in s.items) put(writeItem(i)) })
        )
    }

    private fun readSections(a: JSONArray) = (0 until a.length()).map { n ->
        val o = a.getJSONObject(n)
        val items = o.getJSONArray("items")
        Section(
            o.optString("title"), (0 until items.length()).map { readItem(items.getJSONObject(it)) },
            o.optBoolean("carousel"), o.optBoolean("rows"), o.str("moreBrowseId"), o.str("moreParams")
        )
    }

    private fun writeItem(i: OnlineItem) = JSONObject()
        .put("type", i.type).putOpt("videoId", i.videoId).putOpt("browseId", i.browseId).putOpt("params", i.params)
        .put("title", i.title).put("subtitle", i.subtitle).putOpt("artist", i.artist).putOpt("artistId", i.artistId)
        .putOpt("album", i.album).putOpt("albumId", i.albumId).put("durationMs", i.durationMs)
        .putOpt("thumbnail", i.thumbnail).putOpt("playlistId", i.playlistId)

    private fun readItem(o: JSONObject) = OnlineItem(
        o.optString("type"), o.str("videoId"), o.str("browseId"), o.str("params"), o.optString("title"),
        o.optString("subtitle"), o.str("artist"), o.str("artistId"), o.str("album"), o.str("albumId"),
        o.optLong("durationMs"), o.str("thumbnail"), o.str("playlistId")
    )

    private fun JSONObject.str(name: String): String? = if (isNull(name)) null else optString(name)
}
