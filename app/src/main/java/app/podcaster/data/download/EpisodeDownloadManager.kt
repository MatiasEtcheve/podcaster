package app.podcaster.data.download

import android.content.Context
import android.util.Log
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.youtube.OkHttpDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

class EpisodeDownloadManager(
    context: Context,
    private val repository: PodcasterRepository,
    private val httpClient: OkHttpClient,
) {
    private val downloadsDir: File = File(context.filesDir, "downloads").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = mutableMapOf<String, Job>()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    fun getLocalAudioFile(videoId: String): File? {
        val file = audioFileFor(videoId)
        return if (file.isFile && file.length() > 1024L) file else null
    }

    fun isDownloaded(videoId: String): Boolean = getLocalAudioFile(videoId) != null

    fun toggleSaveAndDownload(episode: EpisodeEntity) {
        scope.launch {
            repository.ensureEpisodeStored(episode)
            val current = repository.getEpisode(episode.videoId) ?: episode
            if (current.saved || isDownloaded(episode.videoId) || activeJobs.containsKey(episode.videoId)) {
                cancelAndDelete(episode.videoId)
                repository.setSaved(episode.videoId, false)
            } else {
                repository.setSaved(episode.videoId, true)
                startDownload(current)
            }
        }
    }

    private fun startDownload(episode: EpisodeEntity) {
        val videoId = episode.videoId
        synchronized(activeJobs) {
            if (activeJobs.containsKey(videoId)) return
            val job = scope.launch {
                _progress.update { it + (videoId to 0.02f) }
                val partFile = partFileFor(videoId)
                val finalFile = audioFileFor(videoId)
                try {
                    val streams = repository.resolveStreamsCached(episode)
                    downloadStreamToFile(streams.audioUrl, partFile) { frac ->
                        _progress.update { it + (videoId to frac.coerceIn(0.02f, 0.99f)) }
                    }
                    if (finalFile.exists()) finalFile.delete()
                    check(partFile.renameTo(finalFile)) { "Failed to finalize download" }
                } catch (e: Exception) {
                    Log.e("Podcaster", "Offline download failed for $videoId", e)
                    partFile.delete()
                    // Keep saved = false so the user can retry cleanly
                    runCatching { repository.setSaved(videoId, false) }
                } finally {
                    synchronized(activeJobs) { activeJobs.remove(videoId) }
                    _progress.update { it - videoId }
                }
            }
            activeJobs[videoId] = job
        }
    }

    private fun cancelAndDelete(videoId: String) {
        synchronized(activeJobs) {
            activeJobs.remove(videoId)?.cancel()
        }
        _progress.update { it - videoId }
        partFileFor(videoId).delete()
        audioFileFor(videoId).delete()
    }

    private fun downloadStreamToFile(
        url: String,
        target: File,
        onProgress: (Float) -> Unit,
    ) {
        // Fetch in bounded chunks when possible, or single streamed GET with OkHttp
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpDownloader.USER_AGENT)
            .build()

        httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val contentType = response.header("Content-Type").orEmpty()
            check(!contentType.contains("text/html", ignoreCase = true)) {
                "Unexpected HTML response instead of audio"
            }
            val body = response.body ?: error("Empty body")
            val totalBytes = body.contentLength()
            var copied = 0L
            val buf = ByteArray(32 * 1024)

            body.byteStream().use { input ->
                FileOutputStream(target).use { output ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        copied += read
                        if (totalBytes > 0L) {
                            onProgress(copied.toFloat() / totalBytes.toFloat())
                        }
                    }
                    output.flush()
                }
            }
            check(copied > 1024L) { "Downloaded file too small ($copied bytes)" }
        }
    }

    private fun audioFileFor(videoId: String): File = File(downloadsDir, "$videoId.audio")
    private fun partFileFor(videoId: String): File = File(downloadsDir, "$videoId.part")
}
