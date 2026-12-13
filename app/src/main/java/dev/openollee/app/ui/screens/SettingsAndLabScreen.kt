package dev.openollee.app.ui.screens

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.openollee.app.alerts.OlleeNotificationListener
import dev.openollee.app.ble.LogDirection
import dev.openollee.app.data.AppDesignTheme
import dev.openollee.app.protocol.ForgeBridgeCodec
import dev.openollee.app.protocol.OlleeTargets
import dev.openollee.app.protocol.WatchConfigState
import dev.openollee.app.protocol.parseHexBytes
import dev.openollee.app.protocol.toHexString
import dev.openollee.app.ui.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsAndLabScreen(vm: MainViewModel) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Watch", "Privacy & Alerts", "Forge", "Inspector")

    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, maxLines = 1) },
                )
            }
        }
        when (selectedTab) {
            0 -> WatchSettingsTab(vm)
            1 -> PrivacyAndAlertsTab(vm)
            2 -> ForgeBridgeTab(vm)
            3 -> ProtocolInspectorTab(vm)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchSettingsTab(vm: MainViewModel) {
    val watch by vm.watchState.collectAsState()
    val prefs by vm.userPrefs.collectAsState()
    var config by remember(watch.watchConfig) { mutableStateOf(watch.watchConfig) }
    var showRawBits by remember { mutableStateOf(false) }

    val colorSwatches = listOf(
        0xFF38BDF8.toInt(),
        0xFF34D399.toInt(),
        0xFFF59E0B.toInt(),
        0xFFEF4444.toInt(),
        0xFFA855F7.toInt(),
        0xFFFFFFFF.toInt(),
        0xFF00FF00.toInt(),
        0xFF2563EB.toInt(),
    )

    val currentArgb = config.backlightColorArgb ?: 0xFF38BDF8.toInt()
    val curR = (currentArgb ushr 16) and 0xFF
    val curG = (currentArgb ushr 8) and 0xFF
    val curB = currentArgb and 0xFF

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // App Design / Theme selector (Casio Retro vs Evangelion UI modes)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("App Design & Theme", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Switch between Casio Retro and NERV Evangelion FUI (inspired by ff.bio/ui/evangelion).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AppDesignTheme.entries.forEach { option ->
                        val selected = prefs.designTheme == option
                        val previewColors = when (option) {
                            AppDesignTheme.CASIO_DEFAULT -> listOf(Color(0xFF0B0F14), Color(0xFF38BDF8), Color(0xFF34D399))
                            AppDesignTheme.EVA_ORIGINAL -> listOf(Color(0xFF060405), Color(0xFFF08724), Color(0xFF5EE39B), Color(0xFFE31C18))
                            AppDesignTheme.EVA_MODERN -> listOf(Color(0xFF09090B), Color(0xFFD5B465), Color(0xFF5A69C4), Color(0xFFE0361C))
                            AppDesignTheme.EVA_MONO -> listOf(Color(0xFF050505), Color(0xFFE5E5E5), Color(0xFF737373))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(if (prefs.designTheme.isEvangelion) 2.dp else 10.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                )
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                    },
                                    shape = RoundedCornerShape(if (prefs.designTheme.isEvangelion) 2.dp else 10.dp),
                                )
                                .clickable {
                                    vm.prefs.update { it.copy(designTheme = option) }
                                    vm.emitMessage("Theme set to ${option.label}")
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = option.label,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                Text(
                                    text = option.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                previewColors.forEach { swatch ->
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .background(swatch)
                                            .border(0.75.dp, Color.White.copy(alpha = 0.5f)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Auto-sleep config (0x32 / 0x33)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("Auto-Sleep (Config 0x33)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Preserves all other firmware config bytes via read-modify-write.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.autoSleepEnabled,
                            onCheckedChange = { enabled ->
                                val period = if (config.autoSleepSeconds in WatchConfigState.ALLOWED_AUTOSLEEP_SECONDS) {
                                    config.autoSleepSeconds
                                } else {
                                    60
                                }
                                config = config.withAutoSleep(enabled, period)
                            },
                        )
                    }

                    Text("Inactivity Timeout", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WatchConfigState.ALLOWED_AUTOSLEEP_SECONDS.forEach { sec ->
                            FilterChip(
                                selected = config.autoSleepSeconds == sec,
                                onClick = { config = config.withAutoSleep(config.autoSleepEnabled, sec) },
                                label = { Text("${sec}s") },
                            )
                        }
                    }

                    Button(
                        onClick = { vm.pushConfig(config) },
                        enabled = vm.ble.isConnected(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Write Config Register (0x33)")
                    }
                }
            }
        }

        // RGB Backlight Color Picker (bytes 8..11 = FF RR GG BB)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("RGB Backlight Color", style = MaterialTheme.typography.titleMedium)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(currentArgb))
                                .border(1.5.dp, Color.White, CircleShape),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        colorSwatches.forEach { argb ->
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (argb == currentArgb) 2.5.dp else 1.dp,
                                        color = if (argb == currentArgb) MaterialTheme.colorScheme.primary else Color.Gray,
                                        shape = CircleShape,
                                    )
                                    .clickable { config = config.withBacklightColorArgb(argb) },
                            )
                        }
                    }
                    Text("R: $curR  G: $curG  B: $curB  (#%06X)".format(currentArgb and 0xFFFFFF), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = curR.toFloat(),
                        onValueChange = { config = config.withBacklightRgb(it.toInt(), curG, curB) },
                        valueRange = 0f..255f,
                    )
                    Slider(
                        value = curG.toFloat(),
                        onValueChange = { config = config.withBacklightRgb(curR, it.toInt(), curB) },
                        valueRange = 0f..255f,
                    )
                    Slider(
                        value = curB.toFloat(),
                        onValueChange = { config = config.withBacklightRgb(curR, curG, it.toInt()) },
                        valueRange = 0f..255f,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { vm.pushConfig(config) },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save Color")
                        }
                        FilledTonalButton(
                            onClick = { vm.ble.flashBacklightAlert(currentArgb) },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FlashlightOn, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Test Flash")
                        }
                    }
                }
            }
        }

        // Power-user Raw 32-bit Config Bitmask Inspector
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
                        Column {
                            Text("Raw Config Bitmask", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "0x%08X (${config.rawBytes.size} bytes)".format(config.settingsBitmask),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Switch(checked = showRawBits, onCheckedChange = { showRawBits = it })
                    }
                    if (showRawBits) {
                        Text(
                            "Hex: ${config.rawBytes.toHexString()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            (0..31).forEach { bit ->
                                FilterChip(
                                    selected = config.isBitSet(bit),
                                    onClick = { config = config.withBit(bit, !config.isBitSet(bit)) },
                                    label = { Text(if (bit == 6) "b6:SLP" else "b$bit", fontFamily = FontFamily.Monospace) },
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun PrivacyAndAlertsTab(vm: MainViewModel) {
    val context = LocalContext.current
    val prefs by vm.userPrefs.collectAsState()
    val notifGranted = remember(context) { OlleeNotificationListener.isPermissionGranted(context) }

    var latInput by remember(prefs.manualLatitude) { mutableStateOf(prefs.manualLatitude.toString()) }
    var lonInput by remember(prefs.manualLongitude) { mutableStateOf(prefs.manualLongitude.toString()) }
    var goalInput by remember(prefs.dailyStepGoal) { mutableStateOf(prefs.dailyStepGoal.toString()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // Privacy Audit Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Privacy-First Companion", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "• Zero Ollee cloud accounts or vendor servers\n" +
                            "• Zero Google Play Services (native Android LocationManager)\n" +
                            "• Zero analytics, ads, or crash trackers\n" +
                            "• Offline-first: network access is completely inert unless you opt in below",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        // Network & General Preferences
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Preferences & Opt-In APIs", style = MaterialTheme.typography.titleMedium)
                    ToggleRow(
                        title = "Opt-in Open-Meteo Weather API",
                        subtitle = "Allows manual forecast fetch from api.open-meteo.com",
                        checked = prefs.openMeteoEnabled,
                        onCheckedChange = { v -> vm.prefs.update { it.copy(openMeteoEnabled = v) } },
                    )
                    ToggleRow(
                        title = "Auto-reconnect paired watch",
                        subtitle = "Keep background BLE service running",
                        checked = prefs.autoReconnect,
                        onCheckedChange = { v -> vm.prefs.update { it.copy(autoReconnect = v) } },
                    )
                    ToggleRow(
                        title = "Auto-sync clock & location on connect",
                        subtitle = "Automatically send 0x23 frame on BLE connect",
                        checked = prefs.autoSyncClockOnConnect,
                        onCheckedChange = { v -> vm.prefs.update { it.copy(autoSyncClockOnConnect = v) } },
                    )
                    ToggleRow(
                        title = "Use Metric Units (°C)",
                        subtitle = "Toggle between Celsius and Fahrenheit",
                        checked = prefs.useMetricUnits,
                        onCheckedChange = { v -> vm.prefs.update { it.copy(useMetricUnits = v) } },
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = goalInput,
                            onValueChange = { goalInput = it.filter(Char::isDigit).take(6) },
                            label = { Text("Daily Step Goal") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                val parsed = goalInput.toIntOrNull()?.coerceIn(500, 100_000) ?: 8000
                                vm.prefs.update { it.copy(dailyStepGoal = parsed) }
                                vm.emitMessage("Daily step goal set to $parsed")
                            },
                        ) {
                            Text("Save")
                        }
                    }
                }
            }
        }

        // Location Card (Native GPS vs Manual)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Coordinates for Sun & Moon (0x23)", style = MaterialTheme.typography.titleMedium)
                    ToggleRow(
                        title = "Use Native Android GPS",
                        subtitle = "Uses platform LocationManager with fallback to manual coordinates",
                        checked = prefs.useNativeGps,
                        onCheckedChange = { v -> vm.prefs.update { it.copy(useNativeGps = v) } },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = latInput,
                            onValueChange = { latInput = it },
                            label = { Text("Latitude") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = lonInput,
                            onValueChange = { lonInput = it },
                            label = { Text("Longitude") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            val lat = latInput.toDoubleOrNull()?.coerceIn(-90.0, 90.0)
                            val lon = lonInput.toDoubleOrNull()?.coerceIn(-180.0, 180.0)
                            if (lat != null && lon != null) {
                                vm.prefs.update { it.copy(manualLatitude = lat, manualLongitude = lon) }
                                vm.emitMessage("Saved manual coordinates ($lat, $lon)")
                            } else {
                                vm.emitMessage("Enter valid decimal latitude/longitude")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Manual Coordinates")
                    }
                }
            }
        }

        // Phone Notification Alerts Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Notifications, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Watch Notification Alerts", style = MaterialTheme.typography.titleMedium)
                    }
                    if (!notifGranted) {
                        Text(
                            "Grant Android Notification Access to enable weekday unread badges or RGB backlight flashes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Open Notification Access Settings")
                        }
                    }
                    ToggleRow(
                        title = "Weekday Slot Unread Badge",
                        subtitle = "Shows unread count (1–11) on Clock weekday slot without clobbering World Time",
                        checked = prefs.notificationBadgeEnabled,
                        onCheckedChange = { v ->
                            vm.prefs.update { it.copy(notificationBadgeEnabled = v) }
                            if (!v) vm.ble.updateNotificationBadge(0)
                        },
                    )
                    ToggleRow(
                        title = "RGB Backlight Alert Flash",
                        subtitle = "Briefly flashes your watch backlight when a notification arrives",
                        checked = prefs.backlightAlertFlashEnabled,
                        onCheckedChange = { v -> vm.prefs.update { it.copy(backlightAlertFlashEnabled = v) } },
                    )
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun ForgeBridgeTab(vm: MainViewModel) {
    val watch by vm.watchState.collectAsState()
    var messageInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Forge Watchface BLE Bridge", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Service UUID: ${OlleeTargets.UUID_FORGE_SERVICE}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (watch.forgeServiceAvailable) {
                            "Status: Forge GATT service detected on connected watch."
                        } else {
                            "Status: Forge GATT service not detected (requires Ollee Forge beta firmware)."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (watch.forgeServiceAvailable) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    watch.forgeHandshake?.let { hs ->
                        Text(
                            "Detected Face: ${hs.faceId} (v${hs.faceVersion}, proto ${hs.protocolVersion})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    watch.lastForgeRxMessage?.let { rx ->
                        Text("Last Forge RX: \"$rx\"", style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = { vm.ble.sendForgeHandshake() },
                        enabled = vm.ble.isConnected() && watch.forgeServiceAvailable,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Send Handshake Query (Q)")
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = messageInput,
                            onValueChange = { raw ->
                                messageInput = raw.filter { it.code in 0x20..0x7E }.take(ForgeBridgeCodec.MAX_FRAME_BYTES)
                            },
                            label = { Text("ASCII frame (≤20 bytes)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                vm.ble.sendForgeMessage(messageInput)
                                messageInput = ""
                            },
                            enabled = vm.ble.isConnected() && watch.forgeServiceAvailable && messageInput.isNotEmpty(),
                        ) {
                            Icon(Icons.Default.Send, null, Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProtocolInspectorTab(vm: MainViewModel) {
    val logs by vm.protocolLogs.collectAsState()
    var targetHex by remember { mutableStateOf("2A") }
    var payloadInput by remember { mutableStateOf("") }
    var asciiMode by remember { mutableStateOf(false) }

    val quickTargets = listOf(0x2A, 0x2B, 0x2C, 0x2E, 0x30, 0x32, 0x35, 0x37, 0x39)
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(8.dp))

        // Interactive Target Probe & Raw Writer
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BugReport, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text("BLE Protocol Inspector", style = MaterialTheme.typography.titleMedium)
                    }
                    Row {
                        IconButton(onClick = { vm.exportProtocolLogs() }) {
                            Icon(Icons.Default.Share, "Export BLE Log")
                        }
                        IconButton(onClick = { vm.ble.clearProtocolLogs() }) {
                            Icon(Icons.Default.ClearAll, "Clear Logs")
                        }
                    }
                }

                Text("Quick Read Probes (02 <target>):", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    quickTargets.forEach { t ->
                        AssistChip(
                            onClick = { vm.ble.sendTargetRead(t) },
                            enabled = vm.ble.isConnected(),
                            label = { Text("0x%02X".format(t), fontFamily = FontFamily.Monospace) },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = targetHex,
                        onValueChange = { targetHex = it.uppercase().filter { c -> c in '0'..'9' || c in 'A'..'F' }.take(2) },
                        label = { Text("Target") },
                        singleLine = true,
                        modifier = Modifier.width(88.dp),
                    )
                    OutlinedTextField(
                        value = payloadInput,
                        onValueChange = { payloadInput = it },
                        label = { Text(if (asciiMode) "ASCII payload" else "Hex payload (empty = read)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = asciiMode,
                        onClick = { asciiMode = !asciiMode },
                        label = { Text(if (asciiMode) "Mode: ASCII" else "Mode: HEX") },
                    )
                    Button(
                        onClick = {
                            val target = targetHex.toIntOrNull(16)
                            if (target == null) {
                                vm.emitMessage("Invalid hex target")
                                return@Button
                            }
                            if (target == OlleeTargets.ENTER_BOOTLOADER) {
                                vm.emitMessage("Blocked 0x21 (enters STM32WB55 OTA bootloader 'boot' screen)")
                                return@Button
                            }
                            if (payloadInput.isBlank()) {
                                vm.ble.sendTargetRead(target)
                            } else if (asciiMode) {
                                vm.ble.sendRawTargetWrite(target, payloadInput.toByteArray(Charsets.US_ASCII))
                            } else {
                                val bytes = payloadInput.parseHexBytes()
                                if (bytes == null) {
                                    vm.emitMessage("Invalid hex bytes")
                                } else {
                                    vm.ble.sendRawTargetWrite(target, bytes)
                                }
                            }
                        },
                        enabled = vm.ble.isConnected(),
                    ) {
                        Text(if (payloadInput.isBlank()) "Send Read" else "Send Frame")
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Live TX/RX Frame Log
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(logs, key = { it.id }) { entry ->
                val dirColor = when (entry.direction) {
                    LogDirection.TX, LogDirection.FORGE_TX -> MaterialTheme.colorScheme.primary
                    LogDirection.RX, LogDirection.FORGE_RX -> MaterialTheme.colorScheme.secondary
                    LogDirection.INFO -> MaterialTheme.colorScheme.tertiary
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "${entry.direction.name} • ${entry.targetLabel}",
                            color = dirColor,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            timeFmt.format(Date(entry.timestampMs)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(entry.summary, style = MaterialTheme.typography.bodySmall)
                    if (entry.hexPayload.isNotEmpty()) {
                        Text(
                            "HEX: ${entry.hexPayload}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "ASC: ${entry.asciiPreview}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
