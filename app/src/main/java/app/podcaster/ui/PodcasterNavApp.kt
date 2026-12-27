package app.podcaster.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcaster.AppContainer
import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.db.SourceType
import app.podcaster.data.download.StorageStats
import app.podcaster.data.sync.FeedRefreshWorker
import app.podcaster.data.youtube.EpisodePageCursor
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
import app.podcaster.ui.screens.ProfileScreen
import app.podcaster.ui.screens.SearchScreen
import app.podcaster.ui.theme.PodcasterColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface NavRoute {
    data class Tab(val tab: MainTab) : NavRoute
    data object History : NavRoute
    data class Channel(
        val channelId: String?,
        val channelUrl: String,
        val sourceType: SourceType,
        val parentTab: MainTab,
    ) : NavRoute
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
    val downloadManager = container.downloadManager
    val settingsRepo = container.settings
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
    val downloadProgress by downloadManager.progress.collectAsState()
    val settings by settingsRepo.settings.collectAsState()
    val playbackState by playback.state.collectAsState()
    val incomingSharedUrl by sharedUrlFlow.collectAsState()

    var bannerMessage by remember { mutableStateOf<String?>(null) }
    var storageStats by remember { mutableStateOf(StorageStats(0, 0L, 0L)) }

    LaunchedEffect(Unit) {
        downloadManager.messages.collect { msg ->
            bannerMessage = msg
        }
    }

    LaunchedEffect(bannerMessage) {
        if (bannerMessage != null) {
            delay(3000L)
            bannerMessage = null
        }
    }

    fun refreshStorageStats() {
        scope.launch {
            storageStats = withContext(Dispatchers.IO) { downloadManager.computeStorageStats() }
        }
    }

    val backStack = remember { mutableStateListOf<NavRoute>(NavRoute.Tab(MainTab.HOME)) }
    val currentRoute = backStack.lastOrNull() ?: NavRoute.Tab(MainTab.HOME)
    val highlightedTab = when (currentRoute) {
        is NavRoute.Tab -> currentRoute.tab
        is NavRoute.Channel -> currentRoute.parentTab
        NavRoute.History -> backStack.asReversed().firstNotNullOfOrNull {
            (it as? NavRoute.Tab)?.tab
        } ?: MainTab.HOME
    }

    var playerOpen by remember { mutableStateOf(false) }
    var pendingSearchQuery by remember { mutableStateOf<String?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var contextMenu by remember { mutableStateOf<ActiveContextMenu?>(null) }

    // Preview & pagination state for ChannelScreen
    var previewChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var previewEpisodes by remember { mutableStateOf<List<EpisodeEntity>>(emptyList()) }
    var previewNextCursor by remember { mutableStateOf<EpisodePageCursor?>(null) }
    var followedHasMore by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }

    val queuedIds = remember(queueEpisodes) { queueEpisodes.map { it.videoId }.toSet() }
    val savedIds = remember(savedEpisodes) { savedEpisodes.map { it.videoId }.toSet() }

    fun navigateTo(route: NavRoute) {
        if (backStack.lastOrNull() != route) {
            backStack.add(route)
        }
    }

    fun selectTab(tab: MainTab) {
        if (currentRoute is NavRoute.Tab && currentRoute.tab == tab) return
        if (tab == MainTab.HOME) {
            backStack.clear()
            backStack.add(NavRoute.Tab(MainTab.HOME))
        } else {
            // Keep Home as root so Back always returns rather than quitting
            if (backStack.isEmpty()) backStack.add(NavRoute.Tab(MainTab.HOME))
            navigateTo(NavRoute.Tab(tab))
        }
    }

    fun navigateBack() {
        when {
            contextMenu != null -> contextMenu = null
            playerOpen -> playerOpen = false
            backStack.size > 1 -> backStack.removeAt(backStack.lastIndex)
            currentRoute != NavRoute.Tab(MainTab.HOME) -> {
                backStack.clear()
                backStack.add(NavRoute.Tab(MainTab.HOME))
            }
        }
    }

    // Intercept system Back whenever there is a menu, player, sub-screen, or non-Home tab to return from
    val canGoBack = contextMenu != null || playerOpen || backStack.size > 1 || currentRoute != NavRoute.Tab(MainTab.HOME)
    BackHandler(enabled = canGoBack) {
        navigateBack()
    }

    LaunchedEffect(incomingSharedUrl) {
        if (!incomingSharedUrl.isNullOrBlank()) {
            pendingSearchQuery = incomingSharedUrl
            playerOpen = false
            selectTab(MainTab.SEARCH)
            onConsumeSharedUrl()
        }
    }

    fun openChannelDetail(channelId: String?, channelUrl: String, sourceType: SourceType = SourceType.CHANNEL) {
        val followed = channels.firstOrNull {
            (channelId != null && it.id == channelId) || it.url.equals(channelUrl, ignoreCase = true)
        }
        val route = NavRoute.Channel(
            channelId = followed?.id ?: channelId,
            channelUrl = followed?.url ?: channelUrl,
            sourceType = followed?.let {
                runCatching { SourceType.valueOf(it.sourceType) }.getOrDefault(sourceType)
            } ?: sourceType,
            parentTab = highlightedTab,
        )
        navigateTo(route)
        playerOpen = false

        if (followed != null) {
            previewNextCursor = null
            followedHasMore = repository.hasMoreEpisodes(followed.id)
            scope.launch {
                repository.markChannelSeen(followed.id)
                previewLoading = true
                previewError = null
                runCatching { repository.refreshChannel(followed) }
                    .onSuccess { hasMore -> followedHasMore = hasMore }
                    .onFailure { previewError = it.message }
                previewLoading = false
            }
        } else {
            previewChannel = null
            previewEpisodes = emptyList()
            previewNextCursor = null
            followedHasMore = false
            scope.launch {
                previewLoading = true
                previewError = null
                runCatching { repository.fetchPreviewChannel(channelUrl, sourceType) }
                    .onSuccess { res ->
                        previewChannel = res.channel
                        previewEpisodes = res.episodes
                        previewNextCursor = res.nextCursor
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
                when (val route = currentRoute) {
                    is NavRoute.Tab -> {
                        when (route.tab) {
                            MainTab.HOME -> HomeScreen(
                                playbackState = playbackState,
                                continueEpisode = continueEpisode,
                                feedEpisodes = feedEpisodes,
                                downloadProgress = downloadProgress,
                                isRefreshing = isRefreshing,
                                onRefresh = ::refreshFeed,
                                onOpenHistory = { navigateTo(NavRoute.History) },
                                onOpenSearch = { selectTab(MainTab.SEARCH) },
                                onOpenPlayer = { playerOpen = true },
                                onPlayEpisode = { ep ->
                                    playback.playEpisode(ep)
                                    playerOpen = true
                                },
                                onTogglePlayPause = { playback.togglePlayPause() },
                                onToggleSave = { ep -> downloadManager.toggleSaveAndDownload(ep) },
                                onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                            )

                            MainTab.LIBRARY -> LibraryScreen(
                                channels = channels,
                                allEpisodes = feedEpisodes,
                                downloadProgress = downloadProgress,
                                onOpenHistory = { navigateTo(NavRoute.History) },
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
                                onToggleSave = { ep -> downloadManager.toggleSaveAndDownload(ep) },
                                onSearchYouTube = { q ->
                                    pendingSearchQuery = q.takeIf { it.isNotBlank() }
                                    selectTab(MainTab.SEARCH)
                                },
                            )

                            MainTab.SEARCH -> SearchScreen(
                                repository = repository,
                                initialQuery = pendingSearchQuery,
                                followedChannels = channels,
                                recentSearches = recentSearches,
                                savedIds = savedIds,
                                downloadProgress = downloadProgress,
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
                                onToggleSave = { ep -> downloadManager.toggleSaveAndDownload(ep) },
                            )

                            MainTab.PROFILE -> ProfileScreen(
                                settings = settings,
                                channelCount = channels.size,
                                playedCount = historyEpisodes.count { it.played },
                                savedCount = savedEpisodes.size,
                                storageStats = storageStats,
                                onRefreshStorage = ::refreshStorageStats,
                                onSetWifiOnlyDownloads = { settingsRepo.setWifiOnlyDownloads(it) },
                                onSetSponsorBlockEnabled = { settingsRepo.setSponsorBlockEnabled(it) },
                                onSetSponsorCategory = { cat, on -> settingsRepo.setCategoryEnabled(cat, on) },
                                onSetDefaultSpeed = { sp ->
                                    settingsRepo.setDefaultPlaybackSpeed(sp)
                                    playback.setPlaybackSpeed(sp)
                                },
                                onSetSkipBackSeconds = { settingsRepo.setSkipBackSeconds(it) },
                                onSetSkipForwardSeconds = { settingsRepo.setSkipForwardSeconds(it) },
                                onSetBackgroundRefresh = { enabled ->
                                    settingsRepo.setBackgroundRefreshEnabled(enabled)
                                    if (enabled) FeedRefreshWorker.schedule(context)
                                    else FeedRefreshWorker.cancel(context)
                                },
                                onClearStreamCache = {
                                    scope.launch(Dispatchers.IO) {
                                        container.clearMediaCache()
                                        refreshStorageStats()
                                    }
                                    bannerMessage = "Stream cache cleared"
                                },
                                onDeleteAllDownloads = {
                                    downloadManager.deleteAllDownloads {
                                        refreshStorageStats()
                                    }
                                    bannerMessage = "All offline downloads deleted"
                                },
                            )
                        }
                    }

                    NavRoute.History -> CollectionScreen(
                        title = "History",
                        emptyMessage = "Your listening history is empty.",
                        episodes = historyEpisodes,
                        downloadProgress = downloadProgress,
                        onBack = ::navigateBack,
                        onPlayEpisode = { ep ->
                            playback.playEpisode(ep)
                            playerOpen = true
                        },
                        onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                        onToggleSave = { ep -> downloadManager.toggleSaveAndDownload(ep) },
                    )

                    is NavRoute.Channel -> {
                        val followedChannel = channels.firstOrNull {
                            (route.channelId != null && it.id == route.channelId) ||
                                it.url.equals(route.channelUrl, ignoreCase = true)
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
                            downloadProgress = downloadProgress,
                            isFollowing = followedChannel != null,
                            isLoading = previewLoading,
                            hasMore = if (followedChannel != null) followedHasMore else previewNextCursor != null,
                            isLoadingMore = isLoadingMore,
                            errorMessage = previewError,
                            onBack = ::navigateBack,
                            onToggleFollow = {
                                scope.launch {
                                    if (followedChannel != null) {
                                        repository.unfollowSource(followedChannel.id)
                                    } else {
                                        runCatching {
                                            val saved = repository.followSource(route.channelUrl, route.sourceType)
                                            followedHasMore = repository.hasMoreEpisodes(saved.id)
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
                            onLoadMore = {
                                if (isLoadingMore) return@ChannelScreen
                                scope.launch {
                                    isLoadingMore = true
                                    if (followedChannel != null) {
                                        runCatching { repository.loadMoreEpisodesForFollowed(followedChannel.id) }
                                            .onSuccess { followedHasMore = it }
                                    } else {
                                        val cur = previewNextCursor
                                        if (cur != null) {
                                            runCatching { repository.fetchMorePreviewEpisodes(cur) }
                                                .onSuccess { (more, next) ->
                                                    val seen = previewEpisodes.map { it.videoId }.toSet()
                                                    previewEpisodes = previewEpisodes + more.filter { it.videoId !in seen }
                                                    previewNextCursor = next
                                                }
                                        }
                                    }
                                    isLoadingMore = false
                                }
                            },
                            onPlayEpisode = { ep ->
                                playback.playEpisode(ep)
                                playerOpen = true
                            },
                            onEpisodeLongPress = { ep -> contextMenu = ActiveContextMenu.Episode(ep) },
                            onToggleSave = { ep -> downloadManager.toggleSaveAndDownload(ep) },
                        )
                    }
                }
            }

            // Always show persistent MiniPlayer when an episode is loaded (including on Home)
            val showMiniPlayer = playbackState.episode != null
            if (showMiniPlayer) {
                MiniPlayer(
                    playbackState = playbackState,
                    onOpenPlayer = { playerOpen = true },
                    onTogglePlayPause = { playback.togglePlayPause() },
                    onForward30 = { playback.seekForward() },
                    onLongPress = {
                        playbackState.episode?.let { contextMenu = ActiveContextMenu.Episode(it) }
                    },
                )
            }

            BottomNavBar(
                selectedTab = highlightedTab,
                onSelect = ::selectTab,
                showTopBorder = !showMiniPlayer,
            )
        }

        AnimatedVisibility(
            visible = playerOpen,
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(260)),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(220)),
        ) {
            NowPlayingScreen(
                playbackState = playbackState,
                queueEpisodes = queueEpisodes,
                downloadProgress = downloadProgress,
                onClose = { playerOpen = false },
                onOpenChannel = { ep ->
                    if (ep.channelUrl.isNotBlank()) {
                        openChannelDetail(ep.channelId, ep.channelUrl, SourceType.CHANNEL)
                    }
                },
                onTogglePlayPause = { playback.togglePlayPause() },
                onSeekTo = { playback.seekTo(it) },
                onUndoSkip = { playback.undoSkip() },
                onBack10 = { playback.seekBack() },
                onForward30 = { playback.seekForward() },
                onCycleSpeed = { playback.cycleSpeed() },
                onToggleSave = { ep -> downloadManager.toggleSaveAndDownload(ep) },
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
                val onChannelScreen = currentRoute is NavRoute.Channel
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
                        onToggleSave = { downloadManager.toggleSaveAndDownload(ep) },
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

        bannerMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 148.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(PodcasterColors.Surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    text = msg,
                    color = PodcasterColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
