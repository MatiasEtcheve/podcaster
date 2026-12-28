package app.podcaster.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.podcaster.data.db.EpisodeChapter
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.download.EpisodeDownloadManager
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.settings.AppSettings
import app.podcaster.data.settings.SettingsRepository
import app.podcaster.data.youtube.SkipSegment
import app.podcaster.data.youtube.SponsorBlockClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SleepTimerMode {
    OFF,
    TIMED,
    END_OF_CHAPTER,
    END_OF_EPISODE,
}

data class SkipToast(
    val segment: SkipSegment,
    val ticksRemaining: Int = 12,
)

data class PlaybackUiState(
    val episode: EpisodeEntity? = null,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val chapters: List<EpisodeChapter> = emptyList(),
    val skipSegments: List<SkipSegment> = emptyList(),
    val keptSegmentIds: Set<String> = emptySet(),
    val skipToast: SkipToast? = null,
    val sleepMode: SleepTimerMode = SleepTimerMode.OFF,
    val sleepRemainingSec: Int = 0,
    val errorMessage: String? = null,
) {
    val activeSkipSegments: List<SkipSegment>
        get() = skipSegments.filter { it.uuid !in keptSegmentIds }

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val remainingMs: Long
        get() {
            val upcomingSkipped = activeSkipSegments.sumOf { seg ->
                (seg.endMs - maxOf(seg.startMs, positionMs)).coerceAtLeast(0L)
            }
            return (durationMs - positionMs - upcomingSkipped).coerceAtLeast(0L)
        }
}

