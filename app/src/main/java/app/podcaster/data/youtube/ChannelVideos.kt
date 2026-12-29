package app.podcaster.data.youtube

import app.podcaster.data.db.ChannelEntity
import com.github.kiulian.downloader.http.HttpTransport
import com.github.kiulian.downloader.internal.Ids
import com.github.kiulian.downloader.internal.http.Http
import com.github.kiulian.downloader.internal.http.RetryPolicy
import com.github.kiulian.downloader.internal.json.JsonNode
import com.github.kiulian.downloader.internal.youtube.Innertube
import com.github.kiulian.downloader.internal.youtube.Texts
import java.net.URI
import java.time.ZonedDateTime

// channelUploads() mixes Shorts and livestreams into the feed and omits the channel
// artwork. Keep the 4.0.0 internal API needed for the Videos tab isolated here.
internal class ChannelVideos(transport: HttpTransport) {
    private val api = Innertube(Http(transport, RetryPolicy.retries(1)))

    fun firstPage(url: String): Pair<ChannelEntity, VideoPage> {
        val (id, namedUrl) = Ids.channel(url)
        val path = if (id != null) "/channel/$id" else URI(namedUrl).rawPath
        val page = api.initialData("$path/videos")
        val metadata = page.at("metadata", "channelMetadataRenderer")
        val channelId = metadata["externalId"].asString() ?: id ?: error("Channel not found")
        val title = metadata["title"].asString() ?: error("Missing channel name")
        val channel = ChannelEntity(
            id = channelId,
            url = "https://www.youtube.com/channel/$channelId",
            title = title,
            handle = JavaYouTubeExtractor.extractHandleOrFallback(
                metadata["vanityChannelUrl"].asString(""), url, title,
            ),
            avatarUrl = metadata.at("avatar", "thumbnails").imageUrl(),
            lastRefreshedAt = System.currentTimeMillis(),
        )
        val tab = page["contents"].findAll("tabRenderer").firstOrNull { tab ->
            val endpoint = tab.at("endpoint", "commandMetadata", "webCommandMetadata", "url").asString("")
            tab["selected"].asBoolean(false) &&
                (endpoint.substringBefore('?').trimEnd('/').endsWith("/videos") ||
                    tab["title"].asString("").equals("Videos", ignoreCase = true))
        }
        return channel to parsePage(tab?.get("content") ?: JsonNode.missing())
    }

    private fun parsePage(area: JsonNode, previous: String? = null): VideoPage {
        val videos = area.findAll("richItemRenderer").mapNotNull { item ->
            val card = item.at("content", "videoRenderer")
            val lockup = item.at("content", "lockupViewModel")
            val id = card["videoId"].asString() ?: lockup["contentId"].asString() ?: return@mapNotNull null
            if (lockup.isPresent && lockup["contentType"].asString() != "LOCKUP_CONTENT_TYPE_VIDEO") return@mapNotNull null
            val clock = Texts.text(card["lengthText"])
                ?: lockup.findFirst("thumbnailBadgeViewModel")["text"].asString() ?: return@mapNotNull null
            val duration = clock.split(':').fold(0L) { total, part ->
                total * 60 + (part.toLongOrNull() ?: return@mapNotNull null)
            }
            if (duration <= 65 || card["upcomingEventData"].isPresent) return@mapNotNull null
            val title = Texts.text(card["title"])
                ?: Texts.text(lockup.at("metadata", "lockupMetadataViewModel", "title"))
                ?: return@mapNotNull null
            val image = card.at("thumbnail", "thumbnails").or(lockup.findFirst("sources")).imageUrl()
            val published = Texts.text(card["publishedTimeText"])
                ?: lockup.findAll("content").firstOrNull { it.asString("").endsWith(" ago") }?.asString()
            ListedVideo(id, title, image, duration, publishedTime(published))
        }
        val token = area.findFirst("continuationItemRenderer").or(area.findFirst("continuationItemViewModel"))
            .findFirst("token").asString()?.takeUnless { it == previous }
        return VideoPage(videos, token?.let {
            lazy { parsePage(api.continuation("browse", it), it) }
        })
    }

    private fun JsonNode.imageUrl(): String =
        items().maxByOrNull { it["width"].asInt(0) }?.get("url")?.asString().orEmpty()
}

private val relativeDate = Regex("""(\d{1,5}) (second|minute|hour|day|week|month|year)s? ago""")

internal fun publishedTime(text: String?): Long? {
    val (count, unit) = relativeDate.find(text.orEmpty())?.destructured ?: return null
    val n = count.toLong()
    val now = ZonedDateTime.now()
    val date = when (unit) {
        "second" -> now.minusSeconds(n)
        "minute" -> now.minusMinutes(n)
        "hour" -> now.minusHours(n)
        "day" -> now.minusDays(n)
        "week" -> now.minusWeeks(n)
        "month" -> now.minusMonths(n)
        "year" -> now.minusYears(n)
        else -> return null
    }
    return date.toInstant().toEpochMilli()
}
