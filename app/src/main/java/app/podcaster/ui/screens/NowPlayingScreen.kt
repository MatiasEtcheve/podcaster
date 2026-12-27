package app.podcaster.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Forward30
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcaster.data.db.EpisodeChapter
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.youtube.SkipSegment
import app.podcaster.data.youtube.SponsorCategory
import app.podcaster.playback.PlaybackUiState
import app.podcaster.playback.SleepTimerMode
import app.podcaster.ui.Formatters
import app.podcaster.ui.theme.PodcasterColors
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class PlayerSubPage {
    NONE,
    QUEUE,
    CHAPTERS,
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    playbackState: PlaybackUiState,
    queueEpisodes: List<EpisodeEntity>,
    downloadProgress: Map<String, Float>,
    onClose: () -> Unit,
    onOpenChannel: (EpisodeEntity) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onUndoSkip: () -> Unit,
    onBack10: () -> Unit,
    onForward30: () -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleSave: (EpisodeEntity) -> Unit,
    onEpisodeLongPress: (EpisodeEntity) -> Unit,
    onQueueItemClick: (EpisodeEntity) -> Unit,
    onQueueItemLongPress: (EpisodeEntity) -> Unit,
    onMoveQueueItem: (String, Int) -> Unit,
    onClearQueue: () -> Unit,
    onSetSleepMinutes: (Int) -> Unit,
    onAddSleepMinutes: (Int) -> Unit,
    onSetSleepEndOfChapter: () -> Unit,
    onSetSleepEndOfEpisode: () -> Unit,
    onClearSleepTimer: () -> Unit,
) {
    val episode = playbackState.episode
    var subPage by remember { mutableStateOf(PlayerSubPage.NONE) }
    var sleepSheetOpen by remember { mutableStateOf(false) }
    var draggingPos by remember { mutableStateOf<Float?>(null) }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    val playerDragOffsetY = remember { Animatable(0f) }

    BackHandler {
        when {
            subPage != PlayerSubPage.NONE -> subPage = PlayerSubPage.NONE
            else -> onClose()
        }
    }

    val sleepLabel = when (playbackState.sleepMode) {
        SleepTimerMode.TIMED -> Formatters.formatClock(playbackState.sleepRemainingSec.toLong())
        SleepTimerMode.END_OF_CHAPTER -> "Chapter"
        SleepTimerMode.END_OF_EPISODE -> "Episode"
        SleepTimerMode.OFF -> "Off"
    }
    val sleepColor = if (playbackState.sleepMode != SleepTimerMode.OFF) {
        PodcasterColors.Accent
    } else {
        PodcasterColors.TextPrimary
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, playerDragOffsetY.value.roundToInt()) }
            .background(PodcasterColors.Background)
            .pointerInput(subPage) {
                if (subPage != PlayerSubPage.NONE) return@pointerInput
                detectVerticalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (playerDragOffsetY.value > dismissThresholdPx) {
                                playerDragOffsetY.animateTo(
                                    targetValue = size.height.toFloat(),
                                    animationSpec = tween(180),
                                )
                                onClose()
                            } else {
                                playerDragOffsetY.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            playerDragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                        }
                    },
                    onVerticalDrag = { _, dragAmount ->
                        scope.launch {
                            val next = (playerDragOffsetY.value + dragAmount).coerceAtLeast(0f)
                            playerDragOffsetY.snapTo(next)
                        }
                    },
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top bar: drag handle + chevron-down (Audio-only player)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(PodcasterColors.Outline),
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Minimize player",
                        tint = PodcasterColors.TextPrimary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            if (episode == null) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Nothing playing", color = PodcasterColors.TextSecondary)
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    // 16:9 Artwork stage
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(PodcasterColors.Surface)
                            .combinedClickable(
                                onClick = {},
                                onLongClick = { onEpisodeLongPress(episode) },
                            ),
                    ) {
                        AsyncImage(
                            model = episode.thumbnailUrl,
                            contentDescription = episode.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )

                        playbackState.skipToast?.let { toast ->
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(10.dp)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(PodcasterColors.Background)
                                    .padding(start = 14.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(segmentColor(toast.segment.category)),
                                )
                                Text(
                                    text = "${toast.segment.category.displayName} skipped",
                                    color = PodcasterColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Box(
                                    modifier = Modifier
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(22.dp))
                                        .clickable(onClick = onUndoSkip)
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "Undo",
                                        color = PodcasterColors.Accent,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }

                        if (playbackState.isLoading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(PodcasterColors.Scrim),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(color = PodcasterColors.Accent)
                            }
                        }
                    }

                    // Title + Channel + Save toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = episode.title,
                                color = PodcasterColors.TextPrimary,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 30.sp,
                                letterSpacing = (-0.5).sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = episode.channelTitle,
                                color = PodcasterColors.TextSecondary,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { onOpenChannel(episode) },
                            )
                        }
                        IconButton(
                            onClick = { onToggleSave(episode) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            val dlProg = downloadProgress[episode.videoId]
                            if (dlProg != null) {
                                CircularProgressIndicator(
                                    progress = { dlProg },
                                    color = PodcasterColors.Accent,
                                    trackColor = PodcasterColors.TrackInactive,
                                    strokeWidth = 2.6.dp,
                                    modifier = Modifier.size(26.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = if (episode.saved) Icons.Outlined.CheckCircle else Icons.Outlined.AddCircleOutline,
                                    contentDescription = if (episode.saved) "Remove from saved" else "Save offline",
                                    tint = if (episode.saved) PodcasterColors.Accent else PodcasterColors.TextSecondary,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                        }
                    }

                    if (playbackState.errorMessage != null) {
                        Text(
                            text = playbackState.errorMessage,
                            color = PodcasterColors.Accent,
                            fontSize = 13.sp,
                            maxLines = 2,
                        )
                    }

                    // Custom 8dp Scrubber with SponsorBlock segment overlays + elapsed / remaining
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val durMs = playbackState.durationMs.coerceAtLeast(1L)
                        val sliderVal = draggingPos ?: playbackState.positionMs.toFloat().coerceIn(0f, durMs.toFloat())
                        PodcasterScrubber(
                            positionMs = sliderVal,
                            durationMs = durMs.toFloat(),
                            segments = playbackState.activeSkipSegments,
                            onDrag = { draggingPos = it },
                            onSeekCommit = { targetMs ->
                                draggingPos = null
                                onSeekTo(targetMs)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val shownPosMs = sliderVal.toLong()
                        val shownLeftMs = if (draggingPos != null) {
                            (durMs - shownPosMs).coerceAtLeast(0L)
                        } else {
                            playbackState.remainingMs
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = Formatters.formatClock(shownPosMs / 1000L),
                                color = PodcasterColors.TextSecondary,
                                fontSize = 13.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Text(
                                text = "-${Formatters.formatClock(shownLeftMs / 1000L)}",
                                color = PodcasterColors.TextSecondary,
                                fontSize = 13.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }

                    // 5-column Transport Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(60.dp)
                                .height(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onCycleSpeed),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = Formatters.formatSpeed(playbackState.speed),
                                color = PodcasterColors.TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        IconButton(onClick = onBack10, modifier = Modifier.size(56.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Replay10,
                                contentDescription = "Back 10 seconds",
                                tint = PodcasterColors.TextPrimary,
                                modifier = Modifier.size(36.dp),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(80.dp)
                                .clip(CircleShape)
                                .background(PodcasterColors.Accent)
                                .clickable(onClick = onTogglePlayPause),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = PodcasterColors.OnAccent,
                                modifier = Modifier.size(40.dp),
                            )
                        }

                        IconButton(onClick = onForward30, modifier = Modifier.size(56.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Forward30,
                                contentDescription = "Forward 30 seconds",
                                tint = PodcasterColors.TextPrimary,
                                modifier = Modifier.size(36.dp),
                            )
                        }

                        Column(
                            modifier = Modifier
                                .width(64.dp)
                                .height(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { sleepSheetOpen = true },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Timer,
                                contentDescription = "Sleep timer",
                                tint = sleepColor,
                                modifier = Modifier.size(24.dp),
                            )
                            Text(
                                text = sleepLabel,
                                color = sleepColor,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Bottom row: Chapters (left) & Up next (right)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { subPage = PlayerSubPage.CHAPTERS }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.FormatListBulleted,
                            contentDescription = "Chapters",
                            tint = if (playbackState.chapters.isNotEmpty()) PodcasterColors.TextPrimary else PodcasterColors.TextSecondary,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    IconButton(onClick = { subPage = PlayerSubPage.QUEUE }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.QueueMusic,
                            contentDescription = "Up next",
                            tint = PodcasterColors.TextPrimary,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
        }

        // Slide-up / swipe-down Up Next view
        AnimatedVisibility(
            visible = subPage == PlayerSubPage.QUEUE && episode != null,
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(260)),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(220)),
        ) {
            if (episode != null) {
                SwipeableOverlayContainer(onDismiss = { subPage = PlayerSubPage.NONE }) { dragModifier ->
                    UpNextOverlay(
                        headerDragModifier = dragModifier,
                        currentEpisode = episode,
                        playbackState = playbackState,
                        queueEpisodes = queueEpisodes,
                        onClose = { subPage = PlayerSubPage.NONE },
                        onClearQueue = onClearQueue,
                        onPlayQueued = {
                            onQueueItemClick(it)
                            subPage = PlayerSubPage.NONE
                        },
                        onQueueItemLongPress = onQueueItemLongPress,
                        onMoveQueueItem = onMoveQueueItem,
                        onBack10 = onBack10,
                        onTogglePlayPause = onTogglePlayPause,
                        onForward30 = onForward30,
                    )
                }
            }
        }

        // Slide-up / swipe-down Chapters view
        AnimatedVisibility(
            visible = subPage == PlayerSubPage.CHAPTERS && episode != null,
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(260)),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(220)),
        ) {
            if (episode != null) {
                SwipeableOverlayContainer(onDismiss = { subPage = PlayerSubPage.NONE }) { dragModifier ->
                    ChaptersOverlay(
                        headerDragModifier = dragModifier,
                        chapters = playbackState.chapters,
                        positionMs = playbackState.positionMs,
                        durationMs = playbackState.durationMs,
                        isPlaying = playbackState.isPlaying,
                        onClose = { subPage = PlayerSubPage.NONE },
                        onSeekToChapter = { sec ->
                            onSeekTo(sec * 1000L)
                            subPage = PlayerSubPage.NONE
                        },
                        onBack10 = onBack10,
                        onTogglePlayPause = onTogglePlayPause,
                        onForward30 = onForward30,
                    )
                }
            }
        }
    }

    // Sleep timer bottom sheet
    if (sleepSheetOpen) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { sleepSheetOpen = false },
            sheetState = sheetState,
            containerColor = PodcasterColors.Surface,
            scrimColor = PodcasterColors.Scrim,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            dragHandle = null,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Sleep timer", color = PodcasterColors.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text(sleepLabel, color = PodcasterColors.Accent, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                }

                val minuteRows = listOf(listOf(5, 10, 15), listOf(30, 45, 60))
                minuteRows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { m ->
                            SleepOptionButton(
                                label = "$m min",
                                selected = false,
                                onClick = {
                                    onSetSleepMinutes(m)
                                    sleepSheetOpen = false
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SleepOptionButton(
                        label = "End of chapter",
                        selected = playbackState.sleepMode == SleepTimerMode.END_OF_CHAPTER,
                        onClick = {
                            onSetSleepEndOfChapter()
                            sleepSheetOpen = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SleepOptionButton(
                        label = "End of episode",
                        selected = playbackState.sleepMode == SleepTimerMode.END_OF_EPISODE,
                        onClick = {
                            onSetSleepEndOfEpisode()
                            sleepSheetOpen = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SleepOptionButton(
                        label = "+5 min",
                        selected = false,
                        onClick = {
                            onAddSleepMinutes(5)
                            sleepSheetOpen = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SleepOptionButton(
                        label = "Off",
                        selected = playbackState.sleepMode == SleepTimerMode.OFF,
                        onClick = {
                            onClearSleepTimer()
                            sleepSheetOpen = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeableOverlayContainer(
    onDismiss: () -> Unit,
    content: @Composable (dragModifier: Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 100.dp.toPx() }
    val offsetY = remember { Animatable(0f) }

    fun finishDrag() {
        scope.launch {
            if (offsetY.value > dismissThresholdPx) {
                offsetY.animateTo(1600f, tween(170))
                onDismiss()
            } else {
                offsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
            }
        }
    }

    val headerDragModifier = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragEnd = { finishDrag() },
            onDragCancel = {
                scope.launch { offsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
            },
            onVerticalDrag = { _, dragAmount ->
                scope.launch {
                    offsetY.snapTo((offsetY.value + dragAmount).coerceAtLeast(0f))
                }
            },
        )
    }

    val nestedConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0f && offsetY.value > 0f) {
                    val consumed = available.y.coerceAtLeast(-offsetY.value)
                    scope.launch { offsetY.snapTo((offsetY.value + consumed).coerceAtLeast(0f)) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y > 0f && source == NestedScrollSource.UserInput) {
                    scope.launch { offsetY.snapTo((offsetY.value + available.y).coerceAtLeast(0f)) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (offsetY.value > 0f) {
                    finishDrag()
                }
                return Velocity.Zero
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, offsetY.value.roundToInt()) }
            .nestedScroll(nestedConnection),
    ) {
        content(headerDragModifier)
    }
}

@Composable
private fun SleepOptionButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) PodcasterColors.Accent else PodcasterColors.SheetButton)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) PodcasterColors.OnAccent else PodcasterColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UpNextOverlay(
    headerDragModifier: Modifier,
    currentEpisode: EpisodeEntity,
    playbackState: PlaybackUiState,
    queueEpisodes: List<EpisodeEntity>,
    onClose: () -> Unit,
    onClearQueue: () -> Unit,
    onPlayQueued: (EpisodeEntity) -> Unit,
    onQueueItemLongPress: (EpisodeEntity) -> Unit,
    onMoveQueueItem: (String, Int) -> Unit,
    onBack10: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward30: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        OverlayHeader(title = "Up next", onClose = onClose, modifier = headerDragModifier)

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "now_item") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AsyncImage(
                        model = currentEpisode.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(96.dp)
                            .height(54.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(PodcasterColors.Surface),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentEpisode.title,
                            color = PodcasterColors.Accent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val leftSec = (playbackState.remainingMs / 1000L).coerceAtLeast(0L)
                        Text(
                            text = "${currentEpisode.channelTitle} · ${Formatters.formatRemainingMinutes(leftSec)}",
                            color = PodcasterColors.TextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            item(key = "queue_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Next in queue",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (queueEpisodes.isNotEmpty()) {
                        Text(
                            text = "Clear",
                            color = PodcasterColors.TextSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onClearQueue)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            if (queueEpisodes.isEmpty()) {
                item(key = "empty_queue") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Queue is empty",
                            color = PodcasterColors.TextSecondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                itemsIndexed(queueEpisodes, key = { _, ep -> ep.videoId }) { _, ep ->
                    val density = LocalDensity.current
                    val stepPx = with(density) { 44.dp.toPx() }
                    var accumDrag by remember(ep.videoId) { mutableStateOf(0f) }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp)
                            .combinedClickable(
                                onClick = { onPlayQueued(ep) },
                                onLongClick = { onQueueItemLongPress(ep) },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AsyncImage(
                            model = ep.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(96.dp)
                                .height(54.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(PodcasterColors.Surface),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ep.title,
                                color = PodcasterColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${ep.channelTitle} · ${Formatters.formatDurationShort(ep.durationSeconds)}",
                                color = PodcasterColors.TextSecondary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .pointerInput(ep.videoId) {
                                    detectVerticalDragGestures(
                                        onDragStart = { accumDrag = 0f },
                                        onDragEnd = { accumDrag = 0f },
                                        onDragCancel = { accumDrag = 0f },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            accumDrag += dragAmount
                                            if (accumDrag > stepPx) {
                                                onMoveQueueItem(ep.videoId, +1)
                                                accumDrag -= stepPx
                                            } else if (accumDrag < -stepPx) {
                                                onMoveQueueItem(ep.videoId, -1)
                                                accumDrag += stepPx
                                            }
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DragHandle,
                                contentDescription = "Reorder ${ep.title}",
                                tint = PodcasterColors.TextSecondary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }

        OverlayTransportBar(
            isPlaying = playbackState.isPlaying,
            onBack10 = onBack10,
            onTogglePlayPause = onTogglePlayPause,
            onForward30 = onForward30,
        )
    }
}

@Composable
private fun ChaptersOverlay(
    headerDragModifier: Modifier,
    chapters: List<EpisodeChapter>,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onClose: () -> Unit,
    onSeekToChapter: (Int) -> Unit,
    onBack10: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward30: () -> Unit,
) {
    val activeIdx = chapters.indexOfLast { it.startTimeSeconds * 1000L <= positionMs }
    val totalSec = (durationMs / 1000L).toInt().coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        OverlayHeader(title = "Chapters", onClose = onClose, modifier = headerDragModifier)

        if (chapters.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No chapters in this episode",
                    color = PodcasterColors.TextSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                itemsIndexed(chapters) { index, ch ->
                    val nextStart = chapters.getOrNull(index + 1)?.startTimeSeconds ?: totalSec
                    val lenMin = ((nextStart - ch.startTimeSeconds).coerceAtLeast(60) / 60)
                    val isCurrent = index == activeIdx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSeekToChapter(ch.startTimeSeconds) }
                            .padding(vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = Formatters.formatClock(ch.startTimeSeconds.toLong()),
                            color = PodcasterColors.TextSecondary,
                            fontSize = 14.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(62.dp),
                        )
                        Text(
                            text = ch.title,
                            color = if (isCurrent) PodcasterColors.Accent else PodcasterColors.TextPrimary,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (lenMin > 0) {
                            Text(
                                text = "$lenMin min",
                                color = PodcasterColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = PodcasterColors.Divider)
                }
            }
        }

        OverlayTransportBar(
            isPlaying = isPlaying,
            onBack10 = onBack10,
            onTogglePlayPause = onTogglePlayPause,
            onForward30 = onForward30,
        )
    }
}

@Composable
private fun OverlayHeader(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClose)
            .padding(top = 8.dp, start = 16.dp, end = 16.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(PodcasterColors.Outline),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "Close $title",
                    tint = PodcasterColors.TextPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = title,
                    color = PodcasterColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(modifier = Modifier.width(44.dp))
        }
    }
}

@Composable
private fun OverlayTransportBar(
    isPlaying: Boolean,
    onBack10: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward30: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 1.dp, color = PodcasterColors.Divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally),
        ) {
            IconButton(onClick = onBack10, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Replay10,
                    contentDescription = "Back 10 seconds",
                    tint = PodcasterColors.TextPrimary,
                    modifier = Modifier.size(32.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(PodcasterColors.Accent)
                    .clickable(onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = PodcasterColors.OnAccent,
                    modifier = Modifier.size(30.dp),
                )
            }
            IconButton(onClick = onForward30, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Forward30,
                    contentDescription = "Forward 30 seconds",
                    tint = PodcasterColors.TextPrimary,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
    }
}

private fun segmentColor(category: SponsorCategory): Color = when (category) {
    SponsorCategory.INTRO -> PodcasterColors.SegmentIntro
    SponsorCategory.SPONSOR -> PodcasterColors.SegmentSponsor
    SponsorCategory.SELF_PROMO -> PodcasterColors.SegmentSelfPromo
    SponsorCategory.OUTRO -> PodcasterColors.SegmentOutro
}

@Composable
private fun PodcasterScrubber(
    positionMs: Float,
    durationMs: Float,
    segments: List<SkipSegment>,
    onDrag: (Float) -> Unit,
    onSeekCommit: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDur = durationMs.coerceAtLeast(1f)
    val fraction = (positionMs / safeDur).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .height(34.dp)
            .pointerInput(safeDur) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekCommit((frac * safeDur).toLong())
                }
            }
            .pointerInput(safeDur) {
                var currentFrac = fraction
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        currentFrac = (startOffset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onDrag(currentFrac * safeDur)
                    },
                    onDragEnd = {
                        onSeekCommit((currentFrac * safeDur).toLong())
                    },
                    onDragCancel = {
                        onSeekCommit((currentFrac * safeDur).toLong())
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        currentFrac = (currentFrac + dragAmount / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onDrag(currentFrac * safeDur)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
        ) {
            val trackHeight = 8.dp.toPx()
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)
            val trackTop = (size.height - trackHeight) / 2f
            val thumbRadius = 9.dp.toPx()
            val ringRadius = 12.dp.toPx()

            // Base inactive track (#3A4C51)
            drawRoundRect(
                color = PodcasterColors.TrackInactive,
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackHeight),
                cornerRadius = corner,
            )

            // Active played track (#FFB067)
            val playedWidth = (size.width * fraction).coerceIn(0f, size.width)
            if (playedWidth > 0f) {
                drawRoundRect(
                    color = PodcasterColors.Accent,
                    topLeft = Offset(0f, trackTop),
                    size = Size(playedWidth, trackHeight),
                    cornerRadius = corner,
                )
            }

            // SponsorBlock colored segment overlays
            for (seg in segments) {
                val leftFrac = (seg.startMs.toFloat() / safeDur).coerceIn(0f, 1f)
                val rightFrac = (seg.endMs.toFloat() / safeDur).coerceIn(leftFrac, 1f)
                val leftX = size.width * leftFrac
                val widthX = (size.width * (rightFrac - leftFrac)).coerceAtLeast(2.dp.toPx())
                drawRect(
                    color = segmentColor(seg.category),
                    topLeft = Offset(leftX, trackTop),
                    size = Size(widthX.coerceAtMost(size.width - leftX), trackHeight),
                )
            }

            // Thumb with #10191C outer ring + #EEF3F1 inner circle (matching Podcast app.html)
            val thumbX = (size.width * fraction).coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
            val centerY = size.height / 2f
            drawCircle(
                color = PodcasterColors.Background,
                radius = ringRadius,
                center = Offset(thumbX, centerY),
            )
            drawCircle(
                color = PodcasterColors.TextPrimary,
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
        }
    }
}
