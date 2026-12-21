package com.example.akplayer.online

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import java.util.Base64

/**
 * Community provider manager for JSON providers and SpotiFLAC JavaScript packages.
 */
object ExtensionManager {
    private const val TAG = "Extensions"
    private const val MAX_PACKAGE_BYTES = 16 * 1024 * 1024
    private const val MAX_PACKAGE_EXPANDED_BYTES = 8 * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 256 * 1024
    private const val MAX_SCRIPT_BYTES = 2 * 1024 * 1024
    private const val STORE = "extension_store"
    private const val REPOSITORIES = "repositories"
    private const val INSTALLED = "installed"
    private const val CATALOG_CACHE = "catalog_cache"
    private const val CATALOG_CACHE_TIME = "catalog_cache_time"
    private const val SEARCH_PROVIDER = "search_provider"
    private const val ALL_SEARCH_PROVIDERS = "all"
    private const val DEFAULT_SEARCH_PROVIDER = "default"
    private const val SEARCH_PRIORITY = "priority_search"
    private const val DOWNLOAD_PRIORITY = "priority_download"
    private const val LYRICS_PRIORITY = "priority_lyrics"
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var preferences: SharedPreferences? = null
    @Volatile private var contextRef: Context? = null

    data class Repository(val url: String, val name: String)

    data class DownloadQuality(val id: String, val label: String, val description: String)

    data class CatalogEntry(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val repoUrl: String,
        val manifestUrl: String?,
        val sha256: String?,
        val inlineManifest: JsonObject?,
        val scriptPackage: Boolean,
        val supported: Boolean
    )

    data class InstalledExtension(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val repoUrl: String,
        val enabled: Boolean,
        val manifest: JsonObject,
        val scriptPackage: Boolean = false
    ) {
        fun supports(capability: String): Boolean {
            if (manifest[capability] is JsonObject) return true
            if (!scriptPackage) return false
            val types = (manifest["type"] as? JsonArray)?.mapNotNull { it.asString() }.orEmpty()
            return when (capability) {
                "search" -> "metadata_provider" in types
                "stream" -> "download_provider" in types
                "lyrics" -> "lyrics_provider" in types
                else -> false
            }
        }
    }

    @JvmStatic
    fun init(context: Context) {
        contextRef = context.applicationContext
        if (preferences == null) synchronized(this) {
            if (preferences == null) preferences = context.applicationContext
                .getSharedPreferences(STORE, Context.MODE_PRIVATE)
        }
        ExtensionRuntime.init(context)
    }

    @JvmStatic
    fun completeSignedSessionGrant(extensionId: String, grant: String): Boolean =
        ExtensionRuntime.completeGrantFromCallback(extensionId, grant)

    private fun appContext(): Context? = contextRef

    private fun prefs(): SharedPreferences = preferences
        ?: error("ExtensionManager.init(context) must be called before using extensions")

