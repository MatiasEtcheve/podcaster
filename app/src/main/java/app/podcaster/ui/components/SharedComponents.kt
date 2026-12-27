package app.podcaster.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Forward30
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlaylistRemove
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.playback.PlaybackUiState
import app.podcaster.ui.Formatters
import app.podcaster.ui.theme.PodcasterColors
import coil.compose.AsyncImage

enum class MainTab(val label: String) {
    HOME("Home"),
    LIBRARY("Library"),
    SEARCH("Search"),
    PROFILE("Profile"),
}

@Composable
fun BottomNavBar(
    selectedTab: MainTab,
    onSelect: (MainTab) -> Unit,
    showTopBorder: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PodcasterColors.Background)
            .navigationBarsPadding(),
    ) {
        if (showTopBorder) {
            HorizontalDivider(thickness = 1.dp, color = PodcasterColors.Divider)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainTab.entries.forEach { tab ->
                val active = tab == selectedTab
                val tint = if (active) PodcasterColors.Accent else PodcasterColors.TextSecondary
                val icon = when (tab) {
                    MainTab.HOME -> if (active) Icons.Rounded.Home else Icons.Outlined.Home
                    MainTab.LIBRARY -> if (active) Icons.Rounded.LibraryMusic else Icons.Outlined.LibraryMusic
                    MainTab.SEARCH -> if (active) Icons.Rounded.Search else Icons.Outlined.Search
                    MainTab.PROFILE -> if (active) Icons.Rounded.Person else Icons.Outlined.Person
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(tab) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = tab.label,
                        color = tint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MiniPlayer(
    playbackState: PlaybackUiState,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward30: () -> Unit,
    onLongPress: () -> Unit,
) {
    val episode = playbackState.episode ?: return
    val remainingSec = (playbackState.remainingMs / 1000L).coerceAtLeast(0L)
    val subtitle = when {
        playbackState.isLoading -> "Loading..."
        remainingSec > 0L -> Formatters.formatRemainingMinutes(remainingSec)
        else -> episode.channelTitle
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .background(PodcasterColors.MiniPlayer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .combinedClickable(
                    onClick = onOpenPlayer,
                    onLongClick = onLongPress,
                )
                .padding(start = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AsyncImage(
                model = episode.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(74.dp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(PodcasterColors.Surface),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = episode.title,
                    color = PodcasterColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = PodcasterColors.MiniPlayerSubtext,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onForward30, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Forward30,
                    contentDescription = "Forward 30 seconds",
                    tint = PodcasterColors.TextPrimary,
                    modifier = Modifier.size(26.dp),
                )
            }
            IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                    tint = PodcasterColors.TextPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        // 2dp progress bar along bottom edge
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.dp)
                .background(PodcasterColors.MiniTrackInactive),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(playbackState.progressFraction)
                    .height(2.dp)
                    .background(PodcasterColors.Accent),
            )
        }
    }
}

@Composable
fun FilterChipRow(
    labels: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEach { label ->
            val on = label == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(if (on) PodcasterColors.TextPrimary else PodcasterColors.SurfaceVariant)
                    .clickable { onSelect(label) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = label,
                    color = if (on) PodcasterColors.Background else PodcasterColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EpisodeRow(
    episode: EpisodeEntity,
    showChannelName: Boolean = true,
    isNew: Boolean = false,
    downloadProgress: Float? = null,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onToggleSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dimAlpha = if (episode.played) 0.5f else 1f
    val metaText = if (episode.isInProgress) {
        Formatters.formatRemainingMinutes(episode.remainingSeconds)
    } else {
        Formatters.formatEpisodeMeta(episode.publishedAtMs, episode.durationSeconds, episode.played)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress,
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = episode.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(112.dp)
                .height(63.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(PodcasterColors.Surface)
                .alpha(dimAlpha),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(dimAlpha),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = episode.title,
                color = if (episode.played) PodcasterColors.TextSecondary else PodcasterColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (showChannelName && episode.channelTitle.isNotBlank()) {
                Text(
                    text = episode.channelTitle,
                    color = PodcasterColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (isNew && !episode.played) {
                    Text(
                        text = "New",
                        color = PodcasterColors.Accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (episode.isInProgress) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(PodcasterColors.TrackInactive),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(episode.progressFraction)
                                .height(4.dp)
                                .background(PodcasterColors.Accent),
                        )
                    }
                }
                if (metaText.isNotBlank()) {
                    Text(
                        text = metaText,
                        color = PodcasterColors.TextSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        IconButton(
            onClick = onToggleSave,
            modifier = Modifier.size(44.dp),
        ) {
            if (downloadProgress != null) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { downloadProgress },
                        color = PodcasterColors.Accent,
                        trackColor = PodcasterColors.TrackInactive,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                Icon(
                    imageVector = if (episode.saved) Icons.Outlined.CheckCircle else Icons.Outlined.AddCircleOutline,
                    contentDescription = if (episode.saved) "Remove from saved" else "Save offline",
                    tint = if (episode.saved) PodcasterColors.Accent else PodcasterColors.TextSecondary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

data class ContextSheetAction(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextMenuSheet(
    title: String,
    subtitle: String,
    imageUrl: String,
    isCircularImage: Boolean,
    actions: List<ContextSheetAction>,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = if (isCircularImage) {
                        Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(PodcasterColors.SurfaceVariant)
                    } else {
                        Modifier
                            .width(80.dp)
                            .height(45.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(PodcasterColors.SurfaceVariant)
                    },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = PodcasterColors.TextPrimary,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = subtitle,
                            color = PodcasterColors.TextSecondary,
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = PodcasterColors.SheetDivider)
            Spacer(modifier = Modifier.height(8.dp))
            actions.forEach { action ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            action.onClick()
                            onDismiss()
                        }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = null,
                        tint = PodcasterColors.TextSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = action.label,
                        color = PodcasterColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

fun buildEpisodeContextActions(
    episode: EpisodeEntity,
    isQueued: Boolean,
    showGoToChannel: Boolean,
    isQueueItem: Boolean = false,
    onPlayNext: () -> Unit,
    onMoveToTop: (() -> Unit)? = null,
    onToggleQueue: () -> Unit,
    onToggleSave: () -> Unit,
    onGoToChannel: () -> Unit,
    onTogglePlayed: () -> Unit,
    onOpenYouTube: () -> Unit,
): List<ContextSheetAction> = buildList {
    if (isQueueItem && onMoveToTop != null) {
        add(ContextSheetAction(Icons.Outlined.VerticalAlignTop, "Move to top", onMoveToTop))
        add(ContextSheetAction(Icons.Outlined.PlaylistRemove, "Remove from queue", onToggleQueue))
    } else {
        add(ContextSheetAction(Icons.AutoMirrored.Outlined.PlaylistPlay, "Play next", onPlayNext))
        add(
            ContextSheetAction(
                if (isQueued) Icons.Outlined.PlaylistRemove else Icons.AutoMirrored.Outlined.PlaylistAdd,
                if (isQueued) "Remove from queue" else "Add to queue",
                onToggleQueue,
            )
        )
    }
    add(
        ContextSheetAction(
            if (episode.saved) Icons.Outlined.CheckCircle else Icons.Outlined.AddCircleOutline,
            if (episode.saved) "Remove from saved" else "Save offline",
            onToggleSave,
        )
    )
    if (showGoToChannel && episode.channelUrl.isNotBlank()) {
        add(ContextSheetAction(Icons.Outlined.Person, "Go to channel", onGoToChannel))
    }
    if (!isQueueItem) {
        add(
            ContextSheetAction(
                Icons.Outlined.Done,
                if (episode.played) "Mark as unplayed" else "Mark as played",
                onTogglePlayed,
            )
        )
    }
    add(ContextSheetAction(Icons.AutoMirrored.Outlined.OpenInNew, "Open on YouTube", onOpenYouTube))
}

fun buildChannelContextActions(
    channel: ChannelEntity,
    onPlayLatest: () -> Unit,
    onAddUnplayedToQueue: () -> Unit,
    onTogglePin: () -> Unit,
    onMarkAllPlayed: () -> Unit,
    onOpenYouTube: () -> Unit,
    onUnfollow: () -> Unit,
): List<ContextSheetAction> = listOf(
    ContextSheetAction(Icons.Outlined.PlayArrow, "Play latest", onPlayLatest),
    ContextSheetAction(Icons.AutoMirrored.Outlined.PlaylistAdd, "Add unplayed to queue", onAddUnplayedToQueue),
    ContextSheetAction(
        Icons.Outlined.PushPin,
        if (channel.pinned) "Unpin" else "Pin to top",
        onTogglePin,
    ),
    ContextSheetAction(Icons.Outlined.Done, "Mark all as played", onMarkAllPlayed),
    ContextSheetAction(Icons.AutoMirrored.Outlined.OpenInNew, "Open on YouTube", onOpenYouTube),
    ContextSheetAction(Icons.Outlined.Close, "Unfollow", onUnfollow),
)

@Composable
fun FollowPillButton(
    following: Boolean,
    isLoading: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (following) Color.Transparent else PodcasterColors.Accent
    val fg = if (following) PodcasterColors.TextPrimary else PodcasterColors.OnAccent
    val borderColor = if (following) PodcasterColors.Outline else PodcasterColors.Accent
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(bg)
            .border(1.5.dp, borderColor, RoundedCornerShape(22.dp))
            .clickable(enabled = !isLoading, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = when {
                isLoading -> "..."
                following -> "Following"
                else -> "Follow"
            },
            color = fg,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

fun openUrlExternally(context: Context, url: String) {
    if (url.isBlank()) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}
