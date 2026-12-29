package app.podcaster.data.youtube

import android.util.Log
import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeChapter
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.db.SourceType
import com.github.kiulian.downloader.YoutubeDownloader
import com.github.kiulian.downloader.client.ClientProfiles
import com.github.kiulian.downloader.model.Thumbnail
import com.github.kiulian.downloader.model.playlist.PlaylistVideo
import com.github.kiulian.downloader.model.search.SearchChannel
import com.github.kiulian.downloader.model.search.SearchPlaylist
import com.github.kiulian.downloader.model.search.SearchQuery
import com.github.kiulian.downloader.model.search.SearchVideo
import com.github.kiulian.downloader.model.search.field.TypeField
import com.github.kiulian.downloader.model.videos.formats.Format
import com.github.kiulian.downloader.model.videos.formats.Formats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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
    val userAgent: String,
    val chapters: List<EpisodeChapter>,
    val resolvedAtMs: Long = System.currentTimeMillis(),
)

@ConsistentCopyVisibility
data class EpisodePageCursor internal constructor(
    val channelId: String,
    internal val channel: ChannelEntity,
    internal val next: Lazy<VideoPage>,
    internal val nextTimestampMs: Long,
)

internal data class VideoPage(val videos: List<ListedVideo>, val next: Lazy<VideoPage>?)

