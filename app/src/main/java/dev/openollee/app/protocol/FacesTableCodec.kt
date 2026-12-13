package dev.openollee.app.protocol

/**
 * Watch faces table codec (`0x37` read -> `0x57`, `0x36` write -> `0x56`).
 *
 * Wire layout:
 * - 6-byte header (typically `04 00 00 00 00 00`)
 * - N × 6-byte records: `[ID, 0x01, HIDDEN, 0x01, STARRED, SLOT]`
 *   - `HIDDEN == 0x00` means enabled; `0x01` means hidden.
 *   - `STARRED != 0x00` marks a Favorite Glance target.
 *   - `SLOT` is 1-based display position.
 */
enum class WatchFaceCategory(val label: String) {
    TIME("Time & Utility"),
    HEALTH("Health & Sensors"),
    OUTDOOR("Outdoor & Tools"),
    GAMES("Games"),
    OTHER("Firmware / Other"),
}

enum class KnownWatchFace(
    val id: Int,
    val displayName: String,
    val description: String,
    val category: WatchFaceCategory,
) {
    ALARM(0x05, "Alarm", "Daily alarm, snooze & hourly chime", WatchFaceCategory.TIME),
    WORLD_TIME(0x06, "World Time", "Secondary timezone offset display", WatchFaceCategory.TIME),
    STOPWATCH(0x07, "Stopwatch", "1/100-second stopwatch up to 24h", WatchFaceCategory.TIME),
    SET_CLOCK(0x08, "Set Clock", "Manual on-watch time adjustment", WatchFaceCategory.TIME),
    TIMER(0x09, "Timer", "Quick countdown & 10-slot interval timer", WatchFaceCategory.TIME),
    STEP_COUNTER(0x0A, "Step Counter", "Daily steps & goal progress", WatchFaceCategory.HEALTH),
    TEMPERATURE(0x0B, "Temperature", "Onboard ambient temperature sensor", WatchFaceCategory.HEALTH),
    HEART_RATE(0x0C, "Heart Rate", "On-watch pulsometer measurement", WatchFaceCategory.HEALTH),
    COUNTER(0x0D, "Tally Counter", "Manual tap tally counter", WatchFaceCategory.OUTDOOR),
    FLASHLIGHT(0x0E, "Flashlight", "4-mode LED backlight flashlight", WatchFaceCategory.OUTDOOR),
    GAME_PING(0x0F, "Ping", "Retro keep-up arcade game", WatchFaceCategory.GAMES),
    GAME_BLACKJACK(0x10, "Blackjack", "Classic 21 card game", WatchFaceCategory.GAMES),
    SUNRISE_SUNSET(0x11, "Sun & Moon", "Local sunrise, sunset & moon phase", WatchFaceCategory.OUTDOOR),
    GAME_POKER(0x12, "Poker", "5-card draw video poker", WatchFaceCategory.GAMES),
    MULTI_ALARM(0x13, "Multi-Alarm", "5-slot daily multi-alarm", WatchFaceCategory.TIME),
    WEATHER(0x14, "Weather", "Local hourly & multi-day weather forecast", WatchFaceCategory.OUTDOOR),
    DATABANK(0x15, "Databank", "On-watch text notes & databank entries", WatchFaceCategory.OUTDOOR);

    companion object {
        fun byId(id: Int): KnownWatchFace? = entries.firstOrNull { it.id == id }
    }
}

data class WatchFaceEntry(
    val id: Int,
    val enabled: Boolean,
    val starred: Boolean,
    val slot: Int,
) {
    val known: KnownWatchFace? get() = KnownWatchFace.byId(id)
    val label: String get() = known?.displayName ?: "Firmware Face (0x%02X)".format(id)
    val description: String get() = known?.description ?: "Additional face reported by watch firmware"
    val category: WatchFaceCategory get() = known?.category ?: WatchFaceCategory.OTHER
}

