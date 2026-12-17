package com.example.akplayer.online

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

@UnstableApi
class ChunkedDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long = CHUNK_BYTES,
    private val chunked: (DataSpec) -> Boolean,
) : DataSource {
    private var spec: DataSpec? = null
    private var next = 0L
    private var end = 0L
    private var left = 0L
    private var straight = false
    private var opened = false
    private var fileLength: Long? = null

    override fun addTransferListener(transferListener: TransferListener) =
        upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val unset = C.LENGTH_UNSET.toLong()
        if (!chunked(dataSpec) || (dataSpec.length != unset && dataSpec.length <= chunkBytes)) {
            straight = true
            opened = true
            return upstream.open(dataSpec)
        }
        straight = false
        spec = dataSpec
        fileLength = null
        next = dataSpec.position
        end = if (dataSpec.length == unset) Long.MAX_VALUE else dataSpec.position + dataSpec.length
        val got = openPiece()
        val total = totalLength(upstream.responseHeaders)
        if (total == null) {
            if (upstream.uri?.scheme == "file") {
                upstream.close()
                opened = false
                straight = true
                val fullLength = upstream.open(dataSpec)
                opened = true
                return fullLength
            }
            straight = true
            return got
        }
        fileLength = total
        if (end == Long.MAX_VALUE || end > total) end = total
        return end - dataSpec.position
    }

    private fun openPiece(): Long {
        val s = checkNotNull(spec)
        val want = minOf(chunkBytes, end - next)
        val got = upstream.open(s.subrange(next - s.position, want))
        opened = true
        left = if (got == C.LENGTH_UNSET.toLong()) want else minOf(got, want)
        return got
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (straight) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (next >= end) return C.RESULT_END_OF_INPUT
        if (left <= 0L) nextPiece() ?: return C.RESULT_END_OF_INPUT
        var n = upstream.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n == C.RESULT_END_OF_INPUT) {
            if (next >= end) return C.RESULT_END_OF_INPUT
            nextPiece() ?: return C.RESULT_END_OF_INPUT
            n = upstream.read(buffer, offset, minOf(length.toLong(), left).toInt())
            if (n == C.RESULT_END_OF_INPUT) return n
        }
        next += n
        left -= n
        return n
    }

    private fun nextPiece(): Unit? {
        upstream.close()
        opened = false
        val got = openPiece()
        val total = totalLength(upstream.responseHeaders)
        val expected = fileLength
        if (expected != null && total != expected) {
            throw java.io.IOException("The stream changed length mid-song: $expected bytes, then ${total ?: "none stated"}")
        }
        return if (got == 0L || left <= 0L) null else Unit
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        spec = null
        straight = false
        if (opened) {
            opened = false
            upstream.close()
        }
    }

    companion object {
        const val CHUNK_BYTES = 2L * 1024 * 1024

        internal fun totalLength(headers: Map<String, List<String>>): Long? {
            val value = headers.entries.firstOrNull {
                it.key?.equals(
                    "Content-Range",
                    ignoreCase = true
                ) == true
            }?.value?.firstOrNull() ?: return null
            return value.substringAfterLast('/', "").trim().toLongOrNull()
        }
    }
}
