package app.podcaster.data.settings

import android.content.Context
import app.podcaster.data.youtube.SponsorCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AppSettings(
    val wifiOnlyDownloads: Boolean = true,
    val sponsorBlockEnabled: Boolean = true,
    val skipSponsor: Boolean = true,
    val skipIntro: Boolean = true,
    val skipSelfPromo: Boolean = true,
    val skipOutro: Boolean = true,
    val defaultPlaybackSpeed: Float = 1.0f,
    val skipBackSeconds: Int = 10,
    val skipForwardSeconds: Int = 30,
    val backgroundRefreshEnabled: Boolean = true,
) {
    fun isCategoryEnabled(category: SponsorCategory): Boolean {
        if (!sponsorBlockEnabled) return false
        return when (category) {
            SponsorCategory.SPONSOR -> skipSponsor
            SponsorCategory.INTRO -> skipIntro
            SponsorCategory.SELF_PROMO -> skipSelfPromo
            SponsorCategory.OUTRO -> skipOutro
        }
    }
}

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("podcaster_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings = AppSettings(
        wifiOnlyDownloads = prefs.getBoolean(KEY_WIFI_ONLY, true),
        sponsorBlockEnabled = prefs.getBoolean(KEY_SB_ENABLED, true),
        skipSponsor = prefs.getBoolean(KEY_SB_SPONSOR, true),
        skipIntro = prefs.getBoolean(KEY_SB_INTRO, true),
        skipSelfPromo = prefs.getBoolean(KEY_SB_SELF_PROMO, true),
        skipOutro = prefs.getBoolean(KEY_SB_OUTRO, true),
        defaultPlaybackSpeed = prefs.getFloat(KEY_DEFAULT_SPEED, 1.0f),
        skipBackSeconds = prefs.getInt(KEY_SKIP_BACK, 10),
        skipForwardSeconds = prefs.getInt(KEY_SKIP_FORWARD, 30),
        backgroundRefreshEnabled = prefs.getBoolean(KEY_BG_REFRESH, true),
    )

    fun setWifiOnlyDownloads(enabled: Boolean) = update {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
        it.copy(wifiOnlyDownloads = enabled)
    }

    fun setSponsorBlockEnabled(enabled: Boolean) = update {
        prefs.edit().putBoolean(KEY_SB_ENABLED, enabled).apply()
        it.copy(sponsorBlockEnabled = enabled)
    }

    fun setCategoryEnabled(category: SponsorCategory, enabled: Boolean) = update {
        val key = when (category) {
            SponsorCategory.SPONSOR -> KEY_SB_SPONSOR
            SponsorCategory.INTRO -> KEY_SB_INTRO
            SponsorCategory.SELF_PROMO -> KEY_SB_SELF_PROMO
            SponsorCategory.OUTRO -> KEY_SB_OUTRO
        }
        prefs.edit().putBoolean(key, enabled).apply()
        when (category) {
            SponsorCategory.SPONSOR -> it.copy(skipSponsor = enabled)
            SponsorCategory.INTRO -> it.copy(skipIntro = enabled)
            SponsorCategory.SELF_PROMO -> it.copy(skipSelfPromo = enabled)
            SponsorCategory.OUTRO -> it.copy(skipOutro = enabled)
        }
    }

    fun setDefaultPlaybackSpeed(speed: Float) = update {
        prefs.edit().putFloat(KEY_DEFAULT_SPEED, speed).apply()
        it.copy(defaultPlaybackSpeed = speed)
    }

    fun setSkipBackSeconds(seconds: Int) = update {
        prefs.edit().putInt(KEY_SKIP_BACK, seconds).apply()
        it.copy(skipBackSeconds = seconds)
    }

    fun setSkipForwardSeconds(seconds: Int) = update {
        prefs.edit().putInt(KEY_SKIP_FORWARD, seconds).apply()
        it.copy(skipForwardSeconds = seconds)
    }

    fun setBackgroundRefreshEnabled(enabled: Boolean) = update {
        prefs.edit().putBoolean(KEY_BG_REFRESH, enabled).apply()
        it.copy(backgroundRefreshEnabled = enabled)
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        _settings.update(transform)
    }

    companion object {
        private const val KEY_WIFI_ONLY = "wifi_only_downloads"
        private const val KEY_SB_ENABLED = "sb_enabled"
        private const val KEY_SB_SPONSOR = "sb_sponsor"
        private const val KEY_SB_INTRO = "sb_intro"
        private const val KEY_SB_SELF_PROMO = "sb_self_promo"
        private const val KEY_SB_OUTRO = "sb_outro"
        private const val KEY_DEFAULT_SPEED = "default_speed"
        private const val KEY_SKIP_BACK = "skip_back_sec"
        private const val KEY_SKIP_FORWARD = "skip_forward_sec"
        private const val KEY_BG_REFRESH = "bg_refresh_enabled"
    }
}
