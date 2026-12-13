package dev.openollee.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openollee.app.integrations.HealthConnectAvailability
import dev.openollee.app.ui.MainViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ActivityScreen(
    vm: MainViewModel,
    onRequestHealthConnectPermissions: () -> Unit,
) {
    val watch by vm.watchState.collectAsState()
    val samples by vm.activitySamples.collectAsState()
    val prefs by vm.userPrefs.collectAsState()
    val hcAvail by vm.hcAvailability.collectAsState()
    val hcGranted by vm.hcGranted.collectAsState()
    val notes by vm.localNotes.collectAsState()

    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)

    val dailyTotals = remember(samples) {
        samples.groupBy { Instant.ofEpochSecond(it.startEpochSec).atZone(zone).toLocalDate() }
            .mapValues { (_, list) -> list.sumOf { it.steps } }
    }
    val todaySteps = dailyTotals[today] ?: 0
    val goalProgress = (todaySteps.toFloat() / prefs.dailyStepGoal.coerceAtLeast(1)).coerceIn(0f, 1f)

    val last7Days = remember(dailyTotals, today) {
        (6 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            date to (dailyTotals[date] ?: 0)
        }
    }

    var noteTitle by remember { mutableStateOf("") }
    var noteContent by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // Today's Goal Progress & Drain Card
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
                            Text("Today's Steps", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "%,d".format(todaySteps),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            Text(
                                "Goal: %,d steps (${(goalProgress * 100).toInt()}%)".format(prefs.dailyStepGoal),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                progress = { goalProgress },
                                modifier = Modifier.size(68.dp),
                                strokeWidth = 7.dp,
                            )
                            Text("${(goalProgress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    if (watch.drainStatus.inProgress) {
                        val frac = if (watch.drainStatus.expected > 0) {
                            watch.drainStatus.received.toFloat() / watch.drainStatus.expected
                        } else {
                            0f
                        }
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        Text(
                            "Draining ${watch.drainStatus.received}/${watch.drainStatus.expected} records (persisted locally before 0x2D commit)…",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { vm.ble.drainActivityRecords() },
                            enabled = vm.ble.isConnected() && !watch.drainStatus.inProgress,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Sync, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Watch")
                        }
                        OutlinedButton(
                            onClick = { vm.exportActivityCsv() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export CSV")
                        }
                    }
                }
            }
        }

        // 7-Day Activity Bar Chart
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Last 7 Days", style = MaterialTheme.typography.titleMedium)
                    val primaryColor = MaterialTheme.colorScheme.primary
                    val goalColor = MaterialTheme.colorScheme.tertiary
                    val maxSteps = maxOf(prefs.dailyStepGoal, last7Days.maxOfOrNull { it.second } ?: 1000, 100)

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                    ) {
                        val barCount = last7Days.size
                        val slotWidth = size.width / barCount
                        val barWidth = slotWidth * 0.56f
                        val goalY = size.height * (1f - (prefs.dailyStepGoal.toFloat() / maxSteps))

                        drawLine(
                            color = goalColor.copy(alpha = 0.6f),
                            start = Offset(0f, goalY),
                            end = Offset(size.width, goalY),
                            strokeWidth = 2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                        )

                        last7Days.forEachIndexed { idx, (_, steps) ->
                            val frac = (steps.toFloat() / maxSteps).coerceIn(0.03f, 1f)
                            val barHeight = size.height * frac
                            val left = idx * slotWidth + (slotWidth - barWidth) / 2f
                            drawRoundRect(
                                color = if (steps >= prefs.dailyStepGoal) goalColor else primaryColor,
                                topLeft = Offset(left, size.height - barHeight),
                                size = Size(barWidth, barHeight),
                                cornerRadius = CornerRadius(8f, 8f),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val fmt = DateTimeFormatter.ofPattern("EE")
                        last7Days.forEach { (date, steps) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(date.format(fmt), style = MaterialTheme.typography.labelMedium)
                                Text(
                                    if (steps >= 1000) "${steps / 1000}k" else "$steps",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Local Android Health Connect Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Favorite, null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(8.dp))
                        Text("Android Health Connect", style = MaterialTheme.typography.titleMedium)
                    }
                    val statusText = when (hcAvail) {
                        HealthConnectAvailability.UNAVAILABLE -> "Health Connect is not installed on this device."
                        HealthConnectAvailability.UPDATE_REQUIRED -> "Health Connect needs an update to sync steps."
                        HealthConnectAvailability.AVAILABLE ->
                            if (hcGranted) "Connected — local on-device step sync ready." else "Available — grant step permissions to sync locally."
                    }
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    if (hcAvail == HealthConnectAvailability.AVAILABLE) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Auto-push after watch sync")
                            Switch(
                                checked = prefs.autoPushHealthConnect,
                                onCheckedChange = { enabled ->
                                    vm.prefs.update { it.copy(autoPushHealthConnect = enabled) }
                                },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (!hcGranted) {
                                Button(
                                    onClick = onRequestHealthConnectPermissions,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Grant Permissions")
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = { vm.syncToHealthConnect() },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Push Pending Steps Now")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Local Private Databank & Event Log
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Local Databank & Event Log", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Stored 100% locally in Room SQLite. Ready to wire into watch Databank/Event registers once their OAP targets are mapped in the Protocol Inspector.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = noteTitle,
                        onValueChange = { noteTitle = it },
                        label = { Text("Entry title (e.g. ICE Contact / Run split)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = noteContent,
                            onValueChange = { noteContent = it },
                            label = { Text("Details / number") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                vm.addLocalNote(noteTitle, noteContent, "Databank")
                                noteTitle = ""
                                noteContent = ""
                            },
                        ) {
                            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                            Text("Add")
                        }
                    }
                }
            }
        }

        items(notes, key = { it.id }) { note ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(note.title, fontWeight = FontWeight.SemiBold)
                        if (note.content.isNotBlank()) {
                            Text(note.content, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    IconButton(onClick = { vm.deleteLocalNote(note.id) }) {
                        Icon(Icons.Default.Delete, "Delete note")
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
