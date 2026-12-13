package dev.openollee.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.openollee.app.data.ActivitySampleEntity
import dev.openollee.app.data.AppDatabase
import dev.openollee.app.data.AppPreferences
import dev.openollee.app.integrations.HealthConnectManager
import dev.openollee.app.integrations.NativeLocationHelper
import dev.openollee.app.protocol.ActivityRecordsCodec
import dev.openollee.app.protocol.AlarmCodec
import dev.openollee.app.protocol.ClockSyncCodec
import dev.openollee.app.protocol.DeviceInfoCodec
import dev.openollee.app.protocol.FacesTableCodec
import dev.openollee.app.protocol.ForgeBridgeCodec
import dev.openollee.app.protocol.FrameStreamAssembler
import dev.openollee.app.protocol.NameTagCodec
import dev.openollee.app.protocol.OlleeFrame
import dev.openollee.app.protocol.OlleeFrameCodec
import dev.openollee.app.protocol.OlleeTargets
import dev.openollee.app.protocol.RemoteIoCodec
import dev.openollee.app.protocol.RemoteWatchAction
import dev.openollee.app.protocol.TimerCodec
import dev.openollee.app.protocol.TimerStartMode
import dev.openollee.app.protocol.WatchActivityRecord
import dev.openollee.app.protocol.WatchAlarmState
import dev.openollee.app.protocol.WatchConfigCodec
import dev.openollee.app.protocol.WatchConfigState
import dev.openollee.app.protocol.WatchFacesTable
import dev.openollee.app.protocol.WatchTimersState
import dev.openollee.app.protocol.WeekdayWorldTimeCodec
import dev.openollee.app.protocol.toHexString
import dev.openollee.app.protocol.toPrintableAscii
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong

