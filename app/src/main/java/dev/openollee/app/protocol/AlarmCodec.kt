package dev.openollee.app.protocol

/**
 * Alarm & hourly-chime codec for `0x2B` (read -> `0x4B`, 12 bytes) and `0x25` (write -> `0x45`, 33 bytes).
 *
 * Watch weekday mask layout: bit 1 = Monday ... bit 7 = Sunday (bit 0 unused).
 * Firmware requires the full 33-byte payload (13-byte settings block + five LE uint32 = 0x0000000C).
 */
data class WatchAlarmState(
    val enabled: Boolean = false,
    val hourlyChimeEnabled: Boolean = true,
    val snoozeEnabled: Boolean = true,
    val hour: Int = 7,
    val minute: Int = 0,
    val dayMask: Int = ALL_DAYS_MASK,
    val chimeId: Int = 0,
    val snoozeMinutes: Int = 5,
    /** 24-bit mask where bit `h` (0..23) enables the hourly chime at hour `h`. Default 06:00–19:00. */
    val hourlyActiveHoursMask: Int = DEFAULT_HOURLY_HOURS_MASK,
) {
    fun isDayActive(isoDayOfWeek: Int): Boolean {
        require(isoDayOfWeek in 1..7)
        return ((dayMask ushr isoDayOfWeek) and 1) == 1
    }

    fun withDayToggled(isoDayOfWeek: Int): WatchAlarmState {
        require(isoDayOfWeek in 1..7)
        val bit = 1 shl isoDayOfWeek
        return copy(dayMask = dayMask xor bit)
    }

    fun isHourlyHourActive(hourOfDay: Int): Boolean {
        require(hourOfDay in 0..23)
        return ((hourlyActiveHoursMask ushr hourOfDay) and 1) == 1
    }

    fun withHourlyHourToggled(hourOfDay: Int): WatchAlarmState {
        require(hourOfDay in 0..23)
        return copy(hourlyActiveHoursMask = hourlyActiveHoursMask xor (1 shl hourOfDay))
    }

    companion object {
        const val ALL_DAYS_MASK: Int = 0b11111110 // bits 1..7
        const val WEEKDAYS_MASK: Int = 0b00111110 // Mon..Fri (bits 1..5)
        const val DEFAULT_HOURLY_HOURS_MASK: Int = 0x0FFFC0 // hours 6..19 (0xC0, 0xFF, 0x0F)
    }
}

object AlarmCodec {
    private const val READBACK_LEN = 12
    private const val WRITE_LEN = 33
    private const val TRAILER_COUNT = 5
    private const val TRAILER_VALUE = 0x0C

    const val EVANGELION_CHIME_ID = 1

    val CHIME_NAMES = listOf(
        "Classic Beep",
        "Cruel Angel's Thesis",
        "Fast Pulse",
        "Rising Tone",
        "Retro Arpeggio",
        "Gentle Chime",
        "Alert Siren",
        "Short Chirp",
        "Triple Beep",
        "Arcade",
        "Melodic",
    )

    fun parseReadback(payload: ByteArray): WatchAlarmState? {
        if (payload.size < READBACK_LEN) return null
        val lo = payload[8].toInt() and 0xFF
        val mid = payload[9].toInt() and 0xFF
        val hi = payload[10].toInt() and 0xFF
        val hourlyMask = lo or (mid shl 8) or (hi shl 16)
        return WatchAlarmState(
            enabled = (payload[0].toInt() and 0xFF) != 0,
            hourlyChimeEnabled = (payload[1].toInt() and 0xFF) != 0,
            snoozeEnabled = (payload[2].toInt() and 0xFF) != 0,
            hour = (payload[3].toInt() and 0xFF).coerceIn(0, 23),
            minute = (payload[4].toInt() and 0xFF).coerceIn(0, 59),
            dayMask = payload[5].toInt() and 0xFE,
            chimeId = payload[6].toInt() and 0xFF,
            snoozeMinutes = (payload[7].toInt() and 0xFF).coerceIn(1, 60),
            hourlyActiveHoursMask = hourlyMask,
        )
    }

    fun encodePayload(state: WatchAlarmState, playNow: Boolean = false): ByteArray {
        require(state.hour in 0..23) { "Invalid hour ${state.hour}" }
        require(state.minute in 0..59) { "Invalid minute ${state.minute}" }

        val out = ByteArray(WRITE_LEN)
        out[0] = if (state.enabled) 1 else 0
        out[1] = if (state.hourlyChimeEnabled) 1 else 0
        out[2] = if (state.snoozeEnabled) 1 else 0
        out[3] = state.hour.toByte()
        out[4] = state.minute.toByte()
        out[5] = (state.dayMask and 0xFE).toByte()
        out[6] = (state.chimeId and 0xFF).toByte()
        out[7] = state.snoozeMinutes.coerceIn(1, 60).toByte()
        out[8] = if (playNow) 1 else 0
        out[9] = (state.hourlyActiveHoursMask and 0xFF).toByte()
        out[10] = ((state.hourlyActiveHoursMask ushr 8) and 0xFF).toByte()
        out[11] = ((state.hourlyActiveHoursMask ushr 16) and 0xFF).toByte()
        out[12] = 0xFF.toByte()

        // Mandatory 20-byte trailer: 5 × LE u32 (0x0000000C)
        for (i in 0 until TRAILER_COUNT) {
            val base = 13 + i * 4
            out[base] = TRAILER_VALUE.toByte()
            out[base + 1] = 0
            out[base + 2] = 0
            out[base + 3] = 0
        }
        return out
    }

    fun buildWriteFrame(state: WatchAlarmState, playNow: Boolean = false): ByteArray =
        OlleeFrameCodec.encode(OlleeTargets.SET_ALARM, encodePayload(state, playNow))

    /**
     * For one-shot alarm scheduling, computes the watch weekday mask for the next upcoming fire day.
     */
    fun nextFireDayMask(
        alarmHour: Int,
        alarmMinute: Int,
        nowIsoDayOfWeek: Int,
        nowHour: Int,
        nowMinute: Int,
    ): Int {
        require(nowIsoDayOfWeek in 1..7)
        val firesToday = alarmHour > nowHour || (alarmHour == nowHour && alarmMinute > nowMinute)
        val targetDay = if (firesToday) nowIsoDayOfWeek else (nowIsoDayOfWeek % 7) + 1
        return 1 shl targetDay
    }
}
