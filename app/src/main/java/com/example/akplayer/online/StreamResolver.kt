package com.example.akplayer.online

import android.content.Context
import android.os.SystemClock
import com.example.akplayer.online.Parser.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object StreamResolver {
    private const val TAG = "Stream"

    class Stream(
        @JvmField val url: String,
        @JvmField val kbps: Int,
        @JvmField val mimeType: String,
        @JvmField val loudnessDb: Double?,
        @JvmField val headers: Map<String, String>,
        @JvmField val engine: String,
    ) {
        val codec: String
            get() = if (mimeType.contains("opus")) "OPUS" else if (mimeType.contains("mp4a")) "AAC" else mimeType.substringAfter(
                '/'
            ).substringBefore(';').uppercase()
        val label: String get() = "$codec ${kbps}K"
    }

    class UnplayableException(reason: String) : IOException(reason)

    fun interface ProgressListener {
        fun onProgress(fraction: Float)
    }

    private val CLIENTS = listOf(
        PlayerClient.ANDROID_VR,
        PlayerClient.ANDROID_MUSIC,
        PlayerClient.ANDROID_VR_LEGACY,
        PlayerClient.IOS,
        PlayerClient.IOS_RECENT,
    )

    private const val URL_TTL_MS = 20 * 60 * 1000L
    private const val UNPLAYABLE_TTL_MS = 10 * 60 * 1000L
    private const val STAND_DOWN_MS = 10 * 60 * 1000L
    private const val ENGINE_RETRY_MS = 5 * 60 * 1000L
    private const val INNERTUBEX_TIMEOUT_MS = 15_000L
    private const val PROBE_RANGE_BYTES = 2L * 1024 * 1024
    private const val PROBE_READ_BYTES = 16L * 1024

    @Volatile
    @JvmStatic
    var maxKbps: Int = 999
    @Volatile
    @JvmStatic
    var aacOnly: Boolean = false
    private val aacTracks = ConcurrentHashMap.newKeySet<String>()

    @JvmStatic
    fun needsAac(videoId: String) = aacOnly || videoId in aacTracks

    @JvmStatic
    fun useAac(videoId: String) {
        aacTracks += videoId
        recent.remove(videoId)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recent = ConcurrentHashMap<String, Pair<Stream, Long>>()
    private val inFlight = ConcurrentHashMap<String, Deferred<Stream>>()
    private val unplayable = ConcurrentHashMap<String, Pair<String, Long>>()
    private val trackMetadata = ConcurrentHashMap<String, TrackMetadata>()
    private val standDown = ConcurrentHashMap<String, Long>()
    @Volatile
    private var preferred: PlayerClient? = null
    @Volatile
    private var ownLeads = false
    @Volatile
    private var switchedAt = 0L
    @Volatile
    private var initialized = false

    private data class TrackMetadata(val title: String, val artist: String, val durationMs: Long)

    @JvmStatic
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        ExtensionManager.init(context)
        InnerTubeXResolver.init(context)
    }

    @JvmStatic
    fun registerTrack(videoId: String, title: String?, artist: String?, durationMs: Long) {
        trackMetadata[videoId] = TrackMetadata(title.orEmpty(), artist.orEmpty(), durationMs)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun resolve(videoId: String): Stream {
        cached(videoId)?.let { return it }
        unplayable[videoId]?.let { (reason, at) ->
            if (SystemClock.elapsedRealtime() - at < UNPLAYABLE_TTL_MS) throw UnplayableException(
                reason
            ) else unplayable.remove(videoId)
        }
        return try {
            runBlocking { coalesced(videoId).await() }
        } catch (e: CancellationException) {
            throw IOException("Resolve cancelled", e)
        }
    }

    /** Resolves a one-off download at the provider quality selected by the user. */
    @JvmStatic
    @Throws(IOException::class)
    fun resolve(videoId: String, qualityId: String?): Stream {
        if (qualityId.isNullOrBlank()) return resolve(videoId)
        cached(videoId, qualityId)?.let { return it }
        return try {
            runBlocking { coalesced(videoId, qualityId).await() }
        } catch (e: CancellationException) {
            throw IOException("Resolve cancelled", e)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun resolveForDownload(videoId: String, qualityId: String?, listener: ProgressListener): Stream {
        val quality = qualityId?.takeIf { it.isNotBlank() }
        if (quality == null) {
            cached(videoId)?.let { return it }
            unplayable[videoId]?.let { (reason, at) ->
                if (SystemClock.elapsedRealtime() - at < UNPLAYABLE_TTL_MS) throw UnplayableException(reason)
            }
        }
        return try {
            runBlocking {
                resolveUncached(videoId, quality?.let(::kbpsFor) ?: maxKbps, quality) { listener.onProgress(it) }
            }
        } catch (e: CancellationException) {
            throw IOException("Resolve cancelled", e)
        }
    }

    private fun kbpsFor(qualityId: String): Int = when (qualityId.uppercase()) {
        "LOW" -> 64
        "NORMAL", "MEDIUM" -> 128
        "HIGH", "LOSSLESS", "HI_RES_LOSSLESS", "DOLBY_ATMOS" -> 999
        else -> maxKbps
    }

    private fun keyFor(videoId: String, qualityId: String?) =
        if (qualityId.isNullOrBlank()) videoId else "$videoId|$qualityId"

    @JvmStatic
    @JvmOverloads
    fun cached(videoId: String, qualityId: String? = null): Stream? =
        recent[keyFor(videoId, qualityId)]?.takeIf { SystemClock.elapsedRealtime() - it.second < URL_TTL_MS }?.first

    @JvmStatic
    @JvmOverloads
    fun prefetch(videoId: String, qualityId: String? = null) {
        if (cached(videoId, qualityId) != null || inFlight.containsKey(keyFor(videoId, qualityId))) return
        scope.launch { runCatching { coalesced(videoId, qualityId).await() } }
    }

    @JvmStatic
    fun forgetAll() {
        recent.clear()
        unplayable.clear()
    }

    @JvmStatic
    fun invalidate(videoId: String) {
        recent.remove(videoId)?.first?.let { InnerTubeXResolver.onRefused(it.url) }
        recent.keys.removeAll { it.startsWith("$videoId|") }
        unplayable.remove(videoId)
    }

    @JvmStatic
    fun loudnessDb(videoId: String): Double? = recent[videoId]?.first?.loudnessDb

    private fun coalesced(videoId: String, qualityId: String? = null): Deferred<Stream> {
        val key = keyFor(videoId, qualityId)
        inFlight[key]?.let { return it }
        val quality = qualityId?.takeIf { it.isNotBlank() }
        val walk = scope.async(start = CoroutineStart.LAZY) { resolveUncached(videoId, quality?.let(::kbpsFor), quality) }
        val running = inFlight.putIfAbsent(key, walk)
        if (running != null) {
            walk.cancel(); return running
        }
        walk.invokeOnCompletion { inFlight.remove(key, walk) }
        walk.start()
        return walk
    }

    private suspend fun resolveUncached(
        videoId: String,
        requestedKbps: Int? = null,
        qualityId: String? = null,
        onProgress: ((Float) -> Unit)? = null,
    ): Stream {
        val start = SystemClock.elapsedRealtime()
        val effectiveMaxKbps = requestedKbps ?: maxKbps
        if (ownLeads && start - switchedAt > ENGINE_RETRY_MS) ownLeads = false
        val metadata = trackMetadata[videoId]
        val extension: () -> Stream? = {
            try {
                ExtensionManager.resolveStream(
                    videoId,
                    metadata?.title,
                    metadata?.artist,
                    metadata?.durationMs ?: 0L,
                    effectiveMaxKbps,
                    qualityId,
                    onProgress
                )
            } catch (e: Exception) {
                TrackLog.w(TAG, "Extension providers failed for $videoId: ${e.message}")
                null
            }
        }
        val itx: suspend () -> Stream? = { innerTubeX(videoId, effectiveMaxKbps) }
        val own: suspend () -> Stream? = { walk(videoId, effectiveMaxKbps) }
        val first = if (ownLeads) own else itx
        val second = if (ownLeads) itx else own
        val stream = try {
            if (videoId.startsWith("ext:")) {
                extension() ?: throw IOException("No installed extension could resolve this track")
            } else {
                var unavailableReason: String? = null
                val builtIn = try {
                    first()?.also { onEngineWorked(first === own) }
                        ?: second()?.also { onEngineWorked(second === own) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: YouTube.UnplayableException) {
                    if (e.isPermanent) unavailableReason = e.reason
                    null
                }
                builtIn ?: extension() ?: run {
                    val reason = unavailableReason
                    if (reason != null) {
                        unplayable[videoId] = reason to SystemClock.elapsedRealtime()
                        throw UnplayableException(reason)
                    }
                    throw IOException("No stream could be opened for this track")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: YouTube.UnplayableException) {
            throw UnplayableException(e.reason)
        } catch (e: LinkageError) {
            throw IOException("Stream resolution cannot run on this device: $e", e)
        }
        if (onProgress == null) recent[keyFor(videoId, qualityId)] = stream to SystemClock.elapsedRealtime()
        TrackLog.d(
            TAG,
            "resolved $videoId via ${stream.engine} ${stream.label} in ${SystemClock.elapsedRealtime() - start}ms"
        )
        return stream
    }

    private fun onEngineWorked(own: Boolean) {
        if (own != ownLeads) switchedAt = SystemClock.elapsedRealtime()
        ownLeads = own
    }

    private suspend fun innerTubeX(videoId: String, targetKbps: Int): Stream? {
        val skip = mutableSetOf<String>()
        repeat(3) {
            val found = try {
                withTimeoutOrNull(INNERTUBEX_TIMEOUT_MS) {
                    InnerTubeXResolver.extract(
                        videoId,
                        targetKbps,
                        skip,
                        needsAac(videoId)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                TrackLog.w(
                    TAG,
                    "InnerTubeX failed for $videoId: ${e.javaClass.simpleName}: ${e.message}"
                )
                return null
            } ?: return null
            if (probe(found.url, found.headers) == Probe.OK) {
                return Stream(
                    found.url,
                    found.kbps,
                    found.mimeType,
                    found.loudnessDb,
                    found.headers,
                    "InnerTubeX ${found.clientName}"
                )
            }
            InnerTubeXResolver.exclude(videoId, found.profileId)
            skip += found.profileId
        }
        return null
    }

    private class Format(val url: String, val itag: Int, val kbps: Int, val mimeType: String) {
        val score: Double get() = kbps * if (mimeType.contains("opus")) 1.5 else 1.0
    }

    private fun clientOrder(): List<PlayerClient> {
        val first = preferred ?: return CLIENTS
        return listOf(first) + CLIENTS.filterNot { it == first }
    }

    private fun walk(videoId: String, targetKbps: Int): Stream? {
        YouTube.ensureVisitorData()
        var freshVisitor = false
        for (client in clientOrder()) {
            val key = "${client.clientName}@${client.clientVersion}"
            if ((standDown[key] ?: 0L) > SystemClock.elapsedRealtime()) continue
            try {
                val response = try {
                    YouTube.player(videoId, client)
                } catch (e: YouTube.UnplayableException) {
                    if (e.isPermanent) throw e
                    if (e.looksLikeBotCheck && !freshVisitor) {
                        freshVisitor = true
                        YouTube.ensureVisitorData(refresh = true)
                        YouTube.player(videoId, client)
                    } else throw e
                }
                val loudness = (response["playerConfig"] as? JsonObject)?.let {
                    (it["audioConfig"] as? JsonObject)?.str("loudnessDb")?.toDoubleOrNull()
                }
                for (format in rank(response, needsAac(videoId), targetKbps)) {
                    val headers = client.mediaHeaders()
                    when (probe(format.url, headers)) {
                        Probe.OK -> {
                            preferred = client
                            return Stream(
                                format.url,
                                format.kbps,
                                format.mimeType,
                                loudness,
                                headers,
                                client.clientName
                            )
                        }

                        Probe.REFUSED -> {
                            standDown[key] = SystemClock.elapsedRealtime() + STAND_DOWN_MS; break
                        }

                        Probe.UNREACHABLE -> Unit
                    }
                }
            } catch (e: YouTube.UnplayableException) {
                if (e.isPermanent) throw e
                if (e.looksLikeBotCheck) standDown[key] =
                    SystemClock.elapsedRealtime() + STAND_DOWN_MS
                TrackLog.w(TAG, "${client.clientName} refused $videoId: ${e.reason}")
            } catch (e: Exception) {
                TrackLog.w(TAG, "${client.clientName} failed for $videoId: ${e.message}")
            }
        }
        return null
    }

    private fun rank(response: JsonObject, aac: Boolean, targetKbps: Int): List<Format> {
        val formats =
            ((response["streamingData"] as? JsonObject)?.get("adaptiveFormats") as? JsonArray).orEmpty()
                .mapNotNull { it as? JsonObject }
                .filter { it.str("mimeType")?.startsWith("audio/") == true }
                .mapNotNull { f ->
                    val url = f.str("url") ?: return@mapNotNull null
                    Format(
                        url,
                        f.str("itag")?.toIntOrNull() ?: 0,
                        (f.str("bitrate")?.toIntOrNull() ?: 0) / 1000,
                        f.str("mimeType").orEmpty()
                    )
                }
        val usable = if (aac) formats.filter { it.mimeType.contains("mp4a") } else formats
        val (within, over) = usable.partition { it.kbps <= targetKbps }
        return within.sortedByDescending { it.score } + over.sortedBy { it.kbps }
    }

    private enum class Probe { OK, REFUSED, UNREACHABLE }

    private val prober by lazy { Http.client.newBuilder().callTimeout(6, TimeUnit.SECONDS).build() }

    private fun probe(url: String, headers: Map<String, String>): Probe {
        val builder = Request.Builder().url(url).header("Range", "bytes=0-${PROBE_RANGE_BYTES - 1}")
        headers.forEach { (k, v) -> builder.header(k, v) }
        return try {
            prober.newCall(builder.build()).execute().use { response ->
                when {
                    response.code in setOf(403, 404, 410) -> Probe.REFUSED
                    response.code !in 200..299 && response.code != 416 -> Probe.UNREACHABLE
                    response.header("Content-Type")?.startsWith("audio/") != true -> Probe.REFUSED
                    response.body?.source()?.request(PROBE_READ_BYTES) != true -> Probe.UNREACHABLE
                    else -> Probe.OK
                }
            }
        } catch (e: Exception) {
            TrackLog.w(TAG, "probe failed: ${e.message}")
            Probe.UNREACHABLE
        }
    }
}
