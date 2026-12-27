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
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.podcaster.data.db.EpisodeChapter
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.youtube.OkHttpDownloader
import app.podcaster.data.youtube.ResolvedStreams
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

data class PlaybackUiState(
    val episode: EpisodeEntity? = null,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val isVideoMode: Boolean = false,
    val hasVideoStream: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val chapters: List<EpisodeChapter> = emptyList(),
    val sleepMode: SleepTimerMode = SleepTimerMode.OFF,
    val sleepRemainingSec: Int = 0,
    val errorMessage: String? = null,
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val remainingMs: Long
        get() = (durationMs - positionMs).coerceAtLeast(0L)
}

class PlaybackController(
    private val context: Context,
    private val repository: PodcasterRepository,
    private val httpClient: OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    val activePlayer: StateFlow<ExoPlayer?> = PlaybackService.activePlayer

    private var mediaController: MediaController? = null
    private var currentStreams: ResolvedStreams? = null
    private var loadJob: Job? = null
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
                } else if (ep != null && _state.value.episode?.videoId == ep.videoId) {
                    _state.update { it.copy(episode = ep) }
                }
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

    fun playEpisode(episode: EpisodeEntity, forceVideo: Boolean = false) {
        loadJob?.cancel()
        loadJob = scope.launch {
            _state.update {
                it.copy(
                    episode = episode,
                    isLoading = true,
                    isVideoMode = forceVideo,
                    positionMs = episode.positionMs,
                    durationMs = episode.durationSeconds * 1000L,
                    chapters = episode.parsedChapters(),
                    errorMessage = null,
                )
            }
            try {
                val latestEpisode = withContext(Dispatchers.IO) {
                    repository.ensureEpisodeStored(episode)
                    repository.getEpisode(episode.videoId) ?: episode
                }
                val streams = repository.resolveStreamsCached(latestEpisode)
                currentStreams = streams

                val player = ensurePlayer()
                val startPosMs = if (latestEpisode.played) 0L else latestEpisode.positionMs
                val useVideo = forceVideo && !streams.videoUrl.isNullOrBlank()

                loadIntoPlayer(
                    player = player,
                    episode = latestEpisode,
                    streams = streams,
                    videoMode = useVideo,
                    seekPositionMs = startPosMs,
                    playWhenReady = true,
                )

                val durationMs = (streams.durationSeconds.takeIf { it > 0L } ?: latestEpisode.durationSeconds) * 1000L
                _state.update {
                    it.copy(
                        episode = latestEpisode.copy(
                            durationSeconds = streams.durationSeconds.takeIf { d -> d > 0L } ?: latestEpisode.durationSeconds,
                        ),
                        isLoading = false,
                        isVideoMode = useVideo,
                        hasVideoStream = !streams.videoUrl.isNullOrBlank(),
                        positionMs = startPosMs,
                        durationMs = durationMs,
                        chapters = streams.chapters.ifEmpty { latestEpisode.parsedChapters() },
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
            current.episode?.let { playEpisode(it, forceVideo = current.isVideoMode) }
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val player = attachedPlayer
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(1L))
        if (player != null && player.mediaItemCount > 0) {
            player.seekTo(clamped)
        }
        _state.update { it.copy(positionMs = clamped) }
        persistCurrentPosition()
    }

    fun seekBack10s() {
        seekTo(_state.value.positionMs - 10_000L)
    }

    fun seekForward30s() {
        seekTo(_state.value.positionMs + 30_000L)
    }

    fun cycleSpeed() {
        val current = _state.value.speed
        val idx = SPEEDS.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
        val next = SPEEDS[(idx + 1) % SPEEDS.size]
        attachedPlayer?.setPlaybackSpeed(next)
        _state.update { it.copy(speed = next) }
    }

    fun setVideoMode(enabled: Boolean) {
        val cur = _state.value
        if (cur.isVideoMode == enabled) return
        val streams = currentStreams ?: return
        val episode = cur.episode ?: return
        if (enabled && streams.videoUrl.isNullOrBlank()) return

        scope.launch {
            val player = ensurePlayer()
            val pos = player.currentPosition.coerceAtLeast(0L)
            val wasPlaying = player.playWhenReady
            loadIntoPlayer(
                player = player,
                episode = episode,
                streams = streams,
                videoMode = enabled,
                seekPositionMs = pos,
                playWhenReady = wasPlaying,
            )
            _state.update { it.copy(isVideoMode = enabled) }
        }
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

    @OptIn(UnstableApi::class)
    private fun loadIntoPlayer(
        player: ExoPlayer,
        episode: EpisodeEntity,
        streams: ResolvedStreams,
        videoMode: Boolean,
        seekPositionMs: Long,
        playWhenReady: Boolean,
    ) {
        val dataSourceFactory = OkHttpDataSource.Factory(httpClient)
            .setUserAgent(OkHttpDownloader.USER_AGENT)

        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(episode.channelTitle)
            .setArtworkUri(episode.thumbnailUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .build()

        val audioItem = MediaItem.Builder()
            .setMediaId(episode.videoId)
            .setUri(streams.audioUrl)
            .setMediaMetadata(metadata)
            .build()

        val sourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
        val mediaSource = if (videoMode && !streams.videoUrl.isNullOrBlank()) {
            val videoItem = MediaItem.Builder()
                .setMediaId(episode.videoId)
                .setUri(streams.videoUrl)
                .setMediaMetadata(metadata)
                .build()
            if (streams.videoIsVideoOnly) {
                MergingMediaSource(
                    sourceFactory.createMediaSource(videoItem),
                    sourceFactory.createMediaSource(audioItem),
                )
            } else {
                sourceFactory.createMediaSource(videoItem)
            }
        } else {
            sourceFactory.createMediaSource(audioItem)
        }

        player.setMediaSource(mediaSource, seekPositionMs)
        player.setPlaybackSpeed(_state.value.speed)
        player.playWhenReady = playWhenReady
        player.prepare()
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val player = attachedPlayer ?: continue
                if (player.mediaItemCount == 0) continue

                val prevState = _state.value
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it > 0L } ?: prevState.durationMs
                val playing = player.isPlaying

                // Handle sleep timer
                var nextSleepMode = prevState.sleepMode
                var nextSleepSec = prevState.sleepRemainingSec
                if (playing) {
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
                playEpisode(next, forceVideo = false)
            }
        }
    }

    companion object {
        val SPEEDS = listOf(1.0f, 1.2f, 1.5f, 1.8f, 2.0f)
    }
}
