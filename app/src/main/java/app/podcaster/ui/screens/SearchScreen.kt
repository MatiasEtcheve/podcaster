package app.podcaster.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcaster.data.db.ChannelEntity
import app.podcaster.data.db.EpisodeEntity
import app.podcaster.data.db.RecentSearchEntity
import app.podcaster.data.db.SourceType
import app.podcaster.data.repository.PodcasterRepository
import app.podcaster.data.youtube.SearchFilter
import app.podcaster.data.youtube.SearchResultItem
import app.podcaster.ui.components.EpisodeRow
import app.podcaster.ui.components.FilterChipRow
import app.podcaster.ui.components.FollowPillButton
import app.podcaster.ui.theme.PodcasterColors
import app.podcaster.ui.theme.SchibstedGrotesk
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    repository: PodcasterRepository,
    initialQuery: String?,
    followedChannels: List<ChannelEntity>,
    recentSearches: List<RecentSearchEntity>,
    savedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    onConsumeInitialQuery: () -> Unit,
    onOpenChannelPreview: (url: String, sourceType: SourceType) -> Unit,
    onFollowChannel: (url: String, sourceType: SourceType) -> Unit,
    onUnfollowChannel: (channelId: String) -> Unit,
    onPlayEpisode: (EpisodeEntity) -> Unit,
    onEpisodeLongPress: (EpisodeEntity) -> Unit,
    onToggleSave: (EpisodeEntity) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    var query by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("All") }
    var sortNewest by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<SearchResultItem>>(emptyList()) }
    var bestMatchChannel by remember { mutableStateOf<SearchResultItem.ChannelResult?>(null) }
    var hasSearched by remember { mutableStateOf(false) }
    var busyFollowIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val followedIds = remember(followedChannels) { followedChannels.map { it.id }.toSet() }
    val followedUrls = remember(followedChannels) { followedChannels.map { it.url.lowercase() }.toSet() }

    suspend fun runSearchSuspend(rawQuery: String, filterLabel: String, saveRecent: Boolean) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) {
            results = emptyList()
            bestMatchChannel = null
            hasSearched = false
            errorMessage = null
            isSearching = false
            return
        }
        isSearching = true
        errorMessage = null
        try {
            if (PodcasterRepository.looksLikeLink(trimmed)) {
                val resolved = repository.resolveLink(trimmed, saveRecent = saveRecent)
                bestMatchChannel = resolved.channel?.let { ch ->
                    SearchResultItem.ChannelResult(
                        id = ch.id,
                        url = ch.url,
                        sourceType = runCatching { SourceType.valueOf(ch.sourceType) }.getOrDefault(SourceType.CHANNEL),
                        title = ch.title,
                        handle = ch.handle,
                        avatarUrl = ch.avatarUrl,
                        subtitle = "",
                    )
                }
                results = resolved.episodes.map { SearchResultItem.EpisodeResult(it) }
            } else {
                val filter = when (filterLabel) {
                    "Channels" -> SearchFilter.CHANNELS
                    "Playlists" -> SearchFilter.PLAYLISTS
                    "Episodes" -> SearchFilter.EPISODES
                    else -> SearchFilter.ALL
                }
                val raw = repository.searchYouTube(trimmed, filter, saveRecent = saveRecent)
                if (filter == SearchFilter.ALL && raw.firstOrNull() is SearchResultItem.ChannelResult) {
                    bestMatchChannel = raw.first() as SearchResultItem.ChannelResult
                    results = raw.drop(1)
                } else {
                    bestMatchChannel = null
                    results = raw
                }
            }
            hasSearched = true
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorMessage = e.message ?: "Search failed"
            bestMatchChannel = null
            results = emptyList()
            hasSearched = true
        } finally {
            isSearching = false
        }
    }

    // Consume external initialQuery (e.g. from Library empty-state or Share intent)
    LaunchedEffect(initialQuery) {
        if (!initialQuery.isNullOrBlank()) {
            query = initialQuery
            onConsumeInitialQuery()
        }
    }

    // Live search on every keystroke (short debounce + automatic cancellation of previous request)
    LaunchedEffect(query, selectedFilter) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            results = emptyList()
            bestMatchChannel = null
            hasSearched = false
            errorMessage = null
            isSearching = false
            return@LaunchedEffect
        }
        delay(260L)
        runSearchSuspend(trimmed, selectedFilter, saveRecent = false)
    }

    val isLinkInput = PodcasterRepository.looksLikeLink(query)
    val displayedResults = remember(results, sortNewest, savedIds) {
        val mapped = results.map { item ->
            if (item is SearchResultItem.EpisodeResult) {
                item.copy(episode = item.episode.copy(saved = item.episode.videoId in savedIds))
            } else {
                item
            }
        }
        if (sortNewest) {
            mapped.sortedByDescending {
                (it as? SearchResultItem.EpisodeResult)?.episode?.publishedAtMs ?: 0L
            }
        } else {
            mapped
        }
    }

    fun isChannelFollowed(ch: SearchResultItem.ChannelResult): Boolean =
        ch.id in followedIds || ch.url.lowercase() in followedUrls

    fun toggleChannelFollow(ch: SearchResultItem.ChannelResult) {
        if (query.isNotBlank()) {
            scope.launch { repository.recordRecentSearch(query) }
        }
        val existing = followedChannels.firstOrNull {
            it.id == ch.id || it.url.equals(ch.url, ignoreCase = true)
        }
        if (existing != null) {
            onUnfollowChannel(existing.id)
        } else {
            scope.launch {
                busyFollowIds = busyFollowIds + ch.id
                try {
                    onFollowChannel(ch.url, ch.sourceType)
                } finally {
                    busyFollowIds = busyFollowIds - ch.id
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Text(
                text = "Search",
                color = PodcasterColors.TextPrimary,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
            )
        }

        // High-contrast light search/paste field (#EEF3F1) with inline live loading indicator
        item(key = "search_input") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PodcasterColors.TextPrimary)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (isLinkInput) Icons.Outlined.Link else Icons.Outlined.Search,
                    contentDescription = null,
                    tint = PodcasterColors.Background,
                    modifier = Modifier.size(22.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search or paste a link",
                            color = PodcasterColors.Outline,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = PodcasterColors.Background,
                            fontFamily = SchibstedGrotesk,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        cursorBrush = SolidColor(PodcasterColors.Background),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                keyboard?.hide()
                                scope.launch {
                                    repository.recordRecentSearch(query)
                                    runSearchSuspend(query, selectedFilter, saveRecent = true)
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (isSearching) {
                    CircularProgressIndicator(
                        color = PodcasterColors.Background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            query = ""
                            results = emptyList()
                            bestMatchChannel = null
                            hasSearched = false
                            errorMessage = null
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear search",
                            tint = PodcasterColors.TrackInactive,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        if (query.isBlank() && recentSearches.isNotEmpty()) {
            item(key = "recent_header") {
                Text(
                    text = "Recent",
                    color = PodcasterColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            items(recentSearches, key = { it.query }) { rec ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            query = rec.query
                            selectedFilter = "All"
                        }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        imageVector = if (rec.isLink) Icons.Outlined.Link else Icons.Outlined.Search,
                        contentDescription = null,
                        tint = PodcasterColors.TextSecondary,
                        modifier = Modifier.size(21.dp),
                    )
                    Text(
                        text = rec.query,
                        color = PodcasterColors.TextPrimary,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Clean 2-tier controls: Sort pill neatly above right + full-width non-overlapping filter chips below
        if (query.isNotBlank() && !isLinkInput) {
            item(key = "filters") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Filter",
                            color = PodcasterColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(PodcasterColors.Surface)
                                .border(1.dp, PodcasterColors.Divider, RoundedCornerShape(99.dp))
                                .clickable { sortNewest = !sortNewest }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SwapVert,
                                contentDescription = null,
                                tint = PodcasterColors.Accent,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (sortNewest) "Newest" else "Relevance",
                                color = PodcasterColors.TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    FilterChipRow(
                        labels = listOf("All", "Channels", "Playlists", "Episodes"),
                        selected = selectedFilter,
                        onSelect = { label -> selectedFilter = label },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (isSearching && bestMatchChannel == null && displayedResults.isEmpty()) {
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
        } else {
            if (errorMessage != null) {
                item(key = "error") {
                    Text(
                        text = errorMessage ?: "",
                        color = PodcasterColors.Accent,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }

            bestMatchChannel?.let { top ->
                item(key = "best_match_${top.id}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(PodcasterColors.Surface)
                            .clickable {
                                if (query.isNotBlank()) scope.launch { repository.recordRecentSearch(query) }
                                onOpenChannelPreview(top.url, top.sourceType)
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        AsyncImage(
                            model = top.avatarUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(PodcasterColors.SurfaceVariant),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = top.title,
                                color = PodcasterColors.TextPrimary,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = top.handle,
                                color = PodcasterColors.TextSecondary,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FollowPillButton(
                            following = isChannelFollowed(top),
                            isLoading = top.id in busyFollowIds,
                            onClick = { toggleChannelFollow(top) },
                        )
                    }
                }
            }

            items(
                displayedResults,
                key = {
                    when (it) {
                        is SearchResultItem.ChannelResult -> "ch_${it.id}_${it.url}"
                        is SearchResultItem.EpisodeResult -> "ep_${it.episode.videoId}"
                    }
                },
            ) { item ->
                when (item) {
                    is SearchResultItem.ChannelResult -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .combinedClickable(
                                    onClick = {
                                        if (query.isNotBlank()) scope.launch { repository.recordRecentSearch(query) }
                                        onOpenChannelPreview(item.url, item.sourceType)
                                    },
                                    onLongClick = { onOpenChannelPreview(item.url, item.sourceType) },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier.width(112.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                AsyncImage(
                                    model = item.avatarUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(60.dp)
                                        .clip(CircleShape)
                                        .background(PodcasterColors.Surface),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = PodcasterColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = item.handle,
                                    color = PodcasterColors.TextSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FollowPillButton(
                                following = isChannelFollowed(item),
                                isLoading = item.id in busyFollowIds,
                                onClick = { toggleChannelFollow(item) },
                            )
                        }
                    }

                    is SearchResultItem.EpisodeResult -> {
                        EpisodeRow(
                            episode = item.episode,
                            showChannelName = true,
                            downloadProgress = downloadProgress[item.episode.videoId],
                            onClick = {
                                if (query.isNotBlank()) scope.launch { repository.recordRecentSearch(query) }
                                onPlayEpisode(item.episode)
                            },
                            onLongPress = { onEpisodeLongPress(item.episode) },
                            onToggleSave = { onToggleSave(item.episode) },
                        )
                    }
                }
            }

            if (hasSearched && !isSearching && bestMatchChannel == null && displayedResults.isEmpty() && errorMessage == null) {
                item(key = "no_results") {
                    Text(
                        text = "No results for \"$query\"",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp),
                    )
                }
            }
        }
    }
}
