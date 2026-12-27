package app.podcaster.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.playback.PlaybackUiState
import app.podcaster.ui.Formatters
import app.podcaster.ui.components.EpisodeRow
import app.podcaster.ui.components.FilterChipRow
import app.podcaster.ui.theme.PodcasterColors
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    playbackState: PlaybackUiState,
    continueEpisode: EpisodeEntity?,
    feedEpisodes: List<EpisodeEntity>,
    downloadProgress: Map<String, Float>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPlayer: () -> Unit,
    onPlayEpisode: (EpisodeEntity) -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleSave: (EpisodeEntity) -> Unit,
    onEpisodeLongPress: (EpisodeEntity) -> Unit,
) {
    var selectedFilter by remember { mutableStateOf("All") }
    val filters = listOf("All", "Under 45 min", "Saved")

    val heroEpisode = playbackState.episode ?: continueEpisode
    val filteredEpisodes = remember(feedEpisodes, selectedFilter) {
        when (selectedFilter) {
            "Under 45 min" -> feedEpisodes.filter { it.durationSeconds in 1..(45 * 60 - 1) }
            "Saved" -> feedEpisodes.filter { it.saved }
            else -> feedEpisodes
        }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background)
            .statusBarsPadding(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Home",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.6).sp,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onRefresh, enabled = !isRefreshing) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    color = PodcasterColors.Accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Refresh channels",
                                    tint = PodcasterColors.TextPrimary,
                                    modifier = Modifier.size(23.dp),
                                )
                            }
                        }
                        IconButton(onClick = onOpenHistory) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = "Listening history",
                                tint = PodcasterColors.TextPrimary,
                                modifier = Modifier.size(23.dp),
                            )
                        }
                    }
                }
            }

            if (heroEpisode != null) {
                item(key = "hero") {
                    val isThisActive = playbackState.episode?.videoId == heroEpisode.videoId
                    val progress = if (isThisActive) playbackState.progressFraction else heroEpisode.progressFraction
                    val remainingSec = if (isThisActive) {
                        (playbackState.remainingMs / 1000L).coerceAtLeast(0L)
                    } else {
                        heroEpisode.remainingSeconds
                    }
                    val isPlayingHero = isThisActive && playbackState.isPlaying

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (isThisActive) onOpenPlayer() else onPlayEpisode(heroEpisode)
                                },
                                onLongClick = { onEpisodeLongPress(heroEpisode) },
                            ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(PodcasterColors.Surface),
                        ) {
                            AsyncImage(
                                model = heroEpisode.thumbnailUrl,
                                contentDescription = heroEpisode.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(12.dp)
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(PodcasterColors.Accent)
                                    .clickable {
                                        if (isThisActive) onTogglePlayPause() else onPlayEpisode(heroEpisode)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (isPlayingHero) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlayingHero) "Pause" else "Resume",
                                    tint = PodcasterColors.OnAccent,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }

                        // 4dp progress bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(PodcasterColors.TrackInactive),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progress)
                                    .height(4.dp)
                                    .background(PodcasterColors.Accent),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = heroEpisode.title,
                                    color = PodcasterColors.TextPrimary,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 24.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = heroEpisode.channelTitle,
                                    color = PodcasterColors.TextSecondary,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (remainingSec > 0L) {
                                Text(
                                    text = Formatters.formatRemainingMinutes(remainingSec),
                                    color = PodcasterColors.Accent,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "latest_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Latest episodes",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    FilterChipRow(
                        labels = filters,
                        selected = selectedFilter,
                        onSelect = { selectedFilter = it },
                    )
                }
            }

            if (filteredEpisodes.isEmpty()) {
                item(key = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 44.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            text = if (feedEpisodes.isEmpty()) {
                                "Follow YouTube channels or playlists to build your feed."
                            } else {
                                "No episodes match \"$selectedFilter\"."
                            },
                            color = PodcasterColors.TextSecondary,
                            fontSize = 15.sp,
                        )
                        if (feedEpisodes.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(PodcasterColors.Accent)
                                    .clickable(onClick = onOpenSearch)
                                    .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Search YouTube",
                                    color = PodcasterColors.OnAccent,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            } else {
                items(filteredEpisodes, key = { it.videoId }) { ep ->
                    EpisodeRow(
                        episode = ep,
                        showChannelName = true,
                        downloadProgress = downloadProgress[ep.videoId],
                        onClick = { onPlayEpisode(ep) },
                        onLongPress = { onEpisodeLongPress(ep) },
                        onToggleSave = { onToggleSave(ep) },
                    )
                }
            }
        }
    }
}
