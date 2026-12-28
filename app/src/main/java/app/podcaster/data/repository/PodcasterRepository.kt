package app.podcaster.data.repository

import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.db.PodcasterDatabase
import app.podcaster.data.db.QueueEntity
import app.podcaster.data.db.RecentSearchEntity
import app.podcaster.data.db.SourceType
import app.podcaster.data.youtube.ChannelEpisodesResult
import app.podcaster.data.youtube.EpisodePageCursor
import app.podcaster.data.youtube.ResolvedLink
import app.podcaster.data.youtube.ResolvedStreams
import app.podcaster.data.youtube.SearchFilter
import app.podcaster.data.youtube.SearchResultItem
import app.podcaster.data.youtube.YouTubeExtractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PodcasterRepository(
    private val db: PodcasterDatabase,
    private val extractor: YouTubeExtractor,
) {
    private val channelDao = db.channelDao()
    private val episodeDao = db.episodeDao()
    private val queueDao = db.queueDao()
    private val recentSearchDao = db.recentSearchDao()

    private val streamCacheMutex = Mutex()
    private val streamCache = mutableMapOf<String, ResolvedStreams>()
    private val paginationCursors = mutableMapOf<String, EpisodePageCursor>()

    fun observeChannels(): Flow<List<ChannelEntity>> = channelDao.observeAll()
    fun observeChannel(channelId: String): Flow<ChannelEntity?> = channelDao.observeById(channelId)
    fun observeFeedEpisodes(): Flow<List<EpisodeEntity>> = episodeDao.observeFeedEpisodes()
    fun observeChannelEpisodes(channelId: String): Flow<List<EpisodeEntity>> = episodeDao.observeByChannel(channelId)
    fun observeSavedEpisodes(): Flow<List<EpisodeEntity>> = episodeDao.observeSaved()
    fun observeHistoryEpisodes(): Flow<List<EpisodeEntity>> = episodeDao.observeHistory()
    fun observeContinueListening(): Flow<EpisodeEntity?> = episodeDao.observeContinueListening()
    fun observeEpisode(videoId: String): Flow<EpisodeEntity?> = episodeDao.observeById(videoId)
    fun observeQueue(): Flow<List<EpisodeEntity>> = queueDao.observeQueueEpisodes()
    fun observeRecentSearches(): Flow<List<RecentSearchEntity>> = recentSearchDao.observeRecent()

    suspend fun getEpisode(videoId: String): EpisodeEntity? = episodeDao.getById(videoId)
    suspend fun getChannel(channelId: String): ChannelEntity? = channelDao.getById(channelId)

    suspend fun searchYouTube(query: String, filter: SearchFilter, saveRecent: Boolean = false): List<SearchResultItem> {
        val trimmed = query.trim()
        if (saveRecent && trimmed.isNotEmpty()) {
            recentSearchDao.upsert(RecentSearchEntity(query = trimmed, isLink = looksLikeLink(trimmed)))
        }
        return extractor.search(trimmed, filter)
    }

    suspend fun recordRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            recentSearchDao.upsert(RecentSearchEntity(query = trimmed, isLink = looksLikeLink(trimmed)))
        }
    }

    suspend fun resolveLink(input: String, saveRecent: Boolean = false): ResolvedLink {
        val trimmed = input.trim()
        if (saveRecent && trimmed.isNotEmpty()) {
            recentSearchDao.upsert(RecentSearchEntity(query = trimmed, isLink = true))
        }
        return extractor.resolveLink(trimmed)
    }

    suspend fun followSource(url: String, sourceType: SourceType): ChannelEntity {
        val result = when (sourceType) {
            SourceType.CHANNEL -> extractor.fetchChannelWithEpisodes(url)
            SourceType.PLAYLIST -> extractor.fetchPlaylistWithEpisodes(url)
        }
        val channel = result.channel
        val existing = channelDao.getById(channel.id)
        val merged = if (existing != null) {
            channel.copy(
                pinned = existing.pinned,
                followedAt = existing.followedAt,
                lastSeenAt = existing.lastSeenAt,
            )
        } else {
            channel
        }
        channelDao.upsert(merged)
        upsertEpisodesPreservingState(result.episodes)
        if (result.nextCursor != null) {
            paginationCursors[merged.id] = result.nextCursor
        } else {
            paginationCursors.remove(merged.id)
        }
        return merged
    }

    suspend fun unfollowSource(channelId: String) {
        channelDao.deleteById(channelId)
        episodeDao.deleteUnkeptForChannel(channelId)
    }

    suspend fun setChannelPinned(channelId: String, pinned: Boolean) {
        channelDao.setPinned(channelId, pinned)
    }

    suspend fun markChannelSeen(channelId: String) {
        channelDao.setLastSeen(channelId, System.currentTimeMillis())
    }

    suspend fun markAllChannelEpisodesPlayed(channelId: String) {
        episodeDao.markAllPlayedForChannel(channelId)
        channelDao.setLastSeen(channelId, System.currentTimeMillis())
    }

    suspend fun refreshChannel(channel: ChannelEntity): Boolean {
        val type = runCatching { SourceType.valueOf(channel.sourceType) }.getOrDefault(SourceType.CHANNEL)
        val result = when (type) {
            SourceType.CHANNEL -> extractor.fetchChannelWithEpisodes(channel.url)
            SourceType.PLAYLIST -> extractor.fetchPlaylistWithEpisodes(channel.url)
        }
        channelDao.upsert(
            result.channel.copy(
                id = channel.id,
                pinned = channel.pinned,
                followedAt = channel.followedAt,
                lastSeenAt = channel.lastSeenAt,
            )
        )
        val fixedEpisodes = result.episodes.map { it.copy(channelId = channel.id) }
        upsertEpisodesPreservingState(fixedEpisodes)
        val cursor = result.nextCursor?.copy(channelId = channel.id)
        if (cursor != null) {
            paginationCursors[channel.id] = cursor
        } else {
            paginationCursors.remove(channel.id)
        }
        return cursor != null
    }

    fun hasMoreEpisodes(channelId: String): Boolean = paginationCursors.containsKey(channelId)

    suspend fun loadMoreEpisodesForFollowed(channelId: String): Boolean {
        val cursor = paginationCursors[channelId] ?: return false
        val (more, nextCursor) = extractor.fetchMoreEpisodes(cursor)
        val fixed = more.map { it.copy(channelId = channelId) }
        upsertEpisodesPreservingState(fixed)
        if (nextCursor != null) {
            paginationCursors[channelId] = nextCursor.copy(channelId = channelId)
        } else {
            paginationCursors.remove(channelId)
        }
        return nextCursor != null
    }

    suspend fun fetchMorePreviewEpisodes(cursor: EpisodePageCursor): Pair<List<EpisodeEntity>, EpisodePageCursor?> {
        return extractor.fetchMoreEpisodes(cursor)
    }

    suspend fun refreshAllChannels() {
        val channels = channelDao.getAll()
        for (channel in channels) {
            try {
                refreshChannel(channel)
            } catch (_: Exception) {
                // Continue refreshing remaining channels
            }
        }
    }

    suspend fun fetchPreviewChannel(url: String, sourceType: SourceType): ChannelEpisodesResult {
        return when (sourceType) {
            SourceType.CHANNEL -> extractor.fetchChannelWithEpisodes(url)
            SourceType.PLAYLIST -> extractor.fetchPlaylistWithEpisodes(url)
        }
    }

    suspend fun ensureEpisodeStored(episode: EpisodeEntity) {
        val existing = episodeDao.getById(episode.videoId)
        if (existing == null) {
            episodeDao.upsert(episode)
        } else {
            episodeDao.updateMetadata(
                videoId = episode.videoId,
                title = episode.title,
                thumbnailUrl = episode.thumbnailUrl,
                durationSeconds = episode.durationSeconds,
                publishedAtMs = episode.publishedAtMs,
                channelTitle = episode.channelTitle,
            )
        }
    }

    suspend fun toggleSaved(episode: EpisodeEntity) {
        ensureEpisodeStored(episode)
        val current = episodeDao.getById(episode.videoId) ?: episode
        episodeDao.setSaved(episode.videoId, !current.saved)
    }

    suspend fun setSaved(videoId: String, saved: Boolean) {
        episodeDao.setSaved(videoId, saved)
    }

    suspend fun setPlayed(episode: EpisodeEntity, played: Boolean) {
        ensureEpisodeStored(episode)
        episodeDao.setPlayed(episode.videoId, played)
    }

    suspend fun saveProgress(videoId: String, positionMs: Long, durationMs: Long) {
        val finished = EpisodeEntity.isFinishedPosition(positionMs, durationMs)
        episodeDao.updateProgress(
            videoId = videoId,
            positionMs = if (finished) durationMs else positionMs.coerceAtLeast(0L),
            lastPlayedAt = System.currentTimeMillis(),
            played = finished,
        )
    }

    suspend fun resolveStreamsCached(episode: EpisodeEntity): ResolvedStreams {
        ensureEpisodeStored(episode)
        return resolveStreamsCachedById(episode.videoId)
    }

    suspend fun resolveStreamsCachedById(videoId: String): ResolvedStreams {
        val now = System.currentTimeMillis()
        streamCacheMutex.withLock {
            val cached = streamCache[videoId]
            if (cached != null && now - cached.resolvedAtMs < STREAM_CACHE_TTL_MS) {
                return cached
            }
        }
        val resolved = extractor.resolveStreams(videoId)
        val stored = episodeDao.getById(videoId)
        if (stored != null) {
            if (resolved.chapters.isNotEmpty()) {
                episodeDao.setChapters(
                    videoId,
                    app.podcaster.data.db.EpisodeChapter.toJson(resolved.chapters),
                )
            }
            if (resolved.durationSeconds > 0L && stored.durationSeconds <= 0L) {
                episodeDao.updateMetadata(
                    videoId = videoId,
                    title = resolved.title.ifBlank { stored.title },
                    thumbnailUrl = resolved.thumbnailUrl.ifBlank { stored.thumbnailUrl },
                    durationSeconds = resolved.durationSeconds,
                    publishedAtMs = stored.publishedAtMs,
                    channelTitle = resolved.channelTitle.ifBlank { stored.channelTitle },
                )
            }
        }
        streamCacheMutex.withLock {
            streamCache[videoId] = resolved
        }
        return resolved
    }

    suspend fun invalidateStreamCache(videoId: String) {
        streamCacheMutex.withLock {
            streamCache.remove(videoId)
        }
    }

    suspend fun getQueueEpisodes(): List<EpisodeEntity> = queueDao.getQueueEpisodes()

    // Queue management
    suspend fun playNext(episode: EpisodeEntity) {
        ensureEpisodeStored(episode)
        val current = queueDao.getAll().filter { it.videoId != episode.videoId }
        val updated = listOf(QueueEntity(episode.videoId, 0)) +
            current.mapIndexed { i, q -> q.copy(sortOrder = i + 1) }
        queueDao.clear()
        queueDao.upsertAll(updated)
    }

    suspend fun addToQueue(episode: EpisodeEntity) {
        ensureEpisodeStored(episode)
        val current = queueDao.getAll()
        if (current.any { it.videoId == episode.videoId }) return
        val nextOrder = (current.maxOfOrNull { it.sortOrder } ?: -1) + 1
        queueDao.upsertAll(listOf(QueueEntity(episode.videoId, nextOrder)))
    }

    suspend fun addUnplayedChannelEpisodesToQueue(channelId: String) {
        val unplayed = episodeDao.getByChannel(channelId).filter { !it.played }
        val current = queueDao.getAll().toMutableList()
        val existingIds = current.map { it.videoId }.toMutableSet()
        var nextOrder = (current.maxOfOrNull { it.sortOrder } ?: -1) + 1
        val additions = mutableListOf<QueueEntity>()
        for (ep in unplayed) {
            if (existingIds.add(ep.videoId)) {
                additions.add(QueueEntity(ep.videoId, nextOrder++))
            }
        }
        if (additions.isNotEmpty()) {
            queueDao.upsertAll(additions)
        }
    }

    suspend fun removeFromQueue(videoId: String) {
        queueDao.remove(videoId)
    }

    suspend fun moveQueueItem(videoId: String, delta: Int) {
        val list = queueDao.getAll().toMutableList()
        val idx = list.indexOfFirst { it.videoId == videoId }
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return
        val item = list.removeAt(idx)
        list.add(target, item)
        queueDao.clear()
        queueDao.upsertAll(list.mapIndexed { i, q -> q.copy(sortOrder = i) })
    }

    suspend fun moveQueueItemToTop(videoId: String) {
        val list = queueDao.getAll().toMutableList()
        val idx = list.indexOfFirst { it.videoId == videoId }
        if (idx <= 0) return
        val item = list.removeAt(idx)
        list.add(0, item)
        queueDao.clear()
        queueDao.upsertAll(list.mapIndexed { i, q -> q.copy(sortOrder = i) })
    }

    suspend fun clearQueue() {
        queueDao.clear()
    }

    suspend fun popNextQueuedEpisode(): EpisodeEntity? {
        val next = queueDao.getAll().firstOrNull() ?: return null
        queueDao.remove(next.videoId)
        return episodeDao.getById(next.videoId)
    }

    private suspend fun upsertEpisodesPreservingState(episodes: List<EpisodeEntity>) {
        if (episodes.isEmpty()) return
        episodeDao.insertIgnore(episodes)
        for (ep in episodes) {
            episodeDao.updateMetadata(
                videoId = ep.videoId,
                title = ep.title,
                thumbnailUrl = ep.thumbnailUrl,
                durationSeconds = ep.durationSeconds,
                publishedAtMs = ep.publishedAtMs,
                channelTitle = ep.channelTitle,
            )
        }
    }

    companion object {
        private const val STREAM_CACHE_TTL_MS = 25 * 60 * 1000L

        fun looksLikeLink(input: String): Boolean {
            val k = input.trim().lowercase()
            return k.startsWith("@") ||
                k.contains("youtu.be") ||
                k.contains("youtube.com")
        }
    }
}
