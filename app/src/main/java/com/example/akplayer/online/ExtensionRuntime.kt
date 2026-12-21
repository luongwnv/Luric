package com.example.akplayer.online

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.evaluate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Cookie
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.io.File
import java.security.SecureRandom
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Sandboxed QuickJS runner for SpotiFLAC/Mornye .sflx packages. */
internal object ExtensionRuntime {
    private const val TAG = "ExtensionRuntime"
    private const val MAX_SCRIPT_BYTES = 2 * 1024 * 1024
    private const val MAX_HTTP_BODY_BYTES = 8 * 1024 * 1024
    private const val MAX_EXTENSION_DOWNLOAD_BYTES = 1024L * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var appContext: Context? = null
    private val runtimes = ConcurrentHashMap<String, Runtime>()
    private val pendingAuthUrls = ConcurrentHashMap<String, String>()
    private val openedAuthUrls = ConcurrentHashMap.newKeySet<String>()
    private val pendingGrants = ConcurrentHashMap<String, String>()

    private data class SignedSessionConfig(
        val namespace: String,
        val baseUrl: String,
        val appVersion: String,
        val platform: String,
        val callbackUrl: String,
        val schemeLabel: String,
        val headerPrefix: String,
        val timeWindowSeconds: Long,
        val endpoints: Map<String, String>,
    )

    private data class SignedSessionRecord(
        val installId: String,
        val sessionId: String = "",
        val sessionSecret: String = "",
        val expiresAt: String = "",
        val issuedAt: String = "",
    )

    private data class SignedSessionAttempt(
        val record: SignedSessionRecord? = null,
        val authUrl: String? = null,
        val error: String? = null,
    )

    private class Runtime(
        val quickJs: QuickJs,
        val manifest: JsonObject,
        val dataDir: File,
        val storage: android.content.SharedPreferences,
    ) {
        val cookies = java.util.Collections.synchronizedList(mutableListOf<Cookie>())
        @Volatile var progress: ((Float) -> Unit)? = null
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        scheduleSessionRefresh(appContext!!)
    }

    private const val REFRESH_JOB_ID = 0x7cf5
    @Volatile private var refreshScheduled = false

