package dev.openollee.app.integrations

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.openollee.app.ble.ProtocolLogEntry
import dev.openollee.app.data.ActivitySampleEntity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DataExporter {

    fun exportActivityCsv(context: Context, samples: List<ActivitySampleEntity>): Intent {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "openollee_activity_${timestampTag()}.csv")
        val sb = StringBuilder()
        sb.appendLine("start_epoch_sec,end_epoch_sec,steps,type_flags,health_connect_synced")
        for (s in samples) {
            sb.appendLine("${s.startEpochSec},${s.endEpochSec},${s.steps},${s.typeFlags},${s.syncedToHealthConnect}")
        }
        file.writeText(sb.toString())
        return shareIntent(context, file, "text/csv", "OpenOllee Activity Export")
    }

    fun exportProtocolLogs(context: Context, logs: List<ProtocolLogEntry>): Intent {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "openollee_ble_log_${timestampTag()}.txt")
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("# OpenOllee BLE Protocol Inspector Capture")
        for (entry in logs) {
            val time = fmt.format(Date(entry.timestampMs))
            val crcTag = entry.crcValid?.let { if (it) "CRC_OK" else "CRC_BAD" } ?: "-"
            sb.appendLine("[$time] ${entry.direction.name} ${entry.targetLabel} [$crcTag] ${entry.hexPayload} | ${entry.summary}")
        }
        file.writeText(sb.toString())
        return shareIntent(context, file, "text/plain", "OpenOllee BLE Log Export")
    }

    private fun shareIntent(context: Context, file: File, mimeType: String, title: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun timestampTag(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
}
