package app.podcaster.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.podcaster.AppContainer
import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.db.SourceType
import app.podcaster.ui.components.BottomNavBar
import app.podcaster.ui.components.ContextMenuSheet
import app.podcaster.ui.components.MainTab
import app.podcaster.ui.components.MiniPlayer
import app.podcaster.ui.components.buildChannelContextActions
import app.podcaster.ui.components.buildEpisodeContextActions
import app.podcaster.ui.components.openUrlExternally
import app.podcaster.ui.screens.ChannelScreen
import app.podcaster.ui.screens.CollectionScreen
import app.podcaster.ui.screens.HomeScreen
import app.podcaster.ui.screens.LibraryScreen
import app.podcaster.ui.screens.NowPlayingScreen
import app.podcaster.ui.screens.SearchScreen
import app.podcaster.ui.theme.PodcasterColors
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private sealed interface SubScreen {
    data object None : SubScreen
    data object Saved : SubScreen
    data object History : SubScreen
    data class Channel(
        val channelId: String?,
        val channelUrl: String,
        val sourceType: SourceType,
    ) : SubScreen
}

private sealed interface ActiveContextMenu {
    data class Episode(val episode: EpisodeEntity, val isQueueItem: Boolean = false) : ActiveContextMenu
    data class Channel(val channel: ChannelEntity) : ActiveContextMenu
}

