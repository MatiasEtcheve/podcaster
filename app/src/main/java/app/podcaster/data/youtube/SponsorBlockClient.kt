package app.podcaster.data.youtube

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

enum class SponsorCategory(val apiName: String, val displayName: String) {
    INTRO("intro", "Intro"),
    SPONSOR("sponsor", "Sponsor"),
    SELF_PROMO("selfpromo", "Self-promo"),
    OUTRO("outro", "Outro");

    companion object {
        fun fromApiName(raw: String): SponsorCategory? =
            entries.firstOrNull { it.apiName.equals(raw, ignoreCase = true) }
    }
}

data class SkipSegment(
    val uuid: String,
    val category: SponsorCategory,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

class SponsorBlockClient(
    httpClient: OkHttpClient,
) {
    private val client = httpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val cacheMutex = Mutex()
    private val cache = mutableMapOf<String, List<SkipSegment>>()

    suspend fun fetchSegments(videoId: String): List<SkipSegment> {
        if (videoId.isBlank()) return emptyList()
        cacheMutex.withLock {
            cache[videoId]?.let { return it }
        }

        val fetched: List<SkipSegment>? = withContext(Dispatchers.IO) {
            runCatching {
                val prefix = sha256Prefix(videoId)
                val url =
                    "https://sponsor.ajay.app/api/skipSegments/$prefix?categories=%5B%22sponsor%22,%22intro%22,%22outro%22,%22selfpromo%22%5D"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "PodcasterAndroid/0.1")
                    .build()
                client.newCall(request).execute().use { resp ->
                    when {
                        resp.code == 404 -> emptyList()
                        resp.isSuccessful -> parseHashPrefixResponse(resp.body?.string().orEmpty(), videoId)
                        else -> null
                    }
                }
            }.onFailure {
                Log.d("Podcaster", "SponsorBlock fetch skipped for $videoId: ${it.message}")
            }.getOrNull()
        }

        if (fetched != null) {
            cacheMutex.withLock {
                cache[videoId] = fetched
            }
        }
        return fetched.orEmpty()
    }

    companion object {
        fun sha256Prefix(videoId: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
            return digest.take(2).joinToString("") { "%02x".format(it) }
        }

        /**
         * Parses SponsorBlock /api/skipSegments/<hashPrefix> JSON without Android org.json stubs,
         * so it works identically in JVM unit tests and on Android.
         */
        fun parseHashPrefixResponse(json: String, targetVideoId: String): List<SkipSegment> {
            if (json.isBlank()) return emptyList()
            val videoMarker = "\"videoID\":\"$targetVideoId\""
            val idx = json.indexOf(videoMarker)
            if (idx < 0) return emptyList()

            val segKeyIdx = json.indexOf("\"segments\":[", startIndex = idx)
            if (segKeyIdx < 0) return emptyList()

            val arrayStart = segKeyIdx + "\"segments\":[".length
            var depth = 1
            var pos = arrayStart
            while (pos < json.length && depth > 0) {
                when (json[pos]) {
                    '[' -> depth++
                    ']' -> depth--
                }
                pos++
            }
            if (depth != 0) return emptyList()
            val segmentsSlice = json.substring(arrayStart, pos - 1)
            return parseSegmentsArray(segmentsSlice)
        }

        fun parseSegmentsArray(slice: String): List<SkipSegment> {
            val result = mutableListOf<SkipSegment>()
            // Each segment object contains "category", "UUID", and "segment":[start,end]
            val objRegex = Regex("\\{[^{}]*\"segment\"\\s*:\\s*\\[[^\\]]+\\][^{}]*\\}")
            val categoryRegex = Regex("\"category\"\\s*:\\s*\"([^\"]+)\"")
            val uuidRegex = Regex("\"UUID\"\\s*:\\s*\"([^\"]+)\"")
            val rangeRegex = Regex("\"segment\"\\s*:\\s*\\[\\s*([0-9.]+)\\s*,\\s*([0-9.]+)\\s*\\]")

            for (match in objRegex.findAll(slice)) {
                val obj = match.value
                val catRaw = categoryRegex.find(obj)?.groupValues?.getOrNull(1) ?: continue
                val category = SponsorCategory.fromApiName(catRaw) ?: continue
                val range = rangeRegex.find(obj) ?: continue
                val startSec = range.groupValues[1].toDoubleOrNull() ?: continue
                val endSec = range.groupValues[2].toDoubleOrNull() ?: continue
                val startMs = (startSec * 1000.0).toLong()
                val endMs = (endSec * 1000.0).toLong()
                if (endMs <= startMs + 500L) continue
                val uuid = uuidRegex.find(obj)?.groupValues?.getOrNull(1)
                    ?: "${category.apiName}_${startMs}_$endMs"
                result.add(SkipSegment(uuid = uuid, category = category, startMs = startMs, endMs = endMs))
            }

            return result.sortedBy { it.startMs }
        }
    }
}