data class WatchFacesTable(
    val rawPayload: ByteArray,
    val entries: List<WatchFaceEntry>,
) {
    /** Entries sorted by 1-based display slot for UI presentation. */
    val orderedEntries: List<WatchFaceEntry>
        get() = entries.sortedWith(compareBy<WatchFaceEntry> { it.slot }.thenBy { it.id })

    fun withFaceEnabled(faceId: Int, enabled: Boolean): WatchFacesTable {
        val updated = FacesTableCodec.mutateRecordByte(
            rawPayload,
            faceId,
            FacesTableCodec.IDX_HIDDEN,
            if (enabled) 0x00 else 0x01,
        )
        return FacesTableCodec.parse(updated)
    }

    fun withFaceStarred(faceId: Int, starred: Boolean): WatchFacesTable {
        val updated = FacesTableCodec.mutateRecordByte(
            rawPayload,
            faceId,
            FacesTableCodec.IDX_STARRED,
            if (starred) 0x01 else 0x00,
        )
        return FacesTableCodec.parse(updated)
    }

    fun withOrderedIds(orderedFaceIds: List<Int>): WatchFacesTable {
        var bytes = rawPayload.copyOf()
        orderedFaceIds.forEachIndexed { idx, faceId ->
            bytes = FacesTableCodec.mutateRecordByte(bytes, faceId, FacesTableCodec.IDX_SLOT, idx + 1)
        }
        return FacesTableCodec.parse(bytes)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WatchFacesTable) return false
        return rawPayload.contentEquals(other.rawPayload)
    }

    override fun hashCode(): Int = rawPayload.contentHashCode()
}

object FacesTableCodec {
    private const val HEADER_SIZE = 6
    private const val RECORD_SIZE = 6
    internal const val IDX_ID = 0
    internal const val IDX_HIDDEN = 2
    internal const val IDX_STARRED = 4
    internal const val IDX_SLOT = 5

    fun parse(payload: ByteArray): WatchFacesTable {
        val entries = mutableListOf<WatchFaceEntry>()
        var offset = HEADER_SIZE
        while (offset + RECORD_SIZE <= payload.size) {
            entries.add(
                WatchFaceEntry(
                    id = payload[offset + IDX_ID].toInt() and 0xFF,
                    enabled = (payload[offset + IDX_HIDDEN].toInt() and 0xFF) == 0,
                    starred = (payload[offset + IDX_STARRED].toInt() and 0xFF) != 0,
                    slot = payload[offset + IDX_SLOT].toInt() and 0xFF,
                ),
            )
            offset += RECORD_SIZE
        }
        return WatchFacesTable(rawPayload = payload.copyOf(), entries = entries)
    }

    fun defaultTable(): WatchFacesTable {
        val defaults = listOf(
            KnownWatchFace.ALARM,
            KnownWatchFace.STOPWATCH,
            KnownWatchFace.TIMER,
            KnownWatchFace.SUNRISE_SUNSET,
            KnownWatchFace.WORLD_TIME,
            KnownWatchFace.COUNTER,
            KnownWatchFace.SET_CLOCK,
            KnownWatchFace.FLASHLIGHT,
            KnownWatchFace.STEP_COUNTER,
            KnownWatchFace.TEMPERATURE,
            KnownWatchFace.HEART_RATE,
            KnownWatchFace.GAME_PING,
            KnownWatchFace.GAME_BLACKJACK,
            KnownWatchFace.GAME_POKER,
        )
        val raw = ByteArray(HEADER_SIZE + defaults.size * RECORD_SIZE)
        raw[0] = 0x04
        defaults.forEachIndexed { index, face ->
            val base = HEADER_SIZE + index * RECORD_SIZE
            raw[base] = face.id.toByte()
            raw[base + 1] = 0x01
            raw[base + 2] = 0x00 // enabled
            raw[base + 3] = 0x01
            raw[base + 4] = 0x00 // not starred
            raw[base + 5] = (index + 1).toByte()
        }
        return parse(raw)
    }

    fun buildWriteFrame(table: WatchFacesTable): ByteArray =
        OlleeFrameCodec.encode(OlleeTargets.SET_FACES, table.rawPayload)

    internal fun mutateRecordByte(payload: ByteArray, faceId: Int, fieldIndex: Int, value: Int): ByteArray {
        val copy = payload.copyOf()
        var offset = HEADER_SIZE
        while (offset + RECORD_SIZE <= copy.size) {
            if ((copy[offset + IDX_ID].toInt() and 0xFF) == faceId) {
                copy[offset + fieldIndex] = (value and 0xFF).toByte()
                break
            }
            offset += RECORD_SIZE
        }
        return copy
    }
}
