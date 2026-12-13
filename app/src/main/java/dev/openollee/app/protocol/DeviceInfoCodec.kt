package dev.openollee.app.protocol

import kotlin.math.roundToInt

/**
 * Decodes `0x4A` (reply to `0x2A` GET_VERSION) and `0x4E` (reply to `0x2E` GET_AMBIENT_TEMP).
 */
data class WatchDeviceInfo(
    val hardwareVersion: String?,
    val firmwareVersion: String?,
    val batteryMillivolts: Int?,
) {
    /**
     * Coin-cell CR2016/CR2025 linear estimate: 2400 mV ≈ 0%, 3000 mV ≈ 100%.
     */
    val batteryPercent: Int?
        get() = batteryMillivolts?.let { mv ->
            (((mv - 2400) / 600.0) * 100.0).roundToInt().coerceIn(0, 100)
        }

    val batteryVoltsFormatted: String?
        get() = batteryMillivolts?.let { "%.2f V".format(it / 1000.0) }
}

object DeviceInfoCodec {
    private const val HW_OFFSET = 8
    private const val FW_OFFSET = 16
    private const val VERSION_FIELD_LEN = 8
    private const val VOLTAGE_OFFSET = 34

    fun parseVersionReply(payload: ByteArray): WatchDeviceInfo {
        val hw = extractAscii(payload, HW_OFFSET, VERSION_FIELD_LEN)
        val fw = extractAscii(payload, FW_OFFSET, VERSION_FIELD_LEN)
        val mv = if (payload.size >= VOLTAGE_OFFSET + 2) {
            ((payload[VOLTAGE_OFFSET].toInt() and 0xFF) shl 8) or
                (payload[VOLTAGE_OFFSET + 1].toInt() and 0xFF)
        } else {
            null
        }
        return WatchDeviceInfo(
            hardwareVersion = hw,
            firmwareVersion = fw,
            batteryMillivolts = mv,
        )
    }

    fun parseAmbientTemp(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val text = payload.toString(Charsets.US_ASCII).trim()
        return text.ifEmpty { null }
    }

    private fun extractAscii(bytes: ByteArray, offset: Int, len: Int): String? {
        if (bytes.size < offset + len) return null
        for (i in offset until offset + len) {
            val b = bytes[i].toInt() and 0xFF
            if (b !in 0x20..0x7E) return null
        }
        return String(bytes, offset, len, Charsets.US_ASCII).trim()
    }
}

/**
 * Encodes `0x23` SET_CLOCK (20-byte all-little-endian payload).
 */
object ClockSyncCodec {
    private const val PAYLOAD_SIZE = 20
    private const val TRAILER_FLAG = 0x0003
    private const val TRAILER_WORD = 0xFFFF

    fun encodePayload(
        epochSeconds: Long,
        utcOffsetSeconds: Int,
        latitudeDeg: Double,
        longitudeDeg: Double,
    ): ByteArray {
        val latMilli = (latitudeDeg * 1000.0).toInt()
        val lonMilli = (longitudeDeg * 1000.0).toInt()
        return encodePayloadMilliDeg(epochSeconds, utcOffsetSeconds, latMilli, lonMilli)
    }

    fun encodePayloadMilliDeg(
        epochSeconds: Long,
        utcOffsetSeconds: Int,
        latMilliDeg: Int,
        lonMilliDeg: Int,
    ): ByteArray {
        val out = ByteArray(PAYLOAD_SIZE)
        writeLe32(out, 0, epochSeconds.toInt())
        writeLe32(out, 4, utcOffsetSeconds)
        writeLe32(out, 8, latMilliDeg)
        writeLe32(out, 12, lonMilliDeg)
        writeLe16(out, 16, TRAILER_FLAG)
        writeLe16(out, 18, TRAILER_WORD)
        return out
    }

    fun buildFrame(
        epochSeconds: Long,
        utcOffsetSeconds: Int,
        latitudeDeg: Double,
        longitudeDeg: Double,
    ): ByteArray = OlleeFrameCodec.encode(
        target = OlleeTargets.SET_CLOCK,
        payload = encodePayload(epochSeconds, utcOffsetSeconds, latitudeDeg, longitudeDeg),
    )

    private fun writeLe32(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeLe16(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }
}
