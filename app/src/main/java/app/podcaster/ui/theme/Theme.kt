package app.podcaster.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val PodcasterDarkColorScheme = darkColorScheme(
    primary = PodcasterColors.Accent,
    onPrimary = PodcasterColors.OnAccent,
    background = PodcasterColors.Background,
    onBackground = PodcasterColors.TextPrimary,
    surface = PodcasterColors.Surface,
    onSurface = PodcasterColors.TextPrimary,
    surfaceVariant = PodcasterColors.SurfaceVariant,
    onSurfaceVariant = PodcasterColors.TextSecondary,
    outline = PodcasterColors.Outline,
    outlineVariant = PodcasterColors.Divider,
)

@Composable
fun PodcasterTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PodcasterDarkColorScheme,
        typography = PodcasterTypography,
        content = content,
    )
}