@OptIn(UnstableApi::class)
class PlaybackController(
    private val context: Context,
    private val repository: PodcasterRepository,
    private val downloadManager: EpisodeDownloadManager,
    private val sponsorBlock: SponsorBlockClient,
    private val settingsRepository: SettingsRepository,
    private val preCacher: EpisodePreCacher,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(
        PlaybackUiState(speed = settingsRepository.settings.value.defaultPlaybackSpeed),
    )
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var rawSponsorSegments: List<SkipSegment> = emptyList()
    private var latestQueue: List<EpisodeEntity> = emptyList()
    private var mediaController: MediaController? = null
    private var loadJob: Job? = null
    private var sponsorJob: Job? = null
    private var activeEpisodeJob: Job? = null
    private var tickerJob: Job? = null
    private var lastPersistedMs: Long = 0L
    private var attachedPlayer: ExoPlayer? = null
    private var pendingNetworkRecovery: Boolean = false

    private val networkMonitor = NetworkRecoveryMonitor(context) {
        scope.launch {
            onNetworkRecovered()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    errorMessage = if (isPlaying) null else it.errorMessage,
                )
            }
            if (isPlaying) {
                pendingNetworkRecovery = false
                maybeStartPreCache()
            } else {
                preCacher.cancel()
                persistCurrentPosition()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val loading = playbackState == Player.STATE_BUFFERING
            _state.update { cur ->
                cur.copy(
                    isLoading = loading,
                    errorMessage = if (playbackState == Player.STATE_READY) null else cur.errorMessage,
                )
            }
            when (playbackState) {
                Player.STATE_READY -> {
                    pendingNetworkRecovery = false
                    maybeStartPreCache()
                }

                Player.STATE_ENDED -> {
                    preCacher.cancel()
                    onPlaylistEnded()
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem == null) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
            handlePlayerTrackTransition(mediaItem.mediaId, reason)
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e("Podcaster", "ExoPlayer error", error)
            preCacher.cancel()
            val isNetwork = isNetworkPlaybackError(error)
            pendingNetworkRecovery = isNetwork
            val message = if (isNetwork) {
                "Waiting for connection…"
            } else {
                error.cause?.message ?: error.localizedMessage ?: "Playback failed"
            }
            _state.update {
                it.copy(
                    isLoading = false,
                    isPlaying = false,
                    errorMessage = message,
                )
            }
        }
    }

    init {
        networkMonitor.start()
        startTicker()
        scope.launch {
            settingsRepository.settings.collect { settings ->
                applySponsorSettings(settings)
            }
        }
        scope.launch {
            repository.observeQueue().collect { queue ->
                latestQueue = queue
                syncQueueIntoPlayer()
            }
        }
        scope.launch {
            repository.observeContinueListening().collect { ep ->
                if (_state.value.episode == null && ep != null) {
                    _state.update {
                        it.copy(
                            episode = ep,
                            positionMs = ep.positionMs,
                            durationMs = ep.durationSeconds * 1000L,
                            chapters = ep.parsedChapters(),
                        )
                    }
                    observeActiveEpisode(ep.videoId)
                    fetchSponsorSegments(ep.videoId)
                }
            }
        }
    }

    private fun observeActiveEpisode(videoId: String) {
        activeEpisodeJob?.cancel()
        activeEpisodeJob = scope.launch {
            repository.observeEpisode(videoId).collect { ep ->
                if (ep != null && _state.value.episode?.videoId == ep.videoId) {
                    val parsedChapters = ep.parsedChapters()
                    _state.update { cur ->
                        cur.copy(
                            episode = ep,
                            chapters = if (parsedChapters.isNotEmpty()) parsedChapters else cur.chapters,
                            durationMs = if (cur.durationMs <= 0L && ep.durationSeconds > 0L) {
                                ep.durationSeconds * 1000L
                            } else {
                                cur.durationMs
                            },
                        )
                    }
                }
            }
        }
    }

    private fun applySponsorSettings(settings: AppSettings) {
        val filtered = rawSponsorSegments.filter { settings.isCategoryEnabled(it.category) }
        _state.update { it.copy(skipSegments = filtered) }
    }

    private fun fetchSponsorSegments(videoId: String) {
        sponsorJob?.cancel()
        sponsorJob = scope.launch {
            val segs = sponsorBlock.fetchSegments(videoId)
            if (_state.value.episode?.videoId == videoId) {
                rawSponsorSegments = segs
                applySponsorSettings(settingsRepository.settings.value)
            }
        }
    }

    private suspend fun ensurePlayer(): ExoPlayer {
        if (PlaybackService.activePlayer.value == null) {
            mediaController?.release()
            mediaController = null
            attachedPlayer = null
        }
        if (mediaController == null) {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            mediaController = MediaController.Builder(context, token).buildAsync().await()
        }
        val player = PlaybackService.activePlayer.filterNotNull().first()
        if (attachedPlayer !== player) {
            attachedPlayer?.removeListener(playerListener)
            player.addListener(playerListener)
            attachedPlayer = player
        }
        return player
    }

    private fun currentLivePlayer(): ExoPlayer? {
        val live = PlaybackService.activePlayer.value ?: return null
        val attached = attachedPlayer
        return if (attached === live) attached else null
    }

    fun playEpisode(episode: EpisodeEntity) {
        loadJob?.cancel()
        preCacher.cancel()
        pendingNetworkRecovery = false

        val previousEpisode = _state.value.episode
        if (previousEpisode != null && previousEpisode.videoId != episode.videoId) {
            persistCurrentPosition()
        }

        val sameEpisode = previousEpisode?.videoId == episode.videoId
        if (!sameEpisode) {
            rawSponsorSegments = emptyList()
        }
        val defaultSpeed = settingsRepository.settings.value.defaultPlaybackSpeed
        val initialSegments = if (sameEpisode) {
            rawSponsorSegments.filter { settingsRepository.settings.value.isCategoryEnabled(it.category) }
        } else {
            emptyList()
        }

        val initialStartPosMs = if (episode.played) 0L else episode.positionMs

        // Update state immediately BEFORE async DB/player work so fast cache hits don't get overwritten.
        _state.update {
            it.copy(
                episode = episode,
                isLoading = true,
                positionMs = initialStartPosMs,
                durationMs = episode.durationSeconds * 1000L,
                speed = defaultSpeed,
                chapters = episode.parsedChapters(),
                skipSegments = initialSegments,
                keptSegmentIds = if (sameEpisode) it.keptSegmentIds else emptySet(),
                skipToast = null,
                errorMessage = null,
            )
        }
        observeActiveEpisode(episode.videoId)
        fetchSponsorSegments(episode.videoId)

        loadJob = scope.launch {
            try {
                val (latestEpisode, playlistItems) = withContext(Dispatchers.IO) {
                    repository.ensureEpisodeStored(episode)
                    val stored = repository.getEpisode(episode.videoId) ?: episode
                    val queue = if (_state.value.sleepMode == SleepTimerMode.END_OF_EPISODE) {
                        emptyList()
                    } else {
                        repository.getQueueEpisodes().filter { it.videoId != stored.videoId }
                    }
                    val items = (listOf(stored) + queue).map { buildMediaItem(it) }
                    stored to items
                }

                val player = ensurePlayer()
                val startPosMs = if (latestEpisode.played) 0L else latestEpisode.positionMs

                player.setMediaItems(playlistItems, /* startIndex = */ 0, /* startPositionMs = */ startPosMs)
                player.setPlaybackSpeed(_state.value.speed)
                player.playWhenReady = true
                player.prepare()

                val durationMs = latestEpisode.durationSeconds * 1000L
                _state.update {
                    it.copy(
                        episode = latestEpisode,
                        positionMs = startPosMs,
                        durationMs = durationMs,
                        chapters = latestEpisode.parsedChapters().ifEmpty { it.chapters },
                        errorMessage = null,
                    )
                }
                lastPersistedMs = startPosMs
                withContext(Dispatchers.IO) {
                    repository.saveProgress(latestEpisode.videoId, startPosMs, durationMs)
                }
            } catch (e: Exception) {
                Log.e("Podcaster", "Failed to start playback for ${episode.videoId}", e)
                _state.update {
                    it.copy(
                        isLoading = false,
                        isPlaying = false,
                        errorMessage = e.message ?: "Unable to start playback",
                    )
                }
            }
        }
    }

    fun togglePlayPause() {
        val current = _state.value
        val player = currentLivePlayer()
        if (player == null || player.mediaItemCount == 0) {
            current.episode?.let { playEpisode(it) }
            return
        }
        when {
            player.playerError != null || player.playbackState == Player.STATE_IDLE -> {
                pendingNetworkRecovery = false
                _state.update { it.copy(errorMessage = null, isLoading = true) }
                player.prepare()
                player.play()
            }

            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(0L)
                player.play()
            }

            player.isPlaying -> player.pause()
            else -> player.play()
        }
    }

    fun seekTo(positionMs: Long, applySponsorSkip: Boolean = true) {
        val cur = _state.value
        val maxDur = cur.durationMs.coerceAtLeast(1L)
        var target = positionMs.coerceIn(0L, maxDur)
        var toast: SkipToast? = null

        if (applySponsorSkip) {
            val hit = cur.activeSkipSegments.firstOrNull { target in it.startMs until it.endMs }
            if (hit != null) {
                target = hit.endMs.coerceAtMost(maxDur)
                toast = SkipToast(hit)
            }
        }

        val player = attachedPlayer
        if (player != null && player.mediaItemCount > 0) {
            player.seekTo(target)
        }
        _state.update { it.copy(positionMs = target, skipToast = toast) }
        persistCurrentPosition()
    }

    fun undoSkip() {
        val toast = _state.value.skipToast ?: return
        val seg = toast.segment
        _state.update {
            it.copy(
                keptSegmentIds = it.keptSegmentIds + seg.uuid,
                skipToast = null,
            )
        }
        seekTo(seg.startMs, applySponsorSkip = false)
    }

    fun seekBack() {
        val deltaMs = settingsRepository.settings.value.skipBackSeconds * 1000L
        val cur = _state.value
        val rawTarget = (cur.positionMs - deltaMs).coerceAtLeast(0L)
        val hit = cur.activeSkipSegments.firstOrNull { rawTarget in it.startMs until it.endMs }
        val target = if (hit != null) {
            (hit.startMs - (hit.endMs - rawTarget)).coerceAtLeast(0L)
        } else {
            rawTarget
        }
        seekTo(target, applySponsorSkip = true)
    }

    fun seekForward() {
        val deltaMs = settingsRepository.settings.value.skipForwardSeconds * 1000L
        seekTo(_state.value.positionMs + deltaMs, applySponsorSkip = true)
    }

    fun setPlaybackSpeed(speed: Float) {
        attachedPlayer?.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    fun cycleSpeed() {
        val current = _state.value.speed
        val idx = SPEEDS.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
        val next = SPEEDS[(idx + 1) % SPEEDS.size]
        setPlaybackSpeed(next)
    }

    fun setSleepTimerMinutes(minutes: Int) {
        val wasEndOfEpisode = _state.value.sleepMode == SleepTimerMode.END_OF_EPISODE
        _state.update {
            it.copy(
                sleepMode = SleepTimerMode.TIMED,
                sleepRemainingSec = minutes * 60,
            )
        }
        if (wasEndOfEpisode) syncQueueIntoPlayer()
    }

    fun addSleepTimerMinutes(extraMinutes: Int) {
        val wasEndOfEpisode = _state.value.sleepMode == SleepTimerMode.END_OF_EPISODE
        _state.update {
            val next = (it.sleepRemainingSec.coerceAtLeast(0) + extraMinutes * 60)
            it.copy(
                sleepMode = SleepTimerMode.TIMED,
                sleepRemainingSec = next,
            )
        }
        if (wasEndOfEpisode) syncQueueIntoPlayer()
    }

    fun setSleepTimerEndOfChapter() {
        val wasEndOfEpisode = _state.value.sleepMode == SleepTimerMode.END_OF_EPISODE
        _state.update { it.copy(sleepMode = SleepTimerMode.END_OF_CHAPTER, sleepRemainingSec = 0) }
        if (wasEndOfEpisode) syncQueueIntoPlayer()
    }

    fun setSleepTimerEndOfEpisode() {
        _state.update { it.copy(sleepMode = SleepTimerMode.END_OF_EPISODE, sleepRemainingSec = 0) }
        syncQueueIntoPlayer()
    }

    fun clearSleepTimer() {
        val wasEndOfEpisode = _state.value.sleepMode == SleepTimerMode.END_OF_EPISODE
        _state.update { it.copy(sleepMode = SleepTimerMode.OFF, sleepRemainingSec = 0) }
        if (wasEndOfEpisode) syncQueueIntoPlayer()
    }

    private fun buildMediaItem(episode: EpisodeEntity): MediaItem {
        val localFile = downloadManager.getLocalAudioFile(episode.videoId)
        val uri = if (localFile != null) {
            Uri.fromFile(localFile)
        } else {
            YouTubeStreamUris.buildUri(episode.videoId)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(episode.channelTitle)
            .setArtworkUri(episode.thumbnailUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .build()

        return MediaItem.Builder()
            .setMediaId(episode.videoId)
            .setCustomCacheKey(YouTubeStreamUris.cacheKey(episode.videoId))
            .setUri(uri)
            .setMediaMetadata(metadata)
            .build()
    }

    /**
     * Keeps ExoPlayer's native playlist after the current track aligned with the Room queue,
     * preserving any unchanged prefix so already pre-buffered upcoming episodes aren't evicted.
     */
    private fun syncQueueIntoPlayer() {
        val player = attachedPlayer ?: return
        if (player.mediaItemCount == 0) return
        val currentIdx = player.currentMediaItemIndex
        if (currentIdx !in 0 until player.mediaItemCount) return
        val currentId = player.getMediaItemAt(currentIdx).mediaId

        val desiredQueue = if (_state.value.sleepMode == SleepTimerMode.END_OF_EPISODE) {
            emptyList()
        } else {
            latestQueue.filter { it.videoId != currentId }
        }
        val desiredIds = desiredQueue.map { it.videoId }

        val existingUpcomingCount = (player.mediaItemCount - 1 - currentIdx).coerceAtLeast(0)
        val existingIds = (0 until existingUpcomingCount).map { offset ->
            player.getMediaItemAt(currentIdx + 1 + offset).mediaId
        }
        if (existingIds == desiredIds) return

        var commonPrefix = 0
        while (commonPrefix < existingIds.size &&
            commonPrefix < desiredIds.size &&
            existingIds[commonPrefix] == desiredIds[commonPrefix]
        ) {
            commonPrefix++
        }

        val removeFrom = currentIdx + 1 + commonPrefix
        if (removeFrom < player.mediaItemCount) {
            player.removeMediaItems(removeFrom, player.mediaItemCount)
        }
        if (commonPrefix < desiredQueue.size) {
            val toAdd = desiredQueue.subList(commonPrefix, desiredQueue.size).map { buildMediaItem(it) }
            player.addMediaItems(toAdd)
        }
    }

    private fun handlePlayerTrackTransition(newVideoId: String, reason: Int) {
        val player = attachedPlayer ?: return
        val prevState = _state.value
        val prevEpisode = prevState.episode

        if (prevEpisode != null && prevEpisode.videoId != newVideoId) {
            scope.launch(Dispatchers.IO) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    repository.saveProgress(prevEpisode.videoId, prevState.durationMs, prevState.durationMs)
                } else {
                    repository.saveProgress(prevEpisode.videoId, prevState.positionMs, prevState.durationMs)
                }
            }
        }

        // Prune finished tracks before the now-active track so the player playlist stays lean.
        val currentIdx = player.currentMediaItemIndex
        if (currentIdx > 0) {
            player.removeMediaItems(0, currentIdx)
        }

        preCacher.cancel()
        pendingNetworkRecovery = false
        rawSponsorSegments = emptyList()

        scope.launch {
            val nextEpisode = withContext(Dispatchers.IO) {
                repository.removeFromQueue(newVideoId)
                repository.getEpisode(newVideoId)
            } ?: return@launch

            val resumePosMs = if (!nextEpisode.played && nextEpisode.positionMs > 5_000L) {
                nextEpisode.positionMs
            } else {
                0L
            }
            if (resumePosMs > 0L && player.currentMediaItem?.mediaId == newVideoId) {
                player.seekTo(resumePosMs)
            }

            val durMs = player.duration.takeIf { it > 0L } ?: (nextEpisode.durationSeconds * 1000L)
            _state.update {
                it.copy(
                    episode = nextEpisode,
                    positionMs = resumePosMs,
                    durationMs = durMs,
                    chapters = nextEpisode.parsedChapters(),
                    skipSegments = emptyList(),
                    keptSegmentIds = emptySet(),
                    skipToast = null,
                    errorMessage = null,
                )
            }
            lastPersistedMs = resumePosMs
            observeActiveEpisode(newVideoId)
            fetchSponsorSegments(newVideoId)
            maybeStartPreCache()
            withContext(Dispatchers.IO) {
                repository.saveProgress(newVideoId, resumePosMs, durMs)
            }
        }
    }

    private fun onNetworkRecovered() {
        if (!pendingNetworkRecovery) return
        val player = attachedPlayer ?: return
        if (player.mediaItemCount == 0) {
            pendingNetworkRecovery = false
            return
        }
        Log.i("Podcaster", "Validated network restored; resuming playback")
        pendingNetworkRecovery = false
        _state.update { it.copy(errorMessage = null, isLoading = true) }
        player.prepare()
        player.play()
    }

    private fun maybeStartPreCache() {
        val player = attachedPlayer ?: return
        val ep = _state.value.episode ?: return
        if (!player.isPlaying || player.playbackState != Player.STATE_READY) return
        if (downloadManager.isDownloaded(ep.videoId)) return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it > 0L } ?: _state.value.durationMs
        preCacher.start(ep.videoId, pos, dur)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                delay(500L)
                val player = attachedPlayer ?: continue
                if (player.mediaItemCount == 0) continue

                val prevState = _state.value
                var pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it > 0L } ?: prevState.durationMs
                val playing = player.isPlaying

                var nextToast = prevState.skipToast?.let { toast ->
                    val nextTicks = toast.ticksRemaining - 1
                    if (nextTicks <= 0) null else toast.copy(ticksRemaining = nextTicks)
                }

                // Auto-skip SponsorBlock segments during active playback
                if (playing) {
                    val hit = prevState.activeSkipSegments.firstOrNull { pos in it.startMs until (it.endMs - 250L) }
                    if (hit != null) {
                        val jumpTarget = hit.endMs.coerceAtMost(dur.coerceAtLeast(1L))
                        player.seekTo(jumpTarget)
                        pos = jumpTarget
                        nextToast = SkipToast(hit, ticksRemaining = 12)
                    }
                }

                var nextSleepMode = prevState.sleepMode
                var nextSleepSec = prevState.sleepRemainingSec
                if (playing && (System.currentTimeMillis() / 500L) % 2L == 0L) {
                    when (prevState.sleepMode) {
                        SleepTimerMode.TIMED -> {
                            nextSleepSec = (prevState.sleepRemainingSec - 1).coerceAtLeast(0)
                            if (nextSleepSec == 0) {
                                player.pause()
                                nextSleepMode = SleepTimerMode.OFF
                            }
                        }

                        SleepTimerMode.END_OF_CHAPTER -> {
                            val chapters = prevState.chapters
                            if (chapters.isNotEmpty()) {
                                val prevChap = chapters.indexOfLast { it.startTimeSeconds * 1000L <= prevState.positionMs }
                                val currChap = chapters.indexOfLast { it.startTimeSeconds * 1000L <= pos }
                                if (currChap > prevChap && prevChap >= 0) {
                                    player.pause()
                                    nextSleepMode = SleepTimerMode.OFF
                                }
                            }
                        }

                        else -> Unit
                    }
                }

                _state.update {
                    it.copy(
                        positionMs = pos,
                        durationMs = dur,
                        isPlaying = playing,
                        skipToast = nextToast,
                        sleepMode = nextSleepMode,
                        sleepRemainingSec = nextSleepSec,
                    )
                }

                if (playing && kotlin.math.abs(pos - lastPersistedMs) >= 5_000L) {
                    persistCurrentPosition()
                }
            }
        }
    }

    private fun persistCurrentPosition() {
        val cur = _state.value
        val ep = cur.episode ?: return
        lastPersistedMs = cur.positionMs
        scope.launch(Dispatchers.IO) {
            repository.saveProgress(ep.videoId, cur.positionMs, cur.durationMs)
        }
    }

    private fun onPlaylistEnded() {
        val cur = _state.value
        val ep = cur.episode
        if (ep != null) {
            scope.launch(Dispatchers.IO) {
                repository.saveProgress(ep.videoId, cur.durationMs, cur.durationMs)
            }
        }
        if (cur.sleepMode == SleepTimerMode.END_OF_EPISODE) {
            clearSleepTimer()
        }
    }

    private fun isNetworkPlaybackError(error: PlaybackException): Boolean {
        if (PodcasterLoadErrorHandlingPolicy.isNetworkError(error)) return true
        return error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
    }

    companion object {
        val SPEEDS = listOf(1.0f, 1.2f, 1.5f, 1.8f, 2.0f)
    }
}
