package dev.openollee.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppDesignTheme(
    val key: String,
    val label: String,
    val subtitle: String,
) {
    CASIO_DEFAULT("casio_default", "Casio Retro", "Default obsidian & phosphor LCD"),
    EVA_ORIGINAL("eva_original", "EVA Original", "NERV 1995 amber, cel-mint & vermilion CRT"),
    EVA_MODERN("eva_modern", "EVA Modern FUI", "Zinc command deck with gold & crimson"),
    EVA_MONO("eva_mono", "EVA Mono", "High-contrast monochrome terminal");

    val isEvangelion: Boolean get() = this != CASIO_DEFAULT

    companion object {
        fun fromKey(key: String?): AppDesignTheme =
            entries.firstOrNull { it.key == key } ?: CASIO_DEFAULT
    }
}

data class UserPreferences(
    val pairedAddress: String? = null,
    val pairedName: String? = null,
    val autoReconnect: Boolean = true,
    val autoSyncClockOnConnect: Boolean = true,
    val dailyStepGoal: Int = 8000,
    val useMetricUnits: Boolean = true,
    val designTheme: AppDesignTheme = AppDesignTheme.CASIO_DEFAULT,
    // Location (native LocationManager or manual; zero Play Services)
    val useNativeGps: Boolean = true,
    val manualLatitude: Double = 40.7128,
    val manualLongitude: Double = -74.0060,
    // Privacy: strictly opt-in network access (default OFF)
    val openMeteoEnabled: Boolean = false,
    // Alerts (via optional NotificationListenerService)
    val notificationBadgeEnabled: Boolean = false,
    val backlightAlertFlashEnabled: Boolean = false,
    val backlightAlertColorArgb: Int = 0xFF38BDF8.toInt(),
    // Health Connect auto-push on drain
    val autoPushHealthConnect: Boolean = false,
)

class AppPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("openollee_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<UserPreferences> = _state.asStateFlow()

    val current: UserPreferences get() = _state.value

    fun update(transform: (UserPreferences) -> UserPreferences) {
        val next = transform(_state.value)
        save(next)
        _state.value = next
    }

    private fun load(): UserPreferences = UserPreferences(
        pairedAddress = prefs.getString("paired_address", null),
        pairedName = prefs.getString("paired_name", null),
        autoReconnect = prefs.getBoolean("auto_reconnect", true),
        autoSyncClockOnConnect = prefs.getBoolean("auto_sync_clock", true),
        dailyStepGoal = prefs.getInt("daily_step_goal", 8000),
        useMetricUnits = prefs.getBoolean("use_metric", true),
        designTheme = AppDesignTheme.fromKey(prefs.getString("design_theme", null)),
        useNativeGps = prefs.getBoolean("use_native_gps", true),
        manualLatitude = prefs.getString("manual_lat", "40.7128")?.toDoubleOrNull() ?: 40.7128,
        manualLongitude = prefs.getString("manual_lon", "-74.0060")?.toDoubleOrNull() ?: -74.0060,
        openMeteoEnabled = prefs.getBoolean("open_meteo_enabled", false),
        notificationBadgeEnabled = prefs.getBoolean("notif_badge_enabled", false),
        backlightAlertFlashEnabled = prefs.getBoolean("backlight_flash_enabled", false),
        backlightAlertColorArgb = prefs.getInt("backlight_alert_argb", 0xFF38BDF8.toInt()),
        autoPushHealthConnect = prefs.getBoolean("auto_push_hc", false),
    )

    private fun save(p: UserPreferences) {
        prefs.edit()
            .putString("paired_address", p.pairedAddress)
            .putString("paired_name", p.pairedName)
            .putBoolean("auto_reconnect", p.autoReconnect)
            .putBoolean("auto_sync_clock", p.autoSyncClockOnConnect)
            .putInt("daily_step_goal", p.dailyStepGoal)
            .putBoolean("use_metric", p.useMetricUnits)
            .putString("design_theme", p.designTheme.key)
            .putBoolean("use_native_gps", p.useNativeGps)
            .putString("manual_lat", p.manualLatitude.toString())
            .putString("manual_lon", p.manualLongitude.toString())
            .putBoolean("open_meteo_enabled", p.openMeteoEnabled)
            .putBoolean("notif_badge_enabled", p.notificationBadgeEnabled)
            .putBoolean("backlight_flash_enabled", p.backlightAlertFlashEnabled)
            .putInt("backlight_alert_argb", p.backlightAlertColorArgb)
            .putBoolean("auto_push_hc", p.autoPushHealthConnect)
            .apply()
    }
}
