package app.podcaster.data.db

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeEntityTest {

    @Test
    fun marksEpisodeFinishedWithinFivePercentOfEnd() {
        val durationMs = 1_000_000L
        assertFalse(EpisodeEntity.isFinishedPosition(0L, durationMs))
        assertFalse(EpisodeEntity.isFinishedPosition(949_999L, durationMs))
        assertTrue(EpisodeEntity.isFinishedPosition(950_000L, durationMs))
        assertTrue(EpisodeEntity.isFinishedPosition(1_000_000L, durationMs))
        assertFalse(EpisodeEntity.isFinishedPosition(500_000L, 0L))
    }

    @Test
    fun isInProgressRespectsFivePercentThreshold() {
        val base = EpisodeEntity(
            videoId = "abc12345678",
            watchUrl = "https://www.youtube.com/watch?v=abc12345678",
            channelId = "ch1",
            channelTitle = "Channel",
            channelUrl = "https://www.youtube.com/@ch1",
            title = "Episode",
            thumbnailUrl = "",
            durationSeconds = 1_000L,
            publishedAtMs = 0L,
        )

        assertFalse(base.copy(positionMs = 4_000L).isInProgress)
        assertTrue(base.copy(positionMs = 949_999L).isInProgress)
        assertFalse(base.copy(positionMs = 950_000L).isInProgress)
        assertFalse(base.copy(positionMs = 500_000L, played = true).isInProgress)
        assertTrue(base.copy(durationSeconds = 0L, positionMs = 30_000L).isInProgress)
    }
}