    // Keep signed sessions from lapsing while the app sits idle: a periodic job renews them in the background.
    private fun scheduleSessionRefresh(context: Context) {
        if (refreshScheduled) return
        refreshScheduled = true
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? android.app.job.JobScheduler ?: return
            val job = android.app.job.JobInfo.Builder(REFRESH_JOB_ID, android.content.ComponentName(context, SessionRefreshJob::class.java))
                .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(6 * 60 * 60 * 1000L)
                .setPersisted(false)
                .build()
            scheduler.schedule(job)
        }
    }

    /** Renews every usable signed session that is past its renewal point. Safe to call off the main thread. */
    fun refreshSessions() {
        val context = appContext ?: return
        for (extension in runCatching { ExtensionManager.installed() }.getOrDefault(emptyList())) {
            if (!extension.enabled) continue
            val config = runCatching { signedSessionConfig(extension.manifest) }.getOrNull() ?: continue
            if (config.endpoints["refresh"] == null) continue
            val existing = runtimes[extension.id]
            val runtime = existing ?: runCatching {
                val source = File(context.filesDir, "extension_packages/${extension.id}/index.js")
                    .takeIf { it.isFile && it.length() in 1..MAX_SCRIPT_BYTES.toLong() }?.readText(Charsets.UTF_8) ?: return@runCatching null
                createRuntime(context, extension, source)
            }.getOrNull() ?: continue
            try {
                synchronized(runtime) {
                    val record = loadSignedSession(runtime, config)
                    if (sessionIsUsable(record)) refreshSignedSessionIfNeeded(runtime, config, record)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Background session refresh failed for ${extension.id}", e)
            } finally {
                if (existing == null) runCatching { runtime.quickJs.close() }
            }
        }
    }

    fun invalidate(id: String) {
        runtimes.keys.filter { it == id || it.startsWith("$id#") }.forEach { runtimes.remove(it)?.quickJs?.close() }
    }

    fun call(
        extension: ExtensionManager.InstalledExtension,
        method: String,
        argsJson: String,
        onProgress: ((Float) -> Unit)? = null,
        lane: String? = null,
    ): String? {
        val context = appContext ?: error("ExtensionRuntime is not initialized")
        val source = File(context.filesDir, "extension_packages/${extension.id}/index.js")
            .takeIf { it.isFile && it.length() in 1..MAX_SCRIPT_BYTES.toLong() }
            ?.readText(Charsets.UTF_8)
            ?: throw IllegalStateException("Extension ${extension.id} has no valid index.js")
        val key = if (lane == null) extension.id else "${extension.id}#$lane"
        val runtime = runtimes[key] ?: synchronized(this) {
            runtimes[key] ?: createRuntime(context, extension, source).also { runtimes[key] = it }
        }
        return synchronized(runtime) {
            runtime.progress = onProgress
            try { runBlocking(Dispatchers.IO) {
                runtime.quickJs.evaluationTimeoutMillis = 45_000
                runtime.quickJs.memoryLimit = 64L * 1024 * 1024
                runtime.quickJs.maxStackSize = 1024L * 1024
                val quotedArgs = argsJson
                runtime.quickJs.evaluate<String?>(
                    """
                    await (async function() {
                      if (!__luricExtension) throw new Error("Extension did not call registerExtension()");
                      if (typeof __luricExtension.initialize === "function" && !__luricInitialized) {
                        var __initialized = await __luricExtension.initialize({});
                        if (__initialized === false) throw new Error("Extension initialization failed");
                        __luricInitialized = true;
                      }
                      var __fn = __luricExtension[${jsQuote(method)}];
                      if (typeof __fn !== "function") return null;
                      var __result = await __fn.apply(__luricExtension, JSON.parse(${jsQuote(quotedArgs)}));
                      return JSON.stringify(__result === undefined ? null : __result);
                    })()
                    """.trimIndent(),
                    filename = "extension-call.js"
                )
            } } finally {
                runtime.progress = null
            }
        }
    }

    private fun createRuntime(context: Context, extension: ExtensionManager.InstalledExtension, source: String): Runtime {
        val id = extension.id
        val dataDir = File(context.filesDir, "extension_data/$id").apply { mkdirs() }
        val storage = context.getSharedPreferences("extension_js_$id", Context.MODE_PRIVATE)
        val runtime = QuickJs.create(Dispatchers.IO)
        val record = Runtime(runtime, extension.manifest, dataDir, storage)
        runtime.evaluationTimeoutMillis = 45_000
        runtime.memoryLimit = 64L * 1024 * 1024
        runtime.maxStackSize = 1024L * 1024
        runtime.function("__luricHttp") { args ->
            val requestText = args.firstOrNull() as? String ?: throw IllegalArgumentException("Invalid HTTP request")
            httpRequest(record, requestText)
        }
        runtime.function("__luricSignedFetch") { args ->
            val requestText = args.firstOrNull() as? String ?: throw IllegalArgumentException("Invalid signed request")
            signedSessionFetch(record, requestText)
        }
        runtime.function("__luricSignedSession") { args ->
            val operation = args.firstOrNull()?.toString().orEmpty()
            signedSessionOperation(record, operation)
        }
        runtime.function("__luricStorageGet") { args ->
            requireStorage(record)
            val key = args.firstOrNull()?.toString().orEmpty()
            storage.getString(key, "null") ?: "null"
        }
        runtime.function("__luricStorageSet") { args ->
            requireStorage(record)
            val key = args.getOrNull(0)?.toString().orEmpty()
            require(key.isNotBlank() && key.length <= 256) { "Invalid storage key" }
            val value = args.getOrNull(1)?.toString() ?: "null"
            require(value.length <= 256 * 1024) { "Extension storage value is too large" }
            json.parseToJsonElement(value)
            storage.edit().putString(key, value).apply()
            null
        }
        runtime.function("__luricStorageRemove") { args ->
            requireStorage(record)
            storage.edit().remove(args.firstOrNull()?.toString().orEmpty()).apply()
            null
        }
        runtime.function("__luricClearCookies") {
            record.cookies.clear()
            null
        }
        runtime.function("__luricLog") { args ->
            val level = args.getOrNull(0)?.toString().orEmpty()
            val message = args.drop(1).joinToString(" ") { it?.toString() ?: "null" }.take(3000)
            when (level) {
                "error" -> Log.e(TAG, "${extension.id}: $message")
                "warn" -> Log.w(TAG, "${extension.id}: $message")
                "debug" -> Log.d(TAG, "${extension.id}: $message")
                else -> Log.i(TAG, "${extension.id}: $message")
            }
            null
        }
        runtime.function("__luricUtils") { args ->
            val op = args.getOrNull(0)?.toString().orEmpty()
            val first = args.getOrNull(1)?.toString().orEmpty()
            val second = args.getOrNull(2)?.toString().orEmpty()
            when (op) {
                "md5" -> digest("MD5", first)
                "sha256" -> digest("SHA-256", first)
                "base64Encode" -> Base64.getEncoder().encodeToString(first.toByteArray(Charsets.UTF_8))
                "base64Decode" -> runCatching { String(Base64.getDecoder().decode(first), Charsets.UTF_8) }.getOrDefault("")
                "hmacSHA256" -> hmac(first, second, "HmacSHA256")
                "hmacSHA256Base64" -> Base64.getEncoder().encodeToString(hmacBytes(first, second, "HmacSHA256"))
                "hmacSHA1" -> hmacBytes(first, second, "HmacSHA1").map { it.toInt() and 0xff }
                else -> null
            }
        }
        runtime.function("__luricFile") { args ->
            val op = args.getOrNull(0)?.toString().orEmpty()
            val path = args.getOrNull(1)?.toString().orEmpty()
            val value = args.getOrNull(2)?.toString().orEmpty()
            val file = extensionFile(record, path)
            when (op) {
                "exists" -> file.exists()
                "read" -> if (file.isFile && file.length() <= MAX_HTTP_BODY_BYTES) file.readText(Charsets.UTF_8) else null
                "write" -> {
                    file.parentFile?.mkdirs()
                    require(value.toByteArray(Charsets.UTF_8).size <= MAX_HTTP_BODY_BYTES) { "Extension file is too large" }
                    file.writeText(value, Charsets.UTF_8)
                    true
                }
                "download" -> extensionFileTransfer(record, file, value, false)
                "downloadSegments" -> extensionFileTransfer(record, file, value, true)
                "delete" -> !file.exists() || file.delete()
                else -> null
            }
        }
        try {
            runBlocking(Dispatchers.IO) {
                runtime.evaluate<Unit>(compatibilityPrelude(), filename = "extension-runtime.js")
                runtime.evaluate<Unit>(source, filename = "index.js")
            }
        } catch (e: Exception) {
            runtime.close()
            throw IllegalArgumentException("Could not load ${extension.name}: ${e.message ?: "invalid JavaScript"}", e)
        }
        return record
    }

    private fun compatibilityPrelude(): String = """
        var __luricExtension = null;
        var __luricInitialized = false;
        function registerExtension(extension) { __luricExtension = extension || null; }
        var __luricHeaders = function(input) {
          if (!input) return {};
          if (input.headers) return input.headers || {};
          return input;
        };
        var __luricRequest = function(method, url, body, options) {
          options = options || {};
          var params = options.params || {};
          if (Object.keys(params).length) {
            var pairs = [];
            Object.keys(params).forEach(function(key) {
              var values = Array.isArray(params[key]) ? params[key] : [params[key]];
              values.forEach(function(value) { pairs.push(encodeURIComponent(key) + "=" + encodeURIComponent(String(value))); });
            });
            url += (url.indexOf("?") >= 0 ? "&" : "?") + pairs.join("&");
          }
          var result = JSON.parse(__luricHttp(JSON.stringify({method:method, url:url, body:body, headers:__luricHeaders(options)})));
          result.status = result.statusCode;
          return result;
        };
        var http = {
          get:function(url, options){return __luricRequest("GET",url,null,options);},
          post:function(url, body, options){return __luricRequest("POST",url,body,options);},
          put:function(url, body, options){return __luricRequest("PUT",url,body,options);},
          patch:function(url, body, options){return __luricRequest("PATCH",url,body,options);},
          delete:function(url, options){return __luricRequest("DELETE",url,null,options);},
          request:function(url, options){options=options||{};return __luricRequest(options.method||"GET",url,options.body,options);},
          clearCookies:function(){return __luricClearCookies();}
        };
        var fetch = function(url, options) {
          options = options || {};
          var response = __luricRequest(options.method || "GET", String(url), options.body, options);
          response.statusText = "";
          response.url = String(url);
          response.text = function(){return response.body || "";};
          response.json = function(){return JSON.parse(response.body || "null");};
          response.arrayBuffer = function(){return response.body || "";};
          return response;
        };
        var log = {
          debug:function(){__luricLog.apply(null,["debug"].concat(Array.prototype.slice.call(arguments)));},
          info:function(){__luricLog.apply(null,["info"].concat(Array.prototype.slice.call(arguments)));},
          warn:function(){__luricLog.apply(null,["warn"].concat(Array.prototype.slice.call(arguments)));},
          error:function(){__luricLog.apply(null,["error"].concat(Array.prototype.slice.call(arguments)));}
        };
        var console = log;
        var storage = {
          get:function(key){return JSON.parse(__luricStorageGet(String(key)));},
          set:function(key,value){return __luricStorageSet(String(key),JSON.stringify(value));},
          remove:function(key){return __luricStorageRemove(String(key));}
        };
        var localStorage = {
          getItem:function(key){var v=storage.get(key);return v == null ? null : String(v);},
          setItem:function(key,value){storage.set(key,String(value));},
          removeItem:function(key){storage.remove(key);},
          clear:function(){return true;}
        };
        var utils = {
          parseJSON:function(value){return JSON.parse(value);},
          stringifyJSON:function(value){return JSON.stringify(value);},
          base64Encode:function(value){return __luricUtils("base64Encode",String(value));},
          base64Decode:function(value){return __luricUtils("base64Decode",String(value));},
          md5:function(value){return __luricUtils("md5",String(value));},
          sha256:function(value){return __luricUtils("sha256",String(value));},
          hmacSHA256:function(value,key){return __luricUtils("hmacSHA256",String(value),String(key));},
          hmacSHA256Base64:function(value,key){return __luricUtils("hmacSHA256Base64",String(value),String(key));},
          hmacSHA1:function(key,value){return __luricUtils("hmacSHA1",String(key),String(value));}
        };
        var file = {
          exists:function(path){return __luricFile("exists",String(path));},
          read:function(path){return __luricFile("read",String(path));},
          write:function(path,value){return __luricFile("write",String(path),String(value));},
          download:function(url,path,options){
            options=options||{};
            return JSON.parse(__luricFile("download",String(path),JSON.stringify({url:String(url),headers:options.headers||{}})));
          },
          downloadSegments:function(urls,path,options){
            options=options||{};
            return JSON.parse(__luricFile("downloadSegments",String(path),JSON.stringify({urls:urls||[],headers:options.headers||{}})));
          },
          delete:function(path){return __luricFile("delete",String(path));}
        };
        var session = {
          signedFetch:function(method,path,body,headers){
            return JSON.parse(__luricSignedFetch(JSON.stringify({method:method,path:path,body:body,headers:headers||{}})));
          },
          status:function(){return JSON.parse(__luricSignedSession("status"));},
          clear:function(){return JSON.parse(__luricSignedSession("clear"));},
          completeGrant:function(grant){
            return JSON.parse(__luricSignedSession("completeGrant"));
          }
        };
        var gobackend = {
          sanitizeFilename:function(value){return String(value).replace(/[\\/:*?"<>|]/g,"_").trim();},
          getLocalTime:function(){var d=new Date();return {hour:d.getHours(),minute:d.getMinutes(),timezone:"UTC"};}
        };
        var atob = function(value){return utils.base64Decode(value);};
        var btoa = function(value){return utils.base64Encode(value);};
        var module = {exports:{}};
        var exports = module.exports;
    """.trimIndent()

    private fun httpRequest(runtime: Runtime, requestJson: String): String {
        val request = json.parseToJsonElement(requestJson) as? JsonObject ?: error("Invalid HTTP request")
        val rawUrl = request.string("url") ?: error("Missing request URL")
        val url = rawUrl.toHttpUrlOrNull() ?: error("Invalid request URL")
        validateHost(runtime.manifest, url)
        val method = request.string("method")?.uppercase() ?: "GET"
        require(method in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")) { "Unsupported HTTP method" }
        val headers = (request["headers"] as? JsonObject)?.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }?.toMap().orEmpty()
        val bodyElement = request["body"]
        val bodyText = when (bodyElement) {
            null, kotlinx.serialization.json.JsonNull -> null
            is JsonPrimitive -> if (bodyElement.isString) bodyElement.content else bodyElement.toString()
            else -> bodyElement.toString()
        }
        val mediaType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
            ?.toMediaType() ?: "application/json; charset=utf-8".toMediaType()
        val requestBody = bodyText?.toRequestBody(mediaType)
        val client = Http.api.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        var currentUrl: HttpUrl = url
        var currentMethod = method
        var currentBody = requestBody
        var response: okhttp3.Response? = null
        for (redirectCount in 0..10) {
            val builder = Request.Builder().url(currentUrl).header("User-Agent", "Luric/1.0")
            val requestHeaders = if (currentUrl.host == url.host) headers else headers.filterKeys {
                !it.equals("Authorization", true) && !it.equals("Cookie", true) && !it.equals("Proxy-Authorization", true)
            }
            requestHeaders.forEach { (key, value) -> builder.header(key, value) }
            if (requestHeaders.keys.none { it.equals("Cookie", true) }) {
                val cookieHeader = synchronized(runtime.cookies) {
                    runtime.cookies.removeAll { it.expiresAt <= System.currentTimeMillis() }
                    runtime.cookies.filter { it.matches(currentUrl) }.joinToString("; ") { "${it.name}=${it.value}" }
                }
                if (cookieHeader.isNotBlank()) builder.header("Cookie", cookieHeader)
            }
            when (currentMethod) {
                "GET" -> builder.get()
                "HEAD" -> builder.head()
                "POST" -> builder.post(currentBody ?: ByteArray(0).toRequestBody(null))
                "PUT" -> builder.put(currentBody ?: ByteArray(0).toRequestBody(null))
                "PATCH" -> builder.patch(currentBody ?: ByteArray(0).toRequestBody(null))
                "DELETE" -> if (currentBody == null) builder.delete() else builder.delete(currentBody)
            }
            response = client.newCall(builder.build()).execute()
            val parsedCookies = Cookie.parseAll(response.request.url, response.headers)
            if (parsedCookies.isNotEmpty()) synchronized(runtime.cookies) {
                parsedCookies.forEach { cookie ->
                    runtime.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                    if (cookie.expiresAt > System.currentTimeMillis()) runtime.cookies.add(cookie)
                }
            }
            val location = response.header("Location")
            val isRedirect = response.code in setOf(301, 302, 303, 307, 308) && location != null
            if (!isRedirect) break
            if (redirectCount >= 10) {
                response.close()
                throw IllegalStateException("Too many extension HTTP redirects")
            }
            val nextUrl = currentUrl.resolve(location!!) ?: throw IllegalArgumentException("Invalid redirect URL")
            validateHost(runtime.manifest, nextUrl)
            if (response.code == 303 || response.code in setOf(301, 302) && currentMethod == "POST") {
                currentMethod = "GET"
                currentBody = null
            }
            response.close()
            response = null
            currentUrl = nextUrl
        }
        val result = response ?: throw IllegalStateException("No HTTP response")
        result.use { res ->
            val body = res.body.byteStream().use { readLimited(it, MAX_HTTP_BODY_BYTES) }
            val headerMap = LinkedHashMap<String, String>()
            for (name in res.headers.names()) {
                headerMap[name] = res.headers.values(name).joinToString(", ")
            }
            return buildJsonObject {
                put("statusCode", JsonPrimitive(res.code))
                put("status", JsonPrimitive(res.code))
                put("ok", JsonPrimitive(res.isSuccessful))
                put("body", JsonPrimitive(String(body, Charsets.UTF_8)))
                put("url", JsonPrimitive(res.request.url.toString()))
                put("headers", JsonObject(headerMap.mapValues { JsonPrimitive(it.value) }))
            }.toString()
        }
    }

    private fun validateHost(manifest: JsonObject, url: HttpUrl) {
        require(url.isHttps) { "Extensions may access HTTPS endpoints only" }
        val allowed = ((manifest["permissions"] as? JsonObject)?.get("network") as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
        val host = url.host.lowercase()
        require(allowed.any { domain ->
            val rule = domain.lowercase().removePrefix("*.")
            host == rule || domain.startsWith("*.") && host.endsWith(".$rule")
        }) { "Extension network permission denied for ${url.host}" }
    }

    private fun requireStorage(runtime: Runtime) {
        val enabled = (runtime.manifest["permissions"] as? JsonObject)?.get("storage")
            ?.let { (it as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() } == true
        require(enabled) { "Extension has no storage permission" }
    }

    private fun extensionFile(runtime: Runtime, path: String): File {
        val permissions = runtime.manifest["permissions"] as? JsonObject
        require((permissions?.get("file") as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() == true) {
            "Extension has no file permission"
        }
        val relative = path.replace('\\', '/').removePrefix("/")
        require(relative.isNotBlank() && relative.split('/').none { it == ".." || it.isBlank() }) { "Invalid extension file path" }
        val root = runtime.dataDir.canonicalFile
        val target = File(root, relative).canonicalFile
        require(target.path.startsWith(root.path + File.separator)) { "Extension file path is outside its data directory" }
        return target
    }

    internal fun localFileUrl(extension: ExtensionManager.InstalledExtension, path: String): String? = runCatching {
        val filePermission = ((extension.manifest["permissions"] as? JsonObject)?.get("file") as? JsonPrimitive)
            ?.contentOrNull?.toBooleanStrictOrNull() == true
        require(filePermission) { "Extension has no file permission" }
        val context = appContext ?: return null
        val root = File(context.filesDir, "extension_data/${extension.id}").canonicalFile
        val supplied = File(path.replace('\\', '/'))
        val target = if (supplied.isAbsolute) supplied.canonicalFile else {
            val relative = path.replace('\\', '/').removePrefix("/")
            require(relative.isNotBlank() && relative.split('/').none { it == ".." || it.isBlank() }) {
                "Invalid extension file path"
            }
            File(root, relative).canonicalFile
        }
        require(target.path.startsWith(root.path + File.separator) && target.isFile) {
            "Extension returned a file outside its data directory"
        }
        Uri.fromFile(target).toString()
    }.getOrNull()

    private const val SEGMENT_PARALLELISM = 4

    private fun extensionFileTransfer(runtime: Runtime, target: File, requestJson: String, segmented: Boolean): String {
        val request = json.parseToJsonElement(requestJson) as? JsonObject ?: error("Invalid extension file download")
        val headersObject = request["headers"] as? JsonObject
        val headers = headersObject?.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }?.toMap().orEmpty()
        val urls = if (segmented) {
            (request["urls"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull {
                (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            } ?: emptyList()
        } else {
            listOfNotNull(request.string("url")?.takeIf(String::isNotBlank))
        }
        require(urls.isNotEmpty() && urls.size <= 2000) { "Extension download has no valid URLs" }
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, target.name + ".partial")
        partial.delete()
        var written = 0L
        try {
            partial.outputStream().buffered(64 * 1024).use { output ->
                if (urls.size == 1) {
                    written = streamExtensionUrl(runtime, urls[0], headers, output) { runtime.progress?.invoke(it) }
                    runtime.progress?.invoke(1f)
                } else {
                    fetchInOrder(urls.size, SEGMENT_PARALLELISM, { index ->
                        java.io.ByteArrayOutputStream().also { streamExtensionUrl(runtime, urls[index], headers, it) {} }
                    }) { index, segment ->
                        written += segment.size()
                        require(written <= MAX_EXTENSION_DOWNLOAD_BYTES) { "Extension download exceeded the size limit" }
                        segment.writeTo(output)
                        runtime.progress?.invoke((index + 1f) / urls.size)
                    }
                }
            }
            require(written > 0L) { "Extension download was empty" }
            if (target.exists()) require(target.delete()) { "Could not replace extension download" }
            require(partial.renameTo(target)) { "Could not publish extension download" }
            return JsonObject(
                mapOf(
                    "success" to JsonPrimitive(true),
                    "file_path" to JsonPrimitive(target.relativeTo(runtime.dataDir.canonicalFile).invariantSeparatorsPath),
                    "size_bytes" to JsonPrimitive(written)
                )
            ).toString()
        } catch (e: Exception) {
            partial.delete()
            throw e
        }
    }

    private fun streamExtensionUrl(
        runtime: Runtime,
        rawUrl: String,
        headers: Map<String, String>,
        output: java.io.OutputStream,
        onFraction: (Float) -> Unit,
    ): Long {
        val initialUrl = rawUrl.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid extension download URL")
        validateHost(runtime.manifest, initialUrl)
        val client = Http.api.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.MINUTES)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        var currentUrl = initialUrl
        var method = "GET"
        for (redirect in 0..10) {
            val builder = Request.Builder().url(currentUrl).header("User-Agent", "Luric/1.0")
            val requestHeaders = if (currentUrl.host == initialUrl.host) headers else headers.filterKeys {
                !it.equals("Authorization", true) && !it.equals("Cookie", true) && !it.equals("Proxy-Authorization", true)
            }
            requestHeaders.forEach { (key, value) -> builder.header(key, value) }
            builder.get()
            client.newCall(builder.build()).execute().use { response ->
                val location = response.header("Location")
                if (response.code in setOf(301, 302, 303, 307, 308) && location != null) {
                    if (redirect == 10) throw IllegalStateException("Too many extension download redirects")
                    currentUrl = currentUrl.resolve(location) ?: throw IllegalArgumentException("Invalid extension download redirect")
                    validateHost(runtime.manifest, currentUrl)
                    if (response.code == 303 || response.code in setOf(301, 302) && method == "POST") method = "GET"
                    return@use
                }
                if (!response.isSuccessful) throw IllegalStateException("Extension download HTTP ${response.code}")
                val body = response.body ?: throw IllegalStateException("Extension download returned no body")
                if (body.contentLength() > MAX_EXTENSION_DOWNLOAD_BYTES) throw IllegalStateException("Extension download exceeded the size limit")
                val input = body.byteStream()
                val total = body.contentLength()
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    copied += count
                    if (copied > MAX_EXTENSION_DOWNLOAD_BYTES) throw IllegalStateException("Extension download exceeded the size limit")
                    output.write(buffer, 0, count)
                    if (total > 0) onFraction((copied.toFloat() / total).coerceAtMost(1f))
                }
                return copied
            }
        }
        throw IllegalStateException("Extension download could not be opened")
    }

    private fun signedSessionFetch(runtime: Runtime, requestText: String): String = runCatching {
        val request = json.parseToJsonElement(requestText) as? JsonObject ?: error("Invalid signed request")
        val config = signedSessionConfig(runtime.manifest) ?: error("signedSession is not configured")
        val method = request.string("method")?.uppercase(Locale.US) ?: error("Signed request method is missing")
        require(method in setOf("GET", "POST", "PUT", "PATCH", "DELETE")) { "Unsupported signed request method" }
        val path = request.string("path")?.takeIf(String::isNotBlank) ?: error("Signed request path is missing")
        val bodyElement = request["body"]
        val body = when (bodyElement) {
            null, kotlinx.serialization.json.JsonNull -> ""
            is JsonPrimitive -> if (bodyElement.isString) bodyElement.content else bodyElement.toString()
            else -> bodyElement.toString()
        }
        val extraHeaders = (request["headers"] as? JsonObject)?.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }?.toMap().orEmpty()

        var sessionRecord = loadSignedSession(runtime, config)
        if (!sessionIsUsable(sessionRecord)) {
            val bootstrap = bootstrapSignedSession(runtime, config, sessionRecord)
            sessionRecord = bootstrap.record ?: return@runCatching verificationOrError(bootstrap)
        }
        sessionRecord = refreshSignedSessionIfNeeded(runtime, config, sessionRecord)

        var retriedInvalidSession = false
        var providerRetry = 0
        while (true) {
            val result = signedRequest(runtime, config, sessionRecord, method, path, body, extraHeaders)
            val status = result.long("statusCode")?.toInt() ?: 0
            val gatewayCode = result.value("code")?.uppercase(Locale.US)
            val origin = result.value("origin")?.lowercase(Locale.US)
            val action = result.value("action")?.lowercase(Locale.US)
            if (!retriedInvalidSession && status == 401 && gatewayCode == "SESSION_INVALID" &&
                origin == "gateway" && action == "bootstrap_session") {
                saveSignedSession(runtime, config, sessionRecord.copy(sessionId = "", sessionSecret = "", expiresAt = ""))
                val bootstrap = bootstrapSignedSession(runtime, config, sessionRecord)
                sessionRecord = bootstrap.record ?: return@runCatching verificationOrError(bootstrap)
                retriedInvalidSession = true
                continue
            }
            if (status == 428 && gatewayCode == "VERIFY_REQUIRED" && origin == "gateway" && action == "verify") {
                // A fresh bootstrap issues a new challenge, which would void the one the user may be solving.
                pendingAuthUrls[runtime.manifest.value("name").orEmpty()]?.let {
                    return@runCatching verificationOrError(SignedSessionAttempt(authUrl = it))
                }
                val bootstrap = bootstrapSignedSession(runtime, config, sessionRecord)
                if (bootstrap.authUrl != null) return@runCatching verificationOrError(bootstrap)
            }
            if (providerRetry >= 2 || !isRetryableProviderUnavailable(result)) return@runCatching result.toString()
            val delayMs = signedRetryDelayMillis(result, providerRetry) ?: return@runCatching result.toString()
            try {
                if (delayMs > 0) Thread.sleep(delayMs)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return@runCatching result.toString()
            }
            providerRetry++
        }
        ""
    }.getOrElse { e ->
        Log.w(TAG, "Signed request failed for ${runtime.manifest.value("name") ?: "extension"}: ${e.message}")
        JsonObject(mapOf("ok" to JsonPrimitive(false), "error" to JsonPrimitive(e.message ?: "Signed request failed"))).toString()
    }

    private fun isRetryableProviderUnavailable(result: JsonObject): Boolean =
        result.value("code")?.equals("PROVIDER_UNAVAILABLE", ignoreCase = true) == true &&
            (result["retryable"] as? JsonPrimitive)?.booleanOrNull == true &&
            (result.value("retry_mode") ?: result.value("retryMode"))
                ?.equals("same_operation", ignoreCase = true) == true

    private fun signedRetryDelayMillis(result: JsonObject, retryCount: Int): Long? {
        val contractDelay = listOf("retry_after_seconds", "retryAfterSeconds")
            .firstNotNullOfOrNull { key ->
                (result[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
            }
        val headerDelay = (result["headers"] as? JsonObject)
            ?.entries?.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
            ?.value.let { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() }
        val delaySeconds = contractDelay ?: headerDelay
        val delayMs = if (delaySeconds == null) 250L * (1L shl retryCount)
            else if (delaySeconds < 0) return null else (delaySeconds * 1000.0).toLong()
        return delayMs.takeIf { it <= 15_000L }
    }

    private fun signedSessionOperation(runtime: Runtime, operation: String): String = runCatching {
        val config = signedSessionConfig(runtime.manifest) ?: error("signedSession is not configured")
        when (operation) {
            "status" -> {
                val current = loadSignedSession(runtime, config)
                JsonObject(mapOf(
                    "authenticated" to JsonPrimitive(sessionIsUsable(current)),
                    "expires_at" to JsonPrimitive(current.expiresAt),
                    "install_id" to JsonPrimitive(current.installId),
                    "session_id" to JsonPrimitive(current.sessionId),
                    "app_version" to JsonPrimitive(config.appVersion),
                    "platform" to JsonPrimitive(config.platform),
                )).toString()
            }
            "clear" -> {
                val current = loadSignedSession(runtime, config)
                saveSignedSession(runtime, config, current.copy(sessionId = "", sessionSecret = "", expiresAt = ""))
                val extensionId = runtime.manifest.value("name").orEmpty()
                pendingAuthUrls.remove(extensionId)
                openedAuthUrls.remove(extensionId)
                JsonObject(mapOf("success" to JsonPrimitive(true))).toString()
            }
            "completeGrant" -> {
                val extensionId = runtime.manifest.value("name").orEmpty()
                val grant = pendingGrants[extensionId] ?: error("No pending session grant")
                val current = loadSignedSession(runtime, config)
                val payload = buildJsonObject {
                    put("grant", JsonPrimitive(grant))
                    put("install_id", JsonPrimitive(current.installId))
                    put("app_version", JsonPrimitive(config.appVersion))
                    put("platform", JsonPrimitive(config.platform))
                }
                val response = sessionHttpRequest(
                    runtime,
                    config.endpoint(config.endpoints["exchange"] ?: "/session/exchange"),
                    "POST",
                    payload.toString(),
                    mapOf("Accept" to "application/json", "Content-Type" to "application/json", "User-Agent" to "SpotiFLAC-Mobile/${config.appVersion}"),
                )
                val status = response.long("statusCode")?.toInt() ?: 0
                require(status in 200..299) { "Session grant exchange failed (HTTP $status): ${response.value("body").orEmpty().take(200)}" }
                val data = json.parseToJsonElement(response.value("body").orEmpty()) as? JsonObject ?: error("Invalid session grant response")
                val sessionId = data.value("session_id") ?: error("Session grant response omitted session ID")
                val secret = data.value("session_secret") ?: error("Session grant response omitted secret")
                val expires = data.value("expires_at") ?: error("Session grant response omitted expiry")
                saveSignedSession(runtime, config, current.copy(sessionId = sessionId, sessionSecret = secret, expiresAt = expires, issuedAt = nowInstant()))
                pendingGrants.remove(extensionId)
                pendingAuthUrls.remove(extensionId)
                openedAuthUrls.remove(extensionId)
                JsonObject(mapOf("success" to JsonPrimitive(true))).toString()
            }
            else -> error("Unsupported signed session operation")
        }
    }.getOrElse { e ->
        JsonObject(mapOf("success" to JsonPrimitive(false), "error" to JsonPrimitive(e.message ?: "Signed session operation failed"))).toString()
    }

    private fun signedSessionConfig(manifest: JsonObject): SignedSessionConfig? {
        val raw = manifest["signedSession"] as? JsonObject ?: return null
        val namespace = raw.value("namespace")?.takeIf(String::isNotBlank) ?: return null
        val baseUrl = raw.value("baseUrl")?.takeIf(String::isNotBlank) ?: return null
        val endpoints = (raw["endpoints"] as? JsonObject)?.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)?.let { key to it }
        }?.toMap().orEmpty()
        return SignedSessionConfig(
            namespace = namespace,
            baseUrl = baseUrl,
            appVersion = raw.value("appVersion")?.takeIf(String::isNotBlank) ?: "ext-1.0",
            platform = raw.value("platform")?.takeIf(String::isNotBlank) ?: "extension",
            callbackUrl = raw.value("callbackUrl")?.takeIf(String::isNotBlank) ?: "spotiflac://session-grant",
            schemeLabel = raw.value("schemeLabel")?.takeIf(String::isNotBlank) ?: "SPOTIFLAC-HMAC-V1",
            headerPrefix = raw.value("headerPrefix")?.takeIf(String::isNotBlank) ?: "X-Sig-",
            timeWindowSeconds = raw.long("timeWindowSeconds")?.takeIf { it > 0 } ?: 300L,
            endpoints = endpoints,
        )
    }

    private fun signedStorageKey(config: SignedSessionConfig): String {
        val scope = listOf(config.namespace, config.baseUrl.lowercase(Locale.US), config.appVersion.lowercase(Locale.US), config.platform.lowercase(Locale.US)).joinToString("\n")
        return "__signed_session_" + digest("SHA-256", scope)
    }

    private fun loadSignedSession(runtime: Runtime, config: SignedSessionConfig): SignedSessionRecord {
        requireStorage(runtime)
        val key = signedStorageKey(config)
        val saved = runtime.storage.getString(key, null)?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val installId = saved?.value("install_id")?.takeIf(String::isNotBlank) ?: randomHex(16)
        return SignedSessionRecord(
            installId,
            saved?.value("session_id").orEmpty(),
            saved?.value("session_secret").orEmpty(),
            saved?.value("expires_at").orEmpty(),
            saved?.value("issued_at").orEmpty(),
        ).also { if (saved?.value("install_id") != installId) saveSignedSession(runtime, config, it) }
    }

    private fun saveSignedSession(runtime: Runtime, config: SignedSessionConfig, value: SignedSessionRecord) {
        requireStorage(runtime)
        val encoded = JsonObject(mapOf(
            "install_id" to JsonPrimitive(value.installId),
            "session_id" to JsonPrimitive(value.sessionId),
            "session_secret" to JsonPrimitive(value.sessionSecret),
            "expires_at" to JsonPrimitive(value.expiresAt),
            "issued_at" to JsonPrimitive(value.issuedAt),
        )).toString()
        check(runtime.storage.edit().putString(signedStorageKey(config), encoded).commit()) { "Could not persist signed session" }
    }

    private fun sessionIsUsable(record: SignedSessionRecord): Boolean {
        if (record.sessionId.isBlank() || record.sessionSecret.isBlank()) return false
        val expiry = runCatching { java.time.Instant.parse(record.expiresAt).toEpochMilli() }.getOrNull()
        return expiry == null || expiry > System.currentTimeMillis()
    }

    private fun bootstrapSignedSession(runtime: Runtime, config: SignedSessionConfig, current: SignedSessionRecord): SignedSessionAttempt = runCatching {
        val endpoint = config.endpoint(config.endpoints["bootstrap"] ?: "/bootstrap").newBuilder()
            .addQueryParameter("app_version", config.appVersion)
            .addQueryParameter("install_id", current.installId)
            .build()
        val response = sessionHttpRequest(
            runtime,
            endpoint,
            "GET",
            null,
            mapOf("Accept" to "application/json", "User-Agent" to "SpotiFLAC-Mobile/${config.appVersion}"),
        )
        val status = response.long("statusCode")?.toInt() ?: 0
        require(status in 200..299) { "Signed session bootstrap failed (HTTP $status)" }
        val data = json.parseToJsonElement(response.value("body").orEmpty()) as? JsonObject ?: error("Invalid signed session bootstrap response")
        val id = data.value("session_id").orEmpty()
        val secret = data.value("session_secret").orEmpty()
        val expires = data.value("expires_at").orEmpty()
        if (id.isNotBlank() && secret.isNotBlank() && expires.isNotBlank()) {
            val next = current.copy(sessionId = id, sessionSecret = secret, expiresAt = expires, issuedAt = nowInstant())
            saveSignedSession(runtime, config, next)
            return@runCatching SignedSessionAttempt(record = next)
        }
        val challengeId = data.value("challenge_id").orEmpty()
        var authUrl = data.value("auth_url") ?: data.value("challenge_url")
        if (authUrl.isNullOrBlank() && challengeId.isNotBlank()) {
            val callback = Uri.parse(config.callbackUrl).buildUpon()
                .appendQueryParameter("cb_version", "v2grant")
                .appendQueryParameter("state", runtime.manifest.value("name").orEmpty())
                .build()
            authUrl = config.endpoint(config.endpoints["challenge"] ?: "/challenge").newBuilder()
                .addQueryParameter("id", challengeId)
                .addQueryParameter("cb", callback.toString())
                .build().toString()
        }
        require(!authUrl.isNullOrBlank()) { "Signed session bootstrap returned neither a session nor a verification link" }
        require(authUrl.startsWith("https://")) { "Signed session verification link must use HTTPS" }
        val extensionId = runtime.manifest.value("name").orEmpty()
        pendingAuthUrls[extensionId] = authUrl
        SignedSessionAttempt(authUrl = authUrl)
    }.getOrElse { SignedSessionAttempt(error = it.message ?: "Signed session bootstrap failed") }

    private fun verificationOrError(attempt: SignedSessionAttempt): String = if (!attempt.authUrl.isNullOrBlank()) {
        JsonObject(mapOf(
            "ok" to JsonPrimitive(false),
            "needsVerification" to JsonPrimitive(true),
            "error" to JsonPrimitive("VERIFY_REQUIRED"),
            "open_auth_url" to JsonPrimitive(attempt.authUrl),
            "auth_url" to JsonPrimitive(attempt.authUrl),
        )).toString()
    } else {
        JsonObject(mapOf("ok" to JsonPrimitive(false), "error" to JsonPrimitive(attempt.error ?: "Signed session is unavailable"))).toString()
    }

    private fun nowInstant(): String = java.time.Instant.now().toString()

    private fun shouldRenewSignedSession(current: SignedSessionRecord): Boolean {
        val expiry = runCatching { java.time.Instant.parse(current.expiresAt).toEpochMilli() }.getOrNull() ?: return false
        val now = System.currentTimeMillis()
        // Always renew in the final hour, the floor that also covers sessions saved before issuedAt existed.
        if (expiry - now <= 60 * 60 * 1000L) return true
        val issued = runCatching { java.time.Instant.parse(current.issuedAt).toEpochMilli() }.getOrNull() ?: return false
        if (issued >= expiry) return false
        // Past the halfway point of this session's lifetime: renew now, while a valid session can still sign the request.
        return now - issued >= (expiry - issued) / 2
    }

    private fun refreshSignedSessionIfNeeded(runtime: Runtime, config: SignedSessionConfig, current: SignedSessionRecord): SignedSessionRecord {
        val refresh = config.endpoints["refresh"] ?: return current
        if (!shouldRenewSignedSession(current)) return current
        val body = buildJsonObject { put("install_id", JsonPrimitive(current.installId)) }.toString()
        val response = runCatching { signedRequest(runtime, config, current, "POST", refresh, body, emptyMap()) }.getOrNull() ?: return current
        if (response.long("statusCode")?.toInt() !in 200..299) return current
        val data = runCatching { json.parseToJsonElement(response.value("body").orEmpty()) as? JsonObject }.getOrNull() ?: return current
        val renewedExpiry = data.value("expires_at")?.takeIf(String::isNotBlank)
        val next = current.copy(
            sessionId = data.value("session_id")?.takeIf(String::isNotBlank) ?: current.sessionId,
            sessionSecret = data.value("session_secret")?.takeIf(String::isNotBlank) ?: current.sessionSecret,
            expiresAt = renewedExpiry ?: current.expiresAt,
            issuedAt = if (renewedExpiry != null) nowInstant() else current.issuedAt,
        )
        if (next != current) saveSignedSession(runtime, config, next)
        return next
    }

    private fun signedRequest(
        runtime: Runtime,
        config: SignedSessionConfig,
        session: SignedSessionRecord,
        method: String,
        path: String,
        body: String,
        extraHeaders: Map<String, String>,
    ): JsonObject {
        val url = config.endpoint(path)
        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val nonce = randomHex(12)
        val bodyHash = digest("SHA-256", body)
        val window = (System.currentTimeMillis() / 1000L) / config.timeWindowSeconds
        val rollingInput = "$window:${session.sessionId}"
        val rollingKey = Base64.getUrlEncoder().withoutPadding().encodeToString(hmacBytes(rollingInput, session.sessionSecret, "HmacSHA256"))
        val signingInput = listOf(
            config.schemeLabel,
            method,
            url.encodedPath,
            "",
            bodyHash,
            timestamp,
            nonce,
            session.sessionId,
            config.appVersion,
            config.platform,
        ).joinToString("\n")
        val signature = Base64.getUrlEncoder().withoutPadding().encodeToString(hmacBytes(signingInput, rollingKey, "HmacSHA256"))
        val headers = linkedMapOf(
            "Accept" to "application/json",
            "User-Agent" to "SpotiFLAC-Mobile/${config.appVersion}",
            "${config.headerPrefix}Session" to session.sessionId,
            "${config.headerPrefix}Timestamp" to timestamp,
            "${config.headerPrefix}Nonce" to nonce,
            "${config.headerPrefix}Body-SHA256" to bodyHash,
            "${config.headerPrefix}Signature" to signature,
            "${config.headerPrefix}App-Version" to config.appVersion,
            "${config.headerPrefix}Platform" to config.platform,
        ) + extraHeaders
        val result = sessionHttpRequest(runtime, url, method, body.takeIf { it.isNotEmpty() }, headers)
        val contract = runCatching { json.parseToJsonElement(result.value("body").orEmpty()) as? JsonObject }.getOrNull()
        if (contract == null) return result
        val enriched = result.toMutableMap()
        listOf("error", "code", "origin", "action", "retryable", "retry_mode", "retryMode", "retry_after_seconds", "retryAfterSeconds")
            .forEach { key -> contract[key]?.let { enriched[key] = it } }
        contract["retry_mode"]?.let { enriched["retryMode"] = it }
        contract["retry_after_seconds"]?.let { enriched["retryAfterSeconds"] = it }
        return JsonObject(enriched)
    }

    private fun sessionHttpRequest(
        runtime: Runtime,
        url: okhttp3.HttpUrl,
        method: String,
        body: String?,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject {
        val request = buildJsonObject {
            put("method", JsonPrimitive(method))
            put("url", JsonPrimitive(url.toString()))
            if (body != null) put("body", JsonPrimitive(body))
            put("headers", JsonObject(headers.mapValues { JsonPrimitive(it.value) }))
        }
        return json.parseToJsonElement(httpRequest(runtime, request.toString())) as? JsonObject ?: error("Invalid signed session response")
    }

    private fun SignedSessionConfig.endpoint(path: String): okhttp3.HttpUrl {
        val cleaned = path.trim()
        val base = (baseUrl.trimEnd('/') + "/").toHttpUrlOrNull() ?: error("Invalid signed session base URL")
        require(base.isHttps) { "Signed session requires HTTPS" }
        val resolved = if (cleaned.startsWith("https://")) cleaned.toHttpUrlOrNull() else base.resolve(cleaned.trimStart('/'))
        require(resolved != null && resolved.isHttps) { "Invalid signed session endpoint" }
        return resolved
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Opens a verification page once; the app resumes after the callback URI arrives. */
    internal fun openPendingVerification(extensionId: String) {
        val url = pendingAuthUrls[extensionId] ?: return
        if (!openedAuthUrls.add(extensionId)) return
        val context = appContext ?: return
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            openedAuthUrls.remove(extensionId)
            Log.w(TAG, "Could not open verification page for $extensionId", it)
        }
    }

    internal fun allowVerificationPrompt() = openedAuthUrls.clear()

    internal fun needsVerification(): Boolean = pendingAuthUrls.isNotEmpty()

    internal fun completeGrantFromCallback(extensionId: String, grant: String): Boolean {
        if (extensionId.isBlank() || grant.isBlank()) return false
        pendingGrants[extensionId] = grant
        val extension = ExtensionManager.installed().firstOrNull { it.id == extensionId && it.enabled } ?: return false
        val result = runCatching { call(extension, "completeGrant", "[]") }.getOrNull() ?: return false
        val success = runCatching { json.parseToJsonElement(result) as? JsonObject }.getOrNull()
            ?.get("success")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true
        if (success) {
            pendingAuthUrls.remove(extensionId)
            openedAuthUrls.remove(extensionId)
            invalidate(extensionId)
        } else {
            val error = runCatching { (json.parseToJsonElement(result) as? JsonObject)?.value("error") }.getOrNull()
            Log.w(TAG, "Session grant exchange failed for $extensionId: $error")
            pendingAuthUrls.remove(extensionId)
            openedAuthUrls.remove(extensionId)
        }
        return success
    }

    private fun digest(algorithm: String, value: String): String = MessageDigest.getInstance(algorithm)
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun hmac(value: String, key: String, algorithm: String): String =
        hmacBytes(value, key, algorithm).joinToString("") { "%02x".format(it) }

    private fun hmacBytes(value: String, key: String, algorithm: String): ByteArray {
        val mac = Mac.getInstance(algorithm)
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), algorithm))
        return mac.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream(minOf(limit, 16 * 1024))
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= limit) { "Extension HTTP response is too large" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun jsQuote(value: String): String = JsonPrimitive(value).toString()
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.value(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(key: String): Long? = value(key)?.toLongOrNull()
}