    @JvmStatic
    fun repositories(): List<Repository> = readArray(REPOSITORIES).mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        val url = o.value("url") ?: return@mapNotNull null
        Repository(url, o.value("name") ?: url.substringAfterLast('/'))
    }

    @JvmStatic
    fun installed(): List<InstalledExtension> {
        val raw = prefs().getString(INSTALLED, "[]") ?: "[]"
        installedCache?.let { if (it.first == raw) return it.second }
        return parseInstalled().also { installedCache = raw to it }
    }

    @Volatile
    private var installedCache: Pair<String, List<InstalledExtension>>? = null

    private fun parseInstalled(): List<InstalledExtension> = installedRecords().mapNotNull { record ->
        val manifest = record["manifest"] as? JsonObject ?: return@mapNotNull null
        val id = manifest.value("id") ?: return@mapNotNull null
        InstalledExtension(
            id = id,
            name = manifest.value("name", "displayName", "display_name") ?: id,
            version = manifest.value("version") ?: "1.0.0",
            description = manifest.value("description") ?: "",
            repoUrl = record.value("repoUrl") ?: "",
            enabled = (record["enabled"] as? JsonPrimitive)?.booleanOrNull != false,
            manifest = manifest,
            scriptPackage = (record["scriptPackage"] as? JsonPrimitive)?.booleanOrNull == true
        )
    }

    @JvmStatic
    fun addRepository(input: String): Repository {
        val candidates = registryCandidates(input.trim())
        var failure: Exception? = null
        var chosen: Pair<String, String>? = null
        for (url in candidates) {
            try {
                val body = getText(url)
                val root = json.parseToJsonElement(body) as? JsonObject
                    ?: throw IllegalArgumentException("Repository must be a JSON registry")
                val entries = root["extensions"] as? JsonArray
                    ?: throw IllegalArgumentException("Registry has no extensions list")
                chosen = url to (root.value("name", "display_name") ?: url.substringAfterLast('/'))
                // Parsing one row now catches malformed registries before the URL is saved.
                entries.firstOrNull()?.let { catalogEntry(url, it) }
                break
            } catch (e: Exception) {
                failure = e
            }
        }
        val (url, name) = chosen ?: throw (failure ?: IllegalArgumentException("Invalid repository URL"))
        val next = repositories().filterNot { it.url == url } + Repository(url, name)
        writeRepositories(next)
        return Repository(url, name)
    }

    @JvmStatic
    fun removeRepository(url: String) {
        writeRepositories(repositories().filterNot { it.url == url })
    }

    @JvmStatic
    fun fetchCatalog(): List<CatalogEntry> {
        val out = LinkedHashMap<String, CatalogEntry>()
        for (repo in repositories()) {
            try {
                val root = json.parseToJsonElement(getText(repo.url)) as? JsonObject ?: continue
                val rows = root["extensions"] as? JsonArray ?: continue
                rows.forEach { row ->
                    runCatching { catalogEntry(repo.url, row) }
                        .onSuccess { out.putIfAbsent(it.id, it) }
                        .onFailure { Log.w(TAG, "Skipping malformed registry row", it) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not read extension repository ${repo.url}", e)
            }
        }
        return out.values.toList().also { if (it.isNotEmpty()) saveCatalogCache(it) }
    }

    @JvmStatic
    fun cachedCatalog(): List<CatalogEntry> = readArray(CATALOG_CACHE).mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        val id = o.value("id") ?: return@mapNotNull null
        CatalogEntry(
            id = id,
            name = o.value("name") ?: id,
            version = o.value("version") ?: "1.0.0",
            description = o.value("description") ?: "",
            repoUrl = o.value("repoUrl") ?: "",
            manifestUrl = o.value("manifestUrl"),
            sha256 = o.value("sha256"),
            inlineManifest = o["inlineManifest"] as? JsonObject,
            scriptPackage = (o["scriptPackage"] as? JsonPrimitive)?.booleanOrNull ?: false,
            supported = (o["supported"] as? JsonPrimitive)?.booleanOrNull ?: false
        )
    }

    private fun saveCatalogCache(entries: List<CatalogEntry>) {
        val arr = JsonArray(entries.map { e ->
            buildJsonObject(
                "id" to JsonPrimitive(e.id),
                "name" to JsonPrimitive(e.name),
                "version" to JsonPrimitive(e.version),
                "description" to JsonPrimitive(e.description),
                "repoUrl" to JsonPrimitive(e.repoUrl),
                "manifestUrl" to (e.manifestUrl?.let { JsonPrimitive(it) } ?: JsonNull),
                "sha256" to (e.sha256?.let { JsonPrimitive(it) } ?: JsonNull),
                "inlineManifest" to (e.inlineManifest ?: JsonNull),
                "scriptPackage" to JsonPrimitive(e.scriptPackage),
                "supported" to JsonPrimitive(e.supported)
            )
        })
        prefs().edit().putString(CATALOG_CACHE, arr.toString())
            .putLong(CATALOG_CACHE_TIME, System.currentTimeMillis()).apply()
    }

    @JvmStatic
    fun catalogCacheAgeMs(): Long {
        val t = prefs().getLong(CATALOG_CACHE_TIME, 0L)
        return if (t <= 0L) Long.MAX_VALUE else System.currentTimeMillis() - t
    }

    @JvmStatic
    fun install(entry: CatalogEntry) {
        if (!entry.supported) throw IllegalArgumentException("This extension package format is not supported")
        if (entry.scriptPackage) {
            installScriptPackage(entry)
            return
        }
        val body = when {
            entry.inlineManifest != null -> entry.inlineManifest.toString()
            entry.manifestUrl != null -> getText(entry.manifestUrl)
            else -> throw IllegalArgumentException("This repository entry has no Luric extension manifest")
        }
        if (entry.sha256 != null) {
            val actual = MessageDigest.getInstance("SHA-256")
                .digest(body.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            if (!actual.equals(entry.sha256, ignoreCase = true))
                throw IllegalArgumentException("Extension checksum does not match the registry")
        }
        val manifest = json.parseToJsonElement(body) as? JsonObject
            ?: throw IllegalArgumentException("Extension manifest must be a JSON object")
        validateManifest(manifest)
        if (manifest.value("id") != entry.id)
            throw IllegalArgumentException("Extension ID does not match the repository")
        val record = buildJsonObject(
            "manifest" to manifest,
            "repoUrl" to JsonPrimitive(entry.repoUrl),
            "enabled" to JsonPrimitive(true),
            "scriptPackage" to JsonPrimitive(false)
        )
        val next = installedRecords().filterNot { it.value("manifestId") == entry.id || (it["manifest"] as? JsonObject)?.value("id") == entry.id } + record
        ExtensionRuntime.invalidate(entry.id)
        appContext()?.let { File(it.filesDir, "extension_packages/${entry.id}").deleteRecursively() }
        writeInstalled(next)
        ensurePriorities()
    }

    private fun installScriptPackage(entry: CatalogEntry) {
        val packageUrl = entry.manifestUrl ?: throw IllegalArgumentException("Extension package URL is missing")
        val archive = getBytes(packageUrl, MAX_PACKAGE_BYTES)
        entry.sha256?.let { expected ->
            val actual = MessageDigest.getInstance("SHA-256").digest(archive)
                .joinToString("") { "%02x".format(it) }
            require(actual.equals(expected, ignoreCase = true)) { "Extension checksum does not match the repository" }
        }
        val files = readScriptPackage(archive)
        val manifest = json.parseToJsonElement(files.first) as? JsonObject
            ?: throw IllegalArgumentException("Extension manifest must be a JSON object")
        validateScriptManifest(manifest)
        val id = manifest.value("name", "id") ?: throw IllegalArgumentException("Extension manifest is missing name")
        require(id == entry.id) { "Extension ID does not match the repository" }
        val normalizedManifest = JsonObject(manifest.toMutableMap().also { it["id"] = JsonPrimitive(id) })
        val context = appContext() ?: error("ExtensionManager.init(context) must be called before installing extensions")
        val packageRoot = File(context.filesDir, "extension_packages")
        packageRoot.mkdirs()
        val staging = File(packageRoot, ".$id.installing")
        val installedDir = File(packageRoot, id)
        val backup = File(packageRoot, ".$id.previous")
        staging.deleteRecursively()
        backup.deleteRecursively()
        staging.mkdirs()
        try {
            File(staging, "manifest.json").writeText(normalizedManifest.toString(), Charsets.UTF_8)
            File(staging, "index.js").writeText(files.second, Charsets.UTF_8)
            ExtensionRuntime.invalidate(id)
            if (installedDir.exists() && !installedDir.renameTo(backup))
                throw IllegalStateException("Could not replace the installed extension")
            if (!staging.renameTo(installedDir)) {
                backup.renameTo(installedDir)
                throw IllegalStateException("Could not save the extension package")
            }
            backup.deleteRecursively()
        } catch (e: Exception) {
            staging.deleteRecursively()
            if (!installedDir.exists() && backup.exists()) backup.renameTo(installedDir)
            throw e
        }
        val record = buildJsonObject(
            "manifest" to normalizedManifest,
            "repoUrl" to JsonPrimitive(entry.repoUrl),
            "enabled" to JsonPrimitive(true),
            "scriptPackage" to JsonPrimitive(true)
        )
        val next = installedRecords().filterNot {
            it.value("manifestId") == entry.id || (it["manifest"] as? JsonObject)?.value("id", "name") == entry.id
        } + record
        writeInstalled(next)
        ensurePriorities()
    }

    private fun validateScriptManifest(manifest: JsonObject) {
        val name = manifest.value("name", "id") ?: throw IllegalArgumentException("Extension manifest is missing name")
        require(name.matches(Regex("[a-zA-Z0-9._-]{2,80}"))) { "Invalid extension ID" }
        require(!manifest.value("version").isNullOrBlank()) { "Extension manifest is missing version" }
        val types = (manifest["type"] as? JsonArray)?.mapNotNull { it.asString() }
            ?: throw IllegalArgumentException("Extension manifest is missing type")
        require(types.any { it in setOf("metadata_provider", "download_provider", "lyrics_provider") }) {
            "This extension does not provide search, downloads or lyrics"
        }
        val permissions = manifest["permissions"] as? JsonObject
            ?: throw IllegalArgumentException("Extension manifest is missing permissions")
        val network = permissions["network"] as? JsonArray
            ?: throw IllegalArgumentException("permissions.network must be a host list")
        for (item in network) {
            val domain = item.asString()?.lowercase() ?: throw IllegalArgumentException("Invalid network permission")
            val host = domain.removePrefix("*.")
            require(host.matches(Regex("[a-z0-9.-]+")) && !host.startsWith('.') && !host.endsWith('.')) {
                "Invalid network permission host: $domain"
            }
        }
    }

    private fun readScriptPackage(archive: ByteArray): Pair<String, String> {
        var manifest: ByteArray? = null
        var script: ByteArray? = null
        var expanded = 0L
        ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                require(!name.startsWith('/') && name.split('/').none { it == ".." }) { "Extension archive contains an unsafe path" }
                if (!entry.isDirectory && (name == "manifest.json" || name == "index.js")) {
                    val limit = if (name == "manifest.json") MAX_MANIFEST_BYTES else MAX_SCRIPT_BYTES
                    val bytes = readBounded(zip, limit)
                    expanded += bytes.size
                    require(expanded <= MAX_PACKAGE_EXPANDED_BYTES) { "Extension archive is too large" }
                    if (name == "manifest.json") {
                        require(manifest == null) { "Extension archive contains duplicate manifest.json files" }
                        manifest = bytes
                    } else {
                        require(script == null) { "Extension archive contains duplicate index.js files" }
                        script = bytes
                    }
                } else {
                    val drained = readBounded(zip, MAX_PACKAGE_EXPANDED_BYTES - expanded.toInt())
                    expanded += drained.size
                    require(expanded <= MAX_PACKAGE_EXPANDED_BYTES) { "Extension archive is too large" }
                }
                zip.closeEntry()
            }
        }
        val manifestBytes = manifest ?: throw IllegalArgumentException("Extension archive is missing root manifest.json")
        val scriptBytes = script ?: throw IllegalArgumentException("Extension archive is missing root index.js")
        return String(manifestBytes, Charsets.UTF_8) to String(scriptBytes, Charsets.UTF_8)
    }

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        require(limit >= 0) { "Extension archive is too large" }
        val output = ByteArrayOutputStream(minOf(limit, 16 * 1024))
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= limit) { "Extension archive entry is too large" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun getBytes(rawUrl: String, maxBytes: Int): ByteArray {
        val url = rawUrl.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid extension package URL")
        require(url.isHttps) { "Extension packages must use HTTPS" }
        Http.api.newCall(Request.Builder().url(url).header("User-Agent", "Luric/1.0").build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            require(response.request.url.isHttps) { "Extension package redirected away from HTTPS" }
            val body = response.body ?: throw IllegalStateException("Empty extension package")
            require(body.contentLength() <= 0 || body.contentLength() <= maxBytes) { "Extension package is too large" }
            return body.byteStream().use { readBounded(it, maxBytes) }
        }
    }

    @JvmStatic
    fun remove(id: String) {
        writeInstalled(installedRecords().filterNot { (it["manifest"] as? JsonObject)?.value("id") == id })
        ExtensionRuntime.invalidate(id)
        appContext()?.let { File(it.filesDir, "extension_packages/$id").deleteRecursively() }
        appContext()?.let { File(it.filesDir, "extension_data/$id").deleteRecursively() }
        appContext()?.getSharedPreferences("extension_js_$id", Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
        listOf(SEARCH_PRIORITY, DOWNLOAD_PRIORITY, LYRICS_PRIORITY).forEach { key ->
            val priority = readStringList(key).filterNot { it == id }
            prefs().edit().putString(key, encodeStringList(priority)).apply()
        }
    }

    @JvmStatic
    fun setEnabled(id: String, enabled: Boolean) {
        val next = installedRecords().map { record ->
            if ((record["manifest"] as? JsonObject)?.value("id") == id)
                JsonObject(record.toMutableMap().also { it["enabled"] = JsonPrimitive(enabled) })
            else record
        }
        writeInstalled(next)
        if (!enabled) ExtensionRuntime.invalidate(id)
    }

    @JvmStatic
    fun priority(capability: String): List<String> {
        val key = priorityKey(capability)
        val available = installed().filter { it.enabled && it.supports(capability) }.map { it.id }
        val saved = readStringList(key).filter { it in available }
        return saved + available.filterNot { it in saved }
    }

    @JvmStatic
    fun movePriority(capability: String, id: String, delta: Int) {
        val items = priority(capability).toMutableList()
        val from = items.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in items.indices) return
        val item = items.removeAt(from)
        items.add(to, item)
        prefs().edit().putString(priorityKey(capability), encodeStringList(items)).apply()
    }

    @JvmStatic
    fun searchProviders(): List<InstalledExtension> = providers("search")

    private val defaultQualities = listOf(
        DownloadQuality("HIGH", "High", "Best available quality"),
        DownloadQuality("NORMAL", "Normal", "Balanced quality and file size"),
        DownloadQuality("LOW", "Low", "Smaller file size")
    )

    /** Quality choices are provider-owned; the id is passed unchanged to its download hook. */
    @JvmStatic
    fun downloadQualities(videoId: String): List<DownloadQuality> {
        val options = extensionQualityOptions(videoId)
        return options.ifEmpty { defaultQualities }
    }

    /** Quality choices for a streamable extension track, in the provider's manifest order. */
    @JvmStatic
    fun playbackQualities(videoId: String?): List<DownloadQuality> {
        if (videoId == null || parseExtensionTrackId(videoId) == null) return emptyList()
        return extensionQualityOptions(videoId).ifEmpty {
            if (providers("stream").isNotEmpty()) defaultQualities else emptyList()
        }
    }

    private val tierKbps = linkedMapOf("HI_RES_LOSSLESS" to 9216, "LOSSLESS" to 1411, "HIGH" to 320, "NORMAL" to 128, "LOW" to 96)

    // The best tier within the audio quality setting, so Normal and Low do not pull lossless files.
    internal fun defaultScriptQuality(manifest: JsonObject, maxKbps: Int): String {
        if (maxKbps >= 900) return "HI_RES_LOSSLESS"
        val offered = (manifest["qualityOptions"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.value("id")?.takeIf { id -> id.isNotBlank() } }
            .associateBy { it.uppercase() }
        val tiers = if (offered.isEmpty()) tierKbps.keys.filter { it != "NORMAL" }.associateWith { it }
        else tierKbps.keys.filter { it in offered }.associateWith { offered.getValue(it) }
        val pick = tiers.keys.firstOrNull { tierKbps.getValue(it) <= maxKbps } ?: tiers.keys.lastOrNull()
        return pick?.let { tiers.getValue(it) } ?: "LOW"
    }

    class TrackQualities(val label: String, val available: Set<String>)

    private val trackQualities = java.util.concurrent.ConcurrentHashMap<String, TrackQualities>()

    /** What the provider says this track exists in, or null when it does not say. Blocks on the network. */
    @JvmStatic
    fun trackQualities(videoId: String): TrackQualities? {
        trackQualities[videoId]?.let { return it }
        val (extensionId, trackId) = parseExtensionTrackId(videoId) ?: return null
        val extension = providers("stream").firstOrNull { it.id == extensionId && it.scriptPackage } ?: return null
        val output = ExtensionRuntime.call(
            extension, "getTrack", JsonArray(listOf(JsonPrimitive(trackId))).toString(), lane = "info"
        ) ?: return null
        val data = json.parseToJsonElement(output) as? JsonObject ?: return null
        val (label, tiers) = when (data.value("audio_quality")?.lowercase()) {
            "24bit" -> "24-bit Hi-Res" to listOf("HI_RES_LOSSLESS", "LOSSLESS", "HIGH", "LOW")
            "mqa" -> "MQA" to listOf("LOSSLESS", "HIGH", "LOW")
            "16bit/44.1khz" -> "16-bit / 44.1 kHz Lossless" to listOf("LOSSLESS", "HIGH", "LOW")
            "320kbps" -> "320 kbps" to listOf("HIGH", "LOW")
            "96kbps" -> "96 kbps" to listOf("LOW")
            else -> return null
        }
        val atmos = data.value("audio_modes")?.contains("DOLBY_ATMOS", true) == true
        return TrackQualities(
            if (atmos) "$label, Dolby Atmos" else label,
            (tiers + listOfNotNull("DOLBY_ATMOS".takeIf { atmos })).toSet()
        ).also { trackQualities[videoId] = it }
    }

    @JvmStatic
    fun canPlayDirectly(videoId: String?): Boolean {
        val id = videoId?.let(::parseExtensionTrackId)?.first ?: return true
        return installed().firstOrNull { it.id == id }?.supports("stream") != false
    }

    @JvmStatic
    fun sourceName(item: OnlineItem): String {
        val id = item.videoId?.let(::parseExtensionTrackId)?.first
            ?: item.browseId?.let(::parseExtensionBrowseId)?.first
            ?: return "YouTube Music"
        val extension = installed().firstOrNull { it.id == id } ?: return id
        return extension.manifest.value("displayName", "display_name") ?: extension.name
    }

    private fun extensionQualityOptions(videoId: String): List<DownloadQuality> {
        val custom = parseExtensionTrackId(videoId) ?: return emptyList()
        val available = providers("stream")
        val extension = custom.let { (id, _) -> available.firstOrNull { it.id == id } }
            ?: available.firstOrNull()
        val rows = extension?.manifest?.get("qualityOptions") as? JsonArray
        return rows.orEmpty().mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val id = item.value("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            DownloadQuality(
                id,
                item.value("label")?.takeIf { it.isNotBlank() } ?: id,
                item.value("description").orEmpty()
                    .split(Regex("\\s*;\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
                    .joinToString(". ") { seg -> seg.replaceFirstChar { c -> c.uppercaseChar() } }
            )
        }
    }

    @JvmStatic
    fun selectedSearchProvider(): String {
        val selected = prefs().getString(SEARCH_PROVIDER, ALL_SEARCH_PROVIDERS) ?: ALL_SEARCH_PROVIDERS
        return if (selected == ALL_SEARCH_PROVIDERS || selected == DEFAULT_SEARCH_PROVIDER || searchProviders().any { it.id == selected }) selected
        else ALL_SEARCH_PROVIDERS
    }

    @JvmStatic
    fun setSelectedSearchProvider(id: String) {
        val selected = if (id == ALL_SEARCH_PROVIDERS || id == DEFAULT_SEARCH_PROVIDER || searchProviders().any { it.id == id }) id
        else ALL_SEARCH_PROVIDERS
        prefs().edit().putString(SEARCH_PROVIDER, selected).apply()
    }

    @JvmStatic
    fun searchSections(query: String, filter: String?): List<Section> =
        searchSections(query, filter, ALL_SEARCH_PROVIDERS)

    @JvmStatic
    fun searchSections(query: String, filter: String?, providerId: String): List<Section> {
        if (query.isBlank()) return emptyList()
        val requestedType = when (filter) {
            null -> "all"
            YouTube.FILTER_SONGS -> "track"
            YouTube.FILTER_VIDEOS -> "video"
            YouTube.FILTER_ALBUMS -> "album"
            YouTube.FILTER_ARTISTS -> "artist"
            YouTube.FILTER_PLAYLISTS -> "playlist"
            else -> return emptyList()
        }
        val grouped = linkedMapOf<String, MutableList<OnlineItem>>()
        val hasDownloadProvider = providers("stream").isNotEmpty()
        val extensions = providers("search").filter { providerId == ALL_SEARCH_PROVIDERS || it.id == providerId }
        for (extension in extensions) {
            try {
                val config = extension.manifest["search"] as? JsonObject
                val rows: JsonArray = (if (extension.scriptPackage) {
                    scriptSearchRows(extension, query, requestedType)
                } else if (requestedType == "all" || requestedType == "track") {
                    val provider = config ?: continue
                    val root = requestJson(extension, provider, values(query = query))
                    (at(root, provider.value("resultsPath", "results") ?: "results") as? JsonArray)
                } else {
                    null
                }) ?: continue
                val fields = config?.get("fields") as? JsonObject ?: JsonObject(emptyMap())
                for (row in rows) {
                    val item = if (extension.scriptPackage) {
                        scriptEntityItem(extension, row, hasDownloadProvider)
                    } else {
                        val id = at(row, fields.value("id") ?: "id").asString()
                        val title = at(row, fields.value("title") ?: "title").asString()
                        if (id.isNullOrBlank() || title.isNullOrBlank()) continue
                        val artist = at(row, fields.value("artist") ?: "artist").asString()
                        val album = at(row, fields.value("album") ?: "album").asString()
                        val providerVideoId = at(row, fields.value("videoId") ?: "video_id").asString()
                        val videoId = providerVideoId?.takeIf { it.isNotBlank() }
                            ?: if (extension.supports("stream") || hasDownloadProvider) extensionTrackId(extension.id, id) else continue
                        val thumbnail = at(row, fields.value("thumbnail") ?: "thumbnail").asString()
                            ?.takeIf { runCatching { validateExtensionUrl(extension, it) }.isSuccess }
                        OnlineItem(
                            OnlineItem.SONG, videoId, null, null, title,
                            listOfNotNull(artist, album).joinToString(" • "), artist, null, album, null,
                            at(row, fields.value("durationMs") ?: "duration_ms").asLong() ?: 0L,
                            thumbnail, null
                        )
                    } ?: continue
                    if (requestedType != "all" && !matchesSearchType(item, requestedType)) continue
                    grouped.getOrPut(item.type) { ArrayList() }.add(item)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Search extension ${extension.id} failed", e)
            }
        }
        val order = listOf(OnlineItem.SONG, OnlineItem.VIDEO, OnlineItem.ALBUM, OnlineItem.ARTIST, OnlineItem.PLAYLIST)
        return order.mapNotNull { type ->
            val items = grouped[type]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Section(if (requestedType == "all") searchTypeTitle(type) else "Extensions", items, false)
        }
    }

    private fun matchesSearchType(item: OnlineItem, requestedType: String): Boolean = when (requestedType) {
        "track" -> item.type == OnlineItem.SONG
        "video" -> item.type == OnlineItem.VIDEO
        "album" -> item.type == OnlineItem.ALBUM
        "artist" -> item.type == OnlineItem.ARTIST
        "playlist" -> item.type == OnlineItem.PLAYLIST
        else -> true
    }

    private fun searchTypeTitle(type: String): String = when (type) {
        OnlineItem.SONG -> "Songs"
        OnlineItem.VIDEO -> "Videos"
        OnlineItem.ALBUM -> "Albums"
        OnlineItem.ARTIST -> "Artists"
        OnlineItem.PLAYLIST -> "Playlists"
        else -> "Extensions"
    }

    @JvmStatic
    fun browsePage(browseId: String): Page? {
        val target = parseExtensionBrowseId(browseId) ?: return null
        val (extensionId, type, id) = target
        val extension = installed().firstOrNull { it.id == extensionId && it.enabled && it.scriptPackage }
            ?: return null
        val hook = when (type) {
            "album" -> "getAlbum"
            "artist" -> "getArtist"
            "playlist" -> "getPlaylist"
            else -> return null
        }
        val output = try {
            ExtensionRuntime.call(extension, hook, JsonArray(listOf(JsonPrimitive(id))).toString())
        } finally {
            ExtensionRuntime.openPendingVerification(extension.id)
        } ?: return null
        val data = runCatching { json.parseToJsonElement(output) as? JsonObject }.getOrNull() ?: return null
        val title = scriptField(data, "name", "title") ?: return null
        val thumbnail = scriptImage(data)?.takeIf { imageUrl ->
            runCatching { validateExtensionUrl(extension, imageUrl) }.isSuccess
        }
        val subtitle = when (type) {
            "album" -> listOfNotNull(scriptArtist(data), scriptField(data, "release_date", "releaseDate")).joinToString(" • ")
            "artist" -> scriptField(data, "description", "biography").orEmpty()
            else -> scriptField(data, "owner", "creator.name", "artists").orEmpty()
        }
        val hasDownloadProvider = providers("stream").isNotEmpty()
        val sections = ArrayList<Section>()
        if (type == "artist") {
            val albums = (data["albums"] as? JsonArray).orEmpty().mapNotNull { row ->
                val albumRow = row as? JsonObject ?: return@mapNotNull null
                val typed = JsonObject(albumRow + ("item_type" to JsonPrimitive("album")))
                scriptEntityItem(extension, typed, hasDownloadProvider)
            }
            if (albums.isNotEmpty()) sections += Section("Albums", albums, true)
        }
        val tracks = (data["tracks"] as? JsonArray).orEmpty().mapNotNull { row ->
            val trackRow = row as? JsonObject ?: return@mapNotNull null
            val typed = JsonObject(trackRow + ("item_type" to JsonPrimitive("track")))
            scriptEntityItem(extension, typed, hasDownloadProvider)
        }
        if (tracks.isNotEmpty()) sections += Section("Songs", tracks, false)
        else if (type == "artist") {
            val songs = artistSongs(extension, title, hasDownloadProvider)
            if (songs.isNotEmpty()) sections.add(0, Section("Songs", songs, false))
        }
        val cover = thumbnail ?: if (type == "artist") artistPicture(extension, id, title)
            ?: sections.firstOrNull { it.title == "Albums" }?.items?.firstOrNull()?.thumbnail else null
        return Page(title, subtitle, cover, sections)
    }

    // The artist page can lack the picture that the provider's artist search shows.
    private fun artistPicture(extension: InstalledExtension, artistId: String, name: String): String? {
        val rows = runCatching { scriptSearchRows(extension, name, "artist") }.getOrNull() ?: return null
        val wanted = bareTrackId(extension.id, artistId)
        return rows.firstOrNull { row -> scriptField(row, "id")?.let { bareTrackId(extension.id, it) } == wanted }
            ?.let(::scriptImage)?.takeIf { url -> url.isNotBlank() && runCatching { validateExtensionUrl(extension, url) }.isSuccess }
    }

    // Some providers return only albums for an artist, so their songs come from a search by name.
    private fun artistSongs(extension: InstalledExtension, artist: String, hasDownloadProvider: Boolean): List<OnlineItem> {
        val rows = runCatching { scriptSearchRows(extension, artist, "track") }.getOrNull() ?: return emptyList()
        return rows.mapNotNull { scriptEntityItem(extension, it, hasDownloadProvider) }
            .filter { it.type == OnlineItem.SONG && it.artist?.contains(artist, ignoreCase = true) == true }
            .distinctBy { it.videoId }
            .take(25)
    }

    /** Lets a pending verification page open again after the user starts something that needs it. */
    @JvmStatic
    fun allowVerificationPrompt() = ExtensionRuntime.allowVerificationPrompt()

    @JvmStatic
    fun needsVerification(): Boolean = ExtensionRuntime.needsVerification()

    @JvmStatic
    fun isExtensionArtistBrowseId(browseId: String): Boolean =
        parseExtensionBrowseId(browseId)?.second == "artist"

    /** Returns a provider stream, trying the selected extension first and then priority order. */
    @JvmStatic
    fun resolveStream(
        videoId: String, title: String?, artist: String?, durationMs: Long, maxKbps: Int,
        qualityId: String? = null, onProgress: ((Float) -> Unit)? = null
    ): StreamResolver.Stream? {
        val custom = parseExtensionTrackId(videoId)
        val available = providers("stream")
        val ordered = available.sortedBy { if (it.id == custom?.first) -1 else 0 }
        for (extension in ordered) {
            try {
                val config = extension.manifest["stream"] as? JsonObject
                if (!extension.scriptPackage && config == null) continue
                val root: JsonElement = if (extension.scriptPackage) {
                    val trackId = custom?.takeIf { it.first == extension.id }?.second
                    val quality = qualityId?.takeIf { it.isNotBlank() } ?: defaultScriptQuality(extension.manifest, maxKbps)
                    val lane = if (onProgress == null) "stream" else "download"
                    val track = trackId?.let { bareTrackId(extension.id, it) } ?: "${title.orEmpty()}|${artist.orEmpty()}"
                    sharedResolves.resolve("${extension.id}|$track|$quality", lane, onProgress) { progress ->
                        scriptDownload(extension, trackId, title.orEmpty(), artist.orEmpty(), quality, lane, progress)
                    } ?: continue
                } else {
                    val values = values(
                        id = custom?.takeIf { it.first == extension.id }?.second ?: videoId,
                        videoId = videoId,
                        title = title.orEmpty(),
                        artist = artist.orEmpty(),
                        durationMs = durationMs,
                        qualityKbps = maxKbps
                    )
                    requestJson(extension, config!!, values)
                }
                val data = if (extension.scriptPackage) root else at(root, config?.value("resultPath") ?: "")
                val fields = config?.get("fields") as? JsonObject ?: JsonObject(emptyMap())
                val url = (if (extension.scriptPackage) scriptField(data, "url", "download_url", "stream_url")
                    else at(data, fields.value("url") ?: "url").asString())?.takeIf { it.isNotBlank() } ?: continue
                if (!url.startsWith("file://")) validateExtensionUrl(extension, url)
                val format = if (extension.scriptPackage) scriptField(data, "format", "actual_extension", "output_extension") else null
                val mime = if (extension.scriptPackage) scriptField(data, "mime_type", "mimeType") ?: when (format?.lowercase()) {
                    "flac" -> "audio/flac"
                    "m4a", "mp4", "alac" -> "audio/mp4"
                    "opus" -> "audio/opus"
                    else -> "audio/mpeg"
                } else at(data, fields.value("mimeType") ?: "mime_type").asString() ?: "audio/mpeg"
                val bitrate = if (extension.scriptPackage) scriptNumber(data, "bitrate_kbps", "bitrateKbps")?.toInt() ?: 0
                    else at(data, fields.value("bitrateKbps") ?: "bitrate_kbps").asLong()?.toInt() ?: 0
                val headers = linkedMapOf<String, String>()
                if (!extension.scriptPackage) {
                    val values = values(
                        id = custom?.takeIf { it.first == extension.id }?.second ?: videoId,
                        videoId = videoId,
                        title = title.orEmpty(),
                        artist = artist.orEmpty(),
                        durationMs = durationMs,
                        qualityKbps = maxKbps
                    )
                    (config?.get("headers") as? JsonObject)?.forEach { (key, value) ->
                        interpolate(value.asString().orEmpty(), values).takeIf { it.isNotBlank() }?.let { headers[key] = it }
                    }
                }
                at(data, fields.value("headers") ?: "headers").asObject()?.forEach { (key, value) ->
                    value.asString()?.let { headers[key] = it }
                }
                return StreamResolver.Stream(url, bitrate, mime, null, headers, extension.name)
            } catch (e: Exception) {
                Log.w(TAG, "Stream extension ${extension.id} failed", e)
            }
        }
        return null
    }

    private val sharedResolves = SharedExtensionResolves()

    private fun scriptDownload(
        extension: InstalledExtension,
        preferredTrackId: String?,
        title: String,
        artist: String,
        quality: String,
        lane: String,
        onProgress: (Float) -> Unit
    ): JsonElement? {
        val directory = "$lane-cache"
        fun downloadFor(id: String): JsonElement? {
            val output = try {
                ExtensionRuntime.call(
                    extension,
                    "getDownloadUrl",
                    JsonArray(listOf(JsonPrimitive(id), JsonPrimitive(quality))).toString(),
                    onProgress,
                    lane
                ) ?: run {
                    val safeId = Base64.getUrlEncoder().withoutPadding().encodeToString(id.toByteArray(StandardCharsets.UTF_8))
                    ExtensionRuntime.call(
                        extension,
                        "download",
                        JsonArray(
                            listOf(
                                JsonPrimitive(id),
                                JsonPrimitive(quality),
                                JsonPrimitive("$directory/$safeId-$quality"),
                                JsonNull,
                                buildJsonObject("allowFallback" to JsonPrimitive(quality == "HI_RES_LOSSLESS" || quality == "DOLBY_ATMOS"))
                            )
                        ).toString(),
                        onProgress,
                        lane
                    )
                }
            } finally {
                ExtensionRuntime.openPendingVerification(extension.id)
            } ?: return null
            val parsed = runCatching { json.parseToJsonElement(output) }.getOrNull() ?: return null
            val data = parsed as? JsonObject ?: return parsed
            if ((data["success"] as? JsonPrimitive)?.booleanOrNull == false) {
                Log.w(TAG, "Download extension ${extension.id} failed: ${data.value("error_message", "error").orEmpty()}")
            }
            val path = data.value("file_path", "filePath")
            if (path.isNullOrBlank()) return parsed
            val localUrl = ExtensionRuntime.localFileUrl(extension, path) ?: return parsed
            return JsonObject(data.toMutableMap().also { it["url"] = JsonPrimitive(localUrl) })
        }
        val tried = mutableSetOf<String>()
        fun attempt(id: String): JsonElement? = if (tried.add(id)) downloadFor(id) else null
        var output = preferredTrackId?.let { attempt(bareTrackId(extension.id, it)) }
        if (output?.downloadUrl().isNullOrBlank()) {
            val availabilityText = ExtensionRuntime.call(
                extension,
                "checkAvailability",
                JsonArray(listOf(JsonPrimitive(""), JsonPrimitive(title), JsonPrimitive(artist))).toString(),
                lane = lane
            )
            val availability = availabilityText?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
            val available = (availability as? JsonObject)?.get("available")?.let { (it as? JsonPrimitive)?.booleanOrNull }
            val id = scriptField(availability, "track_id", "trackId", "id")
            if (available == true || !id.isNullOrBlank()) {
                output = id?.let(::attempt)
            }
        }
        if (output?.downloadUrl().isNullOrBlank()) output = preferredTrackId?.let(::attempt)
        return output?.takeIf { !it.downloadUrl().isNullOrBlank() }
    }

    internal fun bareTrackId(extensionId: String, trackId: String): String {
        val match = Regex("^([A-Za-z][\\w-]*):([^:/]+)$").matchEntire(trackId) ?: return trackId
        val (prefix, id) = match.destructured
        return if (extensionId.startsWith(prefix, ignoreCase = true)) id else trackId
    }

    private fun JsonElement?.downloadUrl(): String? = when (this) {
        is JsonPrimitive -> contentOrNull?.takeIf { it.startsWith("https://") || it.startsWith("file://") }
        is JsonObject -> scriptField(this, "url", "download_url", "stream_url")
        else -> null
    }

    private fun scriptSearchRows(extension: InstalledExtension, query: String, filter: String): JsonArray? {
        val hook = when (filter) {
            "artist" -> "searchArtists"
            "album" -> "searchAlbums"
            "playlist" -> "searchPlaylists"
            "video" -> "searchVideos"
            else -> null
        }
        val options = buildJsonObject(
            "limit" to JsonPrimitive(20),
            "filter" to JsonPrimitive(filter)
        )
        val methods = if (filter == "all") listOf("customSearch", "searchTracks")
            else listOfNotNull(hook, "customSearch", "searchTracks").distinct()
        var emptyResults: JsonArray? = null
        for (method in methods) {
            val args = if (method == "customSearch") {
                JsonArray(listOf(JsonPrimitive(query), options)).toString()
            } else {
                JsonArray(listOf(JsonPrimitive(query), JsonPrimitive(20))).toString()
            }
            val output = try {
                ExtensionRuntime.call(extension, method, args)
            } finally {
                ExtensionRuntime.openPendingVerification(extension.id)
            } ?: continue
            val value = runCatching { json.parseToJsonElement(output) }.getOrNull() ?: continue
            val rows = scriptRows(value, filter)
            if (rows != null) {
                if (rows.isNotEmpty()) return rows
                emptyResults = rows
            }
        }
        return emptyResults
    }

    private fun scriptRows(value: JsonElement, filter: String): JsonArray? {
        if (value is JsonArray) return value
        val data = value as? JsonObject ?: return null
        val keys = when (filter) {
            "artist" -> listOf("artists", "results", "items")
            "album" -> listOf("albums", "results", "items")
            "playlist" -> listOf("playlists", "results", "items")
            else -> listOf("tracks", "results", "items", "videos")
        }
        return keys.firstNotNullOfOrNull { key ->
            when (val rows = data[key]) {
                is JsonArray -> rows
                is JsonObject -> (rows["items"] as? JsonArray)
                    ?: (rows["tracks"] as? JsonArray)
                    ?: (rows["results"] as? JsonArray)
                else -> null
            }
        }
    }

    private fun scriptEntityItem(
        extension: InstalledExtension,
        row: JsonElement,
        hasDownloadProvider: Boolean
    ): OnlineItem? {
        val id = scriptField(row, "id", "tidal_id", "track_id", "trackId", "uuid", "album_id", "artist_id", "playlist_id")
            ?.takeIf { it.isNotBlank() } ?: return null
        val title = scriptField(row, "name", "title")?.takeIf { it.isNotBlank() } ?: return null
        val kind = scriptField(row, "item_type", "type", "kind")?.lowercase().orEmpty()
        val type = when (kind) {
            "track", "song", "audio" -> OnlineItem.SONG
            "video", "music_video" -> OnlineItem.VIDEO
            "album", "single", "ep", "release" -> OnlineItem.ALBUM
            "artist", "profile" -> OnlineItem.ARTIST
            "playlist", "mix" -> OnlineItem.PLAYLIST
            else -> OnlineItem.SONG
        }
        val artist = scriptArtist(row)
        val album = scriptField(row, "album_name", "album.name", "album")
        val thumbnail = scriptImage(row)?.takeIf { imageUrl ->
            runCatching { validateExtensionUrl(extension, imageUrl) }.isSuccess
        }
        val artistId = scriptField(row, "artist_id", "artist.id", "artists.0.id")
            ?.substringBefore(',')?.takeIf { it.isNotBlank() }
            ?.let { extensionBrowseId(extension.id, "artist", it) }
        val albumId = scriptField(row, "album_id", "album.id")
            ?.let { extensionBrowseId(extension.id, "album", it) }
        val duration = scriptDuration(row)
        return when (type) {
            OnlineItem.SONG, OnlineItem.VIDEO -> {
                val providerVideoId = scriptField(row, "video_id", "videoId")
                val videoId = providerVideoId?.takeIf { it.isNotBlank() }
                    ?: if (extension.supports("stream") || hasDownloadProvider) extensionTrackId(extension.id, id) else return null
                OnlineItem(
                    type, videoId, null, null, title,
                    listOfNotNull(artist, album).joinToString(" • "), artist, artistId,
                    album, albumId, duration, thumbnail, null
                )
            }
            OnlineItem.ALBUM -> OnlineItem(
                type, null, extensionBrowseId(extension.id, "album", id), null, title,
                artist.orEmpty(), artist, artistId, null, null, 0L, thumbnail, null
            )
            OnlineItem.ARTIST -> OnlineItem(
                type, null, extensionBrowseId(extension.id, "artist", id), null, title,
                scriptField(row, "description", "subtitle").orEmpty(), null, null, null, null, 0L, thumbnail, null
            )
            OnlineItem.PLAYLIST -> OnlineItem(
                type, null, extensionBrowseId(extension.id, "playlist", id), null, title,
                scriptField(row, "owner", "creator.name").orEmpty(), null, null, null, null, 0L, thumbnail, id
            )
            else -> null
        }
    }

    private fun scriptLyrics(extension: InstalledExtension, output: String): Lyrics? {
        val value = runCatching { json.parseToJsonElement(output) }.getOrNull() ?: return null
        if (value is JsonPrimitive) return LyricsSource.parse(value.content, null)
        val data = value as? JsonObject ?: return null
        val syncedText = data.value("syncedLyrics", "synced_lyrics")
        val plain = data.value("plainLyrics", "plain_lyrics", "plain", "lyrics")
        LyricsSource.parse(syncedText, plain)?.let { return it }
        val rows = data["lines"] as? JsonArray ?: return plain?.takeIf { it.isNotBlank() }?.let {
            Lyrics(emptyList(), false, it)
        }
        val lines = rows.mapNotNull { item ->
            val time = scriptNumber(item, "startTimeMs", "start_time_ms", "timeMs", "time_ms") ?: return@mapNotNull null
            val words = scriptField(item, "words", "text", "line")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            LyricLine(time, words)
        }.sortedBy { it.timeMs }
        if (lines.isNotEmpty()) return Lyrics(lines, data.value("syncType", "sync_type") != "UNSYNCED", plain)
        if (!plain.isNullOrBlank()) return Lyrics(emptyList(), false, plain)
        return null
    }

    private fun scriptField(element: JsonElement?, vararg paths: String): String? {
        for (path in paths) {
            val value = at(element, path)
            when (value) {
                is JsonPrimitive -> value.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
                is JsonObject -> value.value("name", "title", "url")?.let { return it }
                else -> Unit
            }
        }
        return null
    }

    private fun scriptArtist(row: JsonElement): String? {
        scriptField(row, "artists", "artist", "artist_name", "artistName")?.let { return it }
        val artists = at(row, "artists") as? JsonArray ?: return null
        return artists.mapNotNull { item -> scriptField(item, "name", "title") }.joinToString(", ").takeIf { it.isNotBlank() }
    }

    private fun scriptImage(row: JsonElement): String? = scriptField(
        row, "cover_url", "coverUrl", "thumbnail", "image_url", "imageUrl", "header_image",
        "images", "images.0.url", "images.0", "image.url", "image"
    )

    private fun scriptDuration(row: JsonElement): Long {
        scriptNumber(row, "duration_ms", "durationMs")?.let { return it.coerceAtLeast(0L) }
        val seconds = scriptNumber(row, "duration", "duration_seconds", "durationSeconds") ?: return 0L
        return if (seconds < 10_000) seconds * 1000 else seconds
    }

    private fun scriptNumber(element: JsonElement?, vararg paths: String): Long? = paths.firstNotNullOfOrNull { path ->
        at(element, path).asLong()
            ?: (at(element, path) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
    }

    @JvmStatic
    fun lyrics(videoId: String?, title: String, artist: String?, durationMs: Long, preferredId: String? = null): Lyrics? {
        val custom = videoId?.let(::parseExtensionTrackId)
        val providers = providers("lyrics").sortedBy { if (it.id == preferredId || it.id == custom?.first) -1 else 0 }
        for (extension in providers) {
            if (preferredId != null && extension.id != preferredId) continue
            try {
                val config = extension.manifest["lyrics"] as? JsonObject
                if (extension.scriptPackage) {
                    val result = ExtensionRuntime.call(
                        extension,
                        "fetchLyrics",
                        JsonArray(
                            listOf(
                                JsonPrimitive(title),
                                JsonPrimitive(artist.orEmpty()),
                                JsonPrimitive(""),
                                JsonPrimitive(durationMs / 1000.0)
                            )
                        ).toString()
                    )
                    result?.let { scriptLyrics(extension, it) }?.let { return it }
                    continue
                }
                val provider = config ?: continue
                val values = values(
                    id = custom?.takeIf { it.first == extension.id }?.second ?: videoId.orEmpty(),
                    videoId = videoId.orEmpty(), title = title, artist = artist.orEmpty(), durationMs = durationMs
                )
                val root = requestJson(extension, provider, values)
                val data = at(root, provider.value("resultPath") ?: "")
                val fields = provider["fields"] as? JsonObject ?: JsonObject(emptyMap())
                val synced = at(data, fields.value("synced") ?: "syncedLyrics").asString()
                val plain = at(data, fields.value("plain") ?: "plainLyrics").asString()
                LyricsSource.parse(synced, plain)?.let { return it }
            } catch (e: Exception) {
                Log.w(TAG, "Lyrics extension ${extension.id} failed", e)
            }
        }
        return null
    }

    private fun providers(capability: String): List<InstalledExtension> {
        val byId = installed().filter { it.enabled && it.supports(capability) }.associateBy { it.id }
        return priority(capability).mapNotNull { byId[it] }
    }

    private fun requestJson(extension: InstalledExtension, config: JsonObject, values: Map<String, String>): JsonElement {
        val template = config.value("url") ?: throw IllegalArgumentException("Missing endpoint URL")
        val url = interpolate(template, values)
        validateExtensionUrl(extension, url)
        val request = Request.Builder().url(url).header("User-Agent", "Luric/1.0")
        (config["headers"] as? JsonObject)?.forEach { (key, value) ->
            val header = interpolate(value.asString().orEmpty(), values)
            if (header.isNotBlank()) request.header(key, header)
        }
        val method = config.value("method")?.uppercase() ?: "GET"
        val body = if (method == "POST") {
            val template = config["body"] ?: JsonObject(emptyMap())
            interpolateJson(template, values).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        } else null
        if (method !in setOf("GET", "POST")) throw IllegalArgumentException("Only GET and POST extension endpoints are supported")
        val built = when (method) {
            "POST" -> request.post(body!!)
            else -> request.get()
        }.build()
        Http.api.newCall(built).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            validateExtensionUrl(extension, response.request.url.toString())
            val body = response.body?.string() ?: return JsonNull
            return json.parseToJsonElement(body)
        }
    }

    private fun validateExtensionUrl(extension: InstalledExtension, raw: String) {
        val url = raw.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid extension URL")
        if (!url.isHttps) throw IllegalArgumentException("Extensions may use HTTPS endpoints only")
        val allow = ((extension.manifest["permissions"] as? JsonObject)?.get("network") as? JsonArray)
            ?.mapNotNull { it.asString() } ?: emptyList()
        val host = url.host.lowercase()
        val permitted = allow.any { domain ->
            val rule = domain.lowercase().removePrefix("*.")
            host == rule || domain.startsWith("*.") && host.endsWith(".$rule")
        }
        if (!permitted) throw IllegalArgumentException("Extension host is not declared in permissions.network")
    }

    private fun validateManifest(manifest: JsonObject) {
        val id = manifest.value("id") ?: throw IllegalArgumentException("Manifest is missing id")
        if (!id.matches(Regex("[a-zA-Z0-9._-]{2,80}"))) throw IllegalArgumentException("Invalid extension ID")
        if (manifest.value("name", "displayName", "display_name") == null) throw IllegalArgumentException("Manifest is missing name")
        if (listOf("search", "stream", "lyrics").none { manifest[it] is JsonObject })
            throw IllegalArgumentException("Manifest must provide search, stream or lyrics")
        val permissions = manifest["permissions"] as? JsonObject
            ?: throw IllegalArgumentException("Manifest is missing permissions.network")
        val network = (permissions["network"] as? JsonArray)?.mapNotNull { it.asString() }
            ?: throw IllegalArgumentException("permissions.network must be a host list")
        for (capability in listOf("search", "stream", "lyrics")) {
            val config = manifest[capability] as? JsonObject ?: continue
            val template = config.value("url") ?: throw IllegalArgumentException("$capability is missing an endpoint URL")
            val example = Regex("\\{([a-zA-Z0-9_]+)}").replace(template, "sample")
            val url = example.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("$capability has an invalid endpoint URL")
            if (!url.isHttps) throw IllegalArgumentException("Extension endpoints must use HTTPS")
            val host = url.host.lowercase()
            if (network.none { domain ->
                    val rule = domain.lowercase().removePrefix("*.")
                    host == rule || domain.startsWith("*.") && host.endsWith(".$rule")
                }) throw IllegalArgumentException("$capability endpoint host is missing from permissions.network")
        }
    }

    private fun catalogEntry(repoUrl: String, element: JsonElement): CatalogEntry {
        val o = element as? JsonObject ?: throw IllegalArgumentException("Extension row must be an object")
        val id = o.value("id") ?: throw IllegalArgumentException("Extension row has no id")
        val name = o.value("display_name", "displayName", "name") ?: id
        val inline = (o["manifest"] as? JsonObject)
            ?: o.takeIf { it["search"] is JsonObject || it["stream"] is JsonObject || it["lyrics"] is JsonObject }
        val manifestUrl = o.value("download_url", "downloadUrl", "manifest_url", "manifestUrl", "extension_url", "extensionUrl")
        val packagePath = manifestUrl?.toHttpUrlOrNull()?.encodedPath?.lowercase() ?: manifestUrl?.substringBefore('?')?.lowercase()
        val scriptPackage = packagePath?.let { it.endsWith(".spotiflac-ext") || it.endsWith(".sflx") || it.endsWith(".zip") } == true
        return CatalogEntry(
            id, name, o.value("version") ?: "1.0.0", o.value("description") ?: "",
            repoUrl, manifestUrl, o.value("sha256"), inline, scriptPackage,
            inline != null || manifestUrl != null
        )
    }

    private fun registryCandidates(input: String): List<String> {
        val url = input.trim().removeSuffix("/")
        require(url.startsWith("https://")) { "Repository URL must use HTTPS" }
        val github = Regex("^https://github\\.com/([^/]+)/([^/]+)(?:/blob/([^/]+)/(.*))?$").matchEntire(url)
        if (github != null) {
            val owner = github.groupValues[1]
            val repo = github.groupValues[2].removeSuffix(".git")
            val branch = github.groupValues[3]
            val path = github.groupValues[4]
            if (path.isNotEmpty()) return listOf("https://raw.githubusercontent.com/$owner/$repo/$branch/$path")
            return listOf("https://raw.githubusercontent.com/$owner/$repo/refs/heads/main/registry.json", "https://raw.githubusercontent.com/$owner/$repo/refs/heads/master/registry.json")
        }
        if (url.endsWith(".json", true)) return listOf(url)
        return listOf("$url/registry.json")
    }

    private fun getText(rawUrl: String): String {
        val url = rawUrl.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid HTTPS URL")
        require(url.isHttps) { "Repositories and manifests must use HTTPS" }
        Http.api.newCall(Request.Builder().url(url).header("User-Agent", "Luric/1.0").build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            if (!response.request.url.isHttps) throw IllegalArgumentException("Repository redirected away from HTTPS")
            return response.body?.string() ?: throw IllegalStateException("Empty response")
        }
    }

    private fun extensionTrackId(extensionId: String, trackId: String): String {
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(trackId.toByteArray(StandardCharsets.UTF_8))
        return "ext:$extensionId:$encoded"
    }

    private fun extensionBrowseId(extensionId: String, type: String, itemId: String): String {
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(itemId.toByteArray(StandardCharsets.UTF_8))
        return "extbrowse:$extensionId:$type:$encoded"
    }

    private fun parseExtensionBrowseId(browseId: String): Triple<String, String, String>? {
        if (!browseId.startsWith("extbrowse:")) return null
        val parts = browseId.split(':', limit = 4)
        if (parts.size != 4 || parts[1].isBlank() || parts[2] !in setOf("album", "artist", "playlist")) return null
        val id = runCatching { String(Base64.getUrlDecoder().decode(parts[3]), StandardCharsets.UTF_8) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        return Triple(parts[1], parts[2], id)
    }

    private fun parseExtensionTrackId(videoId: String): Pair<String, String>? {
        if (!videoId.startsWith("ext:")) return null
        val parts = videoId.split(':', limit = 3)
        if (parts.size != 3) return null
        return runCatching { parts[1] to String(Base64.getUrlDecoder().decode(parts[2]), StandardCharsets.UTF_8) }.getOrNull()
    }

    private fun values(
        id: String = "", videoId: String = "", query: String = "", title: String = "", artist: String = "",
        durationMs: Long = 0, qualityKbps: Int = 999
    ) = mapOf(
        "id" to id, "videoId" to videoId, "query" to query, "title" to title, "artist" to artist,
        "durationMs" to durationMs.toString(), "qualityKbps" to qualityKbps.toString()
    )

    private fun interpolate(template: String, values: Map<String, String>): String =
        Regex("\\{([a-zA-Z0-9_]+)}").replace(template) { match ->
            URLEncoder.encode(values[match.groupValues[1]].orEmpty(), "UTF-8")
        }

    private fun interpolateJson(template: JsonElement, values: Map<String, String>): JsonElement = when (template) {
        is JsonObject -> JsonObject(template.mapValues { interpolateJson(it.value, values) })
        is JsonArray -> JsonArray(template.map { interpolateJson(it, values) })
        is JsonPrimitive -> if (template.isString) {
            JsonPrimitive(Regex("\\{([a-zA-Z0-9_]+)}").replace(template.content) { match ->
                values[match.groupValues[1]].orEmpty()
            })
        } else template
        else -> template
    }

    private fun at(root: JsonElement?, path: String): JsonElement? {
        if (path.isBlank()) return root
        var node = root ?: return null
        for (part in path.split('.')) {
            node = when (node) {
                is JsonObject -> node[part] ?: return null
                is JsonArray -> {
                    val array = node
                    part.toIntOrNull()?.let { array.getOrNull(it) } ?: return null
                }
                else -> return null
            }
        }
        return node
    }

    private fun JsonElement?.asString(): String? = when (this) {
        is JsonPrimitive -> contentOrNull
        else -> null
    }

    private fun JsonElement?.asLong(): Long? = (this as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
    private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
    private fun JsonObject.value(vararg names: String): String? = names.firstNotNullOfOrNull { this[it].asString() }

    private fun installedRecords(): List<JsonObject> = readArray(INSTALLED).mapNotNull { it as? JsonObject }
    private fun readArray(key: String): JsonArray = runCatching { json.parseToJsonElement(prefs().getString(key, "[]") ?: "[]") as? JsonArray ?: JsonArray(emptyList()) }.getOrDefault(JsonArray(emptyList()))
    private fun writeRepositories(values: List<Repository>) {
        prefs().edit().putString(REPOSITORIES, JsonArray(values.map { buildJsonObject("url" to JsonPrimitive(it.url), "name" to JsonPrimitive(it.name)) }).toString()).apply()
    }
    private fun writeInstalled(values: List<JsonObject>) { prefs().edit().putString(INSTALLED, JsonArray(values).toString()).apply() }
    private fun readStringList(key: String): List<String> = runCatching { json.parseToJsonElement(prefs().getString(key, "[]") ?: "[]").jsonArray.mapNotNull { it.asString() } }.getOrDefault(emptyList())
    private fun encodeStringList(values: List<String>) = JsonArray(values.map { JsonPrimitive(it) }).toString()
    private fun priorityKey(capability: String) = when (capability) {
        "search" -> SEARCH_PRIORITY
        "stream" -> DOWNLOAD_PRIORITY
        else -> LYRICS_PRIORITY
    }
    private fun ensurePriorities() {
        listOf("search", "stream", "lyrics").forEach { capability ->
            val key = priorityKey(capability)
            val saved = readStringList(key)
            val all = installed().filter { it.enabled && it.supports(capability) }.map { it.id }
            prefs().edit().putString(key, encodeStringList(saved.filter { it in all } + all.filterNot { it in saved })).apply()
        }
    }

    private fun buildJsonObject(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(mapOf(*pairs))
}
