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
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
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
import okhttp3.OkHttpClient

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
    private val httpClient: OkHttpClient,
    private val mediaCache: SimpleCache,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(
        PlaybackUiState(speed = settingsRepository.settings.value.defaultPlaybackSpeed),
    )
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var rawSponsorSegments: List<SkipSegment> = emptyList()
    private var mediaController: MediaController? = null
    private var loadJob: Job? = null
    private var sponsorJob: Job? = null
    private var tickerJob: Job? = null
    private var lastPersistedMs: Long = 0L
    private var attachedPlayer: ExoPlayer? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (!isPlaying) {
                persistCurrentPosition()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val loading = playbackState == Player.STATE_BUFFERING
            _state.update { it.copy(isLoading = loading) }
            if (playbackState == Player.STATE_ENDED) {
                onEpisodeEnded()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e("Podcaster", "ExoPlayer error", error)
            _state.update {
                it.copy(
                    isLoading = false,
                    isPlaying = false,
                    errorMessage = error.localizedMessage ?: "Playback failed",
                )
            }
        }
    }

    init {
        startTicker()
        scope.launch {
            settingsRepository.settings.collect { settings ->
                applySponsorSettings(settings)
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
                    fetchSponsorSegments(ep.videoId)
                } else if (ep != null && _state.value.episode?.videoId == ep.videoId) {
                    _state.update { it.copy(episode = ep) }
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

    fun playEpisode(episode: EpisodeEntity) {
        loadJob?.cancel()
        val sameEpisode = _state.value.episode?.videoId == episode.videoId
        if (!sameEpisode) {
            rawSponsorSegments = emptyList()
        }
        val defaultSpeed = settingsRepository.settings.value.defaultPlaybackSpeed
        val initialSegments = if (sameEpisode) {
            rawSponsorSegments.filter { settingsRepository.settings.value.isCategoryEnabled(it.category) }
        } else {
            emptyList()
        }

        // Update state with the new episode BEFORE fetching SponsorBlock segments so
        // fast cache hits don't get overwritten or dropped by a stale episode check.
        _state.update {
            it.copy(
                episode = episode,
                isLoading = true,
                positionMs = episode.positionMs,
                durationMs = episode.durationSeconds * 1000L,
                speed = defaultSpeed,
                chapters = episode.parsedChapters(),
                skipSegments = initialSegments,
                keptSegmentIds = if (sameEpisode) it.keptSegmentIds else emptySet(),
                skipToast = null,
                errorMessage = null,
            )
        }
        fetchSponsorSegments(episode.videoId)

        loadJob = scope.launch {
            try {
                val latestEpisode = withContext(Dispatchers.IO) {
                    repository.ensureEpisodeStored(episode)
                    repository.getEpisode(episode.videoId) ?: episode
                }
                val localFile = downloadManager.getLocalAudioFile(latestEpisode.videoId)
                val (audioUri, resolvedDurationSec, resolvedChapters) = if (localFile != null) {
                    Triple(Uri.fromFile(localFile), latestEpisode.durationSeconds, latestEpisode.parsedChapters())
                } else {
                    val streams = repository.resolveStreamsCached(latestEpisode)
                    Triple(
                        Uri.parse(streams.audioUrl),
                        streams.durationSeconds.takeIf { it > 0L } ?: latestEpisode.durationSeconds,
                        streams.chapters.ifEmpty { latestEpisode.parsedChapters() },
                    )
                }

                val player = ensurePlayer()
                val startPosMs = if (latestEpisode.played) 0L else latestEpisode.positionMs

                loadAudioIntoPlayer(
                    player = player,
                    episode = latestEpisode,
                    audioUri = audioUri,
                    seekPositionMs = startPosMs,
                    playWhenReady = true,
                )

                val durationMs = resolvedDurationSec * 1000L
                _state.update {
                    it.copy(
                        episode = latestEpisode.copy(durationSeconds = resolvedDurationSec),
                        isLoading = false,
                        positionMs = startPosMs,
                        durationMs = durationMs,
                        chapters = resolvedChapters,
                        errorMessage = null,
                    )
                }
                withContext(Dispatchers.IO) {
                    repository.saveProgress(latestEpisode.videoId, startPosMs, durationMs)
                }
            } catch (e: Exception) {
                Log.e("Podcaster", "Failed to play ${episode.videoId}", e)
                _state.update {
                    it.copy(
                        isLoading = false,
                        isPlaying = false,
                        errorMessage = e.message ?: "Unable to load YouTube stream",
                    )
                }
            }
        }
    }

    fun togglePlayPause() {
        val current = _state.value
        val player = attachedPlayer
        if (player == null || player.mediaItemCount == 0) {
            current.episode?.let { playEpisode(it) }
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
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
        _state.update {
            it.copy(
                sleepMode = SleepTimerMode.TIMED,
                sleepRemainingSec = minutes * 60,
            )
        }
    }

    fun addSleepTimerMinutes(extraMinutes: Int) {
        _state.update {
            val next = (it.sleepRemainingSec.coerceAtLeast(0) + extraMinutes * 60)
            it.copy(
                sleepMode = SleepTimerMode.TIMED,
                sleepRemainingSec = next,
            )
        }
    }

    fun setSleepTimerEndOfChapter() {
        _state.update { it.copy(sleepMode = SleepTimerMode.END_OF_CHAPTER, sleepRemainingSec = 0) }
    }

    fun setSleepTimerEndOfEpisode() {
        _state.update { it.copy(sleepMode = SleepTimerMode.END_OF_EPISODE, sleepRemainingSec = 0) }
    }

    fun clearSleepTimer() {
        _state.update { it.copy(sleepMode = SleepTimerMode.OFF, sleepRemainingSec = 0) }
    }

    private fun loadAudioIntoPlayer(
        player: ExoPlayer,
        episode: EpisodeEntity,
        audioUri: Uri,
        seekPositionMs: Long,
        playWhenReady: Boolean,
    ) {
        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(episode.channelTitle)
            .setArtworkUri(episode.thumbnailUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .build()

        val audioItem = MediaItem.Builder()
            .setMediaId(episode.videoId)
            .setCustomCacheKey("yt_audio_${episode.videoId}")
            .setUri(audioUri)
            .setMediaMetadata(metadata)
            .build()

        if (audioUri.scheme == "file") {
            player.setMediaItem(audioItem, seekPositionMs)
        } else {
            val upstreamFactory = YouTubeChunkedDataSource.Factory(httpClient)
            val cacheFactory = CacheDataSource.Factory()
                .setCache(mediaCache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            val source = ProgressiveMediaSource.Factory(cacheFactory).createMediaSource(audioItem)
            player.setMediaSource(source, seekPositionMs)
        }
        player.setPlaybackSpeed(_state.value.speed)
        player.playWhenReady = playWhenReady
        player.prepare()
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

    private fun onEpisodeEnded() {
        val cur = _state.value
        val ep = cur.episode
        if (ep != null) {
            scope.launch(Dispatchers.IO) {
                repository.saveProgress(ep.videoId, cur.durationMs, cur.durationMs)
            }
        }
        if (cur.sleepMode == SleepTimerMode.END_OF_EPISODE) {
            clearSleepTimer()
            return
        }
        scope.launch {
            val next = withContext(Dispatchers.IO) { repository.popNextQueuedEpisode() }
            if (next != null) {
                playEpisode(next)
            }
        }
    }

    companion object {
        val SPEEDS = listOf(1.0f, 1.2f, 1.5f, 1.8f, 2.0f)
    }
}
