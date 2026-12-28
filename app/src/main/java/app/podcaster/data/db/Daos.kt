package app.podcaster.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChannelDao {
    @Query("SELECT * FROM channels ORDER BY pinned DESC, followedAt DESC")
    fun observeAll(): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels ORDER BY pinned DESC, followedAt DESC")
    suspend fun getAll(): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<ChannelEntity?>

    @Query("SELECT * FROM channels WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ChannelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(channel: ChannelEntity)

    @Query("UPDATE channels SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE channels SET lastRefreshedAt = :timestamp WHERE id = :id")
    suspend fun setLastRefreshed(id: String, timestamp: Long)

    @Query("UPDATE channels SET lastSeenAt = :timestamp WHERE id = :id")
    suspend fun setLastSeen(id: String, timestamp: Long)

    @Query("DELETE FROM channels WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface EpisodeDao {
    @Query(
        """
        SELECT e.* FROM episodes e
        INNER JOIN channels c ON e.channelId = c.id
        ORDER BY e.publishedAtMs DESC, e.fetchedAt DESC
        LIMIT 200
        """
    )
    fun observeFeedEpisodes(): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE channelId = :channelId ORDER BY publishedAtMs DESC, fetchedAt DESC")
    fun observeByChannel(channelId: String): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE channelId = :channelId ORDER BY publishedAtMs DESC, fetchedAt DESC")
    suspend fun getByChannel(channelId: String): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE saved = 1 ORDER BY publishedAtMs DESC, fetchedAt DESC")
    fun observeSaved(): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT 100")
    fun observeHistory(): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT 1")
    fun observeContinueListening(): Flow<EpisodeEntity?>

    @Query("SELECT * FROM episodes WHERE videoId = :videoId LIMIT 1")
    fun observeById(videoId: String): Flow<EpisodeEntity?>

    @Query("SELECT * FROM episodes WHERE videoId = :videoId LIMIT 1")
    suspend fun getById(videoId: String): EpisodeEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(episodes: List<EpisodeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(episode: EpisodeEntity)

    @Query(
        """
        UPDATE episodes
        SET title = :title,
            thumbnailUrl = CASE WHEN :thumbnailUrl != '' THEN :thumbnailUrl ELSE thumbnailUrl END,
            durationSeconds = CASE WHEN :durationSeconds > 0 THEN :durationSeconds ELSE durationSeconds END,
            publishedAtMs = CASE WHEN :publishedAtMs > 0 THEN :publishedAtMs ELSE publishedAtMs END,
            channelTitle = CASE WHEN :channelTitle != '' THEN :channelTitle ELSE channelTitle END
        WHERE videoId = :videoId
        """
    )
    suspend fun updateMetadata(
        videoId: String,
        title: String,
        thumbnailUrl: String,
        durationSeconds: Long,
        publishedAtMs: Long,
        channelTitle: String,
    )

    @Query("UPDATE episodes SET positionMs = :positionMs, lastPlayedAt = :lastPlayedAt, played = :played WHERE videoId = :videoId")
    suspend fun updateProgress(videoId: String, positionMs: Long, lastPlayedAt: Long, played: Boolean)

    @Query("UPDATE episodes SET played = :played WHERE videoId = :videoId")
    suspend fun setPlayed(videoId: String, played: Boolean)

    @Query("UPDATE episodes SET played = 1 WHERE channelId = :channelId")
    suspend fun markAllPlayedForChannel(channelId: String)

    @Query("UPDATE episodes SET saved = :saved WHERE videoId = :videoId")
    suspend fun setSaved(videoId: String, saved: Boolean)

    @Query("UPDATE episodes SET chaptersJson = :chaptersJson WHERE videoId = :videoId")
    suspend fun setChapters(videoId: String, chaptersJson: String)

    @Query("DELETE FROM episodes WHERE channelId = :channelId AND saved = 0 AND lastPlayedAt = 0")
    suspend fun deleteUnkeptForChannel(channelId: String)
}

@Dao
interface QueueDao {
    @Query(
        """
        SELECT e.* FROM episodes e
        INNER JOIN queue q ON e.videoId = q.videoId
        ORDER BY q.sortOrder ASC
        """
    )
    fun observeQueueEpisodes(): Flow<List<EpisodeEntity>>

    @Query(
        """
        SELECT e.* FROM episodes e
        INNER JOIN queue q ON e.videoId = q.videoId
        ORDER BY q.sortOrder ASC
        """
    )
    suspend fun getQueueEpisodes(): List<EpisodeEntity>

    @Query("SELECT * FROM queue ORDER BY sortOrder ASC")
    suspend fun getAll(): List<QueueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<QueueEntity>)

    @Query("DELETE FROM queue WHERE videoId = :videoId")
    suspend fun remove(videoId: String)

    @Query("DELETE FROM queue")
    suspend fun clear()
}

@Dao
interface RecentSearchDao {
    @Query("SELECT * FROM recent_searches ORDER BY searchedAt DESC LIMIT 12")
    fun observeRecent(): Flow<List<RecentSearchEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: RecentSearchEntity)

    @Query("DELETE FROM recent_searches WHERE query = :query")
    suspend fun delete(query: String)
}
