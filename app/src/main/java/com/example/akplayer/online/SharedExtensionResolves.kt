package com.example.akplayer.online

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

internal class SharedExtensionResolves {
    private class Waiter(val lane: String) {
        val result = CompletableFuture<JsonElement?>()
    }

    private class Running {
        val listeners = CopyOnWriteArrayList<(Float) -> Unit>()
        val waiters = mutableListOf<Waiter>()
    }

    private val running = HashMap<String, Running>()
    private val streamed = ConcurrentHashMap<String, JsonElement>()

    fun resolve(
        key: String,
        lane: String,
        onProgress: ((Float) -> Unit)?,
        block: ((Float) -> Unit) -> JsonElement?,
    ): JsonElement? {
        if (lane == "download") streamed[key]?.let { done ->
            adoptOrNull(done, lane)?.let { return it }
            streamed.remove(key, done)
        }
        var waiter: Waiter? = null
        val entry = synchronized(running) {
            val existing = running[key]
            if (existing != null) waiter = Waiter(lane).also { existing.waiters += it }
            (existing ?: Running().also { running[key] = it }).also { r -> onProgress?.let(r.listeners::add) }
        }
        waiter?.let {
            return try {
                it.result.get() ?: resolve(key, lane, onProgress, block)
            } finally {
                onProgress?.let(entry.listeners::remove)
            }
        }
        var result: JsonElement? = null
        try {
            result = block { fraction -> entry.listeners.forEach { it(fraction) } }
            return result
        } finally {
            val waiters = synchronized(running) {
                running.remove(key)
                entry.waiters.toList()
            }
            result?.let { if (lane == "stream" && fileOf(it) != null) streamed[key] = it }
            // Copies are made before the owner returns, because a download owner deletes its file.
            waiters.forEach { w -> w.result.complete(result?.let { adoptOrNull(it, w.lane) }) }
        }
    }

    private fun fileOf(result: JsonElement): File? {
        val url = ((result as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: return null
        if (!url.startsWith("file://")) return null
        return runCatching { File(java.net.URI(url)) }.getOrNull()
    }

    private fun adoptOrNull(result: JsonElement, lane: String): JsonElement? = runCatching {
        val file = fileOf(result) ?: return result
        if (!file.isFile) return null
        val directory = file.parentFile ?: return result
        if (directory.name !in LANE_DIRECTORIES || directory.name == "$lane-cache") return result
        val target = File(File(directory.parentFile, "$lane-cache").apply { mkdirs() }, file.name)
        val partial = File.createTempFile("shared-", ".partial", target.parentFile)
        try {
            file.copyTo(partial, overwrite = true)
            check(partial.renameTo(target))
        } finally {
            partial.delete()
        }
        JsonObject((result as JsonObject) + mapOf("url" to JsonPrimitive("file://${target.path}"), "file_path" to JsonPrimitive(target.path)))
    }.getOrNull()

    private companion object {
        val LANE_DIRECTORIES = setOf("stream-cache", "download-cache")
    }
}
