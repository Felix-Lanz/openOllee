package dev.openollee.app.protocol

/**
 * Countdown & 10-slot interval timer codec (`0x26` write -> `0x46`, `0x2C` read -> `0x4C`).
 *
 * Write payload (44 bytes):
 * - Header (4 bytes): `[quickHours, quickMinutes, quickSeconds, startMode]`
 * - Slots (40 bytes): 10 × LE uint32 duration in seconds (`0` = empty slot)
 */
enum class TimerStartMode(val wireByte: Int) {
    SAVE(0x00),
    START_SINGLE(0x01),
    START_INTERVAL(0x02),
}

data class WatchTimersState(
    val quickTimerSeconds: Int = 300,
    val slotDurationsSeconds: List<Int> = List(SLOT_COUNT) { 0 },
) {
    companion object {
        const val SLOT_COUNT = 10
        const val MAX_SLOT_SECONDS = 359_999 // 99h 59m 59s
    }
}

object TimerCodec {
    private const val HEADER_LEN = 4
    private const val PAYLOAD_LEN = HEADER_LEN + WatchTimersState.SLOT_COUNT * 4

    fun encodePayload(
        state: WatchTimersState,
        startMode: TimerStartMode = TimerStartMode.SAVE,
    ): ByteArray {
        require(state.slotDurationsSeconds.size == WatchTimersState.SLOT_COUNT) {
            "Expected ${WatchTimersState.SLOT_COUNT} timer slots"
        }
        require(state.quickTimerSeconds >= 0) { "Quick timer seconds must be >= 0" }

        val out = ByteArray(PAYLOAD_LEN)
        val hours = (state.quickTimerSeconds / 3600).coerceAtMost(0xFF)
        val minutes = (state.quickTimerSeconds % 3600) / 60
        val seconds = state.quickTimerSeconds % 60
        out[0] = hours.toByte()
        out[1] = minutes.toByte()
        out[2] = seconds.toByte()
        out[3] = startMode.wireByte.toByte()

        state.slotDurationsSeconds.forEachIndexed { index, rawSec ->
            val sec = rawSec.coerceIn(0, WatchTimersState.MAX_SLOT_SECONDS)
            val base = HEADER_LEN + index * 4
            out[base] = (sec and 0xFF).toByte()
            out[base + 1] = ((sec ushr 8) and 0xFF).toByte()
            out[base + 2] = ((sec ushr 16) and 0xFF).toByte()
            out[base + 3] = ((sec ushr 24) and 0xFF).toByte()
        }
        return out
    }

    fun buildWriteFrame(
        state: WatchTimersState,
        startMode: TimerStartMode = TimerStartMode.SAVE,
    ): ByteArray = OlleeFrameCodec.encode(OlleeTargets.SET_TIMERS, encodePayload(state, startMode))

    /**
     * Parses `0x4C` (`GET_TIMERS`) readback.
     * Hardware firmware (`00.01.11`) returns only the 4-byte quick-timer header (`[h, m, s, 0]`)
     * without the 10 interval slots; when those bytes are absent, [preserveSlots] keeps the
     * app's existing interval slot configuration intact instead of wiping it to zeros.
     */
    fun parseReadback(
        payload: ByteArray,
        preserveSlots: List<Int> = List(WatchTimersState.SLOT_COUNT) { 0 },
    ): WatchTimersState? {
        if (payload.size < HEADER_LEN) return null
        val quickSec = ((payload[0].toInt() and 0xFF) * 3600) +
            ((payload[1].toInt() and 0xFF) * 60) +
            (payload[2].toInt() and 0xFF)

        val slots = MutableList(WatchTimersState.SLOT_COUNT) { idx ->
            preserveSlots.getOrElse(idx) { 0 }
        }
        for (i in 0 until WatchTimersState.SLOT_COUNT) {
            val base = HEADER_LEN + i * 4
            if (base + 4 <= payload.size) {
                slots[i] = (payload[base].toInt() and 0xFF) or
                    ((payload[base + 1].toInt() and 0xFF) shl 8) or
                    ((payload[base + 2].toInt() and 0xFF) shl 16) or
                    ((payload[base + 3].toInt() and 0xFF) shl 24)
            }
        }
        return WatchTimersState(quickTimerSeconds = quickSec, slotDurationsSeconds = slots)
    }

    fun formatDuration(totalSeconds: Int): String {
        val clamped = totalSeconds.coerceAtLeast(0)
        val h = clamped / 3600
        val m = (clamped % 3600) / 60
        val s = clamped % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }
}