internal data class ListedVideo(
    val id: String,
    val title: String,
    val thumbnail: String,
    val duration: Long,
    val publishedAtMs: Long? = null,
    val author: String? = null,
    val authorId: String? = null,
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

class JavaYouTubeExtractor(private val httpClient: OkHttpClient) : YouTubeExtractor {
    private val transport = OkHttpDownloader(httpClient)
    private val youtube = YoutubeDownloader.builder().transport(transport).build()
    private val channels = ChannelVideos(transport)

    override suspend fun search(query: String, filter: SearchFilter): List<SearchResultItem> =
        withContext(Dispatchers.IO) {
            val text = SearchQuery.of(query.trim())
            val request = when (filter) {
                SearchFilter.ALL -> text
                SearchFilter.CHANNELS -> text.filter(TypeField.CHANNEL)
                SearchFilter.PLAYLISTS -> text.filter(TypeField.PLAYLIST)
                SearchFilter.EPISODES -> text.filter(TypeField.VIDEO)
            }
            youtube.search(request).items().mapNotNull { item ->
                when (item) {
                    is SearchChannel -> SearchResultItem.ChannelResult(
                        id = item.channelId(),
                        url = channelLink(item.channelId()),
                        sourceType = SourceType.CHANNEL,
                        title = item.title().orEmpty(),
                        handle = item.handle() ?: extractHandleOrFallback(item.title().orEmpty()),
                        avatarUrl = pickBestImage(item.thumbnails()),
                        subtitle = item.description().orEmpty().take(80),
                    )
                    is SearchPlaylist -> SearchResultItem.ChannelResult(
                        id = "playlist:${item.playlistId()}",
                        url = playlistLink(item.playlistId()),
                        sourceType = SourceType.PLAYLIST,
                        title = item.title().orEmpty(),
                        handle = playlistHandle(item.author()),
                        avatarUrl = pickBestImage(item.thumbnails()),
                        subtitle = if (item.videoCount() > 0) "${item.videoCount()} videos" else "Playlist",
                    )
                    is SearchVideo -> {
                        if (item.isShort || item.isLive || item.lengthSeconds() in 1..65) return@mapNotNull null
                        SearchResultItem.EpisodeResult(
                            EpisodeEntity(
                                videoId = item.videoId(),
                                watchUrl = watchLink(item.videoId()),
                                channelId = item.channelId().orEmpty(),
                                channelTitle = item.author().orEmpty(),
                                channelUrl = channelLink(item.channelId()),
                                title = item.title().orEmpty(),
                                thumbnailUrl = pickBestImage(item.thumbnails()),
                                durationSeconds = item.lengthSeconds().coerceAtLeast(0),
                                publishedAtMs = publishedTime(item.publishedText()) ?: 0L,
                            )
                        )
                    }
                    else -> null
                }
            }
        }

    override suspend fun resolveLink(rawInput: String): ResolvedLink = withContext(Dispatchers.IO) {
        val input = rawInput.trim()
        val url = when {
            input.startsWith("http://") || input.startsWith("https://") -> input
            input.contains("youtube.com/") || input.contains("youtu.be/") -> "https://$input"
            else -> "https://www.youtube.com/@${input.removePrefix("@")}"
        }
        require(!url.contains("/shorts/", ignoreCase = true)) { "YouTube Shorts are excluded" }
        if (extractVideoId(url) != null) {
            val video = youtube.videoInfo(url).details()
            require(!video.isLive) { "Live streams are excluded" }
            val episode = EpisodeEntity(
                videoId = video.videoId(),
                watchUrl = watchLink(video.videoId()),
                channelId = video.channelId() ?: "single:${video.videoId()}",
                channelTitle = video.author().orEmpty(),
                channelUrl = channelLink(video.channelId()),
                title = video.title().orEmpty(),
                thumbnailUrl = pickBestImage(video.thumbnails()),
                durationSeconds = video.lengthSeconds().coerceAtLeast(0),
                publishedAtMs = 0L,
                chaptersJson = EpisodeChapter.toJson(parseChapters(video.description(), video.lengthSeconds())),
            )
            return@withContext ResolvedLink(episodes = listOf(episode))
        }
        val result = if (extractPlaylistId(url) != null) fetchPlaylistWithEpisodes(url) else fetchChannelWithEpisodes(url)
        ResolvedLink(result.channel, result.episodes)
    }

    override suspend fun fetchChannelWithEpisodes(channelUrl: String): ChannelEpisodesResult =
        withContext(Dispatchers.IO) {
            val (channel, page) = channels.firstPage(channelUrl)
            val dates = fetchAtomFeedPublishedDates("https://www.youtube.com/feeds/videos.xml?channel_id=${channel.id}")
            val (episodes, cursor) = page.episodes(channel, dates, System.currentTimeMillis())
            ChannelEpisodesResult(channel, episodes, cursor)
        }

    override suspend fun fetchPlaylistWithEpisodes(playlistUrl: String): ChannelEpisodesResult =
        withContext(Dispatchers.IO) {
            val playlist = youtube.playlist(playlistUrl)
            val details = playlist.details()
            val id = details.playlistId()
            val page = playlistPage(playlist.videos().iterator())
            val channel = ChannelEntity(
                id = "playlist:$id",
                url = playlistLink(id),
                sourceType = SourceType.PLAYLIST.name,
                title = details.title().orEmpty(),
                handle = playlistHandle(details.author()),
                avatarUrl = page.videos.firstOrNull()?.thumbnail.orEmpty(),
                lastRefreshedAt = System.currentTimeMillis(),
            )
            val dates = fetchAtomFeedPublishedDates("https://www.youtube.com/feeds/videos.xml?playlist_id=$id")
            val (episodes, cursor) = page.episodes(channel, dates, System.currentTimeMillis())
            ChannelEpisodesResult(channel, episodes, cursor)
        }

    // The library advances a playlist iterator over the network. Only read one UI page at a time.
    private fun playlistPage(items: Iterator<PlaylistVideo>): VideoPage {
        val videos = mutableListOf<ListedVideo>()
        while (videos.size < PLAYLIST_PAGE_SIZE && items.hasNext()) {
            val item = items.next()
            if (item.lengthSeconds() <= 65) continue
            videos += ListedVideo(
                item.videoId(), item.title().orEmpty(), pickBestImage(item.thumbnails()),
                item.lengthSeconds(), author = item.author(), authorId = item.channelId(),
            )
        }
        return VideoPage(videos, if (items.hasNext()) lazy { playlistPage(items) } else null)
    }

    override suspend fun fetchMoreEpisodes(cursor: EpisodePageCursor): Pair<List<EpisodeEntity>, EpisodePageCursor?> =
        withContext(Dispatchers.IO) {
            cursor.next.value.episodes(cursor.channel.copy(id = cursor.channelId), emptyMap(), cursor.nextTimestampMs)
        }

    private fun VideoPage.episodes(
        channel: ChannelEntity,
        dates: Map<String, Long>,
        baseTime: Long,
    ): Pair<List<EpisodeEntity>, EpisodePageCursor?> {
        // Once the Atom feed runs out, keep undated entries behind the previous episode.
        var fallback = baseTime
        val episodes = videos.map { video ->
            val published = dates[video.id] ?: video.publishedAtMs?.coerceAtMost(fallback) ?: fallback
            fallback = published - 60_000L
            EpisodeEntity(
                videoId = video.id,
                watchUrl = watchLink(video.id),
                channelId = channel.id,
                channelTitle = video.author?.takeIf { it.isNotBlank() } ?: channel.title,
                channelUrl = channelLink(video.authorId).ifBlank { channel.url },
                title = video.title,
                thumbnailUrl = video.thumbnail,
                durationSeconds = video.duration,
                publishedAtMs = published,
            )
        }
        val oldest = episodes.minOfOrNull { it.publishedAtMs } ?: baseTime
        return episodes to next?.let { EpisodePageCursor(channel.id, channel, it, oldest - 60_000L) }
    }

    override suspend fun resolveStreams(videoId: String): ResolvedStreams = withContext(Dispatchers.IO) {
        val info = youtube.videoInfo(videoId)
        val video = info.details()
        val audio = selectAudio(info.formats()) ?: error("No playable audio stream found for $videoId")
        val client = ClientProfiles.defaults().firstOrNull { it.name() == audio.client() } ?: ClientProfiles.WEB
        ResolvedStreams(
            videoId = videoId,
            title = video.title().orEmpty(),
            channelTitle = video.author().orEmpty(),
            channelUrl = channelLink(video.channelId()),
            thumbnailUrl = pickBestImage(video.thumbnails()),
            durationSeconds = video.lengthSeconds().coerceAtLeast(0L),
            audioUrl = audio.url(),
            userAgent = client.userAgent(),
            chapters = parseChapters(video.description(), video.lengthSeconds()),
        )
    }

    private fun pickBestImage(images: List<Thumbnail>): String =
        images.maxByOrNull { it.width() }?.url().orEmpty()

    private fun channelLink(id: String?) = if (id.isNullOrBlank()) "" else "https://www.youtube.com/channel/$id"
    private fun playlistLink(id: String) = "https://www.youtube.com/playlist?list=$id"
    private fun watchLink(id: String) = "https://www.youtube.com/watch?v=$id"
    private fun playlistHandle(author: String?) = author?.takeIf { it.isNotBlank() }?.let { "Playlist · $it" } ?: "Playlist"

    private fun fetchAtomFeedPublishedDates(feedUrl: String): Map<String, Long> {
        return runCatching {
            val req = Request.Builder()
                .url(feedUrl)
                .header("User-Agent", ClientProfiles.WEB.userAgent())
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
        private const val PLAYLIST_PAGE_SIZE = 30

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

        internal fun selectAudio(formats: Formats): Format? =
            formats.audioOnly().maxWithOrNull(
                compareBy<Format> { it.audioTrackName()?.contains("original", ignoreCase = true) == true }
                    .thenBy { it.isDefaultAudioTrack }
                    .thenBy { !it.isDrc }
                    .thenBy { (it.averageBitrate().takeIf { rate -> rate > 0 } ?: it.bitrate()).coerceAtMost(192_000) }
            ) ?: formats.bestMuxed().orElse(null)

        private val chapterLine = Regex("""^\s*[-*•]?\s*\[?(?:(\d{1,3}):)?(\d{1,2}):([0-5]\d)\]?\s*(?:[-–—:|]\s*|\s+)(.+)$""")

        internal fun parseChapters(description: String?, duration: Long): List<EpisodeChapter> {
            val chapters = mutableListOf<EpisodeChapter>()
            for (line in description.orEmpty().lines()) {
                val (hours, minutes, seconds, title) = chapterLine.matchEntire(line)?.destructured ?: continue
                if (hours.isNotEmpty() && minutes.toInt() >= 60) continue
                val start = (hours.toIntOrNull() ?: 0) * 3600 + minutes.toInt() * 60 + seconds.toInt()
                if (duration > 0 && start >= duration || title.isBlank()) continue
                if (start <= (chapters.lastOrNull()?.startTimeSeconds ?: -1)) continue
                chapters += EpisodeChapter(start, title.trim())
            }
            return chapters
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

        fun extractHandleOrFallback(vararg candidates: String): String {
            for (c in candidates) {
                Regex("(@[A-Za-z0-9._-]+)").find(c)?.groupValues?.getOrNull(1)?.let { return it }
            }
            val name = candidates.lastOrNull().orEmpty().lowercase().replace(Regex("[^a-z0-9]"), "")
            return if (name.isNotBlank()) "@$name" else ""
        }
    }
}
