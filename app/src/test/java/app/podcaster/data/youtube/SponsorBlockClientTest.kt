package app.podcaster.data.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorBlockClientTest {

    @Test
    fun parsesHashPrefixSponsorBlockResponse() {
        val sampleJson = """
            [
              {"videoID":"otherVideo1","segments":[{"category":"sponsor","UUID":"u0","segment":[10.0,30.0]}]},
              {"videoID":"dQw4w9WgXcQ","segments":[
                {"category":"intro","UUID":"u1","segment":[0.0,32.5]},
                {"category":"sponsor","UUID":"u2","segment":[540.0,640.0]},
                {"category":"selfpromo","UUID":"u3","segment":[3190.0,3255.0]},
                {"category":"outro","UUID":"u4","segment":[4312.0,4360.0]},
                {"category":"interaction","UUID":"u5","segment":[100.0,110.0]}
              ]}
            ]
        """.trimIndent()

        val segs = SponsorBlockClient.parseHashPrefixResponse(sampleJson, "dQw4w9WgXcQ")
        assertEquals(4, segs.size)
        assertEquals(SponsorCategory.INTRO, segs[0].category)
        assertEquals(0L, segs[0].startMs)
        assertEquals(32_500L, segs[0].endMs)
        assertEquals(SponsorCategory.SPONSOR, segs[1].category)
        assertEquals(540_000L, segs[1].startMs)
        assertEquals(640_000L, segs[1].endMs)
        assertEquals(SponsorCategory.SELF_PROMO, segs[2].category)
        assertEquals(SponsorCategory.OUTRO, segs[3].category)
    }

    @Test
    fun parsesRealYouTubeSponsorBlockPayload() {
        val realJson = """[{"videoID":"hUxNZjJjIeQ","segments":[{"category":"sponsor","actionType":"skip","segment":[201.571,286.863],"UUID":"a0e71ac05fdafed5b2fc7f6251aa95228d43dfcdb309cba8e1975dc19e047a5b7","videoDuration":1247.701,"locked":0,"votes":0,"description":""}]}]"""
        val segs = SponsorBlockClient.parseHashPrefixResponse(realJson, "hUxNZjJjIeQ")
        assertEquals(1, segs.size)
        assertEquals(SponsorCategory.SPONSOR, segs[0].category)
        assertEquals(201_571L, segs[0].startMs)
        assertEquals(286_863L, segs[0].endMs)
    }

    @Test
    fun computesFourHexCharSha256Prefix() {
        val prefix = SponsorBlockClient.sha256Prefix("dQw4w9WgXcQ")
        assertEquals(4, prefix.length)
        assertTrue(prefix.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
