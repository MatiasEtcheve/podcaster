package app.podcaster.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.podcaster.data.youtube.OkHttpDownloader
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/**
 * Bounded-range HTTP DataSource for YouTube googlevideo.com streams.
 *
 * YouTube's CDN heavily throttles open-ended Range requests (Range: bytes=X-),
 * causing 10-15s stalls on seek/skip. Requesting bounded byte chunks (512 KiB - 1 MiB)
 * via explicit Range headers runs at full unthrottled CDN speed (~70-180ms per chunk).
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val httpClient: OkHttpClient,
    private val firstChunkBytes: Long = FIRST_CHUNK_BYTES,
    private val subsequentChunkBytes: Long = SUBSEQUENT_CHUNK_BYTES,
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val httpClient: OkHttpClient,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = YouTubeChunkedDataSource(httpClient)
    }

    private var currentDataSpec: DataSpec? = null
    private var currentUri: Uri? = null
    private var currentPosition: Long = 0L
    private var bytesRemainingInSpec: Long = C.LENGTH_UNSET.toLong()
    private var knownTotalLength: Long = C.LENGTH_UNSET.toLong()
    private var isFirstChunk: Boolean = true

    private var activeResponse: Response? = null
    private var activeStream: InputStream? = null
    private var chunkBytesRemaining: Long = 0L
    private var opened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        currentDataSpec = dataSpec
        currentUri = dataSpec.uri
        currentPosition = dataSpec.position
        isFirstChunk = true
        knownTotalLength = parseClenFromUri(dataSpec.uri.toString()) ?: C.LENGTH_UNSET.toLong()
        bytesRemainingInSpec = dataSpec.length

        transferInitializing(dataSpec)
        openNextChunk()
        opened = true
        transferStarted(dataSpec)

        return when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            knownTotalLength != C.LENGTH_UNSET.toLong() -> (knownTotalLength - dataSpec.position).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemainingInSpec == 0L) return C.RESULT_END_OF_INPUT
        if (knownTotalLength != C.LENGTH_UNSET.toLong() && currentPosition >= knownTotalLength) {
            return C.RESULT_END_OF_INPUT
        }

        if (activeStream == null || chunkBytesRemaining == 0L) {
            closeCurrentChunk()
            if (knownTotalLength != C.LENGTH_UNSET.toLong() && currentPosition >= knownTotalLength) {
                return C.RESULT_END_OF_INPUT
            }
            openNextChunk()
            if (activeStream == null) return C.RESULT_END_OF_INPUT
        }

        val stream = activeStream ?: return C.RESULT_END_OF_INPUT
        val maxToRead = if (bytesRemainingInSpec != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesRemainingInSpec).toInt()
        } else {
            length
        }

        val readCount = stream.read(buffer, offset, maxToRead)
        if (readCount == -1) {
            closeCurrentChunk()
            if (knownTotalLength != C.LENGTH_UNSET.toLong() && currentPosition < knownTotalLength) {
                openNextChunk()
                val retry = activeStream?.read(buffer, offset, maxToRead) ?: -1
                if (retry <= 0) return C.RESULT_END_OF_INPUT
                advanceCounters(retry)
                return retry
            }
            return C.RESULT_END_OF_INPUT
        }

        advanceCounters(readCount)
        return readCount
    }

    private fun advanceCounters(count: Int) {
        currentPosition += count
        if (chunkBytesRemaining > 0L) {
            chunkBytesRemaining = (chunkBytesRemaining - count).coerceAtLeast(0L)
        }
        if (bytesRemainingInSpec != C.LENGTH_UNSET.toLong()) {
            bytesRemainingInSpec = (bytesRemainingInSpec - count).coerceAtLeast(0L)
        }
        bytesTransferred(count)
    }

    private fun openNextChunk() {
        val uri = currentUri ?: throw IOException("URI is null")
        val url = uri.toString()
        val desiredChunkSize = if (isFirstChunk) firstChunkBytes else subsequentChunkBytes
        isFirstChunk = false

        val requestedLen = if (bytesRemainingInSpec != C.LENGTH_UNSET.toLong()) {
            minOf(desiredChunkSize, bytesRemainingInSpec)
        } else {
            desiredChunkSize
        }

        val endByte = computeChunkEnd(
            start = currentPosition,
            chunkSize = requestedLen,
            knownTotalLength = knownTotalLength,
        )

        val useRangeQuery = url.contains("googlevideo.com", ignoreCase = true) && knownTotalLength > 0L
        val requestBuilder = Request.Builder()
            .header("User-Agent", OkHttpDownloader.USER_AGENT)
        if (useRangeQuery) {
            requestBuilder.url(appendRangeQueryParam(url, currentPosition, endByte))
        } else {
            requestBuilder
                .url(url)
                .header("Range", "bytes=$currentPosition-$endByte")
        }

        val response = httpClient.newCall(requestBuilder.build()).execute()
        if (response.code == 416) {
            // Reached EOF
            response.close()
            knownTotalLength = currentPosition
            return
        }
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw YouTubeHttpStatusException(code, "HTTP $code for range $currentPosition-$endByte")
        }

        parseContentRangeTotal(response.header("Content-Range"))?.let { total ->
            knownTotalLength = total
        }

        val body = response.body ?: run {
            response.close()
            throw IOException("Empty response body")
        }

        activeResponse = response
        activeStream = body.byteStream()
        val contentLen = body.contentLength()
        chunkBytesRemaining = if (contentLen > 0L) contentLen else (endByte - currentPosition + 1L)
    }

    private fun closeCurrentChunk() {
        runCatching { activeStream?.close() }
        runCatching { activeResponse?.close() }
        activeStream = null
        activeResponse = null
        chunkBytesRemaining = 0L
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        closeCurrentChunk()
        currentUri = null
        currentDataSpec = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    companion object {
        const val FIRST_CHUNK_BYTES = 512L * 1024L       // 512 KiB (~70ms seek latency)
        const val SUBSEQUENT_CHUNK_BYTES = 1024L * 1024L // 1 MiB (~140ms steady-state)

        fun parseClenFromUri(url: String): Long? =
            Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()

        fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            return Regex("/(\\d+)$").find(header.trim())?.groupValues?.getOrNull(1)?.toLongOrNull()
        }

        fun computeChunkEnd(start: Long, chunkSize: Long, knownTotalLength: Long): Long {
            val rawEnd = start + chunkSize.coerceAtLeast(1L) - 1L
            return if (knownTotalLength > 0L) {
                minOf(rawEnd, knownTotalLength - 1L).coerceAtLeast(start)
            } else {
                rawEnd
            }
        }

        fun appendRangeQueryParam(url: String, start: Long, end: Long): String {
            val cleaned = url.replace(Regex("([?&])range=[^&]*&?"), "$1").trimEnd('&', '?')
            val sep = if (cleaned.contains("?")) "&" else "?"
            return "$cleaned${sep}range=$start-$end"
        }
    }
}