@SuppressLint("MissingPermission")
class OlleeBleManager(
    private val context: Context,
    private val preferences: AppPreferences,
    private val database: AppDatabase,
    private val healthConnect: HealthConnectManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gattQueue = BleGattQueue()
    private val frameAssembler = FrameStreamAssembler()
    private val logSeq = AtomicLong(1L)

    private val bluetoothManager: BluetoothManager?
        get() = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private var activeGatt: BluetoothGatt? = null
    private var nusRxChar: BluetoothGattCharacteristic? = null
    private var nusTxChar: BluetoothGattCharacteristic? = null
    private var forgeRxChar: BluetoothGattCharacteristic? = null
    private var forgeTxChar: BluetoothGattCharacteristic? = null

    private var scanCallback: ScanCallback? = null
    private var showAllDevicesInScan: Boolean = false
    private val reconnectDelaysMs = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L)
    private var reconnectAttempt = 0
    private var userRequestedDisconnect = false

    // Activity drain staging buffer (persisted to Room BEFORE sending 0x2D commit)
    private var drainActive = false
    private var drainExpectedCount = 0
    private val drainBuffer = mutableListOf<WatchActivityRecord>()

    private val _watchState = MutableStateFlow(WatchLiveState())
    val watchState: StateFlow<WatchLiveState> = _watchState.asStateFlow()

    private val _discoveredWatches = MutableStateFlow<List<DiscoveredWatch>>(emptyList())
    val discoveredWatches: StateFlow<List<DiscoveredWatch>> = _discoveredWatches.asStateFlow()

    private val _protocolLogs = MutableStateFlow<List<ProtocolLogEntry>>(emptyList())
    val protocolLogs: StateFlow<List<ProtocolLogEntry>> = _protocolLogs.asStateFlow()

    fun hasScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }

    fun hasConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun startScan(includeAllBleDevices: Boolean = false) {
        stopScan()
        if (!isBluetoothEnabled()) {
            appendInfo("Bluetooth is turned off")
            return
        }
        if (!hasScanPermission()) {
            appendInfo("Bluetooth scan permission required")
            return
        }

        showAllDevicesInScan = includeAllBleDevices
        _discoveredWatches.value = emptyList()
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        val seen = linkedMapOf<String, DiscoveredWatch>()
        var lastEmitMs = 0L

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val rawName = result.scanRecord?.deviceName ?: device.name.orEmpty()
                val serviceUuids = result.scanRecord?.serviceUuids?.map { it.uuid } ?: emptyList()
                val advertisesNus = serviceUuids.any { it == OlleeTargets.UUID_NUS_SERVICE }
                val likelyOllee = rawName.contains("ollee", ignoreCase = true) ||
                    rawName.equals("CRS", ignoreCase = true)

                if (!showAllDevicesInScan && !likelyOllee && !advertisesNus) return

                val isNew = !seen.containsKey(device.address)
                val entry = DiscoveredWatch(
                    address = device.address,
                    name = rawName.ifBlank { "Unnamed BLE Device" },
                    rssi = result.rssi,
                    isLikelyOllee = likelyOllee,
                    advertisesNus = advertisesNus,
                )
                seen[entry.address] = entry
                val nowMs = android.os.SystemClock.uptimeMillis()
                if (isNew || nowMs - lastEmitMs >= 350L) {
                    lastEmitMs = nowMs
                    _discoveredWatches.value = seen.values.sortedWith(
                        compareByDescending<DiscoveredWatch> { it.isLikelyOllee }
                            .thenByDescending { it.advertisesNus }
                            .thenByDescending { it.rssi },
                    )
                }
            }

            override fun onScanFailed(errorCode: Int) {
                appendInfo("BLE scan failed (code $errorCode)")
                _watchState.update {
                    if (it.connectionState == BleConnectionState.SCANNING) {
                        it.copy(connectionState = BleConnectionState.DISCONNECTED, statusMessage = "Scan failed ($errorCode)")
                    } else {
                        it
                    }
                }
            }
        }

        scanCallback = callback
        if (_watchState.value.connectionState == BleConnectionState.DISCONNECTED) {
            _watchState.update {
                it.copy(connectionState = BleConnectionState.SCANNING, statusMessage = "Scanning for Ollee Watch…")
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, callback)
        appendInfo("BLE scan started (showAll=$includeAllBleDevices)")

        mainHandler.postDelayed({ stopScan() }, 12_000L)
    }

    fun stopScan() {
        val cb = scanCallback ?: return
        scanCallback = null
        runCatching { bluetoothAdapter?.bluetoothLeScanner?.stopScan(cb) }
        _watchState.update {
            if (it.connectionState == BleConnectionState.SCANNING) {
                it.copy(connectionState = BleConnectionState.DISCONNECTED, statusMessage = "Scan complete")
            } else {
                it
            }
        }
    }

    fun connect(address: String, name: String? = null) {
        stopScan()
        if (!isBluetoothEnabled()) {
            appendInfo("Cannot connect: Bluetooth is disabled")
            return
        }
        if (!hasConnectPermission()) {
            appendInfo("Cannot connect: BLUETOOTH_CONNECT permission missing")
            return
        }

        userRequestedDisconnect = false
        reconnectAttempt = 0
        mainHandler.removeCallbacksAndMessages(RECONNECT_TOKEN)

        preferences.update {
            it.copy(pairedAddress = address, pairedName = name ?: it.pairedName ?: "Ollee Watch")
        }

        closeGattInternal()
        val adapter = bluetoothAdapter ?: return
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return

        val displayName = name ?: preferences.current.pairedName ?: "Ollee Watch"
        _watchState.update {
            it.copy(
                connectionState = BleConnectionState.CONNECTING,
                connectedAddress = address,
                connectedName = displayName,
                statusMessage = "Connecting to $displayName…",
            )
        }
        appendInfo("Connecting to $displayName ($address)")

        activeGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        OlleeForegroundService.start(context)
    }

    fun reconnectSavedWatch() {
        val addr = preferences.current.pairedAddress ?: return
        connect(addr, preferences.current.pairedName)
    }

    fun disconnect(forgetWatch: Boolean = false) {
        userRequestedDisconnect = true
        mainHandler.removeCallbacksAndMessages(RECONNECT_TOKEN)
        closeGattInternal()
        if (forgetWatch) {
            preferences.update { it.copy(pairedAddress = null, pairedName = null) }
        }
        _watchState.update {
            it.copy(
                connectionState = BleConnectionState.DISCONNECTED,
                connectedAddress = if (forgetWatch) null else it.connectedAddress,
                connectedName = if (forgetWatch) null else it.connectedName,
                statusMessage = if (forgetWatch) "Watch unpaired" else "Disconnected",
                forgeServiceAvailable = false,
                forgeHandshake = null,
            )
        }
        appendInfo(if (forgetWatch) "Watch unpaired & disconnected" else "Disconnected by user")
        OlleeForegroundService.stop(context)
    }

    fun onBluetoothEnabled() {
        if (!userRequestedDisconnect && preferences.current.autoReconnect && preferences.current.pairedAddress != null) {
            reconnectSavedWatch()
        }
    }

    // ---- High-level Ollee Watch commands ----

    fun refreshAllFromWatch() {
        if (!isConnected()) return
        sendTargetRead(OlleeTargets.GET_VERSION)
        sendTargetRead(OlleeTargets.GET_ALARM)
        sendTargetRead(OlleeTargets.GET_TIMERS)
        sendTargetRead(OlleeTargets.GET_CONFIG)
        sendTargetRead(OlleeTargets.GET_WEEKDAYS_WORLD_TIME)
        sendTargetRead(OlleeTargets.GET_FACES)
        sendTargetRead(OlleeTargets.GET_NAME_TAG)
    }

    fun syncClockAndLocation() {
        if (!isConnected()) return
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val offsetSec = zone.rules.getOffset(now).totalSeconds
        val coords = NativeLocationHelper.resolve(context, preferences.current)
        val frame = ClockSyncCodec.buildFrame(
            epochSeconds = now.epochSecond,
            utcOffsetSeconds = offsetSec,
            latitudeDeg = coords.latitude,
            longitudeDeg = coords.longitude,
        )
        enqueueFramedPacket(
            target = OlleeTargets.SET_CLOCK,
            frame = frame,
            summary = "Sync clock + loc (%.3f, %.3f via %s)".format(coords.latitude, coords.longitude, coords.source),
        )
        _watchState.update { it.copy(lastSyncTimeMs = System.currentTimeMillis()) }
    }

    fun writeAlarm(state: WatchAlarmState) {
        _watchState.update { it.copy(alarmState = state) }
        if (!isConnected()) return
        val frame = AlarmCodec.buildWriteFrame(state, playNow = false)
        enqueueFramedPacket(
            target = OlleeTargets.SET_ALARM,
            frame = frame,
            summary = "Write alarm %02d:%02d enabled=%s".format(state.hour, state.minute, state.enabled),
        )
        sendTargetRead(OlleeTargets.GET_ALARM)
    }

    fun previewAlarmChime(state: WatchAlarmState) {
        if (!isConnected()) return
        val frame = AlarmCodec.buildWriteFrame(state, playNow = true)
        enqueueFramedPacket(
            target = OlleeTargets.SET_ALARM,
            frame = frame,
            summary = "Preview chime #${state.chimeId}",
        )
    }

    fun writeTimers(state: WatchTimersState, startMode: TimerStartMode) {
        _watchState.update { it.copy(timersState = state) }
        if (!isConnected()) return
        val frame = TimerCodec.buildWriteFrame(state, startMode)
        enqueueFramedPacket(
            target = OlleeTargets.SET_TIMERS,
            frame = frame,
            summary = "Write timers (${startMode.name}, quick=${TimerCodec.formatDuration(state.quickTimerSeconds)})",
        )
    }

    fun writeFacesTable(table: WatchFacesTable) {
        _watchState.update { it.copy(facesTable = table) }
        if (!isConnected()) return
        val frame = FacesTableCodec.buildWriteFrame(table)
        enqueueFramedPacket(
            target = OlleeTargets.SET_FACES,
            frame = frame,
            summary = "Write faces table (${table.entries.count { it.enabled }}/${table.entries.size} enabled)",
        )
    }

    fun writeWorldTimeOffset(offsetSeconds: Int) {
        val updated = _watchState.value.weekdayWorldTime.copy(worldTimeOffsetSeconds = offsetSeconds)
        _watchState.update { it.copy(weekdayWorldTime = updated) }
        if (!isConnected()) return
        val frame = WeekdayWorldTimeCodec.buildWriteFrame(updated)
        enqueueFramedPacket(
            target = OlleeTargets.SET_WEEKDAYS_WORLD_TIME,
            frame = frame,
            summary = "Write World Time ${WeekdayWorldTimeCodec.formatUtcOffset(offsetSeconds)}",
        )
    }

    fun writeWeekdayLabels(labels: List<String>) {
        val updated = _watchState.value.weekdayWorldTime.copy(weekdayLabels = labels, badgeCount = 0)
        _watchState.update { it.copy(weekdayWorldTime = updated) }
        if (!isConnected()) return
        val frame = WeekdayWorldTimeCodec.buildWriteFrame(updated)
        enqueueFramedPacket(
            target = OlleeTargets.SET_WEEKDAYS_WORLD_TIME,
            frame = frame,
            summary = "Write weekday table (${labels.joinToString("")})",
        )
    }

    fun updateNotificationBadge(count: Int) {
        val clamped = count.coerceAtLeast(0)
        val updated = _watchState.value.weekdayWorldTime.copy(badgeCount = clamped)
        _watchState.update { it.copy(weekdayWorldTime = updated) }
        if (!isConnected()) return
        val frame = WeekdayWorldTimeCodec.buildWriteFrame(updated)
        enqueueFramedPacket(
            target = OlleeTargets.SET_WEEKDAYS_WORLD_TIME,
            frame = frame,
            summary = if (clamped == 0) "Clear notification badge" else "Push notification badge ($clamped)",
        )
    }

    fun writeNameTag(text: String) {
        val sanitized = NameTagCodec.sanitize(text, padToSix = true)
        _watchState.update { it.copy(nameTag = sanitized) }
        if (!isConnected()) return
        val frame = NameTagCodec.buildWriteFrame(sanitized, padToSix = true)
        enqueueFramedPacket(
            target = OlleeTargets.SET_NAME_TAG,
            frame = frame,
            summary = "Set Name Tag \"$sanitized\"",
        )
    }

    fun writeWatchConfig(config: WatchConfigState) {
        _watchState.update { it.copy(watchConfig = config) }
        if (!isConnected()) return
        val frame = WatchConfigCodec.buildWriteFrame(config)
        enqueueFramedPacket(
            target = OlleeTargets.SET_CONFIG,
            frame = frame,
            summary = "Write config (autoSleep=${config.autoSleepEnabled}/${config.autoSleepSeconds}s)",
        )
    }

    fun triggerRemoteAction(action: RemoteWatchAction) {
        if (!isConnected()) return
        val frame = RemoteIoCodec.buildFrame(action)
        enqueueFramedPacket(
            target = OlleeTargets.SET_REMOTE_IO,
            frame = frame,
            summary = "Remote I/O: ${action.label} (${action.b0},${action.b1},${action.b2})",
        )
    }

    /**
     * Hardware-verified alert flash sequence:
     * 1. Apply RGB color to config (`0x33`)
     * 2. Return to Clock face (`0x38 (0,3,0)`) — required because LIGHT only fires on Clock face
     * 3. Trigger Backlight ON (`0x38 (0,0,1)`)
     */
    fun flashBacklightAlert(alertColorArgb: Int) {
        if (!isConnected()) return
        val baseConfig = _watchState.value.watchConfig
        val alertConfig = baseConfig.withBacklightColorArgb(alertColorArgb)
        enqueueFramedPacket(
            target = OlleeTargets.SET_CONFIG,
            frame = WatchConfigCodec.buildWriteFrame(alertConfig),
            summary = "Alert flash RGB #%06X".format(alertColorArgb and 0xFFFFFF),
        )
        enqueueFramedPacket(
            target = OlleeTargets.SET_REMOTE_IO,
            frame = RemoteIoCodec.buildFrame(RemoteWatchAction.RETURN_TO_CLOCK),
            summary = "Alert flash: return to Clock face",
        )
        gattQueue.enqueueDelay(120L)
        enqueueFramedPacket(
            target = OlleeTargets.SET_REMOTE_IO,
            frame = RemoteIoCodec.buildFrame(RemoteWatchAction.BACKLIGHT_ON),
            summary = "Alert flash: trigger backlight",
        )
        // Restore user's normal backlight color after flash completes
        if (baseConfig.supportsRgbBacklight && baseConfig.backlightColorArgb != alertColorArgb) {
            gattQueue.enqueueDelay(1_500L)
            enqueueFramedPacket(
                target = OlleeTargets.SET_CONFIG,
                frame = WatchConfigCodec.buildWriteFrame(baseConfig),
                summary = "Restore normal backlight color",
            )
        }
    }

    fun drainActivityRecords() {
        if (!isConnected() || drainActive) return
        drainActive = true
        drainExpectedCount = 0
        drainBuffer.clear()
        _watchState.update {
            it.copy(drainStatus = ActivityDrainStatus(inProgress = true, received = 0, expected = 0))
        }
        sendTargetRead(OlleeTargets.GET_ACTIVITY_COUNT)
    }

    // ---- Protocol Inspector & Forge Bridge ----

    fun sendTargetRead(target: Int) {
        if (!isConnected()) return
        if ((target and 0xFF) == OlleeTargets.ENTER_BOOTLOADER) {
            appendInfo("Blocked 0x21 (ENTER_BOOTLOADER) to prevent entering OTA 'boot' mode")
            return
        }
        val frame = OlleeFrameCodec.encodeRead(target)
        enqueueFramedPacket(target, frame, "Read ${OlleeTargets.describeTarget(target)}")
    }

    fun sendRawTargetWrite(target: Int, payload: ByteArray) {
        if (!isConnected()) return
        if ((target and 0xFF) == OlleeTargets.ENTER_BOOTLOADER) {
            appendInfo("Blocked 0x21 (ENTER_BOOTLOADER) to prevent entering OTA 'boot' mode")
            return
        }
        val frame = OlleeFrameCodec.encode(target, payload)
        enqueueFramedPacket(target, frame, "Raw write ${OlleeTargets.describeTarget(target)} (${payload.size}B)")
    }

    fun sendForgeHandshake() {
        val rx = forgeRxChar
        if (!isConnected() || rx == null) {
            appendInfo("Forge service not available on current watch")
            return
        }
        gattQueue.enqueueWrite(rx, ForgeBridgeCodec.HANDSHAKE_QUERY)
        appendLog(
            direction = LogDirection.FORGE_TX,
            targetLabel = "FORGE_RX",
            crcValid = null,
            payload = ForgeBridgeCodec.HANDSHAKE_QUERY,
            summary = "Forge handshake query (Q)",
        )
    }

    fun sendForgeMessage(asciiText: String) {
        val rx = forgeRxChar
        if (!isConnected() || rx == null) {
            appendInfo("Forge service not available on current watch")
            return
        }
        val bytes = ForgeBridgeCodec.encodeAsciiFrame(asciiText)
        if (bytes.isEmpty()) return
        gattQueue.enqueueWrite(rx, bytes)
        appendLog(
            direction = LogDirection.FORGE_TX,
            targetLabel = "FORGE_RX",
            crcValid = null,
            payload = bytes,
            summary = "Forge TX \"${bytes.toPrintableAscii()}\"",
        )
    }

    fun clearProtocolLogs() {
        _protocolLogs.value = emptyList()
    }

    fun isConnected(): Boolean =
        _watchState.value.connectionState == BleConnectionState.CONNECTED ||
            _watchState.value.connectionState == BleConnectionState.INITIALIZING

    // ---- Internal GATT callbacks & frame dispatch ----

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt != activeGatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                reconnectAttempt = 0
                frameAssembler.reset()
                gattQueue.attach(gatt)
                _watchState.update {
                    it.copy(
                        connectionState = BleConnectionState.INITIALIZING,
                        statusMessage = "Discovering GATT services…",
                    )
                }
                appendInfo("Connected; discovering services")
                gatt.discoverServices()
            } else {
                appendInfo("Disconnected (status=$status, state=$newState)")
                finishDrainWithError(if (drainActive) "Disconnected mid-sync" else null)
                closeGattInternal()
                if (!userRequestedDisconnect && preferences.current.autoReconnect && preferences.current.pairedAddress != null) {
                    scheduleReconnect()
                } else {
                    _watchState.update {
                        it.copy(
                            connectionState = BleConnectionState.DISCONNECTED,
                            statusMessage = "Disconnected",
                            forgeServiceAvailable = false,
                        )
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt != activeGatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                appendInfo("Service discovery failed ($status)")
                disconnect(forgetWatch = false)
                return
            }

            val nus = gatt.getService(OlleeTargets.UUID_NUS_SERVICE)
            if (nus == null) {
                appendInfo("Nordic UART Service (6e400001) not found on device")
                _watchState.update {
                    it.copy(
                        connectionState = BleConnectionState.DISCONNECTED,
                        statusMessage = "Device does not expose Nordic UART Service",
                    )
                }
                closeGattInternal()
                return
            }

            nusRxChar = nus.getCharacteristic(OlleeTargets.UUID_NUS_RX)
            nusTxChar = nus.getCharacteristic(OlleeTargets.UUID_NUS_TX)
            val forge = gatt.getService(OlleeTargets.UUID_FORGE_SERVICE)
            forgeRxChar = forge?.getCharacteristic(OlleeTargets.UUID_FORGE_RX)
            forgeTxChar = forge?.getCharacteristic(OlleeTargets.UUID_FORGE_TX)

            val forgePresent = forgeRxChar != null
            _watchState.update {
                it.copy(
                    forgeServiceAvailable = forgePresent,
                    statusMessage = "Enabling notifications…",
                )
            }
            appendInfo("NUS ready; Forge service=${if (forgePresent) "detected" else "absent"}")

            nusTxChar?.let { enableNotifications(gatt, it) }
            forgeTxChar?.let { enableNotifications(gatt, it) }

            _watchState.update {
                it.copy(
                    connectionState = BleConnectionState.CONNECTED,
                    statusMessage = "Connected",
                    lastSyncTimeMs = System.currentTimeMillis(),
                )
            }

            // Initial handshake & state hydration sequence
            sendTargetRead(OlleeTargets.GET_VERSION)
            if (preferences.current.autoSyncClockOnConnect) {
                syncClockAndLocation()
            }
            sendTargetRead(OlleeTargets.GET_ALARM)
            sendTargetRead(OlleeTargets.GET_TIMERS)
            sendTargetRead(OlleeTargets.GET_CONFIG)
            sendTargetRead(OlleeTargets.GET_WEEKDAYS_WORLD_TIME)
            sendTargetRead(OlleeTargets.GET_FACES)
            sendTargetRead(OlleeTargets.GET_NAME_TAG)
            if (forgePresent && forgeTxChar != null) {
                sendForgeHandshake()
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (gatt == activeGatt) gattQueue.onOperationCompleted()
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (gatt == activeGatt) gattQueue.onOperationCompleted()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (gatt == activeGatt) handleIncomingNotification(characteristic.uuid, value)
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && gatt == activeGatt) {
                handleIncomingNotification(characteristic.uuid, characteristic.value ?: ByteArray(0))
            }
        }
    }

    private fun enableNotifications(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        gatt.setCharacteristicNotification(characteristic, true)
        val cccd = characteristic.getDescriptor(OlleeTargets.UUID_CCCD) ?: return
        gattQueue.enqueueDescriptorWrite(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
    }

    private fun handleIncomingNotification(charUuid: java.util.UUID, data: ByteArray) {
        if (charUuid == OlleeTargets.UUID_FORGE_TX) {
            val reply = ForgeBridgeCodec.parseHandshakeReply(data)
            val ascii = data.toPrintableAscii()
            appendLog(
                direction = LogDirection.FORGE_RX,
                targetLabel = "FORGE_TX",
                crcValid = null,
                payload = data,
                summary = if (reply != null) {
                    "Forge face detected: ${reply.faceId} v${reply.faceVersion}"
                } else {
                    "Forge RX \"$ascii\""
                },
            )
            _watchState.update {
                it.copy(
                    forgeHandshake = reply ?: it.forgeHandshake,
                    lastForgeRxMessage = ascii,
                )
            }
            return
        }

        val frames = frameAssembler.ingest(data)
        for (frame in frames) {
            dispatchWatchFrame(frame)
        }
    }

    private fun dispatchWatchFrame(frame: OlleeFrame) {
        val targetLabel = OlleeTargets.describeTarget(frame.target)
        appendLog(
            direction = LogDirection.RX,
            targetLabel = targetLabel,
            crcValid = frame.crcValid,
            payload = frame.payload,
            summary = if (frame.crcValid) "Received ${frame.payload.size}B" else "CRC mismatch!",
        )
        if (!frame.crcValid) return

        when (frame.target) {
            OlleeTargets.responseTarget(OlleeTargets.GET_VERSION) -> {
                val info = DeviceInfoCodec.parseVersionReply(frame.payload)
                _watchState.update { it.copy(deviceInfo = info) }
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_NAME_TAG) -> {
                NameTagCodec.parseReadback(frame.payload)?.let { tag ->
                    _watchState.update { it.copy(nameTag = tag) }
                }
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_ALARM) -> {
                AlarmCodec.parseReadback(frame.payload)?.let { parsed ->
                    _watchState.update { it.copy(alarmState = parsed, alarmLoadedFromWatch = true) }
                }
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_TIMERS) -> {
                val existingSlots = _watchState.value.timersState.slotDurationsSeconds
                TimerCodec.parseReadback(frame.payload, preserveSlots = existingSlots)?.let { parsed ->
                    _watchState.update { it.copy(timersState = parsed) }
                }
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_CONFIG) -> {
                WatchConfigCodec.parseReadback(frame.payload)?.let { parsed ->
                    _watchState.update { it.copy(watchConfig = parsed, configLoadedFromWatch = true) }
                }
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_WEEKDAYS_WORLD_TIME) -> {
                val currentBadge = _watchState.value.weekdayWorldTime.badgeCount
                WeekdayWorldTimeCodec.parseReadback(frame.payload, preserveBadgeCount = currentBadge)?.let { parsed ->
                    _watchState.update { it.copy(weekdayWorldTime = parsed) }
                }
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_FACES) -> {
                val table = FacesTableCodec.parse(frame.payload)
                if (table.entries.isNotEmpty()) {
                    _watchState.update { it.copy(facesTable = table, facesLoadedFromWatch = true) }
                }
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_ACTIVITY_COUNT) -> {
                handleActivityCount(frame.payload)
            }

            OlleeTargets.responseTarget(OlleeTargets.GET_ACTIVITY_RECORD) -> {
                handleActivityRecord(frame.payload)
            }
        }
    }

    private fun handleActivityCount(payload: ByteArray) {
        if (!drainActive) return
        val count = ActivityRecordsCodec.parsePendingCount(payload)?.toInt()
        if (count == null) {
            finishDrainWithError("Malformed activity count payload")
            return
        }
        drainExpectedCount = count
        if (count == 0) {
            drainActive = false
            _watchState.update {
                it.copy(
                    drainStatus = ActivityDrainStatus(
                        inProgress = false,
                        received = 0,
                        expected = 0,
                        lastSyncedCount = 0,
                    ),
                )
            }
            appendInfo("Activity sync complete: 0 new records on watch")
            return
        }

        _watchState.update {
            it.copy(drainStatus = ActivityDrainStatus(inProgress = true, received = 0, expected = count))
        }
        sendTargetRead(OlleeTargets.GET_ACTIVITY_RECORD)
    }

    private fun handleActivityRecord(payload: ByteArray) {
        if (!drainActive) return
        val record = ActivityRecordsCodec.parseRecord(payload)
        if (record == null) {
            // Abort without committing 0x2D so watch keeps queue intact
            finishDrainWithError("Invalid activity record length (${payload.size}B)")
            return
        }
        drainBuffer.add(record)
        _watchState.update {
            it.copy(
                drainStatus = ActivityDrainStatus(
                    inProgress = true,
                    received = drainBuffer.size,
                    expected = drainExpectedCount,
                ),
            )
        }

        if (drainBuffer.size < drainExpectedCount) {
            sendTargetRead(OlleeTargets.GET_ACTIVITY_RECORD)
        } else {
            val snapshot = drainBuffer.toList()
            scope.launch {
                val entities = snapshot.map { r ->
                    ActivitySampleEntity(
                        startEpochSec = r.startEpochSeconds,
                        endEpochSec = r.endEpochSeconds,
                        steps = r.steps.toInt(),
                        typeFlags = r.typeFlags,
                        syncedToHealthConnect = false,
                    )
                }
                val persisted = runCatching {
                    database.activityDao().upsertAll(entities)
                    true
                }.getOrDefault(false)

                if (persisted) {
                    // Safe to commit & clear watch queue now that Room write succeeded
                    sendTargetRead(OlleeTargets.COMMIT_ACTIVITY)
                    drainActive = false
                    drainBuffer.clear()
                    _watchState.update {
                        it.copy(
                            drainStatus = ActivityDrainStatus(
                                inProgress = false,
                                received = snapshot.size,
                                expected = snapshot.size,
                                lastSyncedCount = snapshot.size,
                            ),
                            lastSyncTimeMs = System.currentTimeMillis(),
                        )
                    }
                    appendInfo("Persisted ${snapshot.size} activity records and committed 0x2D")

                    if (preferences.current.autoPushHealthConnect) {
                        val hcRes = healthConnect.syncPendingSteps(database.activityDao())
                        if (hcRes.pushedRecords > 0) {
                            appendInfo("Pushed ${hcRes.totalStepsPushed} steps (${hcRes.pushedRecords} records) to Health Connect")
                        }
                    }
                } else {
                    finishDrainWithError("Failed to persist records locally; watch queue NOT cleared")
                }
            }
        }
    }

    private fun finishDrainWithError(error: String?) {
        drainActive = false
        drainExpectedCount = 0
        drainBuffer.clear()
        if (error != null) {
            _watchState.update {
                it.copy(drainStatus = it.drainStatus.copy(inProgress = false, lastError = error))
            }
            appendInfo("Activity sync aborted: $error")
        }
    }

    private fun enqueueFramedPacket(target: Int, frame: ByteArray, summary: String) {
        val rx = nusRxChar ?: return
        val payload = if (frame.size > 8) frame.copyOfRange(8, frame.size) else ByteArray(0)
        appendLog(
            direction = LogDirection.TX,
            targetLabel = OlleeTargets.describeTarget(target),
            crcValid = true,
            payload = payload,
            summary = summary,
        )
        for (chunk in OlleeFrameCodec.splitChunks(frame)) {
            gattQueue.enqueueWrite(rx, chunk)
        }
    }

    private fun scheduleReconnect() {
        val addr = preferences.current.pairedAddress ?: return
        val delay = reconnectDelaysMs[reconnectAttempt.coerceAtMost(reconnectDelaysMs.lastIndex)]
        reconnectAttempt++
        _watchState.update {
            it.copy(
                connectionState = BleConnectionState.RECONNECTING,
                statusMessage = "Reconnecting in ${delay / 1000}s…",
            )
        }
        mainHandler.postAtTime(
            {
                if (!userRequestedDisconnect && preferences.current.autoReconnect) {
                    connect(addr, preferences.current.pairedName)
                }
            },
            RECONNECT_TOKEN,
            android.os.SystemClock.uptimeMillis() + delay,
        )
    }

    private fun closeGattInternal() {
        gattQueue.clear()
        nusRxChar = null
        nusTxChar = null
        forgeRxChar = null
        forgeTxChar = null
        runCatching { activeGatt?.close() }
        activeGatt = null
    }

    private fun appendInfo(message: String) {
        appendLog(LogDirection.INFO, "SYSTEM", null, ByteArray(0), message)
    }

    private fun appendLog(
        direction: LogDirection,
        targetLabel: String,
        crcValid: Boolean?,
        payload: ByteArray,
        summary: String,
    ) {
        val entry = ProtocolLogEntry(
            id = logSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            direction = direction,
            targetLabel = targetLabel,
            crcValid = crcValid,
            hexPayload = payload.toHexString(),
            asciiPreview = payload.toPrintableAscii(),
            summary = summary,
        )
        _protocolLogs.update { current -> (listOf(entry) + current).take(MAX_LOG_ENTRIES) }
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 250
        private val RECONNECT_TOKEN = Any()
    }
}
