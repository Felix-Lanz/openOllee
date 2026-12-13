package dev.openollee.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openollee.app.ble.BleConnectionState
import dev.openollee.app.ble.WatchLiveState
import dev.openollee.app.protocol.NameTagCodec
import dev.openollee.app.protocol.RemoteWatchAction
import dev.openollee.app.protocol.WeekdayWorldTimeCodec
import dev.openollee.app.ui.MainViewModel
import dev.openollee.app.ui.theme.LcdBezel
import dev.openollee.app.ui.theme.LcdScreenBg
import dev.openollee.app.ui.theme.LcdScreenInk
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    vm: MainViewModel,
    onRequestBlePermissions: () -> Unit,
) {
    val watch by vm.watchState.collectAsState()
    val discovered by vm.discoveredWatches.collectAsState()
    val prefs by vm.userPrefs.collectAsState()
    val weather by vm.weather.collectAsState()
    val weatherLoading by vm.weatherLoading.collectAsState()

    var showScanSheet by remember { mutableStateOf(false) }
    var showAllDevices by remember { mutableStateOf(false) }
    var nameTagInput by remember(watch.nameTag) { mutableStateOf(watch.nameTag.trimEnd()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // Retro LCD Watch Hero Card
        item {
            RetroWatchPreviewCard(
                watch = watch,
                onPairClick = {
                    if (!vm.ble.hasScanPermission() || !vm.ble.hasConnectPermission()) {
                        onRequestBlePermissions()
                    } else {
                        showScanSheet = true
                        vm.ble.startScan(includeAllBleDevices = showAllDevices)
                    }
                },
                onReconnectClick = { vm.ble.reconnectSavedWatch() },
                onDisconnectClick = { vm.ble.disconnect(forgetWatch = false) },
            )
        }

        // Quick Sync Actions
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick Sync", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                vm.ble.syncClockAndLocation()
                                vm.emitMessage("Synced time & coordinates to watch")
                            },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Time")
                        }
                        FilledTonalButton(
                            onClick = {
                                vm.ble.refreshAllFromWatch()
                                vm.emitMessage("Refreshing watch state…")
                            },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Read All")
                        }
                    }
                    OutlinedButton(
                        onClick = { vm.ble.drainActivityRecords() },
                        enabled = vm.ble.isConnected() && !watch.drainStatus.inProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (watch.drainStatus.inProgress) {
                                "Draining Steps (${watch.drainStatus.received}/${watch.drainStatus.expected})…"
                            } else {
                                "Sync Activity Steps from Watch"
                            },
                        )
                    }
                }
            }
        }

        // 6-Char Name Tag Editor (0x2F)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Name Tag (0x2F)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "6 ASCII characters shown on the watch when holding ALARM on the Clock face.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = nameTagInput,
                            onValueChange = { raw ->
                                nameTagInput = raw.filter { it.code in 0x20..0x7E }.take(NameTagCodec.MAX_LENGTH)
                            },
                            label = { Text("Up to 6 chars") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                vm.ble.writeNameTag(nameTagInput)
                                vm.emitMessage("Updated Name Tag")
                            },
                            enabled = vm.ble.isConnected(),
                        ) {
                            Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Push")
                        }
                    }
                }
            }
        }

        // Remote Watch Triggers (0x38)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Remote Watch Controls (0x38)", style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RemoteWatchAction.entries.forEach { action ->
                            AssistChip(
                                onClick = { vm.triggerRemote(action) },
                                enabled = vm.ble.isConnected(),
                                label = { Text(action.label) },
                                leadingIcon = if (action == RemoteWatchAction.BACKLIGHT_ON) {
                                    { Icon(Icons.Default.FlashlightOn, null, Modifier.size(16.dp)) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }

        // Strictly Opt-In Open-Meteo Weather Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (prefs.openMeteoEnabled) Icons.Default.WbSunny else Icons.Default.CloudOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Weather (Open-Meteo)", style = MaterialTheme.typography.titleMedium)
                        }
                        if (prefs.openMeteoEnabled) {
                            TextButton(
                                onClick = { vm.fetchWeather(pushToNameTag = false) },
                                enabled = !weatherLoading,
                            ) {
                                Text(if (weatherLoading) "Loading…" else "Refresh")
                            }
                        }
                    }

                    if (!prefs.openMeteoEnabled) {
                        Text(
                            "Offline-only mode active: zero network requests are made. Enable Open-Meteo in Settings → Privacy to fetch a 5-day forecast or push outdoor temperature to your Name Tag.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (weather == null) {
                        Text(
                            "Tap Refresh to fetch a 5-day forecast from Open-Meteo using your local coordinates.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        val w = weather!!
                        val tempStr = w.formatNameTag(prefs.useMetricUnits).trim()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    tempStr,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Text(
                                    "Humidity ${w.humidityPercent}% • ${w.daily.firstOrNull()?.conditionLabel.orEmpty()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FilledTonalButton(
                                onClick = { vm.fetchWeather(pushToNameTag = true) },
                                enabled = vm.ble.isConnected(),
                            ) {
                                Text("Push to Name Tag")
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        w.daily.forEach { day ->
                            val hi = if (prefs.useMetricUnits) "${day.tempMaxC.toInt()}°C" else "${(day.tempMaxC * 9 / 5 + 32).toInt()}°F"
                            val lo = if (prefs.useMetricUnits) "${day.tempMinC.toInt()}°C" else "${(day.tempMinC * 9 / 5 + 32).toInt()}°F"
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(day.date, style = MaterialTheme.typography.labelMedium)
                                Text(day.conditionLabel, style = MaterialTheme.typography.bodySmall)
                                Text("$lo / $hi (${day.precipitationProb}%)", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showScanSheet) {
        ModalBottomSheet(
            onDismissRequest = {
                vm.ble.stopScan()
                showScanSheet = false
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Scan for Ollee Watch", style = MaterialTheme.typography.titleLarge)
                    TextButton(
                        onClick = { vm.ble.startScan(includeAllBleDevices = showAllDevices) },
                    ) {
                        Text("Rescan")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = showAllDevices,
                        onCheckedChange = { checked ->
                            showAllDevices = checked
                            vm.ble.startScan(includeAllBleDevices = checked)
                        },
                    )
                    Text("Show all nearby BLE devices", style = MaterialTheme.typography.bodyMedium)
                }

                if (watch.connectionState == BleConnectionState.SCANNING) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Wake Bluetooth on your watch to advertise…", style = MaterialTheme.typography.bodySmall)
                    }
                }

                if (discovered.isEmpty()) {
                    Text(
                        "No matching devices found yet. Hold the watch button to enable Bluetooth advertising.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.height(260.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(discovered, key = { it.address }) { dev ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        vm.connectWatch(dev)
                                        showScanSheet = false
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column {
                                        Text(dev.name, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            dev.address + if (dev.isLikelyOllee) " • Ollee Match" else if (dev.advertisesNus) " • Nordic UART" else "",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text("${dev.rssi} dBm", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun RetroWatchPreviewCard(
    watch: WatchLiveState,
    onPairClick: () -> Unit,
    onReconnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(1_000L)
        }
    }

    val backlightTint = watch.watchConfig.backlightColorArgb?.let { Color(it) }
        ?: MaterialTheme.colorScheme.primary
    val isConnected = watch.connectionState == BleConnectionState.CONNECTED

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = LcdBezel),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.5.dp,
                brush = Brush.linearGradient(
                    listOf(backlightTint.copy(alpha = 0.7f), MaterialTheme.colorScheme.outline),
                ),
                shape = RoundedCornerShape(20.dp),
            ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Header row: connection pill + battery
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isConnected) Color(0xFF34D399) else Color(0xFFF59E0B)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        watch.connectedName ?: "No Watch Paired",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
                watch.deviceInfo?.let { info ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.BatteryChargingFull,
                            contentDescription = null,
                            tint = Color(0xFF34D399),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "${info.batteryPercent ?: "--"}% (${info.batteryVoltsFormatted ?: "--"})",
                            color = Color(0xFFD1FAE5),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            // Retro Casio-style LCD panel
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                LcdScreenBg,
                                LcdScreenBg.copy(alpha = 0.88f),
                            ),
                        ),
                    )
                    .border(2.dp, Color(0xFF0E1410), RoundedCornerShape(12.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val dayIndex = (now.dayOfWeek.value - 1).coerceIn(0, 6)
                        val weekdayCell = if (watch.weekdayWorldTime.badgeCount > 0) {
                            WeekdayWorldTimeCodec.formatBadgeCell(watch.weekdayWorldTime.badgeCount)
                        } else {
                            watch.weekdayWorldTime.weekdayLabels.getOrElse(dayIndex) { "MO" }
                        }
                        Text(
                            "$weekdayCell  ${now.dayOfMonth.toString().padStart(2, ' ')}",
                            color = LcdScreenInk,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                        Text(
                            if (watch.alarmState.enabled) "ALM  SIG" else "SIG",
                            color = LcdScreenInk.copy(alpha = 0.75f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        now.format(DateTimeFormatter.ofPattern("HH:mm:ss")),
                        color = LcdScreenInk,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 38.sp,
                        letterSpacing = 2.sp,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "TAG: ${watch.nameTag}",
                            color = LcdScreenInk.copy(alpha = 0.8f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                        watch.ambientTemp?.let { temp ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Thermostat, null, tint = LcdScreenInk, modifier = Modifier.size(14.dp))
                                Text(
                                    temp,
                                    color = LcdScreenInk,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            // Metadata & connection controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        watch.statusMessage,
                        color = Color(0xFFCBD5E1),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    watch.deviceInfo?.let { info ->
                        Text(
                            "HW ${info.hardwareVersion ?: "?"} • FW ${info.firmwareVersion ?: "?"}",
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isConnected) {
                        OutlinedButton(onClick = onDisconnectClick) {
                            Icon(Icons.Default.BluetoothConnected, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Disconnect")
                        }
                    } else {
                        if (watch.connectedAddress != null) {
                            FilledTonalButton(onClick = onReconnectClick) {
                                Text("Reconnect")
                            }
                        }
                        Button(onClick = onPairClick) {
                            Icon(
                                if (watch.connectionState == BleConnectionState.SCANNING) {
                                    Icons.Default.BluetoothSearching
                                } else {
                                    Icons.Default.Bluetooth
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Pair")
                        }
                    }
                }
            }
        }
    }
}
