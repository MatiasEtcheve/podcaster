package app.podcaster.playback

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.youtube.ResolvedStreams
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

object YouTubeStreamUris {
    const val SCHEME = "podcaster"
    const val HOST = "youtube"
    // The new extractor can select a different container or track for the same video.
    // Never splice a cached byte range from the previous extractor into that stream.
    const val CACHE_KEY_PREFIX = "yt_audio_v2_"
    private const val PREFIX = "$SCHEME://$HOST/"

    fun buildUriString(videoId: String): String = "$PREFIX$videoId"

    fun buildUri(videoId: String): Uri = Uri.parse(buildUriString(videoId))

    fun extractVideoIdFromString(raw: String?): String? {
        if (raw.isNullOrBlank() || !raw.startsWith(PREFIX)) return null
        val id = raw.removePrefix(PREFIX).substringBefore('?').substringBefore('#').trim('/')
        return id.takeIf { it.isNotBlank() }
    }

    fun extractVideoId(uri: Uri?): String? = extractVideoIdFromString(uri?.toString())

    fun cacheKey(videoId: String): String = "$CACHE_KEY_PREFIX$videoId"
}

class YouTubeHttpStatusException(
    val statusCode: Int,
    message: String,
) : IOException(message) {
    val isAuthExpired: Boolean
        get() = statusCode == 403 || statusCode == 410
}

class NonRetryableStreamException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

interface StreamUrlResolver {
    suspend fun resolveStream(videoId: String): ResolvedStreams
    suspend fun invalidate(videoId: String)
}

class RepositoryStreamUrlResolver(
    private val repository: PodcasterRepository,
) : StreamUrlResolver {
    override suspend fun resolveStream(videoId: String): ResolvedStreams =
        repository.resolveStreamsCachedById(videoId)

    override suspend fun invalidate(videoId: String) {
        repository.invalidateStreamCache(videoId)
    }
}

/**
 * Upstream DataSource that resolves logical `podcaster://youtube/<videoId>` URIs into
 * direct `googlevideo.com` audio URLs lazily — ONLY when [CacheDataSource] misses disk cache.
 *
 * If the signed YouTube URL later expires mid-stream (HTTP 403/410), this invalidates the
 * cached stream URL so Media3's retry immediately fetches a fresh one.
 */
@OptIn(UnstableApi::class)
class YouTubeResolvingDataSource(
    private val upstream: DataSource,
    private val resolver: StreamUrlResolver,
) : DataSource {

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val resolver: StreamUrlResolver,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeResolvingDataSource(upstreamFactory.createDataSource(), resolver)
    }

    private var activeVideoId: String? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val videoId = YouTubeStreamUris.extractVideoId(dataSpec.uri)
        activeVideoId = videoId

        val resolvedSpec = if (videoId != null) {
            val stream = resolveBlocking(videoId)
            dataSpec.withUri(Uri.parse(stream.audioUrl))
                .withAdditionalHeaders(mapOf("User-Agent" to stream.userAgent))
        } else {
            dataSpec
        }

        return try {
            upstream.open(resolvedSpec)
        } catch (e: YouTubeHttpStatusException) {
            if (e.isAuthExpired && videoId != null) {
                invalidateBlocking(videoId)
            }
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return try {
            upstream.read(buffer, offset, length)
        } catch (e: YouTubeHttpStatusException) {
            val videoId = activeVideoId
            if (e.isAuthExpired && videoId != null) {
                invalidateBlocking(videoId)
            }
            throw e
        }
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        activeVideoId = null
        upstream.close()
    }

    private fun resolveBlocking(videoId: String): ResolvedStreams {
        return try {
            runBlocking { resolver.resolveStream(videoId) }
        } catch (e: IOException) {
            throw e
        } catch (e: IllegalStateException) {
            throw NonRetryableStreamException(e.message ?: "No playable audio stream", e)
        } catch (e: Exception) {
            val ioCause = findCause<IOException>(e)
            if (ioCause != null) {
                throw ioCause
            }
            Log.w("Podcaster", "Stream resolution failed for $videoId: ${e.message}")
            throw IOException(e.message ?: "Unable to resolve YouTube stream", e)
        }
    }

    private fun invalidateBlocking(videoId: String) {
        try {
            runBlocking { resolver.invalidate(videoId) }
        } catch (_: Exception) {
        }
    }
}

/**
 * Dispatches `file://` URIs to [FileDataSource] (offline downloads) and all streamed URIs
 * to [CacheDataSource] backed by [YouTubeResolvingDataSource] -> [YouTubeChunkedDataSource].
 */
