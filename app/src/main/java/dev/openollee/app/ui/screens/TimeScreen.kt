package dev.openollee.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VolumeUp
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openollee.app.protocol.AlarmCodec
import dev.openollee.app.protocol.TimerCodec
import dev.openollee.app.protocol.TimerStartMode
import dev.openollee.app.protocol.WatchTimersState
import dev.openollee.app.protocol.WeekdayWorldTimeCodec
import dev.openollee.app.protocol.WeekdayWorldTimeState
import dev.openollee.app.ui.MainViewModel
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
fun TimeScreen(vm: MainViewModel) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Alarms", "Timers", "World Time")

    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title) },
                )
            }
        }
        when (selectedTab) {
            0 -> AlarmsTab(vm)
            1 -> TimersTab(vm)
            2 -> WorldTimeTab(vm)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmsTab(vm: MainViewModel) {
    val watch by vm.watchState.collectAsState()
    var alarm by remember(watch.alarmState) { mutableStateOf(watch.alarmState) }
    val dayNames = listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 7 to "S")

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
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("Daily Alarm (0x25)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "%02d:%02d".format(alarm.hour, alarm.minute),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Switch(
                            checked = alarm.enabled,
                            onCheckedChange = { alarm = alarm.copy(enabled = it) },
                        )
                    }

                    // Hour / Minute adjusters
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Hour", style = MaterialTheme.typography.labelMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { alarm = alarm.copy(hour = (alarm.hour + 23) % 24) }) {
                                    Icon(Icons.Default.Remove, "Hour -")
                                }
                                Text("%02d".format(alarm.hour), fontFamily = FontFamily.Monospace, fontSize = 20.sp)
                                IconButton(onClick = { alarm = alarm.copy(hour = (alarm.hour + 1) % 24) }) {
                                    Icon(Icons.Default.Add, "Hour +")
                                }
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Minute", style = MaterialTheme.typography.labelMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { alarm = alarm.copy(minute = (alarm.minute + 59) % 60) }) {
                                    Icon(Icons.Default.Remove, "Min -")
                                }
                                Text("%02d".format(alarm.minute), fontFamily = FontFamily.Monospace, fontSize = 20.sp)
                                IconButton(onClick = { alarm = alarm.copy(minute = (alarm.minute + 1) % 60) }) {
                                    Icon(Icons.Default.Add, "Min +")
                                }
                            }
                        }
                    }

                    // Repeat weekdays
                    Text("Repeat Days", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        dayNames.forEach { (isoDay, label) ->
                            FilterChip(
                                selected = alarm.isDayActive(isoDay),
                                onClick = { alarm = alarm.withDayToggled(isoDay) },
                                label = { Text(label) },
                            )
                        }
                    }

                    // Snooze settings
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Snooze (${alarm.snoozeMinutes} min)")
                        Switch(
                            checked = alarm.snoozeEnabled,
                            onCheckedChange = { alarm = alarm.copy(snoozeEnabled = it) },
                        )
                    }
                    if (alarm.snoozeEnabled) {
                        Slider(
                            value = alarm.snoozeMinutes.toFloat(),
                            onValueChange = { alarm = alarm.copy(snoozeMinutes = it.toInt()) },
                            valueRange = 1f..30f,
                            steps = 28,
                        )
                    }

                    // Chime selector + instant preview
                    Text("Chime Melody", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AlarmCodec.CHIME_NAMES.forEachIndexed { id, name ->
                            FilterChip(
                                selected = alarm.chimeId == id,
                                onClick = { alarm = alarm.copy(chimeId = id) },
                                label = { Text(name) },
                            )
                        }
                    }

                    if (alarm.chimeId == AlarmCodec.EVANGELION_CHIME_ID) {
                        Text(
                            "Plays \"A Cruel Angel's Thesis\" (piezo synth) on the phone. Watch firmware plays its built-in Chime #1 since custom melodies cannot be uploaded over BLE.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { vm.previewChime(alarm) },
                            enabled = vm.ble.isConnected() || alarm.chimeId == AlarmCodec.EVANGELION_CHIME_ID,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.VolumeUp, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (alarm.chimeId == AlarmCodec.EVANGELION_CHIME_ID) "Play Eva Intro" else "Test Chime")
                        }
                        Button(
                            onClick = { vm.pushAlarm(alarm) },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save to Watch")
                        }
                    }
                }
            }
        }

        // Hourly chime active window (24-bit mask)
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
                            Text("Hourly Signal Chime", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Select which hours (00–23) beep on the hour.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = alarm.hourlyChimeEnabled,
                            onCheckedChange = { alarm = alarm.copy(hourlyChimeEnabled = it) },
                        )
                    }
                    if (alarm.hourlyChimeEnabled) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            (0..23).forEach { h ->
                                FilterChip(
                                    selected = alarm.isHourlyHourActive(h),
                                    onClick = { alarm = alarm.withHourlyHourToggled(h) },
                                    label = { Text("%02d".format(h), fontFamily = FontFamily.Monospace) },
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
private fun TimersTab(vm: MainViewModel) {
    val watch by vm.watchState.collectAsState()
    val presets by vm.timerPresets.collectAsState()

    var quickMinutesInput by remember(watch.timersState.quickTimerSeconds) {
        mutableStateOf((watch.timersState.quickTimerSeconds / 60).toString())
    }
    var quickSecondsInput by remember(watch.timersState.quickTimerSeconds) {
        mutableStateOf((watch.timersState.quickTimerSeconds % 60).toString())
    }
    var slotDurations by remember(watch.timersState.slotDurationsSeconds) {
        mutableStateOf(watch.timersState.slotDurationsSeconds)
    }
    var slotLabels by remember { mutableStateOf(List(10) { idx -> "Interval ${idx + 1}" }) }
    var presetName by remember { mutableStateOf("") }

    fun buildCurrentState(): WatchTimersState {
        val m = quickMinutesInput.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val s = quickSecondsInput.toIntOrNull()?.coerceIn(0, 59) ?: 0
        return WatchTimersState(
            quickTimerSeconds = m * 60 + s,
            slotDurationsSeconds = slotDurations,
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // Quick Timer Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick Countdown Timer (0x26)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = quickMinutesInput,
                            onValueChange = { quickMinutesInput = it.filter(Char::isDigit).take(4) },
                            label = { Text("Minutes") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = quickSecondsInput,
                            onValueChange = { quickSecondsInput = it.filter(Char::isDigit).take(2) },
                            label = { Text("Seconds") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { vm.pushTimers(buildCurrentState(), TimerStartMode.START_SINGLE) },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Start Single")
                        }
                        FilledTonalButton(
                            onClick = { vm.pushTimers(buildCurrentState(), TimerStartMode.SAVE) },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save Only")
                        }
                    }
                }
            }
        }

        // 10-Slot Interval Timer Editor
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
                        Text("10 Interval Slots", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = { vm.pushTimers(buildCurrentState(), TimerStartMode.START_INTERVAL) },
                            enabled = vm.ble.isConnected(),
                        ) {
                            Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Start Interval")
                        }
                    }

                    slotDurations.forEachIndexed { idx, sec ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("#${idx + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(26.dp))
                            OutlinedTextField(
                                value = slotLabels[idx],
                                onValueChange = { txt ->
                                    slotLabels = slotLabels.toMutableList().also { it[idx] = txt }
                                },
                                label = { Text("Label") },
                                singleLine = true,
                                modifier = Modifier.weight(1.3f),
                            )
                            OutlinedTextField(
                                value = if (sec == 0) "" else sec.toString(),
                                onValueChange = { raw ->
                                    val parsed = raw.filter(Char::isDigit).toIntOrNull() ?: 0
                                    slotDurations = slotDurations.toMutableList().also { it[idx] = parsed }
                                },
                                label = { Text("Sec") },
                                singleLine = true,
                                modifier = Modifier.weight(0.9f),
                            )
                        }
                    }

                    // Save as local preset
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = presetName,
                            onValueChange = { presetName = it },
                            label = { Text("Preset name (e.g. Pomodoro / HIIT)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                vm.saveTimerPreset(presetName, buildCurrentState(), slotLabels)
                                presetName = ""
                            },
                        ) {
                            Icon(Icons.Default.Save, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save")
                        }
                    }
                }
            }
        }

        // Saved Local Presets
        if (presets.isNotEmpty()) {
            item { Text("Saved Timer Presets", style = MaterialTheme.typography.titleMedium) }
            items(presets, key = { it.id }) { preset ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(preset.name, fontWeight = FontWeight.SemiBold)
                            val nonZero = preset.durations().filter { it > 0 }
                            Text(
                                "Quick ${TimerCodec.formatDuration(preset.quickTimerSeconds)} • ${nonZero.size} interval slots",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                quickMinutesInput = (preset.quickTimerSeconds / 60).toString()
                                quickSecondsInput = (preset.quickTimerSeconds % 60).toString()
                                slotDurations = preset.durations()
                                slotLabels = preset.labels()
                                vm.emitMessage("Loaded preset \"${preset.name}\"")
                            },
                        ) {
                            Text("Load")
                        }
                        IconButton(onClick = { vm.deleteTimerPreset(preset.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete preset")
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorldTimeTab(vm: MainViewModel) {
    val watch by vm.watchState.collectAsState()
    val wt = watch.weekdayWorldTime
    var offsetMinutes by remember(wt.worldTimeOffsetSeconds) {
        mutableIntStateOf(wt.worldTimeOffsetSeconds / 60)
    }
    var weekdayLabels by remember(wt.weekdayLabels) { mutableStateOf(wt.weekdayLabels) }

    val presets = listOf(
        "UTC-8 (LA)" to -8 * 60,
        "UTC-5 (NYC)" to -5 * 60,
        "UTC+0 (LON)" to 0,
        "UTC+1 (BER)" to 60,
        "UTC+5:30 (IND)" to 330,
        "UTC+8 (SGP)" to 480,
        "UTC+9 (TYO)" to 540,
        "UTC+10 (SYD)" to 600,
    )

    val worldTimeFormatted = remember(offsetMinutes) {
        val zoneOffset = ZoneOffset.ofTotalSeconds(offsetMinutes * 60)
        Instant.now().atOffset(zoneOffset).format(DateTimeFormatter.ofPattern("HH:mm (EEE)"))
    }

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
                    Text("World Time Offset (0x34/0x35)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${WeekdayWorldTimeCodec.formatUtcOffset(offsetMinutes * 60)}  •  $worldTimeFormatted",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Slider(
                        value = offsetMinutes.toFloat(),
                        onValueChange = { raw ->
                            // Snap to 30-minute increments
                            offsetMinutes = ((raw / 30f).toInt() * 30).coerceIn(-720, 840)
                        },
                        valueRange = -720f..840f,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        presets.forEach { (label, mins) ->
                            FilterChip(
                                selected = offsetMinutes == mins,
                                onClick = { offsetMinutes = mins },
                                label = { Text(label) },
                            )
                        }
                    }
                    Button(
                        onClick = {
                            vm.ble.writeWorldTimeOffset(offsetMinutes * 60)
                            vm.emitMessage("Updated World Time offset")
                        },
                        enabled = vm.ble.isConnected(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Push World Time to Watch")
                    }
                }
            }
        }

        // Weekday 2-char labels (preserves World Time offset!)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Weekday Labels (7 × 2 ASCII)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Shares register 0x34 with World Time. OpenOllee always writes both halves together so your timezone is never reset.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        weekdayLabels.forEachIndexed { idx, cell ->
                            OutlinedTextField(
                                value = cell,
                                onValueChange = { raw ->
                                    val clean = raw.uppercase().filter { it.code in 0x20..0x7E }.take(2)
                                    weekdayLabels = weekdayLabels.toMutableList().also { it[idx] = clean }
                                },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { weekdayLabels = WeekdayWorldTimeState.DEFAULT_WEEKDAYS },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Reset MO–SU")
                        }
                        Button(
                            onClick = {
                                vm.ble.writeWeekdayLabels(weekdayLabels.map { it.padEnd(2, ' ') })
                                vm.emitMessage("Updated weekday labels")
                            },
                            enabled = vm.ble.isConnected(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Push Labels")
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
