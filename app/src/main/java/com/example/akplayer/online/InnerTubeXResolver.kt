package com.example.akplayer.online

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.innertubex.models.YouTubeLocale
import com.example.akplayer.online.potoken.PoTokenGenerator
import com.example.akplayer.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

object InnerTubeXResolver {

    private const val TAG = "InnerTubeX"

    class Extracted(
        val videoId: String,
        val url: String,
        val kbps: Int,
        val mimeType: String,
        val loudnessDb: Double?,
        val clientName: String,
        val profileId: String,
        val headers: Map<String, String>,
        val width: Int = 0,
        val height: Int = 0,
        val availableHeights: List<Int> = emptyList(),
    )

    private var prefs: SharedPreferences? = null
    private var poTokens: PoTokenGenerator? = null
    private var playerDir: File? = null
    private var warmup: Job? = null
    @Volatile
    private var warming = false

    fun init(context: Context) {
        val app = context.applicationContext
        prefs = app.getSharedPreferences("innertubex_player_config", Context.MODE_PRIVATE)
        poTokens = PoTokenGenerator(app)
        playerDir = File(app.filesDir, "innertubex_players").apply { mkdirs() }
        scope.launch {
            cipherService.setPreprocessedPlayerCache(::readPlayer, ::writePlayer)
            warm(WARM_DELAY_MS)
        }
    }

