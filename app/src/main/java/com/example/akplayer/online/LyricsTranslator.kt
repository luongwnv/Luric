package com.example.akplayer.online

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object LyricsTranslator {
    private val json = Json { ignoreUnknownKeys = true }
    private val memory = ConcurrentHashMap<String, List<String>>()
    private const val DISK_CAP = 400

    @JvmStatic
    fun dir(filesDir: File): File = File(filesDir, "translations")

    // Translates each line to [target]. Returns a list aligned 1:1 with [texts]; blank lines stay blank.
    // Keyed by the lyric text itself, so one translation is shared across sources, streaming and downloads.
    @JvmStatic
    fun translate(texts: List<String>, target: String, cacheDir: File?): List<String>? {
        if (target.isBlank() || texts.isEmpty()) return null
        val stamp = key(texts, target)
        memory[stamp]?.let { return it }
        val wanted = texts.indices.filter { texts[it].isNotBlank() }
        if (wanted.isEmpty()) return null
        val file = cacheDir?.let { File(it, "$stamp.json") }
        if (file != null && file.exists()) {
            readDisk(file, texts.size)?.let { memory[stamp] = it; return it }
        }
        val src = wanted.map { texts[it] }
        val resolved: List<String>
        val reliable: Boolean
        try {
            // Lines already in the target's own script need no translation. The rest are translated as a block,
            // but a block auto-detects as one language, so lines of another language come back unchanged. Those
            // are gathered and translated again as their own block, a couple of passes covering lyrics that mix
            // two foreign languages (for example Japanese and English).
            val candIdx = src.indices.filter { !inTargetScript(src[it], target) }
            val res = MutableList(src.size) { "" }
            var ok = true
            var remaining: List<Int> = candIdx
            var pass = 0
            while (remaining.isNotEmpty() && pass < 3) {
                pass++
                val batch = batchTranslate(remaining.map { src[it] }, target)
                if (batch == null) {
                    ok = false
                    break
                }
                val next = ArrayList<Int>()
                remaining.forEachIndexed { j, idx ->
                    val t = batch.second.getOrElse(j) { "" }
                    if (sameText(src[idx], t)) next.add(idx) else res[idx] = t
                }
                if (next.size == remaining.size) break
                remaining = next
            }
            resolved = res
            reliable = ok
        } catch (e: Throwable) {
            TrackLog.w("Lyrics", "translate failed", e)
            return null
        }
        val full = MutableList(texts.size) { "" }
        for (k in wanted.indices) full[wanted[k]] = resolved.getOrElse(k) { "" }
        // Only remember a run that finished without network failures, so a partial result is retried next time.
        if (reliable) {
            memory[stamp] = full
            if (file != null) writeDisk(file, texts.size, full)
        }
        return full
    }

    private val strip = Regex("[\\s\\p{P}\\p{S}]+")

    private fun base(lang: String) = lang.substringBefore('-').lowercase()

    private fun sameText(a: String, b: String): Boolean {
        if (b.isEmpty()) return true
        return a.lowercase().replace(strip, "") == b.lowercase().replace(strip, "")
    }

    private fun key(texts: List<String>, target: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val hash = md.digest(texts.joinToString("\n").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$hash.$target.t7"
    }

    private fun readDisk(file: File, count: Int): List<String>? {
        return try {
            val o = json.parseToJsonElement(file.readText()) as? kotlinx.serialization.json.JsonObject
                ?: return null
            val n = o["n"]?.jsonPrimitive?.content?.toIntOrNull() ?: return null
            if (n != count) return null
            val arr = o["t"] as? JsonArray ?: return null
            arr.map { it.jsonPrimitive.content }
        } catch (e: Throwable) {
            null
        }
    }

    private fun writeDisk(file: File, count: Int, lines: List<String>) {
        try {
            file.parentFile?.mkdirs()
            val root = buildJsonObject {
                put("n", count)
                putJsonArray("t") { lines.forEach { add(JsonPrimitive(it)) } }
            }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) tmp.delete()
            prune(file.parentFile)
        } catch (e: Throwable) {
            TrackLog.w("Lyrics", "translation cache write failed", e)
        }
    }

    private fun prune(dir: File?) {
        val files = dir?.listFiles { f -> f.name.endsWith(".json") } ?: return
        if (files.size <= DISK_CAP) return
        files.sortBy { it.lastModified() }
        for (k in 0 until files.size - DISK_CAP) files[k].delete()
    }

    // Translates the whole block in chunks; returns the detected source language and the aligned lines.
    private fun batchTranslate(src: List<String>, target: String): Pair<String, List<String>>? {
        var det = ""
        val out = ArrayList<String>(src.size)
        var i = 0
        while (i < src.size) {
            val chunk = ArrayList<String>()
            var budget = 0
            while (i < src.size && (chunk.isEmpty() || budget + src[i].length + 1 < 1100)) {
                chunk.add(src[i]); budget += src[i].length + 1; i++
            }
            val root = call(chunk.joinToString("\n"), target) ?: return null
            if (det.isEmpty()) det = detected(root)
            val parts = translationOf(root).split("\n")
            for (k in chunk.indices) out.add(parts.getOrElse(k) { "" }.trim())
        }
        return det to out
    }

    private val VIET = Regex(
        "[ăâđêôơưàáảãạằắẳẵặầấẩẫậèéẻẽẹềếểễệìíỉĩịòóỏõọồốổỗộờớởỡợùúủũụừứửữựỳýỷỹỵ]",
        RegexOption.IGNORE_CASE
    )

    // Cheap check that a line is already in the target's own script, so no request is needed to skip it.
    private fun inTargetScript(line: String, target: String): Boolean {
        val hasLatin = line.any { it in 'a'..'z' || it in 'A'..'Z' }
        return when (base(target)) {
            "vi" -> VIET.containsMatchIn(line)
            "zh" -> !hasLatin && line.any { it in '\u4e00'..'\u9fff' }
            "ja" -> line.any { it in '\u3040'..'\u30ff' }
            "ko" -> line.any { it in '\uac00'..'\ud7a3' }
            "th" -> line.any { it in '\u0e00'..'\u0e7f' }
            "ru" -> !hasLatin && line.any { it in '\u0400'..'\u04ff' }
            else -> false
        }
    }

    private fun call(q: String, target: String): JsonArray? {
        val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", target)
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", q)
            .build()
        val body = fetch(url.toString()) ?: return null
        return json.parseToJsonElement(body) as? JsonArray
    }

    private fun translationOf(root: JsonArray): String {
        val segments = root.getOrNull(0) as? JsonArray ?: return ""
        val sb = StringBuilder()
        for (segment in segments) {
            val a = segment as? JsonArray ?: continue
            sb.append(a.getOrNull(0)?.jsonPrimitive?.content ?: "")
        }
        return sb.toString()
    }

    private fun detected(root: JsonArray): String =
        (root.getOrNull(2) as? JsonPrimitive)?.content ?: ""

    private fun fetch(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", "Luric/2.0").build()
        Http.api.newCall(request).execute().use { r ->
            return if (r.isSuccessful) r.body?.string() else null
        }
    }
}
