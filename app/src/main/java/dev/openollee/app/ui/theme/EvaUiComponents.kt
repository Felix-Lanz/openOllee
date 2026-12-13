package dev.openollee.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openollee.app.ble.BleConnectionState
import dev.openollee.app.ble.WatchLiveState
import dev.openollee.app.protocol.WeekdayWorldTimeCodec
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Diagonal NERV-style caution stripe bar inspired by Evangelion UI (ff.bio/ui/evangelion).
 */
@Composable
fun EvaHazardStripe(
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(6.dp),
    stripeColor: Color = MaterialTheme.colorScheme.primary,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
) {
    Canvas(modifier = modifier) {
        drawRect(color = backgroundColor)
        val stripeWidth = 10.dp.toPx()
        val step = stripeWidth * 2f
        val h = size.height
        var x = -h
        while (x < size.width + h) {
            val path = Path().apply {
                moveTo(x, h)
                lineTo(x + h, 0f)
                lineTo(x + h + stripeWidth, 0f)
                lineTo(x + stripeWidth, h)
                close()
            }
            drawPath(path = path, color = stripeColor)
            x += step
        }
    }
}

/**
 * Sharp tactical telemetry status badge (`NOMINAL`, `SYNCING`, `STANDBY`, `ALERT`).
 */
@Composable
fun EvaStatusBadge(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(accent.copy(alpha = 0.14f), RectangleShape)
            .border(1.dp, accent, RectangleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(accent, RectangleShape),
        )
        Text(
            text = label,
            color = accent,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 10.sp,
            letterSpacing = 1.1.sp,
        )
    }
}

/**
 * Corner-bracketed NERV tactical telemetry deck replacing the Casio LCD card
 * when an Evangelion design theme is selected in Settings.
 */
@Composable
fun EvaWatchTelemetryDeck(
    watch: WatchLiveState,
    now: LocalDateTime,
    onPairClick: () -> Unit,
    onReconnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val mint = MaterialTheme.colorScheme.secondary
    val alert = MaterialTheme.colorScheme.error
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val bg = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surfaceVariant

    val isConnected = watch.connectionState == BleConnectionState.CONNECTED
    val (statusTag, statusColor) = when (watch.connectionState) {
        BleConnectionState.CONNECTED -> "NOMINAL" to mint
        BleConnectionState.INITIALIZING,
        BleConnectionState.CONNECTING,
        BleConnectionState.RECONNECTING,
        BleConnectionState.SCANNING -> "SYNCING" to accent
        BleConnectionState.DISCONNECTED -> "STANDBY" to alert
    }

    val dayIndex = (now.dayOfWeek.value - 1).coerceIn(0, 6)
    val weekdayCell = if (watch.weekdayWorldTime.badgeCount > 0) {
        WeekdayWorldTimeCodec.formatBadgeCell(watch.weekdayWorldTime.badgeCount)
    } else {
        watch.weekdayWorldTime.weekdayLabels.getOrElse(dayIndex) { "MO" }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(surface, RectangleShape)
            .border(1.dp, accent.copy(alpha = 0.55f), RectangleShape)
            .evaCornerBrackets(color = accent, bracketLength = 12.dp, strokeWidth = 2.dp),
    ) {
        EvaHazardStripe(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp),
            stripeColor = if (isConnected) accent else alert,
            backgroundColor = bg,
        )

        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header strip: MAGI telemetry ID + status badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "MAGI-01 // ${(watch.connectedName ?: "NO UNIT LINKED").uppercase()}",
                        color = accent,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp,
                        letterSpacing = 1.2.sp,
                    )
                    Text(
                        text = watch.connectedAddress ?: "BLE CHANNEL UNASSIGNED",
                        color = muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 0.8.sp,
                    )
                }
                EvaStatusBadge(label = statusTag, accent = statusColor)
            }

            // CRT telemetry screen with subtle scanlines
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bg, RectangleShape)
                    .border(1.dp, accent.copy(alpha = 0.65f), RectangleShape)
                    .drawBehind {
                        val step = 4.dp.toPx()
                        var y = step
                        while (y < size.height) {
                            drawLine(
                                color = accent.copy(alpha = 0.06f),
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 1f,
                            )
                            y += step
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "DAY:$weekdayCell // ${now.dayOfMonth.toString().padStart(2, '0')}",
                            color = accent,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            letterSpacing = 1.sp,
                        )
                        Text(
                            text = if (watch.alarmState.enabled) "ALM:ACTIVE  SIG:ON" else "ALM:OFF  SIG:RDY",
                            color = if (watch.alarmState.enabled) alert else mint,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            letterSpacing = 0.8.sp,
                        )
                    }

                    Text(
                        text = now.format(DateTimeFormatter.ofPattern("HH:mm:ss")),
                        color = accent,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 38.sp,
                        letterSpacing = 3.sp,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "ID_TAG: [${watch.nameTag}]",
                            color = ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            letterSpacing = 0.8.sp,
                        )
                        watch.deviceInfo?.let { info ->
                            val pct = info.batteryPercent ?: 0
                            val battColor = when {
                                pct >= 40 -> mint
                                pct >= 20 -> accent
                                else -> alert
                            }
                            Text(
                                text = "PWR:${info.batteryPercent ?: "--"}% ${info.batteryVoltsFormatted ?: ""}",
                                color = battColor,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                letterSpacing = 0.6.sp,
                            )
                        }
                    }
                }
            }

            // Segmented power/synchro bar when battery info is available
            watch.deviceInfo?.batteryPercent?.let { pct ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "CELL",
                        color = muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val litSegments = ((pct / 100f) * 16).toInt().coerceIn(0, 16)
                        for (i in 0 until 16) {
                            val segColor = when {
                                i >= litSegments -> accent.copy(alpha = 0.14f)
                                i < 3 -> alert
                                i < 8 -> accent
                                else -> mint
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(7.dp)
                                    .background(segColor, RectangleShape),
                            )
                        }
                    }
                    Text(
                        text = "${pct}%",
                        color = mint,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Footer metadata + controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = watch.statusMessage.uppercase(),
                        color = ink,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                    watch.deviceInfo?.let { info ->
                        Text(
                            text = "HW:${info.hardwareVersion ?: "?"} // FW:${info.firmwareVersion ?: "?"}",
                            color = muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isConnected) {
                        OutlinedButton(onClick = onDisconnectClick) {
                            Text("SEVER LINK")
                        }
                    } else {
                        if (watch.connectedAddress != null) {
                            FilledTonalButton(onClick = onReconnectClick) {
                                Text("RE-SYNC")
                            }
                        }
                        Button(onClick = onPairClick) {
                            Text("LINK")
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.evaCornerBrackets(
    color: Color,
    bracketLength: Dp,
    strokeWidth: Dp,
): Modifier = drawBehind {
    val len = bracketLength.toPx()
    val stroke = strokeWidth.toPx()
    val w = size.width
    val h = size.height
    // Top-left
    drawLine(color, Offset(0f, 0f), Offset(len, 0f), stroke)
    drawLine(color, Offset(0f, 0f), Offset(0f, len), stroke)
    // Top-right
    drawLine(color, Offset(w - len, 0f), Offset(w, 0f), stroke)
    drawLine(color, Offset(w, 0f), Offset(w, len), stroke)
    // Bottom-left
    drawLine(color, Offset(0f, h), Offset(len, h), stroke)
    drawLine(color, Offset(0f, h - len), Offset(0f, h), stroke)
    // Bottom-right
    drawLine(color, Offset(w - len, h), Offset(w, h), stroke)
    drawLine(color, Offset(w, h - len), Offset(w, h), stroke)
}
