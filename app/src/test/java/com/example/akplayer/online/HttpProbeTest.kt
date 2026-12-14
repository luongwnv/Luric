package com.example.akplayer.online

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class HttpProbeTest {
    @Test
    fun timing() {
        assumeTrue(System.getProperty("live") == "true")
        val body =
            """{"context":{"client":{"clientName":"WEB_REMIX","clientVersion":"1.20260707.12.00","hl":"en","gl":"US"}},"query":"son tung mtp"}"""
        val variants = listOf(
            "default" to Http.client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build(),
            "http1" to OkHttpClient.Builder().protocols(listOf(Protocol.HTTP_1_1))
                .callTimeout(15, TimeUnit.SECONDS).build(),
        )
        for ((name, c) in variants) repeat(2) {
            val t = System.currentTimeMillis()
            val r = runCatching {
                c.newCall(
                    Request.Builder()
                        .url("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
                        .post(body.toRequestBody("application/json".toMediaType()))
                        .header(
                            "User-Agent",
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
                        )
                        .header("Origin", "https://music.youtube.com").build()
                ).execute()
                    .use { "${it.code} ${it.protocol} ${it.body!!.string().length} handshake=${it.handshake?.tlsVersion}" }
            }
            println("$name: ${System.currentTimeMillis() - t}ms ${r.getOrElse { it.toString() }}")
        }
    }
}