@Composable
fun PodcasterNavApp(
    container: AppContainer,
    sharedUrlFlow: StateFlow<String?>,
    onConsumeSharedUrl: () -> Unit,
) {
    val repository = container.repository
    val playback = container.playback
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val channels by repository.observeChannels().collectAsState(initial = emptyList())
    val feedEpisodes by repository.observeFeedEpisodes().collectAsState(initial = emptyList())
    val savedEpisodes by repository.observeSavedEpisodes().collectAsState(initial = emptyList())
    val historyEpisodes by repository.observeHistoryEpisodes().collectAsState(initial = emptyList())
    val continueEpisode by repository.observeContinueListening().collectAsState(initial = null)
    val queueEpisodes by repository.observeQueue().collectAsState(initial = emptyList())
    val recentSearches by repository.observeRecentSearches().collectAsState(initial = emptyList())
    val playbackState by playback.state.collectAsState()
    val exoPlayer by playback.activePlayer.collectAsState()
    val incomingSharedUrl by sharedUrlFlow.collectAsState()

    var selectedTab by remember { mutableStateOf(MainTab.HOME) }
    var subScreen by remember { mutableStateOf<SubScreen>(SubScreen.None) }
    var playerOpen by remember { mutableStateOf(false) }
    var pendingSearchQuery by remember { mutableStateOf<String?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var contextMenu by remember { mutableStateOf<ActiveContextMenu?>(null) }

    // Preview state when browsing an unfollowed channel/playlist
    var previewChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var previewEpisodes by remember { mutableStateOf<List<EpisodeEntity>>(emptyList()) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }

    val queuedIds = remember(queueEpisodes) { queueEpisodes.map { it.videoId }.toSet() }
    val savedIds = remember(savedEpisodes) { savedEpisodes.map { it.videoId }.toSet() }

    LaunchedEffect(incomingSharedUrl) {
        if (!incomingSharedUrl.isNullOrBlank()) {
            pendingSearchQuery = incomingSharedUrl
            selectedTab = MainTab.SEARCH
            subScreen = SubScreen.None
            playerOpen = false
            onConsumeSharedUrl()
        }
    }

    fun openChannelDetail(channelId: String?, channelUrl: String, sourceType: SourceType = SourceType.CHANNEL) {
        val followed = channels.firstOrNull {
            (channelId != null && it.id == channelId) || it.url.equals(channelUrl, ignoreCase = true)
        }
        subScreen = SubScreen.Channel(
            channelId = followed?.id ?: channelId,
            channelUrl = followed?.url ?: channelUrl,
            sourceType = followed?.let {
                runCatching { SourceType.valueOf(it.sourceType) }.getOrDefault(sourceType)
            } ?: sourceType,
        )
        playerOpen = false

        if (followed != null) {
            scope.launch {
                repository.markChannelSeen(followed.id)
                previewLoading = true
                previewError = null
                runCatching { repository.refreshChannel(followed) }
                    .onFailure { previewError = it.message }
                previewLoading = false
            }
        } else {
            previewChannel = null
            previewEpisodes = emptyList()
            scope.launch {
                previewLoading = true
                previewError = null
                runCatching { repository.fetchPreviewChannel(channelUrl, sourceType) }
                    .onSuccess { (ch, eps) ->
                        previewChannel = ch
                        previewEpisodes = eps
                    }
                    .onFailure { previewError = it.message ?: "Failed to load channel" }
                previewLoading = false
            }
        }
    }

    fun refreshFeed() {
        if (isRefreshing) return
        scope.launch {
            isRefreshing = true
            runCatching { repository.refreshAllChannels() }
            isRefreshing = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
                when (val currentSub = subScreen) {
                    SubScreen.None -> {
                        when (selectedTab) {
                            MainTab.HOME -> HomeScreen(
                                playbackState = playbackState,
                                continueEpisode = continueEpisode,
                                feedEpisodes = feedEpisodes,
                                isRefreshing = isRefreshing,
                                onRefresh = ::refreshFeed,
                                onOpenHistory = { subScreen = SubScreen.History },
                                onOpenSearch = { selectedTab = MainTab.SEARCH },
                                onOpenPlayer = { playerOpen = true },
                                onPlayEpisode = { ep ->
                                    playback.playEpisode(ep)
                                    playerOpen = true
                                },
                                onTogglePlayPause = { playback.togglePlayPause() },
                                onToggleSave = { ep -> scope.launch { repository.toggleSaved(ep) } },
                                onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                            )

                            MainTab.LIBRARY -> LibraryScreen(
                                channels = channels,
                                allEpisodes = feedEpisodes,
                                savedCount = savedEpisodes.size,
                                onOpenSaved = { subScreen = SubScreen.Saved },
                                onOpenHistory = { subScreen = SubScreen.History },
                                onOpenChannel = { ch ->
                                    val type = runCatching { SourceType.valueOf(ch.sourceType) }.getOrDefault(SourceType.CHANNEL)
                                    openChannelDetail(ch.id, ch.url, type)
                                },
                                onChannelLongPress = { ch -> contextMenu = ActiveContextMenu.Channel(ch) },
                                onPlayEpisode = { ep ->
                                    playback.playEpisode(ep)
                                    playerOpen = true
                                },
                                onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                                onToggleSave = { ep -> scope.launch { repository.toggleSaved(ep) } },
                                onSearchYouTube = { q ->
                                    pendingSearchQuery = q.takeIf { it.isNotBlank() }
                                    selectedTab = MainTab.SEARCH
                                },
                            )

                            MainTab.SEARCH -> SearchScreen(
                                repository = repository,
                                initialQuery = pendingSearchQuery,
                                followedChannels = channels,
                                recentSearches = recentSearches,
                                savedIds = savedIds,
                                onConsumeInitialQuery = { pendingSearchQuery = null },
                                onOpenChannelPreview = { url, type ->
                                    openChannelDetail(null, url, type)
                                },
                                onFollowChannel = { url, type ->
                                    scope.launch {
                                        runCatching { repository.followSource(url, type) }
                                    }
                                },
                                onUnfollowChannel = { id ->
                                    scope.launch { repository.unfollowSource(id) }
                                },
                                onPlayEpisode = { ep ->
                                    playback.playEpisode(ep)
                                    playerOpen = true
                                },
                                onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                                onToggleSave = { ep -> scope.launch { repository.toggleSaved(ep) } },
                            )
                        }
                    }

                    SubScreen.Saved -> CollectionScreen(
                        title = "Saved",
                        emptyMessage = "Episodes you save will appear here.",
                        episodes = savedEpisodes,
                        onBack = { subScreen = SubScreen.None },
                        onPlayEpisode = { ep ->
                            playback.playEpisode(ep)
                            playerOpen = true
                        },
                        onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                        onToggleSave = { ep -> scope.launch { repository.toggleSaved(ep) } },
                    )

                    SubScreen.History -> CollectionScreen(
                        title = "History",
                        emptyMessage = "Your listening history is empty.",
                        episodes = historyEpisodes,
                        onBack = { subScreen = SubScreen.None },
                        onPlayEpisode = { ep ->
                            playback.playEpisode(ep)
                            playerOpen = true
                        },
                        onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                        onToggleSave = { ep -> scope.launch { repository.toggleSaved(ep) } },
                    )

                    is SubScreen.Channel -> {
                        val followedChannel = channels.firstOrNull {
                            (currentSub.channelId != null && it.id == currentSub.channelId) ||
                                it.url.equals(currentSub.channelUrl, ignoreCase = true)
                        }
                        val dbEpisodes by remember(followedChannel?.id) {
                            repository.observeChannelEpisodes(followedChannel?.id.orEmpty())
                        }.collectAsState(initial = emptyList())

                        val shownChannel = followedChannel ?: previewChannel
                        val shownEpisodes = if (followedChannel != null) dbEpisodes else previewEpisodes.map {
                            it.copy(saved = it.videoId in savedIds)
                        }

                        ChannelScreen(
                            channel = shownChannel,
                            episodes = shownEpisodes,
                            isFollowing = followedChannel != null,
                            isLoading = previewLoading,
                            errorMessage = previewError,
                            onBack = { subScreen = SubScreen.None },
                            onToggleFollow = {
                                scope.launch {
                                    if (followedChannel != null) {
                                        repository.unfollowSource(followedChannel.id)
                                    } else {
                                        runCatching {
                                            repository.followSource(currentSub.channelUrl, currentSub.sourceType)
                                        }
                                    }
                                }
                            },
                            onPlayLatest = {
                                shownEpisodes.firstOrNull()?.let { ep ->
                                    playback.playEpisode(ep)
                                    playerOpen = true
                                }
                            },
                            onPlayEpisode = { ep ->
                                playback.playEpisode(ep)
                                playerOpen = true
                            },
                            onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                            onToggleSave = { ep -> scope.launch { repository.toggleSaved(ep) } },
                        )
                    }
                }
            }

            // Show persistent MiniPlayer on all screens except Home root (where the big hero card lives)
            val showMiniPlayer = playbackState.episode != null &&
                !(selectedTab == MainTab.HOME && subScreen == SubScreen.None)

            if (showMiniPlayer) {
                MiniPlayer(
                    playbackState = playbackState,
                    onOpenPlayer = { playerOpen = true },
                    onTogglePlayPause = { playback.togglePlayPause() },
                    onForward30 = { playback.seekForward30s() },
                    onLongPress = {
                        playbackState.episode?.let { contextMenu = ActiveContextMenu.Episode(it) }
                    },
                )
            }

            BottomNavBar(
                selectedTab = selectedTab,
                onSelect = { tab ->
                    selectedTab = tab
                    subScreen = SubScreen.None
                },
                showTopBorder = !showMiniPlayer,
            )
        }

        if (playerOpen) {
            NowPlayingScreen(
                playbackState = playbackState,
                exoPlayer = exoPlayer,
                queueEpisodes = queueEpisodes,
                onClose = { playerOpen = false },
                onOpenChannel = { ep ->
                    if (ep.channelUrl.isNotBlank()) {
                        openChannelDetail(ep.channelId, ep.channelUrl, SourceType.CHANNEL)
                    }
                },
                onTogglePlayPause = { playback.togglePlayPause() },
                onSeekTo = { playback.seekTo(it) },
                onBack10 = { playback.seekBack10s() },
                onForward30 = { playback.seekForward30s() },
                onCycleSpeed = { playback.cycleSpeed() },
                onSetVideoMode = { playback.setVideoMode(it) },
                onToggleSave = { ep -> scope.launch { repository.toggleSaved(ep) } },
                onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                onQueueItemClick = { ep ->
                    scope.launch { repository.removeFromQueue(ep.videoId) }
                    playback.playEpisode(ep)
                },
                onQueueItemLongPress = { ep ->
                    contextMenu = ActiveContextMenu.Episode(ep, isQueueItem = true)
                },
                onMoveQueueItem = { videoId, delta ->
                    scope.launch { repository.moveQueueItem(videoId, delta) }
                },
                onClearQueue = { scope.launch { repository.clearQueue() } },
                onSetSleepMinutes = { playback.setSleepTimerMinutes(it) },
                onAddSleepMinutes = { playback.addSleepTimerMinutes(it) },
                onSetSleepEndOfChapter = { playback.setSleepTimerEndOfChapter() },
                onSetSleepEndOfEpisode = { playback.setSleepTimerEndOfEpisode() },
                onClearSleepTimer = { playback.clearSleepTimer() },
            )
        }

        when (val menu = contextMenu) {
            is ActiveContextMenu.Episode -> {
                val ep = menu.episode
                val isQueued = ep.videoId in queuedIds
                val onChannelScreen = subScreen is SubScreen.Channel
                ContextMenuSheet(
                    title = ep.title,
                    subtitle = ep.channelTitle,
                    imageUrl = ep.thumbnailUrl,
                    isCircularImage = false,
                    actions = buildEpisodeContextActions(
                        episode = ep,
                        isQueued = isQueued,
                        showGoToChannel = !onChannelScreen,
                        isQueueItem = menu.isQueueItem,
                        onPlayNext = { scope.launch { repository.playNext(ep) } },
                        onMoveToTop = if (menu.isQueueItem) {
                            { scope.launch { repository.moveQueueItemToTop(ep.videoId) } }
                        } else {
                            null
                        },
                        onToggleQueue = {
                            scope.launch {
                                if (isQueued) repository.removeFromQueue(ep.videoId)
                                else repository.addToQueue(ep)
                            }
                        },
                        onToggleSave = { scope.launch { repository.toggleSaved(ep) } },
                        onGoToChannel = {
                            openChannelDetail(ep.channelId, ep.channelUrl, SourceType.CHANNEL)
                        },
                        onTogglePlayed = { scope.launch { repository.setPlayed(ep, !ep.played) } },
                        onOpenYouTube = { openUrlExternally(context, ep.watchUrl) },
                    ),
                    onDismiss = { contextMenu = null },
                )
            }

            is ActiveContextMenu.Channel -> {
                val ch = menu.channel
                ContextMenuSheet(
                    title = ch.title,
                    subtitle = ch.handle,
                    imageUrl = ch.avatarUrl,
                    isCircularImage = true,
                    actions = buildChannelContextActions(
                        channel = ch,
                        onPlayLatest = {
                            val latest = feedEpisodes.firstOrNull { it.channelId == ch.id }
                            if (latest != null) {
                                playback.playEpisode(latest)
                                playerOpen = true
                            }
                        },
                        onAddUnplayedToQueue = {
                            scope.launch { repository.addUnplayedChannelEpisodesToQueue(ch.id) }
                        },
                        onTogglePin = {
                            scope.launch { repository.setChannelPinned(ch.id, !ch.pinned) }
                        },
                        onMarkAllPlayed = {
                            scope.launch { repository.markAllChannelEpisodesPlayed(ch.id) }
                        },
                        onOpenYouTube = { openUrlExternally(context, ch.url) },
                        onUnfollow = {
                            scope.launch { repository.unfollowSource(ch.id) }
                        },
                    ),
                    onDismiss = { contextMenu = null },
                )
            }

            null -> Unit
        }
    }
}
