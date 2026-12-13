package dev.openollee.app.integrations

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import dev.openollee.app.data.ActivityDao
import java.time.Instant
import java.time.ZoneOffset

enum class HealthConnectAvailability {
    AVAILABLE,
    UPDATE_REQUIRED,
    UNAVAILABLE,
}

data class HealthConnectSyncResult(
    val pushedRecords: Int,
    val totalStepsPushed: Int,
    val error: String? = null,
)

class HealthConnectManager(private val context: Context) {

    val requiredPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getWritePermission(StepsRecord::class),
    )

    fun checkAvailability(): HealthConnectAvailability {
        return when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectAvailability.UPDATE_REQUIRED
            else -> HealthConnectAvailability.UNAVAILABLE
        }
    }

    suspend fun hasPermissions(): Boolean {
        if (checkAvailability() != HealthConnectAvailability.AVAILABLE) return false
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            granted.containsAll(requiredPermissions)
        }.getOrDefault(false)
    }

    suspend fun syncPendingSteps(activityDao: ActivityDao): HealthConnectSyncResult {
        if (checkAvailability() != HealthConnectAvailability.AVAILABLE) {
            return HealthConnectSyncResult(0, 0, "Health Connect is not available on this device")
        }
        val unsynced = activityDao.getUnsyncedForHealthConnect()
        if (unsynced.isEmpty()) {
            return HealthConnectSyncResult(0, 0, null)
        }

        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            if (!granted.containsAll(requiredPermissions)) {
                return HealthConnectSyncResult(0, 0, "Health Connect write permission not granted")
            }

            val zone = ZoneOffset.systemDefault().rules.getOffset(Instant.now())
            val records = unsynced.mapNotNull { sample ->
                val start = Instant.ofEpochSecond(sample.startEpochSec)
                val end = Instant.ofEpochSecond(maxOf(sample.endEpochSec, sample.startEpochSec + 60L))
                if (sample.steps <= 0) return@mapNotNull null
                StepsRecord(
                    count = sample.steps.toLong(),
                    startTime = start,
                    startZoneOffset = zone,
                    endTime = end,
                    endZoneOffset = zone,
                    metadata = Metadata.autoRecorded(
                        device = androidx.health.connect.client.records.metadata.Device(
                            type = androidx.health.connect.client.records.metadata.Device.TYPE_WATCH,
                            manufacturer = "Ollee",
                            model = "Ollee Watch",
                        ),
                    ),
                )
            }

            if (records.isNotEmpty()) {
                client.insertRecords(records)
                activityDao.markSyncedToHealthConnect(unsynced.map { it.startEpochSec })
            }
            HealthConnectSyncResult(
                pushedRecords = records.size,
                totalStepsPushed = unsynced.sumOf { it.steps },
            )
        }.getOrElse { err ->
            HealthConnectSyncResult(0, 0, err.message ?: "Health Connect sync failed")
        }
    }
}
