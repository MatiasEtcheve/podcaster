package app.podcaster.data.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.settings.SettingsRepository
import app.podcaster.data.youtube.OkHttpDownloader
import app.podcaster.playback.YouTubeChunkedDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

data class StorageStats(
    val downloadedCount: Int,
    val downloadedBytes: Long,
    val cacheBytes: Long,
)

class EpisodeDownloadManager(
    private val context: Context,
    private val repository: PodcasterRepository,
    private val settingsRepository: SettingsRepository,
    private val httpClient: OkHttpClient,
    private val cacheDir: File,
) {
    private val downloadsDir: File = File(context.filesDir, "downloads").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = mutableMapOf<String, Job>()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun getLocalAudioFile(videoId: String): File? {
        val file = audioFileFor(videoId)
        return if (file.isFile && file.length() > 1024L) file else null
    }

    fun isDownloaded(videoId: String): Boolean = getLocalAudioFile(videoId) != null

    fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            !cm.isActiveNetworkMetered
    }

    fun toggleSaveAndDownload(episode: EpisodeEntity) {
        scope.launch {
            repository.ensureEpisodeStored(episode)
            val current = repository.getEpisode(episode.videoId) ?: episode
            if (current.saved || isDownloaded(episode.videoId) || activeJobs.containsKey(episode.videoId)) {
                cancelAndDelete(episode.videoId)
                repository.setSaved(episode.videoId, false)
            } else {
                if (settingsRepository.settings.value.wifiOnlyDownloads && !isOnWifi()) {
                    _messages.tryEmit("Wi-Fi only downloads enabled — change in Profile")
                    return@launch
                }
                repository.setSaved(episode.videoId, true)
                startDownload(current)
            }
        }
    }

    fun computeStorageStats(): StorageStats {
        val audioFiles = downloadsDir.listFiles { f -> f.isFile && f.name.endsWith(".audio") }.orEmpty()
        val downloadedBytes = audioFiles.sumOf { it.length() }
        val cacheBytes = dirSize(cacheDir)
        return StorageStats(
            downloadedCount = audioFiles.size,
            downloadedBytes = downloadedBytes,
            cacheBytes = cacheBytes,
        )
    }

    fun deleteAllDownloads(onDone: () -> Unit = {}) {
        scope.launch {
            synchronized(activeJobs) {
                activeJobs.values.forEach { it.cancel() }
                activeJobs.clear()
            }
            _progress.value = emptyMap()
            val files = downloadsDir.listFiles().orEmpty()
            for (f in files) {
                val id = f.name.removeSuffix(".audio").removeSuffix(".part")
                f.delete()
                if (id.isNotBlank()) {
                    try {
                        repository.setSaved(id, false)
                    } catch (_: Exception) {
                    }
                }
            }
            onDone()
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
                    downloadChunkedToFile(streams.audioUrl, partFile) { frac ->
                        _progress.update { it + (videoId to frac.coerceIn(0.02f, 0.99f)) }
                    }
                    if (finalFile.exists()) finalFile.delete()
                    check(partFile.renameTo(finalFile)) { "Failed to finalize download" }
                } catch (e: Exception) {
                    Log.e("Podcaster", "Offline download failed for $videoId", e)
                    partFile.delete()
                    try {
                        repository.setSaved(videoId, false)
                    } catch (_: Exception) {
                    }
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

    /**
     * Downloads YouTube audio in bounded 1 MiB Range chunks so googlevideo.com
     * serves at full unthrottled speed instead of throttling open-ended requests.
     */
    private fun downloadChunkedToFile(
        url: String,
        target: File,
        onProgress: (Float) -> Unit,
    ) {
        var totalBytes = YouTubeChunkedDataSource.parseClenFromUri(url) ?: -1L
        var offset = 0L
        val chunkSize = 1024L * 1024L // 1 MiB per request
        val buf = ByteArray(32 * 1024)

        val isGoogleVideo = url.contains("googlevideo.com", ignoreCase = true)
        FileOutputStream(target).use { output ->
            while (totalBytes < 0L || offset < totalBytes) {
                val endByte = YouTubeChunkedDataSource.computeChunkEnd(offset, chunkSize, totalBytes)
                val reqBuilder = Request.Builder()
                    .header("User-Agent", OkHttpDownloader.USER_AGENT)
                if (isGoogleVideo && totalBytes > 0L) {
                    reqBuilder.url(YouTubeChunkedDataSource.appendRangeQueryParam(url, offset, endByte))
                } else {
                    reqBuilder.url(url).header("Range", "bytes=$offset-$endByte")
                }

                httpClient.newCall(reqBuilder.build()).execute().use { response ->
                    if (response.code == 416) {
                        return@use
                    }
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    val contentType = response.header("Content-Type").orEmpty()
                    check(!contentType.contains("text/html", ignoreCase = true)) {
                        "Unexpected HTML response instead of audio"
                    }
                    YouTubeChunkedDataSource.parseContentRangeTotal(response.header("Content-Range"))?.let {
                        totalBytes = it
                    }
                    val body = response.body ?: error("Empty body")
                    var chunkRead = 0L
                    body.byteStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            offset += read
                            chunkRead += read
                            if (totalBytes > 0L) {
                                onProgress(offset.toFloat() / totalBytes.toFloat())
                            }
                        }
                    }
                    if (chunkRead == 0L || (response.code == 200 && totalBytes < 0L)) {
                        totalBytes = offset
                    }
                }
            }
            output.flush()
        }
        check(offset > 1024L) { "Downloaded file too small ($offset bytes)" }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun audioFileFor(videoId: String): File = File(downloadsDir, "$videoId.audio")
    private fun partFileFor(videoId: String): File = File(downloadsDir, "$videoId.part")
}
