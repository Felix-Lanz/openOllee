package dev.openollee.app.protocol

/**
 * Unified codec for the shared `0x34` (write) / `0x35` (read -> `0x55`) register:
 * - Bytes `0..3`: big-endian signed int32 World Time UTC offset in seconds
 * - Bytes `4..17`: 14 ASCII chars = 7 two-character weekday/badge cells (Mon..Sun)
 *
 * Always composes the full 18-byte payload so badge updates never clobber World Time and vice versa.
 */
data class WeekdayWorldTimeState(
    val worldTimeOffsetSeconds: Int = 0,
    val weekdayLabels: List<String> = DEFAULT_WEEKDAYS,
    val badgeCount: Int = 0,
) {
    companion object {
        val DEFAULT_WEEKDAYS = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
        const val MAX_OFFSET_SECONDS = 64_800 // ±18 hours
    }
}

object WeekdayWorldTimeCodec {
    private const val HEADER_SIZE = 4
    private const val SLOT_COUNT = 7
    private const val CHARS_PER_SLOT = 2
    private const val TEXT_SIZE = SLOT_COUNT * CHARS_PER_SLOT
    private const val TOTAL_SIZE = HEADER_SIZE + TEXT_SIZE

    /**
     * Right digit of the 2-char weekday slot garbles most digits except 0/1 on the physical LCD,
     * so 1..9 render as `"N "` (trailing space), 10..11 render as `"10"`/`"11"`, and 12+ cap at `"11"`.
     */
    fun formatBadgeCell(count: Int): String = when {
        count <= 0 -> "  "
        count <= 9 -> "$count "
        count <= 11 -> count.toString()
        else -> "11"
    }

    fun encodePayload(state: WeekdayWorldTimeState): ByteArray {
        require(state.weekdayLabels.size == SLOT_COUNT) { "Expected $SLOT_COUNT weekday labels" }
        val offset = state.worldTimeOffsetSeconds.coerceIn(
            -WeekdayWorldTimeState.MAX_OFFSET_SECONDS,
            WeekdayWorldTimeState.MAX_OFFSET_SECONDS,
        )
        val out = ByteArray(TOTAL_SIZE)
        out[0] = ((offset ushr 24) and 0xFF).toByte()
        out[1] = ((offset ushr 16) and 0xFF).toByte()
        out[2] = ((offset ushr 8) and 0xFF).toByte()
        out[3] = (offset and 0xFF).toByte()

        val cells = if (state.badgeCount > 0) {
            val badge = formatBadgeCell(state.badgeCount)
            List(SLOT_COUNT) { badge }
        } else {
            state.weekdayLabels.map { raw ->
                val ascii = raw.filter { it.code in 0x20..0x7E }.take(CHARS_PER_SLOT)
                ascii.padEnd(CHARS_PER_SLOT, ' ')
            }
        }

        val textBytes = cells.joinToString("").toByteArray(Charsets.US_ASCII)
        System.arraycopy(textBytes, 0, out, HEADER_SIZE, TEXT_SIZE)
        return out
    }

    fun buildWriteFrame(state: WeekdayWorldTimeState): ByteArray =
        OlleeFrameCodec.encode(OlleeTargets.SET_WEEKDAYS_WORLD_TIME, encodePayload(state))

    fun parseReadback(payload: ByteArray, preserveBadgeCount: Int = 0): WeekdayWorldTimeState? {
        if (payload.size < HEADER_SIZE) return null
        val rawOffset = ((payload[0].toInt() and 0xFF) shl 24) or
            ((payload[1].toInt() and 0xFF) shl 16) or
            ((payload[2].toInt() and 0xFF) shl 8) or
            (payload[3].toInt() and 0xFF)
        val validOffset = rawOffset.takeIf {
            it in -WeekdayWorldTimeState.MAX_OFFSET_SECONDS..WeekdayWorldTimeState.MAX_OFFSET_SECONDS
        } ?: 0

        val labels = if (payload.size >= TOTAL_SIZE) {
            val ascii = String(payload, HEADER_SIZE, TEXT_SIZE, Charsets.US_ASCII)
            (0 until SLOT_COUNT).map { idx -> ascii.substring(idx * 2, idx * 2 + 2) }
        } else {
            WeekdayWorldTimeState.DEFAULT_WEEKDAYS
        }

        return WeekdayWorldTimeState(
            worldTimeOffsetSeconds = validOffset,
            weekdayLabels = labels,
            badgeCount = preserveBadgeCount,
        )
    }

    fun formatUtcOffset(offsetSeconds: Int): String {
        val sign = if (offsetSeconds >= 0) "+" else "-"
        val abs = kotlin.math.abs(offsetSeconds)
        val hours = abs / 3600
        val mins = (abs % 3600) / 60
        return "UTC%s%02d:%02d".format(sign, hours, mins)
    }
}