    private fun warm(delayMs: Long) {
        warmup?.cancel()
        warmup = scope.launch {
            delay(delayMs)
            val start = SystemClock.elapsedRealtime()
            val quiet = launch { while (true) { setJsPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); delay(500) } }
            warming = true
            runCatching {
                bindSession()
                extractor.prewarm()
            }.also {
                warming = false
                quiet.cancel()
                setJsPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
            }.onFailure { if (it is CancellationException) throw it }
                .onFailure { TrackLog.w(TAG, "warm-up failed: ${it.message}") }
                .onSuccess {
                    TrackLog.d(
                        TAG,
                        "warmed in ${SystemClock.elapsedRealtime() - start}ms"
                    )
                }
        }
    }

    // The library's JS engine thread is not ours to configure, so find it by name.
    private fun setJsPriority(priority: Int) {
        File("/proc/self/task").listFiles()?.forEach { task ->
            val name = runCatching { File(task, "comm").readText().trim() }.getOrNull() ?: return@forEach
            if (name.startsWith("InnerTubeX")) runCatching { android.os.Process.setThreadPriority(task.name.toInt(), priority) }
        }
    }

    private suspend fun bindSession() {
        innerTube.cookie = null
        innerTube.visitorData = YouTube.ensureVisitorData()
        innerTube.locale = YouTubeLocale(gl = YouTube.region, hl = YouTube.language)
    }

    private fun readPlayer(key: String): String? =
        playerDir?.let { File(it, key) }?.takeIf { it.isFile }?.readText()

    private fun writePlayer(key: String, value: String?) {
        val dir = playerDir ?: return
        val file = File(dir, key)
        if (value == null) {
            file.delete()
            return
        }
        val tmp = File(dir, "$key.tmp")
        tmp.writeText(value)
        tmp.renameTo(file)
        dir.listFiles()?.filter { !it.name.endsWith(".tmp") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(KEPT_PLAYERS)?.forEach { it.delete() }
    }

    private val tokenProvider = object : TokenProvider {
        override val capabilities = TokenProviderCapabilities(
            providers = setOf(PoTokenProviderKind.WEB_BOTGUARD),
            usesWebView = true,
        )

        override suspend fun getPoToken(
            videoId: String,
            visitorData: String,
            cookie: String?
        ): PoTokenResult? {
            // The token's WebView is built on the main thread; during warm-up, wait until the user stops scrolling.
            while (warming && !UserActivity.quietFor(2_500)) delay(300)
            return poTokens?.getWebClientPoToken(videoId, visitorData)?.let { token ->
                PoTokenResult(
                    playerRequestToken = token.playerRequestPoToken,
                    streamingDataToken = token.streamingDataPoToken,
                    visitorData = visitorData,
                )
            }
        }

        override suspend fun close() {
            poTokens?.close()
        }
    }

    private val http = HttpClient(OkHttp) {
        engine { preconfigured = Http.client }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 20_000
        }
        expectSuccess = false
    }

    private val logger = InnerTubeLogger { event ->
        if (event.level == InnerTubeLogLevel.DEBUG && !BuildConfig.DEBUG) return@InnerTubeLogger
        val details = if (event.details.isEmpty()) "" else event.details.entries.joinToString(
            prefix = " [",
            postfix = "]"
        ) { "${it.key}=${it.value}" }
        val line = "${event.tag}: ${event.message}$details"
        if (event.level == InnerTubeLogLevel.INFO || event.level == InnerTubeLogLevel.DEBUG) TrackLog.d(
            TAG,
            line
        ) else TrackLog.w(TAG, line)
    }

    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean get() = prefs != null
        override val sourceUrl: String = PLAYER_CONFIG_URL
        override val defaultSourceUrl: String = PLAYER_CONFIG_URL
        override var cachedJson: String
            get() = prefs?.getString("json", "").orEmpty()
            set(value) {
                prefs?.edit()?.putString("json", value)?.apply()
            }
        override var cachedAtMs: Long
            get() = prefs?.getLong("cached_at_ms", 0L) ?: 0L
            set(value) {
                prefs?.edit()?.putLong("cached_at_ms", value)?.apply()
            }
        override var cachedSourceUrl: String
            get() = prefs?.getString("source_url", "").orEmpty()
            set(value) {
                prefs?.edit()?.putString("source_url", value)?.apply()
            }
        override var cachedEtag: String
            get() = prefs?.getString("etag", "").orEmpty()
            set(value) {
                prefs?.edit()?.putString("etag", value)?.apply()
            }
    }

    private val innerTube = InnerTube(http, logger = logger)
    private val remoteStore = RemotePlayerConfigStore(http, repository, logger)
    private val cipherService = YouTubeCipherService(http, remoteStore, logger)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(http, innerTube, remoteStore, logger, cipherService),
        cipherService = cipherService,
        innerTube = innerTube,
        tokenProvider = tokenProvider,
        logger = logger,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val minted = ConcurrentHashMap<String, Extracted>()

    private val excluded = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()

    suspend fun extract(
        videoId: String,
        maxKbps: Int,
        skipClients: Set<String> = emptySet(),
        requireM4a: Boolean = false,
    ): Extracted? {
        if (prefs == null) return null
        warming = false
        bindSession()
        val stream = extractor.extract(
            videoId = videoId,
            hints = ContentHints().withStreamCapabilities(
                allowHls = false,
                allowSabr = false,
                allowBoundedRange = true
            ),
            excludedClients = excludedFor(videoId) + skipClients,
            audioQuality = when {
                requireM4a -> AudioQuality.MP4
                maxKbps <= LOW_KBPS -> AudioQuality.LOW
                else -> AudioQuality.AUTO
            },
            clientPlaybackNonce = generateClientPlaybackNonce(),
        ) ?: return null
        check(stream.sabrBootstrap == null) { "SABR is not supported by this player" }
        val mime = stream.mimeType.orEmpty()
        val extracted = Extracted(
            videoId = videoId,
            url = stream.audioUrl,
            kbps = (stream.bitrate ?: 0) / 1000,
            mimeType = if (stream.codecs.isNullOrBlank()) mime else "$mime; codecs=\"${stream.codecs}\"",
            loudnessDb = stream.loudnessDb,
            clientName = stream.clientName,
            profileId = stream.profileId,
            headers = stream.headers,
        )
        if (minted.size >= MAX_REMEMBERED) minted.clear()
        minted[extracted.url] = extracted
        return extracted
    }

    suspend fun extractVideo(
        videoId: String,
        skipClients: Set<String> = emptySet(),
        maxHeight: Int? = null,
    ): Extracted? {
        if (prefs == null) return null
        warming = false
        bindSession()
        val stream = extractor.extract(
            videoId = videoId,
            hints = ContentHints(wantVideo = true, maxVideoHeight = maxHeight)
                .withStreamCapabilities(
                    allowHls = false,
                    allowSabr = false,
                    allowBoundedRange = true
                ),
            excludedClients = excludedFor(videoId) + skipClients,
            audioQuality = AudioQuality.AUTO,
            clientPlaybackNonce = generateClientPlaybackNonce(),
        ) ?: return null
        val url = stream.videoUrl?.takeIf { it.isNotBlank() } ?: return null
        val mime = stream.videoMimeType.orEmpty()
        val extracted = Extracted(
            videoId = videoId,
            url = url,
            kbps = (stream.videoBitrate ?: 0) / 1000,
            mimeType = if (stream.videoCodecs.isNullOrBlank()) mime else "$mime; codecs=\"${stream.videoCodecs}\"",
            loudnessDb = null,
            clientName = stream.clientName,
            profileId = stream.profileId,
            headers = stream.headers,
            width = stream.videoWidth ?: 0,
            height = stream.videoHeight ?: 0,
            availableHeights = stream.availableVideoHeights.orEmpty(),
        )
        if (minted.size >= MAX_REMEMBERED) minted.clear()
        minted[extracted.url] = extracted
        return extracted
    }

    fun headersFor(url: String): Map<String, String>? = minted[url]?.headers

    fun onRefused(url: String): String? {
        val refused = minted.remove(url) ?: return null
        exclude(refused.videoId, refused.profileId)
        scope.launch { runCatching { cipherService.refreshAfterStreamRejection() } }
        return refused.videoId
    }

    fun exclude(videoId: String, profileId: String) {
        TrackLog.w(TAG, "$profileId refused $videoId; skipping it for this track")
        excluded.getOrPut(videoId) { ConcurrentHashMap() }[profileId] =
            SystemClock.elapsedRealtime() + EXCLUDE_MS
    }

    fun onSessionChanged() {
        excluded.clear()
        minted.clear()
        if (prefs != null) warm(0)
    }

    private fun excludedFor(videoId: String): Set<String> {
        val entries = excluded[videoId] ?: return emptySet()
        val now = SystemClock.elapsedRealtime()
        entries.entries.removeAll { it.value <= now }
        return entries.keys.toSet()
    }

    private const val PLAYER_CONFIG_URL =
        "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
    private const val LOW_KBPS = 64
    private const val EXCLUDE_MS = 10 * 60 * 1000L
    private const val MAX_REMEMBERED = 64
    private const val WARM_DELAY_MS = 6_000L
    private const val KEPT_PLAYERS = 3
}