@OptIn(UnstableApi::class)
class PodcasterRoutingDataSource(
    private val fileDataSource: DataSource,
    private val streamDataSource: DataSource,
) : DataSource {

    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        fileDataSource.addTransferListener(transferListener)
        streamDataSource.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val delegate = if (dataSpec.uri.scheme == "file") fileDataSource else streamDataSource
        active = delegate
        return delegate.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val delegate = active ?: return C.RESULT_END_OF_INPUT
        return delegate.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        active?.responseHeaders ?: emptyMap()

    override fun close() {
        val delegate = active
        active = null
        delegate?.close()
    }
}

@OptIn(UnstableApi::class)
object PodcasterMediaFactories {
    const val CACHE_FRAGMENT_SIZE_BYTES = 1024L * 1024L // 1 MiB, matches YouTubeChunkedDataSource

    fun createStreamCacheDataSourceFactory(
        mediaCache: SimpleCache,
        httpClient: OkHttpClient,
        resolver: StreamUrlResolver,
    ): CacheDataSource.Factory {
        val chunkedFactory = YouTubeChunkedDataSource.Factory(httpClient)
        val resolvingFactory = YouTubeResolvingDataSource.Factory(chunkedFactory, resolver)
        val cacheSinkFactory = CacheDataSink.Factory()
            .setCache(mediaCache)
            .setFragmentSize(CACHE_FRAGMENT_SIZE_BYTES)
        return CacheDataSource.Factory()
            .setCache(mediaCache)
            .setCacheWriteDataSinkFactory(cacheSinkFactory)
            .setUpstreamDataSourceFactory(resolvingFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun createPlaybackDataSourceFactory(
        streamCacheFactory: CacheDataSource.Factory,
    ): DataSource.Factory {
        val fileFactory = FileDataSource.Factory()
        return DataSource.Factory {
            PodcasterRoutingDataSource(
                fileDataSource = fileFactory.createDataSource(),
                streamDataSource = streamCacheFactory.createDataSource(),
            )
        }
    }
}

/**
 * Media3 retry policy tuned for mobile streaming & wake-from-sleep DNS transitions:
 * - Retries transient DNS/network errors with short exponential backoff (~10s total window).
 * - Immediately retries expired YouTube signed URLs (HTTP 403/410) after cache invalidation.
 * - Fails fast on non-retryable stream or parser errors.
 */
@OptIn(UnstableApi::class)
class PodcasterLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(MAX_RETRIES) {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long =
        computeRetryDelayMs(loadErrorInfo.exception, loadErrorInfo.errorCount)

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = MAX_RETRIES

    companion object {
        const val MAX_RETRIES = 4
        const val MAX_AUTH_RETRIES = 2
        const val AUTH_RETRY_DELAY_MS = 250L
        private val BACKOFF_DELAYS_MS = longArrayOf(500L, 1_500L, 3_000L, 5_000L)

        fun computeRetryDelayMs(error: Throwable, errorCount: Int): Long {
            if (findCause<NonRetryableStreamException>(error) != null ||
                findCause<ParserException>(error) != null ||
                findCause<FileNotFoundException>(error) != null
            ) {
                return C.TIME_UNSET
            }

            val httpError = findCause<YouTubeHttpStatusException>(error)
            if (httpError != null) {
                return when {
                    httpError.isAuthExpired -> if (errorCount <= MAX_AUTH_RETRIES) AUTH_RETRY_DELAY_MS else C.TIME_UNSET
                    httpError.statusCode in 400..499 && httpError.statusCode != 429 -> C.TIME_UNSET
                    else -> backoffDelayMs(errorCount)
                }
            }

            return backoffDelayMs(errorCount)
        }

        fun backoffDelayMs(errorCount: Int): Long {
            if (errorCount <= 0 || errorCount > MAX_RETRIES) return C.TIME_UNSET
            return BACKOFF_DELAYS_MS[(errorCount - 1).coerceIn(0, BACKOFF_DELAYS_MS.lastIndex)]
        }

        fun isNetworkError(throwable: Throwable?): Boolean {
            if (throwable == null) return false
            if (findCause<NonRetryableStreamException>(throwable) != null ||
                findCause<ParserException>(throwable) != null ||
                findCause<FileNotFoundException>(throwable) != null
            ) {
                return false
            }
            val httpError = findCause<YouTubeHttpStatusException>(throwable)
            if (httpError != null) {
                return httpError.isAuthExpired || httpError.statusCode == 429 || httpError.statusCode >= 500
            }
            return findCause<UnknownHostException>(throwable) != null ||
                findCause<SocketTimeoutException>(throwable) != null ||
                findCause<ConnectException>(throwable) != null ||
                findCause<IOException>(throwable) != null
        }
    }
}

internal inline fun <reified T : Throwable> findCause(error: Throwable?): T? {
    var cur = error
    var depth = 0
    while (cur != null && depth < 12) {
        if (cur is T) return cur
        cur = cur.cause
        depth++
    }
    return null
}
