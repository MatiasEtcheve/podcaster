package app.podcaster.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.podcaster.data.download.StorageStats
import app.podcaster.data.settings.AppSettings
import app.podcaster.data.youtube.SponsorCategory
import app.podcaster.playback.PlaybackController
import app.podcaster.ui.Formatters
import app.podcaster.ui.theme.PodcasterColors
import java.util.Locale

@Composable
fun ProfileScreen(
    settings: AppSettings,
    channelCount: Int,
    playedCount: Int,
    savedCount: Int,
    storageStats: StorageStats,
    onRefreshStorage: () -> Unit,
    onSetWifiOnlyDownloads: (Boolean) -> Unit,
    onSetSponsorBlockEnabled: (Boolean) -> Unit,
    onSetSponsorCategory: (SponsorCategory, Boolean) -> Unit,
    onSetDefaultSpeed: (Float) -> Unit,
    onSetSkipBackSeconds: (Int) -> Unit,
    onSetSkipForwardSeconds: (Int) -> Unit,
    onSetBackgroundRefresh: (Boolean) -> Unit,
    onClearStreamCache: () -> Unit,
    onDeleteAllDownloads: () -> Unit,
) {
    var confirmDeleteDownloads by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.1"
        }.getOrDefault("0.1")
    }

    LaunchedEffect(savedCount) {
        onRefreshStorage()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(PodcasterColors.Background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "header") {
            Text(
                text = "Profile",
                color = PodcasterColors.TextPrimary,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
            )
        }

        // Listening summary card
        item(key = "stats") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PodcasterColors.Surface)
                    .padding(vertical = 16.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                StatCell(value = channelCount.toString(), label = "Channels")
                StatCell(value = playedCount.toString(), label = "Played")
                StatCell(value = savedCount.toString(), label = "Saved")
            }
        }

        // Downloads section
        item(key = "downloads_section") {
            SettingsSection(title = "Downloads") {
                SettingsToggleRow(
                    title = "Download on Wi-Fi only",
                    subtitle = "Prevent offline episode downloads over mobile data",
                    checked = settings.wifiOnlyDownloads,
                    onCheckedChange = onSetWifiOnlyDownloads,
                )
                HorizontalDivider(thickness = 1.dp, color = PodcasterColors.Divider)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "Offline storage",
                                color = PodcasterColors.TextPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "${storageStats.downloadedCount} episodes · ${formatBytes(storageStats.downloadedBytes)}",
                                color = PodcasterColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                        if (storageStats.downloadedCount > 0) {
                            SmallActionPill(
                                label = "Delete all",
                                onClick = { confirmDeleteDownloads = true },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "Audio stream cache",
                                color = PodcasterColors.TextPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "${formatBytes(storageStats.cacheBytes)} (speeds up seeking)",
                                color = PodcasterColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                        if (storageStats.cacheBytes > 0L) {
                            SmallActionPill(
                                label = "Clear",
                                onClick = onClearStreamCache,
                            )
                        }
                    }
                }
            }
        }

        // Playback section
        item(key = "playback_section") {
            SettingsSection(title = "Playback") {
                SettingsToggleRow(
                    title = "SponsorBlock auto-skip",
                    subtitle = "Automatically skip crowd-sourced sponsor & intro segments",
                    checked = settings.sponsorBlockEnabled,
                    onCheckedChange = onSetSponsorBlockEnabled,
                )

                if (settings.sponsorBlockEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val cats = listOf(
                            Triple(SponsorCategory.SPONSOR, settings.skipSponsor, PodcasterColors.SegmentSponsor),
                            Triple(SponsorCategory.INTRO, settings.skipIntro, PodcasterColors.SegmentIntro),
                            Triple(SponsorCategory.SELF_PROMO, settings.skipSelfPromo, PodcasterColors.SegmentSelfPromo),
                            Triple(SponsorCategory.OUTRO, settings.skipOutro, PodcasterColors.SegmentOutro),
                        )
                        cats.forEach { (cat, on, dotColor) ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(if (on) PodcasterColors.SheetButton else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (on) dotColor.copy(alpha = 0.6f) else PodcasterColors.Divider,
                                        RoundedCornerShape(99.dp),
                                    )
                                    .clickable { onSetSponsorCategory(cat, !on) }
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (on) dotColor else PodcasterColors.Outline),
                                )
                                Text(
                                    text = cat.displayName,
                                    color = if (on) PodcasterColors.TextPrimary else PodcasterColors.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = PodcasterColors.Divider)

                // Default speed
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Default playback speed",
                        color = PodcasterColors.TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PlaybackController.SPEEDS.forEach { sp ->
                            val selected = kotlin.math.abs(settings.defaultPlaybackSpeed - sp) < 0.05f
                            ChoiceChip(
                                label = Formatters.formatSpeed(sp),
                                selected = selected,
                                onClick = { onSetDefaultSpeed(sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = PodcasterColors.Divider)

                // Skip intervals
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Skip back",
                            color = PodcasterColors.TextPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(10, 15).forEach { sec ->
                                ChoiceChip(
                                    label = "${sec}s",
                                    selected = settings.skipBackSeconds == sec,
                                    onClick = { onSetSkipBackSeconds(sec) },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Skip forward",
                            color = PodcasterColors.TextPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(15, 30, 45).forEach { sec ->
                                ChoiceChip(
                                    label = "${sec}s",
                                    selected = settings.skipForwardSeconds == sec,
                                    onClick = { onSetSkipForwardSeconds(sec) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Feed section
        item(key = "feed_section") {
            SettingsSection(title = "Feed") {
                SettingsToggleRow(
                    title = "Background refresh",
                    subtitle = "Check followed channels for new episodes every 6 hours",
                    checked = settings.backgroundRefreshEnabled,
                    onCheckedChange = onSetBackgroundRefresh,
                )
            }
        }

        item(key = "footer") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = "Podcaster $versionName",
                    color = PodcasterColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Audio-only · No Shorts · No AI",
                    color = PodcasterColors.Outline,
                    fontSize = 12.sp,
                )
            }
        }
    }

    if (confirmDeleteDownloads) {
        AlertDialog(
            onDismissRequest = { confirmDeleteDownloads = false },
            containerColor = PodcasterColors.Surface,
            titleContentColor = PodcasterColors.TextPrimary,
            textContentColor = PodcasterColors.TextSecondary,
            title = { Text("Delete all downloads?", fontWeight = FontWeight.Bold) },
            text = { Text("This removes ${storageStats.downloadedCount} offline audio files (${formatBytes(storageStats.downloadedBytes)}) from your phone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteDownloads = false
                        onDeleteAllDownloads()
                    },
                ) {
                    Text("Delete", color = PodcasterColors.Accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteDownloads = false }) {
                    Text("Cancel", color = PodcasterColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun StatCell(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            color = PodcasterColors.Accent,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = PodcasterColors.TextSecondary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = PodcasterColors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PodcasterColors.Surface),
        ) {
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = PodcasterColors.TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                color = PodcasterColors.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PodcasterColors.OnAccent,
                checkedTrackColor = PodcasterColors.Accent,
                uncheckedThumbColor = PodcasterColors.TextSecondary,
                uncheckedTrackColor = PodcasterColors.SheetButton,
                uncheckedBorderColor = PodcasterColors.Outline,
            ),
        )
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) PodcasterColors.Accent else PodcasterColors.SheetButton)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) PodcasterColors.OnAccent else PodcasterColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun SmallActionPill(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(PodcasterColors.SheetButton)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = PodcasterColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.1f MB", mb)
    }
}
