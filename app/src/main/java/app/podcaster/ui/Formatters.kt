package app.podcaster.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

object Formatters {
    private val sameYearFmt = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    private val otherYearFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    fun formatClock(secondsTotal: Long): String {
        val s = secondsTotal.coerceAtLeast(0L)
        val h = s / 3600L
        val m = (s / 60L) % 60L
        val sec = s % 60L
        return if (h > 0L) {
            "%d:%02d:%02d".format(h, m, sec)
        } else {
            "%d:%02d".format(m, sec)
        }
    }

    fun formatDurationShort(durationSeconds: Long): String {
        if (durationSeconds <= 0L) return ""
        val totalMin = ((durationSeconds + 30L) / 60L).coerceAtLeast(1L)
        return if (totalMin >= 60L) {
            val h = totalMin / 60L
            val m = totalMin % 60L
            "%d h %02d".format(h, m)
        } else {
            "$totalMin min"
        }
    }

    fun formatRemainingMinutes(remainingSeconds: Long): String {
        val min = ceil(remainingSeconds.coerceAtLeast(0L) / 60.0).toLong().coerceAtLeast(1L)
        return if (min >= 60L) {
            val h = min / 60L
            val m = min % 60L
            "%d h %02d left".format(h, m)
        } else {
            "$min min left"
        }
    }

    fun formatRelativeDate(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return when (date) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> if (date.year == today.year) date.format(sameYearFmt) else date.format(otherYearFmt)
        }
    }

    fun formatEpisodeMeta(publishedAtMs: Long, durationSeconds: Long, played: Boolean = false): String {
        val date = formatRelativeDate(publishedAtMs)
        val tail = if (played) "Played" else formatDurationShort(durationSeconds)
        return when {
            date.isNotBlank() && tail.isNotBlank() -> "$date · $tail"
            date.isNotBlank() -> date
            else -> tail
        }
    }

    fun formatSpeed(speed: Float): String {
        return if (speed == speed.toInt().toFloat()) {
            "${speed.toInt()}×"
        } else {
            "${"%.1f".format(Locale.US, speed)}×"
        }
    }
}
