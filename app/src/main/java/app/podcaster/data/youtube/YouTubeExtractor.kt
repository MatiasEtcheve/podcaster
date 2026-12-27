package app.podcaster.data.youtube

import android.util.Log
import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeChapter
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.db.SourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.time.Instant

enum class SearchFilter {
    ALL,
    CHANNELS,
    PLAYLISTS,
    EPISODES,
}

sealed interface SearchResultItem {
    data class ChannelResult(
        val id: String,
        val url: String,
        val sourceType: SourceType,
        val title: String,
        val handle: String,
        val avatarUrl: String,
        val subtitle: String,
    ) : SearchResultItem

    data class EpisodeResult(
        val episode: EpisodeEntity,
    ) : SearchResultItem
}

data class ResolvedLink(
    val channel: ChannelEntity? = null,
    val episodes: List<EpisodeEntity> = emptyList(),
)

data class ResolvedStreams(
    val videoId: String,
    val title: String,
    val channelTitle: String,
    val channelUrl: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val audioUrl: String,
    val chapters: List<EpisodeChapter>,
    val resolvedAtMs: Long = System.currentTimeMillis(),
)

data class EpisodePageCursor(
    val sourceType: SourceType,
    val channelId: String,
    val channelTitle: String,
    val channelUrl: String,
    val nextPage: Page,
    val tabHandler: ListLinkHandler? = null,
    val oldestTimestampMs: Long,
)

data class ChannelEpisodesResult(
    val channel: ChannelEntity,
    val episodes: List<EpisodeEntity>,
    val nextCursor: EpisodePageCursor?,
)

interface YouTubeExtractor {
    suspend fun search(query: String, filter: SearchFilter): List<SearchResultItem>
    suspend fun resolveLink(rawInput: String): ResolvedLink
    suspend fun fetchChannelWithEpisodes(channelUrl: String): ChannelEpisodesResult
    suspend fun fetchPlaylistWithEpisodes(playlistUrl: String): ChannelEpisodesResult
    suspend fun fetchMoreEpisodes(cursor: EpisodePageCursor): Pair<List<EpisodeEntity>, EpisodePageCursor?>
    suspend fun resolveStreams(videoId: String): ResolvedStreams
}

