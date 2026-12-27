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
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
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
import app.podcaster.ui.theme.PodcasterColors
import app.podcaster.ui.theme.SchibstedGrotesk
import coil.compose.AsyncImage

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    channels: List<ChannelEntity>,
    allEpisodes: List<EpisodeEntity>,
    savedCount: Int,
    onOpenSaved: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenChannel: (ChannelEntity) -> Unit,
    onChannelLongPress: (ChannelEntity) -> Unit,
    onPlayEpisode: (EpisodeEntity) -> Unit,
    onEpisodeLongPress: (EpisodeEntity) -> Unit,
    onToggleSave: (EpisodeEntity) -> Unit,
    onSearchYouTube: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var sortByName by remember { mutableStateOf(false) }

    val latestByChannel = remember(allEpisodes) {
        allEpisodes.groupBy { it.channelId }.mapValues { it.value.firstOrNull() }
    }
    val freshCountByChannel = remember(channels, allEpisodes) {
        val byChannel = allEpisodes.groupBy { it.channelId }
        channels.associate { ch ->
            val eps = byChannel[ch.id].orEmpty()
            val count = eps.count { !it.played && it.publishedAtMs > ch.lastSeenAt }
            ch.id to count
        }
    }

    val k = query.trim().lowercase()
    val filteredChannels = remember(channels, k, sortByName, latestByChannel) {
        val base = channels.filter { c ->
            k.isEmpty() || c.title.lowercase().contains(k) || c.handle.lowercase().contains(k)
        }
        if (sortByName) {
            base.sortedWith(
                compareByDescending<ChannelEntity> { it.pinned }
                    .thenBy { it.title.lowercase() }
            )
        } else {
            base.sortedWith(
                compareByDescending<ChannelEntity> { it.pinned }
                    .thenByDescending { latestByChannel[it.id]?.publishedAtMs ?: it.followedAt }
            )
        }
    }

    val filteredEpisodes = remember(allEpisodes, k) {
        if (k.isEmpty()) {
            emptyList()
        } else {
            allEpisodes.filter { ep ->
                ep.title.lowercase().contains(k) || ep.channelTitle.lowercase().contains(k)
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "header") {
            Text(
                text = "Library",
                color = PodcasterColors.TextPrimary,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
            )
        }

        item(key = "search_bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PodcasterColors.SurfaceVariant)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = PodcasterColors.TextSecondary,
                    modifier = Modifier.size(22.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search your library",
                            color = PodcasterColors.TextSecondary,
                            fontSize = 16.sp,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = PodcasterColors.TextPrimary,
                            fontFamily = SchibstedGrotesk,
                            fontSize = 16.sp,
                        ),
                        cursorBrush = SolidColor(PodcasterColors.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear search",
                            tint = PodcasterColors.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        if (k.isEmpty()) {
            item(key = "collections") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PodcasterColors.Surface)
                            .clickable(onClick = onOpenSaved)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = PodcasterColors.Accent,
                            modifier = Modifier.size(21.dp),
                        )
                        Text(
                            text = "Saved",
                            color = PodcasterColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (savedCount > 0) {
                            Text(
                                text = savedCount.toString(),
                                color = PodcasterColors.TextSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PodcasterColors.Surface)
                            .clickable(onClick = onOpenHistory)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = PodcasterColors.Accent,
                            modifier = Modifier.size(21.dp),
                        )
                        Text(
                            text = "History",
                            color = PodcasterColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (filteredChannels.isNotEmpty()) {
            item(key = "channels_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Channels",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { sortByName = !sortByName }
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
                            text = if (sortByName) "A to Z" else "Latest",
                            color = PodcasterColors.TextSecondary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            items(filteredChannels, key = { it.id }) { ch ->
                val latestTitle = latestByChannel[ch.id]?.title ?: ch.handle
                val freshCount = freshCountByChannel[ch.id] ?: 0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .combinedClickable(
                            onClick = { onOpenChannel(ch) },
                            onLongClick = { onChannelLongPress(ch) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AsyncImage(
                        model = ch.avatarUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(PodcasterColors.Surface),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = ch.title,
                                color = PodcasterColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (ch.pinned) {
                                Icon(
                                    imageVector = Icons.Outlined.PushPin,
                                    contentDescription = "Pinned",
                                    tint = PodcasterColors.Accent,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Text(
                            text = latestTitle,
                            color = PodcasterColors.TextSecondary,
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (freshCount > 0) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 24.dp, minHeight = 24.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(PodcasterColors.Accent)
                                .padding(horizontal = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = freshCount.coerceAtMost(99).toString(),
                                color = PodcasterColors.OnAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }

        if (filteredEpisodes.isNotEmpty()) {
            item(key = "episodes_header") {
                Text(
                    text = "Episodes",
                    color = PodcasterColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            items(filteredEpisodes, key = { "ep_${it.videoId}" }) { ep ->
                EpisodeRow(
                    episode = ep,
                    showChannelName = true,
                    onClick = { onPlayEpisode(ep) },
                    onLongPress = { onEpisodeLongPress(ep) },
                    onToggleSave = { onToggleSave(ep) },
                )
            }
        }

        if (k.isNotEmpty() && filteredChannels.isEmpty() && filteredEpisodes.isEmpty()) {
            item(key = "empty_search") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 44.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = "Nothing in your library for \"$query\"",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(PodcasterColors.Accent)
                            .clickable { onSearchYouTube(query) }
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
        } else if (k.isEmpty() && channels.isEmpty()) {
            item(key = "empty_library") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = "No channels followed yet.",
                        color = PodcasterColors.TextSecondary,
                        fontSize = 15.sp,
                    )
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(PodcasterColors.Accent)
                            .clickable { onSearchYouTube("") }
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Find channels on YouTube",
                            color = PodcasterColors.OnAccent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}
