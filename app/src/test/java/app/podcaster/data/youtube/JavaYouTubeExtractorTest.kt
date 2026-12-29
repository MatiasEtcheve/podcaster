package app.podcaster.data.youtube

import app.podcaster.data.db.EpisodeChapter
import com.github.kiulian.downloader.client.ClientProfiles
import com.github.kiulian.downloader.model.videos.formats.Format
import com.github.kiulian.downloader.model.videos.formats.Formats
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JavaYouTubeExtractorTest {
    private val channelId = "UC0123456789012345678901"
    private val videoId = "abcdefghijk"

    // Exercise the real Java parsers and the app's HTTP adapter without network or credentials.
    private fun extractor(reply: (Request) -> String): JavaYouTubeExtractor {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                "/sw.js_data" -> "[[null,null,[[[0,0,0,0,0,0,0,0,0,0,0,0,0,\"visitor\"]]]]]"
                "/feeds/videos.xml" -> ""
                else -> reply(request)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        return JavaYouTubeExtractor(client)
    }

    @Test
    fun searchMapsChannelsAndPlaylistsAndSkipsShortsAndLive() = runBlocking {
        val extractor = extractor { request ->
            assertEquals("/youtubei/v1/search", request.url.encodedPath)
            assertEquals("POST", request.method)
            assertEquals("visitor", request.header("X-Goog-Visitor-Id"))
            """
            {"contents":[
              {"channelRenderer":{"channelId":"$channelId","title":{"simpleText":"Talks"},"subscriberCountText":{"simpleText":"@talks"}}},
              {"playlistRenderer":{"playlistId":"PL01234567890","title":{"simpleText":"Talks list"}}},
              {"shortsLockupViewModel":{"videoId":"short000001"}},
              {"videoRenderer":{"videoId":"live0000001","badges":[{"metadataBadgeRenderer":{"style":"BADGE_STYLE_TYPE_LIVE_NOW"}}]}},
              {"videoRenderer":{"videoId":"$videoId","lengthText":{"simpleText":"10:05"},"title":{"simpleText":"Episode"}}}
            ]}
            """.trimIndent()
        }
        val items = extractor.search("Talks", SearchFilter.ALL)
        assertEquals(3, items.size)
        assertEquals("@talks", (items[0] as SearchResultItem.ChannelResult).handle)
        assertEquals("playlist:PL01234567890", (items[1] as SearchResultItem.ChannelResult).id)
        assertEquals(605L, (items[2] as SearchResultItem.EpisodeResult).episode.durationSeconds)
    }

    @Test
    fun channelUsesVideosTabAndLoadsContinuationOnlyOnDemand() = runBlocking {
        var continuations = 0
        val extractor = extractor { request ->
            when (request.url.encodedPath) {
                "/@talks/videos" -> """
                    var ytInitialData = {
                      "metadata":{"channelMetadataRenderer":{"externalId":"$channelId","title":"Talks",
                        "avatar":{"thumbnails":[{"url":"avatar","width":100}]}}},
                      "contents":{"tabs":[{"tabRenderer":{"title":"Videos","selected":true,"content":[
                        {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"$videoId",
                          "title":{"runs":[{"text":"Episode"}]},"lengthText":{"simpleText":"1:05:10"}}}}},
                        {"richItemRenderer":{"content":{"shortsLockupViewModel":{"videoId":"short000001"}}}},
                        {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"page2"}}}}
                      ]}}]}
                    };
                """.trimIndent()
                "/youtubei/v1/browse" -> {
                    continuations++
                    """
                    {"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[
                      {"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"abcdefghij2",
                        "contentType":"LOCKUP_CONTENT_TYPE_VIDEO","thumbnailBadgeViewModel":{"text":"10:00"},
                        "metadata":{"lockupMetadataViewModel":{"title":{"content":"Older"}}}}}}}
                    ]}}]}
                    """.trimIndent()
                }
                else -> error("Unexpected request $request")
            }
        }
        val result = extractor.fetchChannelWithEpisodes("https://www.youtube.com/@talks")
        assertEquals(channelId, result.channel.id)
        assertEquals("avatar", result.channel.avatarUrl)
        assertEquals(3910L, result.episodes.single().durationSeconds)
        assertEquals(0, continuations)
        val cursor = checkNotNull(result.nextCursor)
        val (more, end) = extractor.fetchMoreEpisodes(cursor)
        assertEquals("Older", more.single().title)
        assertEquals(channelId, more.single().channelId)
        assertNull(end)
        val repeated = extractor.fetchMoreEpisodes(cursor).first.single()
        assertEquals(more.single().videoId, repeated.videoId)
        assertEquals(more.single().publishedAtMs, repeated.publishedAtMs)
        assertEquals(1, continuations)
    }

    @Test
    fun playlistPreservesIdentityAndDoesNotLoseItemsBetweenPages() = runBlocking {
        val items = (1..31).joinToString(",") { index ->
            val id = index.toString().padStart(11, '0')
            """{"playlistVideoRenderer":{"videoId":"$id","title":{"simpleText":"Talk $index"},"lengthSeconds":"1200"}}"""
        }
        val extractor = extractor {
            """{"metadata":{"playlistMetadataRenderer":{"title":"Talks"}},"contents":[$items]}"""
        }
        val result = extractor.fetchPlaylistWithEpisodes("https://www.youtube.com/playlist?list=PL01234567890")
        assertEquals(30, result.episodes.size)
        val (more, end) = extractor.fetchMoreEpisodes(checkNotNull(result.nextCursor))
        assertEquals("Talk 31", more.single().title)
        assertEquals("playlist:PL01234567890", more.single().channelId)
        assertTrue(more.single().publishedAtMs < result.episodes.last().publishedAtMs)
        assertNull(end)
    }

    @Test
    fun playerPreservesClientAndPrefersOriginalLanguageToDefaultDub() = runBlocking {
        val extractor = extractor { request ->
            assertEquals("/youtubei/v1/player", request.url.encodedPath)
            assertEquals(ClientProfiles.VISIONOS.userAgent(), request.header("User-Agent"))
            """
            {"playabilityStatus":{"status":"OK"},
             "videoDetails":{"videoId":"$videoId","title":"Talk","channelId":"$channelId","lengthSeconds":"3900",
                "shortDescription":"00:00 Intro\n[1:01:20] - End\n1:40:00 Beyond duration"},
             "streamingData":{"adaptiveFormats":[
               {"itag":140,"mimeType":"audio/mp4","url":"https://a.googlevideo.com/dub","bitrate":192000,
                "audioTrack":{"displayName":"English","audioIsDefault":true}},
               {"itag":251,"mimeType":"audio/webm","url":"https://a.googlevideo.com/original","bitrate":128000,
                "audioTrack":{"displayName":"French original","audioIsDefault":false}}
             ]}}
            """.trimIndent()
        }
        val streams = extractor.resolveStreams(videoId)
        assertEquals("https://a.googlevideo.com/original", streams.audioUrl)
        assertEquals(ClientProfiles.VISIONOS.userAgent(), streams.userAgent)
        assertEquals(listOf(EpisodeChapter(0, "Intro"), EpisodeChapter(3680, "End")), streams.chapters)
        val direct = extractor.resolveLink("youtu.be/$videoId?t=5").episodes.single()
        assertEquals(streams.chapters, direct.parsedChapters())
        assertEquals(channelId, direct.channelId)
    }

    @Test
    fun usesTheSuccessfulClientForPlaybackWhenFirstClientHasNoAudio() = runBlocking {
        val extractor = extractor { request ->
            if (request.header("User-Agent") == ClientProfiles.VISIONOS.userAgent()) {
                """{"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"Episode"}}"""
            } else {
                assertEquals(ClientProfiles.ANDROID_VR.userAgent(), request.header("User-Agent"))
                """
                {"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"Episode"},
                 "streamingData":{"adaptiveFormats":[
                    {"itag":140,"mimeType":"audio/mp4","url":"https://a.googlevideo.com/episode"}
                 ]}}
                """.trimIndent()
            }
        }
        val streams = extractor.resolveStreams(videoId)
        assertEquals("https://a.googlevideo.com/episode", streams.audioUrl)
        assertEquals(ClientProfiles.ANDROID_VR.userAgent(), streams.userAgent)
    }

    @Test
    fun rejectsShortsBeforeRequestingMetadata() = runBlocking {
        val extractor = extractor { error("Unexpected request $it") }
        val result = runCatching { extractor.resolveLink("https://www.youtube.com/shorts/$videoId") }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun fallbackMustContainAudio() {
        val silent = Format.builder(137, "silent").mimeType("video/mp4").build()
        val muxed = Format.builder(18, "muxed").mimeType("video/mp4").audioChannels(2).build()
        assertNull(JavaYouTubeExtractor.selectAudio(Formats(listOf(silent))))
        assertEquals(muxed, JavaYouTubeExtractor.selectAudio(Formats(listOf(silent, muxed))))
    }
}
