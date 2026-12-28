package app.podcaster.playback

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Progressively caches the active streaming episode into the LRU [SimpleCache] while the
 * phone is awake/online, so locking the phone (veille / Battery Saver) or entering a dead
 * zone never interrupts the rest of the episode.
 *
 * Strictly best-effort: never surfaces errors and caps pre-caching to [MAX_PRECACHE_BYTES]
 * ahead of the current playback position so ultra-long podcasts don't evict their own head.
 */
@OptIn(UnstableApi::class)
class EpisodePreCacher(
    private val mediaCache: SimpleCache,
    private val cacheDataSourceFactory: CacheDataSource.Factory,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeVideoId: String? = null
    private var activeJob: Job? = null

    @Volatile
    private var activeWriter: CacheWriter? = null

    @Synchronized
    fun start(videoId: String, positionMs: Long, durationMs: Long) {
        if (videoId.isBlank()) return
        if (activeVideoId == videoId && activeJob?.isActive == true) return

        cancelLocked()
        activeVideoId = videoId

        activeJob = scope.launch {
            try {
                // Give ExoPlayer a head start on initial playback buffering before pre-caching.
                delay(INITIAL_DELAY_MS)

                val cacheKey = YouTubeStreamUris.cacheKey(videoId)
                val contentLength = ContentMetadata.getContentLength(mediaCache.getContentMetadata(cacheKey))
                val range = computePreCacheRange(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    contentLength = contentLength,
                ) ?: return@launch

                if (contentLength > 0L) {
                    val alreadyCached = mediaCache.getCachedBytes(cacheKey, range.startByte, range.lengthBytes)
                    if (alreadyCached >= range.lengthBytes) {
                        return@launch
                    }
                }

                val dataSpec = DataSpec.Builder()
                    .setUri(YouTubeStreamUris.buildUri(videoId))
                    .setKey(cacheKey)
                    .setPosition(range.startByte)
                    .setLength(range.lengthBytes)
                    .build()

                val writer = CacheWriter(
                    cacheDataSourceFactory.createDataSource(),
                    dataSpec,
                    ByteArray(BUFFER_SIZE_BYTES),
                    null,
                )
                activeWriter = writer
                writer.cache()
                Log.d("Podcaster", "Pre-cached $videoId (${range.startByte}..+${range.lengthBytes})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d("Podcaster", "Pre-cache paused/skipped for $videoId: ${e.message}")
            } finally {
                activeWriter = null
            }
        }
    }

    @Synchronized
    fun cancel() {
        cancelLocked()
    }

    private fun cancelLocked() {
        activeWriter?.cancel()
        activeWriter = null
        activeJob?.cancel()
        activeJob = null
        activeVideoId = null
    }

    data class ByteRange(
        val startByte: Long,
        val lengthBytes: Long,
    )

    companion object {
        const val INITIAL_DELAY_MS = 1_500L
        const val MAX_PRECACHE_BYTES = 60L * 1024L * 1024L // 60 MiB (~60 min of 128 kbps audio)
        private const val ALIGNMENT_BYTES = 1024L * 1024L  // 1 MiB fragment alignment
        private const val RESUME_OFFSET_THRESHOLD_MS = 30_000L
        private const val BUFFER_SIZE_BYTES = 64 * 1024

        fun computePreCacheRange(
            positionMs: Long,
            durationMs: Long,
            contentLength: Long,
            maxBytes: Long = MAX_PRECACHE_BYTES,
        ): ByteRange? {
            if (maxBytes <= 0L) return null
            if (contentLength <= 0L || contentLength == C.LENGTH_UNSET.toLong()) {
                return ByteRange(startByte = 0L, lengthBytes = maxBytes)
            }

            val startByte = if (positionMs > RESUME_OFFSET_THRESHOLD_MS && durationMs > 0L) {
                val fraction = (positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
                val raw = (contentLength.toDouble() * fraction).toLong()
                ((raw / ALIGNMENT_BYTES) * ALIGNMENT_BYTES).coerceIn(0L, contentLength)
            } else {
                0L
            }

            val remaining = (contentLength - startByte).coerceAtLeast(0L)
            if (remaining <= 0L) return null

            return ByteRange(
                startByte = startByte,
                lengthBytes = minOf(remaining, maxBytes),
            )
        }
    }
}
