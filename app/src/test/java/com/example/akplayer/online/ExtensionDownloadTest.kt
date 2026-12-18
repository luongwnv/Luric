package com.example.akplayer.online

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ExtensionDownloadTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun segmentsAreConsumedInOrderWithBoundedParallelism() {
        val running = AtomicInteger()
        val peak = AtomicInteger()
        val out = mutableListOf<Int>()
        fetchInOrder(40, 4, { i ->
            peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            Thread.sleep(((i * 7) % 13 + 2).toLong())
            running.decrementAndGet()
            i
        }) { index, value ->
            assertEquals(index, value)
            out += value
        }
        assertEquals((0 until 40).toList(), out)
        assertTrue(peak.get() in 2..4)
    }

    @Test
    fun aFailedSegmentFailsTheTransfer() {
        val error = assertThrows(IOException::class.java) {
            fetchInOrder(10, 4, { if (it == 5) throw IOException("HTTP 403") else it }) { _, _ -> }
        }
        assertEquals("HTTP 403", error.message)
    }

    @Test
    fun defaultQualityStaysWithinTheAudioQualitySetting() {
        val bare = JsonObject(emptyMap())
        assertEquals("HI_RES_LOSSLESS", ExtensionManager.defaultScriptQuality(bare, 999))
        assertEquals("LOW", ExtensionManager.defaultScriptQuality(bare, 128))
        assertEquals("LOW", ExtensionManager.defaultScriptQuality(bare, 64))
        val options = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"qualityOptions":[{"id":"lossless"},{"id":"high"},{"id":"normal"},{"id":"low"}]}"""
        ).jsonObject
        assertEquals("normal", ExtensionManager.defaultScriptQuality(options, 128))
        assertEquals("low", ExtensionManager.defaultScriptQuality(options, 64))
        val lossyOnly = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"qualityOptions":[{"id":"HIGH"}]}"""
        ).jsonObject
        assertEquals("HIGH", ExtensionManager.defaultScriptQuality(lossyOnly, 64))
    }

    @Test
    fun onlyTheExtensionsOwnPrefixIsStripped() {
        assertEquals("69449730", ExtensionManager.bareTrackId("tidal-web", "tidal:69449730"))
        assertEquals("69449730", ExtensionManager.bareTrackId("tidal-web", "69449730"))
        assertEquals("deezer:123", ExtensionManager.bareTrackId("tidal-web", "deezer:123"))
        assertEquals("https://tidal.com/track/1", ExtensionManager.bareTrackId("tidal-web", "https://tidal.com/track/1"))
    }

    @Test
    fun aLocalSongHasNoPlaybackQualities() {
        assertTrue(ExtensionManager.playbackQualities(null).isEmpty())
        assertTrue(ExtensionManager.canPlayDirectly(null))
    }

    private fun resultIn(lane: String): JsonElement {
        val file = File(folder.root, "$lane-cache/track.m4a").apply {
            parentFile!!.mkdirs()
            writeText("audio")
        }
        return JsonObject(mapOf("url" to JsonPrimitive("file://${file.path}")))
    }

    private fun fileOf(result: JsonElement) = File(URI(result.jsonObject["url"]!!.jsonPrimitive.content))

    private fun joinWhileRunning(owner: String, joiner: String) {
        val shared = SharedExtensionResolves()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val first = CompletableFuture.supplyAsync {
            shared.resolve("k", owner, null) {
                calls.incrementAndGet()
                started.countDown()
                release.await()
                resultIn(owner)
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        var joinerThread: Thread? = null
        val second = CompletableFuture<JsonElement?>()
        joinerThread = Thread {
            second.complete(shared.resolve("k", joiner, null) { calls.incrementAndGet(); null })
        }.also { it.start() }
        while (joinerThread.state != Thread.State.WAITING) Thread.sleep(5)
        release.countDown()
        val ownerFile = fileOf(first.get(5, TimeUnit.SECONDS)!!)
        ownerFile.delete()
        val joinedFile = fileOf(second.get(5, TimeUnit.SECONDS)!!)
        assertEquals(1, calls.get())
        assertEquals("$joiner-cache", joinedFile.parentFile!!.name)
        assertNotEquals(ownerFile, joinedFile)
        assertEquals("audio", joinedFile.readText())
    }

    @Test
    fun downloadJoinsARunningPlaybackResolve() = joinWhileRunning("stream", "download")

    @Test
    fun playbackJoinsARunningDownloadAndSurvivesItsCleanup() = joinWhileRunning("download", "stream")

    @Test
    fun downloadReusesAFinishedPlaybackFile() {
        val shared = SharedExtensionResolves()
        shared.resolve("k", "stream", null) { resultIn("stream") }
        val result = shared.resolve("k", "download", null) { error("should not download again") }
        assertEquals("download-cache", fileOf(result!!).parentFile!!.name)
    }
}
