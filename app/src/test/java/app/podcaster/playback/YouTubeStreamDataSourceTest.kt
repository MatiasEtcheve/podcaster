package app.podcaster.playback

import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@UnstableApi
class YouTubeStreamDataSourceTest {

    @Test
    fun buildsAndExtractsLogicalYouTubeUris() {
        val uriStr = YouTubeStreamUris.buildUriString("dQw4w9WgXcQ")
        assertEquals("podcaster://youtube/dQw4w9WgXcQ", uriStr)
        assertEquals("dQw4w9WgXcQ", YouTubeStreamUris.extractVideoIdFromString(uriStr))
        assertEquals("yt_audio_v2_dQw4w9WgXcQ", YouTubeStreamUris.cacheKey("dQw4w9WgXcQ"))
        assertNull(YouTubeStreamUris.extractVideoIdFromString("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTubeStreamUris.extractVideoIdFromString("file:///data/app/audio.m4a"))
    }

    @Test
    fun retriesTransientDnsAndNetworkErrorsWithBackoff() {
        val policy = PodcasterLoadErrorHandlingPolicy()
        val dnsError = UnknownHostException("Unable to resolve host \"www.youtube.com\"")

        assertEquals(500L, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(dnsError, errorCount = 1))
        assertEquals(1_500L, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(dnsError, errorCount = 2))
        assertEquals(3_000L, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(dnsError, errorCount = 3))
        assertEquals(5_000L, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(dnsError, errorCount = 4))
        assertEquals(C.TIME_UNSET, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(dnsError, errorCount = 5))
        assertEquals(4, policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA))
    }

    @Test
    fun retriesExpiredAuthStatusQuicklyAndFailsFastOnFatalErrors() {
        val expired403 = YouTubeHttpStatusException(403, "HTTP 403")
        val expired410 = YouTubeHttpStatusException(410, "HTTP 410")
        val notFound404 = YouTubeHttpStatusException(404, "HTTP 404")
        val nonRetryable = NonRetryableStreamException("No playable audio stream")
        val parserErr = ParserException.createForMalformedContainer("bad container", null)

        assertEquals(250L, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(expired403, errorCount = 1))
        assertEquals(250L, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(expired410, errorCount = 2))
        assertEquals(C.TIME_UNSET, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(expired403, errorCount = 3))
        assertEquals(C.TIME_UNSET, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(notFound404, errorCount = 1))
        assertEquals(C.TIME_UNSET, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(nonRetryable, errorCount = 1))
        assertEquals(C.TIME_UNSET, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(parserErr, errorCount = 1))
        assertEquals(C.TIME_UNSET, PodcasterLoadErrorHandlingPolicy.computeRetryDelayMs(FileNotFoundException("missing"), errorCount = 1))
    }

    @Test
    fun classifiesNetworkErrorsAccurately() {
        assertTrue(PodcasterLoadErrorHandlingPolicy.isNetworkError(UnknownHostException("dns")))
        assertTrue(PodcasterLoadErrorHandlingPolicy.isNetworkError(SocketTimeoutException("timeout")))
        assertTrue(PodcasterLoadErrorHandlingPolicy.isNetworkError(RuntimeException(UnknownHostException("nested"))))
        assertTrue(PodcasterLoadErrorHandlingPolicy.isNetworkError(YouTubeHttpStatusException(403, "expired")))
        assertTrue(PodcasterLoadErrorHandlingPolicy.isNetworkError(YouTubeHttpStatusException(503, "unavailable")))
        assertFalse(PodcasterLoadErrorHandlingPolicy.isNetworkError(YouTubeHttpStatusException(404, "missing")))
        assertFalse(PodcasterLoadErrorHandlingPolicy.isNetworkError(NonRetryableStreamException("none")))
        assertFalse(PodcasterLoadErrorHandlingPolicy.isNetworkError(ParserException.createForMalformedContainer("bad", null)))
    }

    @Test
    fun computesPreCacheRangesSafely() {
        // Normal 25 MiB episode from start -> caches full episode from byte 0
        val shortEp = EpisodePreCacher.computePreCacheRange(
            positionMs = 5_000L,
            durationMs = 1_631_000L,
            contentLength = 25L * 1024L * 1024L,
        )
        assertEquals(EpisodePreCacher.ByteRange(0L, 25L * 1024L * 1024L), shortEp)

        // Resuming halfway through a 30 MiB episode -> starts at 15 MiB aligned down to 1 MiB
        val midEp = EpisodePreCacher.computePreCacheRange(
            positionMs = 900_000L,
            durationMs = 1_800_000L,
            contentLength = 30L * 1024L * 1024L,
        )
        assertEquals(EpisodePreCacher.ByteRange(15L * 1024L * 1024L, 15L * 1024L * 1024L), midEp)

        // Ultra-long 180 MiB episode -> capped at MAX_PRECACHE_BYTES (60 MiB) so LRU isn't thrashed
        val longEp = EpisodePreCacher.computePreCacheRange(
            positionMs = 0L,
            durationMs = 10_800_000L,
            contentLength = 180L * 1024L * 1024L,
        )
        assertEquals(EpisodePreCacher.ByteRange(0L, EpisodePreCacher.MAX_PRECACHE_BYTES), longEp)

        // Unknown content length -> starts at 0 with MAX_PRECACHE_BYTES cap
        val unknownEp = EpisodePreCacher.computePreCacheRange(
            positionMs = 0L,
            durationMs = 0L,
            contentLength = C.LENGTH_UNSET.toLong(),
        )
        assertEquals(EpisodePreCacher.ByteRange(0L, EpisodePreCacher.MAX_PRECACHE_BYTES), unknownEp)
    }
}
