package app.podcaster.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeChunkedDataSourceTest {

    @Test
    fun parsesClenAndContentRange() {
        assertEquals(
            20194158L,
            YouTubeChunkedDataSource.parseClenFromUri(
                "https://rr2.googlevideo.com/videoplayback?expire=1&clen=20194158&mime=audio%2Fmp4"
            ),
        )
        assertNull(YouTubeChunkedDataSource.parseClenFromUri("https://example.com/audio.mp3"))
        assertEquals(
            20194158L,
            YouTubeChunkedDataSource.parseContentRangeTotal("bytes 5242880-6291455/20194158"),
        )
    }

    @Test
    fun appendsAndReplacesRangeQueryParam() {
        val base = "https://rr2.googlevideo.com/videoplayback?clen=20194158&itag=140"
        val withRange = YouTubeChunkedDataSource.appendRangeQueryParam(base, 0L, 524287L)
        assertEquals("$base&range=0-524287", withRange)

        val replaced = YouTubeChunkedDataSource.appendRangeQueryParam(withRange, 524288L, 1572863L)
        assertEquals("$base&range=524288-1572863", replaced)
    }

    @Test
    fun clampsChunkEndToTotalLength() {
        assertEquals(524287L, YouTubeChunkedDataSource.computeChunkEnd(0L, 524288L, 20194158L))
        assertEquals(20194157L, YouTubeChunkedDataSource.computeChunkEnd(20000000L, 1048576L, 20194158L))
    }
}
