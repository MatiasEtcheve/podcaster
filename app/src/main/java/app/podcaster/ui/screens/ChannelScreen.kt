package app.podcaster.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.ui.components.EpisodeRow
import app.podcaster.ui.components.FilterChipRow
import app.podcaster.ui.components.FollowPillButton
import app.podcaster.ui.theme.PodcasterColors
import app.podcaster.ui.theme.SchibstedGrotesk
import coil.compose.AsyncImage

@Composable
fun ChannelScreen(
    channel: ChannelEntity?,
    episodes: List<EpisodeEntity>,
    downloadProgress: Map<String, Float>,
    isFollowing: Boolean,
    isLoading: Boolean,
    hasMore: Boolean,
    isLoadingMore: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
    onToggleFollow: () -> Unit,
    onPlayLatest: () -> Unit,
    onLoadMore: () -> Unit,
    onPlayEpisode: (EpisodeEntity) -> Unit,
    onEpisodeLongPress: (EpisodeEntity) -> Unit,
    onToggleSave: (EpisodeEntity) -> Unit,
) {
    var newestFirst by remember { mutableStateOf(true) }
    var selectedFilter by remember { mutableStateOf("All") }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    val filters = listOf("All", "Unplayed", "In progress", "Saved")
    val filteredEpisodes = remember(episodes, selectedFilter, newestFirst, query) {
        val k = query.trim().lowercase()
        val list = episodes.filter { ep ->
            val matchesFilter = when (selectedFilter) {
                "Unplayed" -> !ep.played && !ep.isInProgress
                "In progress" -> ep.isInProgress
                "Saved" -> ep.saved
                else -> true
            }
            val matchesQuery = k.isEmpty() || ep.title.lowercase().contains(k)
            matchesFilter && matchesQuery
        }
        if (newestFirst) list else list.reversed()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "top_bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = PodcasterColors.TextPrimary,
                    )
                }
                if (searchOpen) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(PodcasterColors.SurfaceVariant)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text("Search in channel", color = PodcasterColors.TextSecondary, fontSize = 15.sp)
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = PodcasterColors.TextPrimary,
                                    fontFamily = SchibstedGrotesk,
                                    fontSize = 15.sp,
                                ),
                                cursorBrush = SolidColor(PodcasterColors.Accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        IconButton(
                            onClick = {
                                query = ""
                                searchOpen = false
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Close search",
                                tint = PodcasterColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    IconButton(onClick = { searchOpen = true }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Search in this channel",
                            tint = PodcasterColors.TextPrimary,
                        )
                    }
                }
            }
        }

        if (channel != null) {
            item(key = "channel_hero") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        AsyncImage(
                            model = channel.avatarUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(88.dp)
                                .clip(CircleShape)
                                .background(PodcasterColors.Surface),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = channel.title,
                                color = PodcasterColors.TextPrimary,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 31.sp,
                                letterSpacing = (-0.5).sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = channel.handle,
                                color = PodcasterColors.TextSecondary,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FollowPillButton(
                            following = isFollowing,
                            onClick = onToggleFollow,
                        )
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(PodcasterColors.Accent)
                                .clickable(enabled = episodes.isNotEmpty(), onClick = onPlayLatest),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play latest episode",
                                tint = PodcasterColors.OnAccent,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
            }
        }

        item(key = "episodes_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Episodes",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { newestFirst = !newestFirst }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SwapVert,
                            contentDescription = null,
                            tint = PodcasterColors.TextSecondary,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = if (newestFirst) "Newest" else "Oldest",
                            color = PodcasterColors.TextSecondary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                FilterChipRow(
                    labels = filters,
                    selected = selectedFilter,
                    onSelect = { selectedFilter = it },
                )
            }
        }

        if (isLoading && episodes.isEmpty()) {
            item(key = "loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = PodcasterColors.Accent)
                }
            }
        } else if (errorMessage != null && episodes.isEmpty()) {
            item(key = "error") {
                Text(
                    text = errorMessage,
                    color = PodcasterColors.TextSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        } else {
            items(filteredEpisodes, key = { it.videoId }) { ep ->
                val isNew = channel != null && !ep.played && ep.publishedAtMs > channel.lastSeenAt
                EpisodeRow(
                    episode = ep,
                    showChannelName = false,
                    isNew = isNew,
                    downloadProgress = downloadProgress[ep.videoId],
                    onClick = { onPlayEpisode(ep) },
                    onLongPress = { onEpisodeLongPress(ep) },
                    onToggleSave = { onToggleSave(ep) },
                )
            }

            if (hasMore && query.isBlank()) {
                item(key = "load_more") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .height(44.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(PodcasterColors.SurfaceVariant)
                                .clickable(enabled = !isLoadingMore, onClick = onLoadMore)
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isLoadingMore) {
                                CircularProgressIndicator(
                                    color = PodcasterColors.Accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text(
                                    text = "Load more episodes",
                                    color = PodcasterColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
