package app.podcaster.data.youtube

import app.podcaster.data.db.EpisodeChapter
import app.podcaster.ui.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeExtractorTest {

    @Test
    fun extractsVideoIdsFromStandardUrls() {
        assertEquals(
            "dQw4w9WgXcQ",
            NewPipeYouTubeExtractor.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertEquals(
            "dQw4w9WgXcQ",
            NewPipeYouTubeExtractor.extractVideoId("https://youtu.be/dQw4w9WgXcQ?t=42"),
        )
        assertNull(
            NewPipeYouTubeExtractor.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"),
        )
    }

    @Test
    fun extractsPlaylistIdAndChannelHandle() {
        assertEquals(
            "PLaE_mZALZ0V3lAEAvIfZC-aKf2ATIY3uy",
            NewPipeYouTubeExtractor.extractPlaylistId(
                "https://www.youtube.com/playlist?list=PLaE_mZALZ0V3lAEAvIfZC-aKf2ATIY3uy"
            ),
        )
        assertEquals(
            "@longwave",
            NewPipeYouTubeExtractor.extractHandleOrFallback("https://www.youtube.com/@longwave", "Long Wave"),
        )
    }

    @Test
    fun serializesChaptersRoundTrip() {
        val chapters = listOf(
            EpisodeChapter(0, "Intro"),
            EpisodeChapter(640, "Main topic"),
        )
        val json = EpisodeChapter.toJson(chapters)
        assertEquals(chapters, EpisodeChapter.fromJson(json))
    }

    @Test
    fun formatsDurationsAndClocks() {
        assertEquals("38:16", Formatters.formatClock(2296))
        assertEquals("1:12:40", Formatters.formatClock(4360))
        assertEquals("1 h 02", Formatters.formatDurationShort(3720))
        assertEquals("48 min", Formatters.formatDurationShort(2880))
        assertEquals("1.2×", Formatters.formatSpeed(1.2f))
        assertEquals("2×", Formatters.formatSpeed(2.0f))
    }
}