class NewPipeYouTubeExtractor(
    private val httpClient: OkHttpClient,
) : YouTubeExtractor {

    private val youtube = ServiceList.YouTube

    override suspend fun search(query: String, filter: SearchFilter): List<SearchResultItem> =
        withContext(Dispatchers.IO) {
            val contentFilter = when (filter) {
                SearchFilter.ALL -> listOf(YoutubeSearchQueryHandlerFactory.ALL)
                SearchFilter.CHANNELS -> listOf(YoutubeSearchQueryHandlerFactory.CHANNELS)
                SearchFilter.PLAYLISTS -> listOf(YoutubeSearchQueryHandlerFactory.PLAYLISTS)
                SearchFilter.EPISODES -> listOf(YoutubeSearchQueryHandlerFactory.VIDEOS)
            }
            val handler = youtube.searchQHFactory.fromQuery(query.trim(), contentFilter, "")
            val info = SearchInfo.getInfo(youtube, handler)
            info.relatedItems.mapNotNull { item ->
                when (item) {
                    is ChannelInfoItem -> {
                        val url = item.url ?: return@mapNotNull null
                        val id = extractCanonicalChannelId(url)
                        SearchResultItem.ChannelResult(
                            id = id,
                            url = url,
                            sourceType = SourceType.CHANNEL,
                            title = item.name.orEmpty(),
                            handle = extractHandleOrFallback(url, item.name.orEmpty()),
                            avatarUrl = pickBestImage(item.thumbnails),
                            subtitle = item.description?.take(80).orEmpty(),
                        )
                    }

                    is PlaylistInfoItem -> {
                        val url = item.url ?: return@mapNotNull null
                        val id = extractPlaylistId(url) ?: url
                        SearchResultItem.ChannelResult(
                            id = "playlist:$id",
                            url = url,
                            sourceType = SourceType.PLAYLIST,
                            title = item.name.orEmpty(),
                            handle = item.uploaderName?.let { "Playlist · $it" } ?: "Playlist",
                            avatarUrl = pickBestImage(item.thumbnails),
                            subtitle = if (item.streamCount > 0) "${item.streamCount} videos" else "Playlist",
                        )
                    }

                    is StreamInfoItem -> {
                        if (isShortOrExcluded(item)) return@mapNotNull null
                        val ep = item.toEpisodeEntity(
                            fallbackChannelId = item.uploaderUrl?.let(::extractCanonicalChannelId) ?: "",
                            fallbackChannelTitle = item.uploaderName.orEmpty(),
                            fallbackChannelUrl = item.uploaderUrl.orEmpty(),
                        ) ?: return@mapNotNull null
                        SearchResultItem.EpisodeResult(ep)
                    }

                    else -> null
                }
            }
        }

    override suspend fun resolveLink(rawInput: String): ResolvedLink = withContext(Dispatchers.IO) {
        val trimmed = rawInput.trim()
        val normalizedUrl = when {
            trimmed.startsWith("@") -> "https://www.youtube.com/$trimmed"
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains("youtube.com") || trimmed.contains("youtu.be") -> "https://$trimmed"
            else -> "https://www.youtube.com/@$trimmed"
        }

        // Reject explicit Shorts links
        if (normalizedUrl.contains("/shorts/", ignoreCase = true)) {
            throw IllegalArgumentException("YouTube Shorts are excluded")
        }

        val isPlaylist = normalizedUrl.contains("list=", ignoreCase = true) &&
            !normalizedUrl.contains("watch?v=", ignoreCase = true)
        val isVideo = normalizedUrl.contains("watch?v=", ignoreCase = true) ||
            normalizedUrl.contains("youtu.be/", ignoreCase = true) ||
            normalizedUrl.contains("/live/", ignoreCase = true)

        when {
            isVideo -> {
                val info = StreamInfo.getInfo(youtube, normalizedUrl)
                if (info.isShortFormContent) {
                    throw IllegalArgumentException("YouTube Shorts are excluded")
                }
                val videoId = extractVideoId(info.url) ?: info.id
                val channelUrl = info.uploaderUrl.orEmpty()
                val channelId = if (channelUrl.isNotBlank()) extractCanonicalChannelId(channelUrl) else "single:$videoId"
                val ep = EpisodeEntity(
                    videoId = videoId,
                    watchUrl = "https://www.youtube.com/watch?v=$videoId",
                    channelId = channelId,
                    channelTitle = info.uploaderName.orEmpty(),
                    channelUrl = channelUrl,
                    title = info.name.orEmpty(),
                    thumbnailUrl = pickBestImage(info.thumbnails),
                    durationSeconds = info.duration.coerceAtLeast(0L),
                    publishedAtMs = info.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: 0L,
                    chaptersJson = EpisodeChapter.toJson(
                        info.streamSegments.map { EpisodeChapter(it.startTimeSeconds, it.title) }
                    ),
                )
                ResolvedLink(channel = null, episodes = listOf(ep))
            }

            isPlaylist -> {
                val res = fetchPlaylistWithEpisodes(normalizedUrl)
                ResolvedLink(channel = res.channel, episodes = res.episodes)
            }

            else -> {
                val res = fetchChannelWithEpisodes(normalizedUrl)
                ResolvedLink(channel = res.channel, episodes = res.episodes)
            }
        }
    }

    override suspend fun fetchChannelWithEpisodes(channelUrl: String): ChannelEpisodesResult =
        withContext(Dispatchers.IO) {
            val info = ChannelInfo.getInfo(youtube, channelUrl)
            val canonicalId = info.id.takeIf { it.isNotBlank() } ?: extractCanonicalChannelId(info.url)
            val handle = extractHandleOrFallback(channelUrl, info.url, info.name.orEmpty())
            val channel = ChannelEntity(
                id = canonicalId,
                url = info.url,
                sourceType = SourceType.CHANNEL.name,
                title = info.name.orEmpty(),
                handle = handle,
                avatarUrl = pickBestImage(info.avatars),
                lastRefreshedAt = System.currentTimeMillis(),
            )

            // Fetch only the Videos tab (never Shorts!)
            val videosTab = info.tabs.firstOrNull { tab ->
                tab.contentFilters.any { it.equals(ChannelTabs.VIDEOS, ignoreCase = true) }
            } ?: info.tabs.firstOrNull { tab ->
                tab.contentFilters.none {
                    it.equals(ChannelTabs.SHORTS, ignoreCase = true) ||
                        it.equals(ChannelTabs.LIVESTREAMS, ignoreCase = true)
                }
            }

            val atomDates = if (canonicalId.startsWith("UC")) {
                fetchAtomFeedPublishedDates("https://www.youtube.com/feeds/videos.xml?channel_id=$canonicalId")
            } else {
                emptyMap()
            }

            val tabInfo = if (videosTab != null) ChannelTabInfo.getInfo(youtube, videosTab) else null
            val items = tabInfo?.relatedItems.orEmpty()

            val now = System.currentTimeMillis()
            val episodes = items.mapIndexedNotNull { idx, item ->
                val stream = item as? StreamInfoItem ?: return@mapIndexedNotNull null
                if (isShortOrExcluded(stream)) return@mapIndexedNotNull null
                val ep = stream.toEpisodeEntity(
                    fallbackChannelId = canonicalId,
                    fallbackChannelTitle = channel.title,
                    fallbackChannelUrl = channel.url,
                ) ?: return@mapIndexedNotNull null

                val exactPublished = atomDates[ep.videoId]
                    ?: ep.publishedAtMs.takeIf { it > 0L }
                    ?: (now - idx * 60_000L)

                ep.copy(publishedAtMs = exactPublished)
            }

            val nextPage = tabInfo?.nextPage
            val oldestTs = episodes.minOfOrNull { it.publishedAtMs } ?: (now - 3600_000L)
            val cursor = if (videosTab != null && Page.isValid(nextPage)) {
                EpisodePageCursor(
                    sourceType = SourceType.CHANNEL,
                    channelId = canonicalId,
                    channelTitle = channel.title,
                    channelUrl = channel.url,
                    nextPage = nextPage!!,
                    tabHandler = videosTab,
                    oldestTimestampMs = oldestTs,
                )
            } else {
                null
            }

            ChannelEpisodesResult(channel = channel, episodes = episodes, nextCursor = cursor)
        }

    override suspend fun fetchPlaylistWithEpisodes(playlistUrl: String): ChannelEpisodesResult =
        withContext(Dispatchers.IO) {
            val info = PlaylistInfo.getInfo(youtube, playlistUrl)
            val rawId = info.id.takeIf { it.isNotBlank() } ?: extractPlaylistId(playlistUrl) ?: playlistUrl
            val canonicalId = if (rawId.startsWith("playlist:")) rawId else "playlist:$rawId"
            val playlistChannel = ChannelEntity(
                id = canonicalId,
                url = info.url,
                sourceType = SourceType.PLAYLIST.name,
                title = info.name.orEmpty(),
                handle = info.uploaderName?.takeIf { it.isNotBlank() }?.let { "Playlist · $it" } ?: "Playlist",
                avatarUrl = pickBestImage(info.thumbnails).ifBlank { pickBestImage(info.uploaderAvatars) },
                lastRefreshedAt = System.currentTimeMillis(),
            )

            val atomDates = fetchAtomFeedPublishedDates(
                "https://www.youtube.com/feeds/videos.xml?playlist_id=${rawId.removePrefix("playlist:")}"
            )

            val now = System.currentTimeMillis()
            val episodes = info.relatedItems.mapIndexedNotNull { idx, item ->
                if (isShortOrExcluded(item)) return@mapIndexedNotNull null
                val ep = item.toEpisodeEntity(
                    fallbackChannelId = canonicalId,
                    fallbackChannelTitle = item.uploaderName?.takeIf { it.isNotBlank() } ?: playlistChannel.title,
                    fallbackChannelUrl = item.uploaderUrl.orEmpty().ifBlank { playlistChannel.url },
                ) ?: return@mapIndexedNotNull null

                val exactPublished = atomDates[ep.videoId]
                    ?: ep.publishedAtMs.takeIf { it > 0L }
                    ?: (now - idx * 60_000L)

                ep.copy(publishedAtMs = exactPublished)
            }

            val nextPage = info.nextPage
            val oldestTs = episodes.minOfOrNull { it.publishedAtMs } ?: (now - 3600_000L)
            val cursor = if (Page.isValid(nextPage)) {
                EpisodePageCursor(
                    sourceType = SourceType.PLAYLIST,
                    channelId = canonicalId,
                    channelTitle = playlistChannel.title,
                    channelUrl = playlistChannel.url,
                    nextPage = nextPage!!,
                    tabHandler = null,
                    oldestTimestampMs = oldestTs,
                )
            } else {
                null
            }

            ChannelEpisodesResult(channel = playlistChannel, episodes = episodes, nextCursor = cursor)
        }

    override suspend fun fetchMoreEpisodes(cursor: EpisodePageCursor): Pair<List<EpisodeEntity>, EpisodePageCursor?> =
        withContext(Dispatchers.IO) {
            val baseTs = cursor.oldestTimestampMs - 60_000L
            when (cursor.sourceType) {
                SourceType.CHANNEL -> {
                    val tabHandler = cursor.tabHandler ?: return@withContext emptyList<EpisodeEntity>() to null
                    val pageResult = ChannelTabInfo.getMoreItems(youtube, tabHandler, cursor.nextPage)
                    val episodes = pageResult.items.mapIndexedNotNull { idx, item ->
                        val stream = item as? StreamInfoItem ?: return@mapIndexedNotNull null
                        if (isShortOrExcluded(stream)) return@mapIndexedNotNull null
                        val ep = stream.toEpisodeEntity(
                            fallbackChannelId = cursor.channelId,
                            fallbackChannelTitle = cursor.channelTitle,
                            fallbackChannelUrl = cursor.channelUrl,
                        ) ?: return@mapIndexedNotNull null
                        val ts = ep.publishedAtMs.takeIf { it > 0L } ?: (baseTs - idx * 60_000L)
                        ep.copy(publishedAtMs = ts)
                    }
                    val nextPage = pageResult.nextPage
                    val nextCursor = if (Page.isValid(nextPage) && episodes.isNotEmpty()) {
                        cursor.copy(
                            nextPage = nextPage!!,
                            oldestTimestampMs = episodes.minOfOrNull { it.publishedAtMs } ?: baseTs,
                        )
                    } else {
                        null
                    }
                    episodes to nextCursor
                }

                SourceType.PLAYLIST -> {
                    val pageResult = PlaylistInfo.getMoreItems(youtube, cursor.channelUrl, cursor.nextPage)
                    val episodes = pageResult.items.mapIndexedNotNull { idx, item ->
                        if (isShortOrExcluded(item)) return@mapIndexedNotNull null
                        val ep = item.toEpisodeEntity(
                            fallbackChannelId = cursor.channelId,
                            fallbackChannelTitle = item.uploaderName?.takeIf { it.isNotBlank() } ?: cursor.channelTitle,
                            fallbackChannelUrl = item.uploaderUrl.orEmpty().ifBlank { cursor.channelUrl },
                        ) ?: return@mapIndexedNotNull null
                        val ts = ep.publishedAtMs.takeIf { it > 0L } ?: (baseTs - idx * 60_000L)
                        ep.copy(publishedAtMs = ts)
                    }
                    val nextPage = pageResult.nextPage
                    val nextCursor = if (Page.isValid(nextPage) && episodes.isNotEmpty()) {
                        cursor.copy(
                            nextPage = nextPage!!,
                            oldestTimestampMs = episodes.minOfOrNull { it.publishedAtMs } ?: baseTs,
                        )
                    } else {
                        null
                    }
                    episodes to nextCursor
                }
            }
        }

    override suspend fun resolveStreams(videoId: String): ResolvedStreams = withContext(Dispatchers.IO) {
        val watchUrl = "https://www.youtube.com/watch?v=$videoId"
        val info = StreamInfo.getInfo(youtube, watchUrl)

        val bestAudio = selectBestAudioStream(info.audioStreams)
        val audioUrl = bestAudio?.content?.takeIf { it.isNotBlank() }
            ?: info.videoStreams.firstOrNull { !it.content.isNullOrBlank() }?.content
            ?: run {
                Log.e(
                    "Podcaster",
                    "Empty audio streams for $videoId: audio=${info.audioStreams.size} video=${info.videoStreams.size} errors=${info.errors}",
                )
                throw IllegalStateException("No playable audio stream found for $videoId")
            }

        val chapters = info.streamSegments.map { seg ->
            EpisodeChapter(
                startTimeSeconds = seg.startTimeSeconds,
                title = seg.title.orEmpty(),
            )
        }

        ResolvedStreams(
            videoId = videoId,
            title = info.name.orEmpty(),
            channelTitle = info.uploaderName.orEmpty(),
            channelUrl = info.uploaderUrl.orEmpty(),
            thumbnailUrl = pickBestImage(info.thumbnails),
            durationSeconds = info.duration.coerceAtLeast(0L),
            audioUrl = audioUrl,
            chapters = chapters,
        )
    }

    private fun selectBestAudioStream(streams: List<AudioStream>): AudioStream? {
        val valid = streams.filter { !it.content.isNullOrBlank() }
        if (valid.isEmpty()) return null

        // Prefer original audio track over auto-dubbed tracks, then M4A/AAC or Opus around 128-192kbps
        return valid.sortedWith(
            compareByDescending<AudioStream> { it.audioTrackType == AudioTrackType.ORIGINAL || it.audioTrackType == null }
                .thenByDescending { it.audioTrackType != AudioTrackType.DUBBED }
                .thenByDescending { (it.format?.mimeType ?: "").contains("mp4", ignoreCase = true) || (it.format?.mimeType ?: "").contains("webm", ignoreCase = true) }
                .thenByDescending { it.averageBitrate.coerceAtMost(192) }
        ).firstOrNull()
    }

    private fun isShortOrExcluded(item: StreamInfoItem): Boolean {
        val url = item.url.orEmpty()
        if (url.contains("/shorts/", ignoreCase = true)) return true
        if (item.isShortFormContent) return true
        if (item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM) return true
        // Exclude ultra-short clips (<= 65s) when duration is known — classic Shorts fallback
        if (item.duration in 1..65) return true
        return false
    }

    private fun StreamInfoItem.toEpisodeEntity(
        fallbackChannelId: String,
        fallbackChannelTitle: String,
        fallbackChannelUrl: String,
    ): EpisodeEntity? {
        val rawUrl = url ?: return null
        val videoId = extractVideoId(rawUrl) ?: return null
        val uploadMs = uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: 0L
        return EpisodeEntity(
            videoId = videoId,
            watchUrl = "https://www.youtube.com/watch?v=$videoId",
            channelId = fallbackChannelId,
            channelTitle = uploaderName?.takeIf { it.isNotBlank() } ?: fallbackChannelTitle,
            channelUrl = uploaderUrl?.takeIf { it.isNotBlank() } ?: fallbackChannelUrl,
            title = name.orEmpty(),
            thumbnailUrl = pickBestImage(thumbnails),
            durationSeconds = duration.coerceAtLeast(0L),
            publishedAtMs = uploadMs,
        )
    }

    private fun fetchAtomFeedPublishedDates(feedUrl: String): Map<String, Long> {
        return runCatching {
            val req = Request.Builder()
                .url(feedUrl)
                .header("User-Agent", OkHttpDownloader.USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyMap()
                val xml = resp.body?.string().orEmpty()
                parseYouTubeAtomDates(xml)
            }
        }.onFailure {
            Log.d("Podcaster", "Atom feed unavailable for $feedUrl: ${it.message}")
        }.getOrDefault(emptyMap())
    }

    companion object {
        fun parseYouTubeAtomDates(xml: String): Map<String, Long> {
            val result = mutableMapOf<String, Long>()
            if (xml.isBlank()) return result
            val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
            parser.setInput(StringReader(xml))
            var inEntry = false
            var currentVideoId: String? = null
            var currentPublished: Long? = null
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "entry" -> {
                                inEntry = true
                                currentVideoId = null
                                currentPublished = null
                            }

                            "videoId" -> if (inEntry) {
                                currentVideoId = parser.nextText().trim()
                            }

                            "published" -> if (inEntry) {
                                currentPublished = runCatching {
                                    Instant.parse(parser.nextText().trim()).toEpochMilli()
                                }.getOrNull()
                            }
                        }
                    }

                    XmlPullParser.END_TAG -> {
                        if (parser.name == "entry" && inEntry) {
                            val id = currentVideoId
                            val pub = currentPublished
                            if (!id.isNullOrBlank() && pub != null) {
                                result[id] = pub
                            }
                            inEntry = false
                        }
                    }
                }
                event = parser.next()
            }
            return result
        }

        fun pickBestImage(images: List<Image>?): String {
            if (images.isNullOrEmpty()) return ""
            return images.maxByOrNull { it.width.coerceAtLeast(0) }?.url
                ?: images.first().url
        }

        fun extractVideoId(url: String): String? {
            val patterns = listOf(
                Regex("[?&]v=([A-Za-z0-9_-]{11})"),
                Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
                Regex("/live/([A-Za-z0-9_-]{11})"),
                Regex("/embed/([A-Za-z0-9_-]{11})"),
            )
            for (pattern in patterns) {
                pattern.find(url)?.groupValues?.getOrNull(1)?.let { return it }
            }
            return null
        }

        fun extractPlaylistId(url: String): String? =
            Regex("[?&]list=([A-Za-z0-9_-]+)").find(url)?.groupValues?.getOrNull(1)

        fun extractCanonicalChannelId(url: String): String {
            Regex("/channel/([A-Za-z0-9_-]+)").find(url)?.groupValues?.getOrNull(1)?.let { return it }
            Regex("/(@[A-Za-z0-9._-]+)").find(url)?.groupValues?.getOrNull(1)?.let { return it.lowercase() }
            return url.trimEnd('/').lowercase()
        }

        fun extractHandleOrFallback(vararg candidates: String): String {
            for (c in candidates) {
                Regex("(@[A-Za-z0-9._-]+)").find(c)?.groupValues?.getOrNull(1)?.let { return it }
            }
            val name = candidates.lastOrNull().orEmpty().lowercase().replace(Regex("[^a-z0-9]"), "")
            return if (name.isNotBlank()) "@$name" else ""
        }
    }
}
