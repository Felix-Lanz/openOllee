package dev.openollee.app.alerts

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.openollee.app.OpenOlleeApp

/**
 * Optional NotificationListenerService that powers two user-selectable watch alerts:
 * 1. Weekday slot notification count badge (`0x34` — preserves World Time UTC offset).
 * 2. RGB backlight flash (`0x33` + `0x38`) on newly posted notifications.
 */
class OlleeNotificationListener : NotificationListenerService() {

    private var lastFlashTimestampMs: Long = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        pushCurrentBadgeCount()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        if (isIgnoredNotification(sbn)) return

        val app = OpenOlleeApp.from(applicationContext)
        val prefs = app.preferences.current
        if (prefs.notificationBadgeEnabled) {
            pushCurrentBadgeCount()
        }
        if (prefs.backlightAlertFlashEnabled) {
            val now = System.currentTimeMillis()
            // Debounce backlight flashes to avoid rapid LED battery drain
            if (now - lastFlashTimestampMs >= FLASH_COOLDOWN_MS) {
                lastFlashTimestampMs = now
                app.bleManager.flashBacklightAlert(prefs.backlightAlertColorArgb)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val app = OpenOlleeApp.from(applicationContext)
        if (app.preferences.current.notificationBadgeEnabled) {
            pushCurrentBadgeCount()
        }
    }

    private fun pushCurrentBadgeCount() {
        val app = OpenOlleeApp.from(applicationContext)
        if (!app.preferences.current.notificationBadgeEnabled) return
        val count = runCatching {
            activeNotifications?.count { !isIgnoredNotification(it) && it.packageName != packageName } ?: 0
        }.getOrDefault(0)
        app.bleManager.updateNotificationBadge(count)
    }

    private fun isIgnoredNotification(sbn: StatusBarNotification): Boolean {
        val flags = sbn.notification.flags
        val isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        return isOngoing || isGroupSummary
    }

    companion object {
        private const val FLASH_COOLDOWN_MS = 8_000L

        fun isPermissionGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            val component = ComponentName(context, OlleeNotificationListener::class.java)
            return enabled.contains(component.flattenToString()) ||
                enabled.contains(component.flattenToShortString())
        }
    }
}
