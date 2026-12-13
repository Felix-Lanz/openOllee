package dev.openollee.app.ble

import dev.openollee.app.protocol.FacesTableCodec
import dev.openollee.app.protocol.ForgeHandshakeReply
import dev.openollee.app.protocol.WatchAlarmState
import dev.openollee.app.protocol.WatchConfigState
import dev.openollee.app.protocol.WatchDeviceInfo
import dev.openollee.app.protocol.WatchFacesTable
import dev.openollee.app.protocol.WatchTimersState
import dev.openollee.app.protocol.WeekdayWorldTimeState

enum class BleConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    SCANNING("Scanning…"),
    CONNECTING("Connecting…"),
    INITIALIZING("Syncing Watch…"),
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting…"),
}

data class DiscoveredWatch(
    val address: String,
    val name: String,
    val rssi: Int,
    val isLikelyOllee: Boolean,
    val advertisesNus: Boolean,
)

enum class LogDirection {
    TX,
    RX,
    FORGE_TX,
    FORGE_RX,
    INFO,
}

data class ProtocolLogEntry(
    val id: Long,
    val timestampMs: Long,
    val direction: LogDirection,
    val targetLabel: String,
    val crcValid: Boolean?,
    val hexPayload: String,
    val asciiPreview: String,
    val summary: String,
)

data class ActivityDrainStatus(
    val inProgress: Boolean = false,
    val received: Int = 0,
    val expected: Int = 0,
    val lastSyncedCount: Int? = null,
    val lastError: String? = null,
)

data class WatchLiveState(
    val connectionState: BleConnectionState = BleConnectionState.DISCONNECTED,
    val connectedAddress: String? = null,
    val connectedName: String? = null,
    val statusMessage: String = "Ready to pair",
    val deviceInfo: WatchDeviceInfo? = null,
    val ambientTemp: String? = null,
    val alarmState: WatchAlarmState = WatchAlarmState(),
    val alarmLoadedFromWatch: Boolean = false,
    val timersState: WatchTimersState = WatchTimersState(),
    val facesTable: WatchFacesTable = FacesTableCodec.defaultTable(),
    val facesLoadedFromWatch: Boolean = false,
    val weekdayWorldTime: WeekdayWorldTimeState = WeekdayWorldTimeState(),
    val watchConfig: WatchConfigState = WatchConfigState.defaultConfig(),
    val configLoadedFromWatch: Boolean = false,
    val nameTag: String = "OLLEE ",
    val forgeServiceAvailable: Boolean = false,
    val forgeHandshake: ForgeHandshakeReply? = null,
    val lastForgeRxMessage: String? = null,
    val drainStatus: ActivityDrainStatus = ActivityDrainStatus(),
    val lastSyncTimeMs: Long? = null,
)
