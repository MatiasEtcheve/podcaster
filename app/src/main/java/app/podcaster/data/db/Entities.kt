package app.podcaster.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class SourceType {
    CHANNEL,
    PLAYLIST,
}

@Entity(tableName = "channels")
data class ChannelEntity(
    @PrimaryKey val id: String,
    val url: String,
    val sourceType: String = SourceType.CHANNEL.name,
    val title: String,
    val handle: String,
    val avatarUrl: String,
    val pinned: Boolean = false,
    val followedAt: Long = System.currentTimeMillis(),
    val lastRefreshedAt: Long = 0L,
    val lastSeenAt: Long = 0L,
)

@Entity(tableName = "episodes")
data class EpisodeEntity(
    @PrimaryKey val videoId: String,
    val watchUrl: String,
    val channelId: String,
    val channelTitle: String,
    val channelUrl: String,
    val title: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val publishedAtMs: Long,
    val positionMs: Long = 0L,
    val played: Boolean = false,
    val saved: Boolean = false,
    val lastPlayedAt: Long = 0L,
    val chaptersJson: String = "[]",
    val fetchedAt: Long = System.currentTimeMillis(),
) {
    val isInProgress: Boolean
        get() = !played && positionMs > 5_000L && !isFinishedPosition(positionMs, durationSeconds * 1000L)

    val progressFraction: Float
        get() {
            if (durationSeconds <= 0L) return 0f
            return (positionMs.toFloat() / (durationSeconds * 1000f)).coerceIn(0f, 1f)
        }

    val remainingSeconds: Long
        get() = (durationSeconds - positionMs / 1000L).coerceAtLeast(0L)

    fun parsedChapters(): List<EpisodeChapter> = EpisodeChapter.fromJson(chaptersJson)

    companion object {
        const val FINISHED_THRESHOLD_PERCENT = 95L

        fun isFinishedPosition(positionMs: Long, durationMs: Long): Boolean =
            durationMs > 0L && positionMs.coerceAtLeast(0L) * 100L >= durationMs * FINISHED_THRESHOLD_PERCENT
    }
}

data class EpisodeChapter(
    val startTimeSeconds: Int,
    val title: String,
) {
    companion object {
        private const val FIELD_SEP = "\t"
        private const val LINE_SEP = "\n"

        fun toJson(chapters: List<EpisodeChapter>): String {
            if (chapters.isEmpty()) return ""
            return chapters.joinToString(LINE_SEP) { ch ->
                val safeTitle = ch.title.replace("\t", " ").replace("\n", " ").replace("\r", " ")
                "${ch.startTimeSeconds}$FIELD_SEP$safeTitle"
            }
        }

        fun fromJson(raw: String): List<EpisodeChapter> {
            if (raw.isBlank() || raw == "[]") return emptyList()
            return raw.split(LINE_SEP).mapNotNull { line ->
                val idx = line.indexOf(FIELD_SEP)
                if (idx <= 0) return@mapNotNull null
                val sec = line.substring(0, idx).toIntOrNull() ?: return@mapNotNull null
                val title = line.substring(idx + 1)
                EpisodeChapter(sec, title)
            }
        }
    }
}

@Entity(tableName = "queue")
data class QueueEntity(
    @PrimaryKey val videoId: String,
    val sortOrder: Int,
)

@Entity(tableName = "recent_searches")
data class RecentSearchEntity(
    @PrimaryKey val query: String,
    val isLink: Boolean,
    val searchedAt: Long = System.currentTimeMillis(),
)
