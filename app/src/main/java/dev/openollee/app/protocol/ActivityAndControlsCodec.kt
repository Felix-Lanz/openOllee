package dev.openollee.app.protocol

/**
 * Activity drain codec (`0x27` count -> `0x47`, `0x28` record -> `0x48`, `0x2D` commit).
 * All integers are big-endian unsigned 32-bit values.
 */
data class WatchActivityRecord(
    val typeFlags: Long,
    val startEpochSeconds: Long,
    val endEpochSeconds: Long,
    val steps: Long,
)

object ActivityRecordsCodec {
    private const val RECORD_LEN = 16

    fun parsePendingCount(payload: ByteArray): Long? {
        if (payload.size < 4) return null
        return readBeU32(payload, 0)
    }

    fun parseRecord(payload: ByteArray): WatchActivityRecord? {
        if (payload.size != RECORD_LEN) return null
        return WatchActivityRecord(
            typeFlags = readBeU32(payload, 0),
            startEpochSeconds = readBeU32(payload, 4),
            endEpochSeconds = readBeU32(payload, 8),
            steps = readBeU32(payload, 12),
        )
    }

    private fun readBeU32(src: ByteArray, offset: Int): Long =
        ((src[offset].toLong() and 0xFF) shl 24) or
            ((src[offset + 1].toLong() and 0xFF) shl 16) or
            ((src[offset + 2].toLong() and 0xFF) shl 8) or
            (src[offset + 3].toLong() and 0xFF)
}

/**
 * Name Tag codec (`0x2E` read -> `0x4E`, `0x2F` write -> `0x4F`):
 * up to 6 printable ASCII characters shown by holding ALARM on Clock face.
 */
object NameTagCodec {
    const val MAX_LENGTH = 6

    fun sanitize(text: String, padToSix: Boolean = true): String {
        val filtered = text.filter { it.code in 0x20..0x7E }.take(MAX_LENGTH)
        return if (padToSix) filtered.padEnd(MAX_LENGTH, ' ') else filtered
    }

    fun buildWriteFrame(text: String, padToSix: Boolean = true): ByteArray {
        val clean = sanitize(text, padToSix)
        return OlleeFrameCodec.encode(OlleeTargets.SET_NAME_TAG, clean.toByteArray(Charsets.US_ASCII))
    }

    fun parseReadback(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val text = payload.toString(Charsets.US_ASCII)
        val clean = sanitize(text, padToSix = true)
        return clean.takeIf { it.isNotBlank() }
    }
}

/**
 * Remote I/O button trigger codec (`0x38` — `oap_set_io_req`).
 *
 * Hardware-probed 3-byte tuples:
 * - `(0, 0, 1)` -> Trigger Backlight ON (works from Clock face)
 * - `(0, 3, 0)` -> Return to Clock face
 * - `(3, 0, 0)` -> Open Name Tag overlay
 * - `(0, 1, 0)` -> Open Alarm face
 * - `(0, 0, 3)` -> Open Step Counter face
 */
enum class RemoteWatchAction(
    val label: String,
    val b0: Int,
    val b1: Int,
    val b2: Int,
) {
    BACKLIGHT_ON("Flash Backlight", 0, 0, 1),
    RETURN_TO_CLOCK("Clock Face", 0, 3, 0),
    OPEN_NAME_TAG("Name Tag", 3, 0, 0),
    OPEN_ALARM("Alarm Face", 0, 1, 0),
    OPEN_STEPS("Step Counter", 0, 0, 3),
}

object RemoteIoCodec {
    fun buildFrame(b0: Int, b1: Int, b2: Int): ByteArray =
        OlleeFrameCodec.encode(
            OlleeTargets.SET_REMOTE_IO,
            byteArrayOf(b0.toByte(), b1.toByte(), b2.toByte()),
        )

    fun buildFrame(action: RemoteWatchAction): ByteArray =
        buildFrame(action.b0, action.b1, action.b2)
}

/**
 * Ollee Forge custom watchface BLE bridge (`C6FB0001-A37D-40AC-89BE-887D25E1F5B3`).
 * Raw ASCII frames up to 20 bytes per write; supports `Q` / `H<proto>,<faceId>,<ver>` handshake.
 */
data class ForgeHandshakeReply(
    val protocolVersion: String,
    val faceId: String,
    val faceVersion: String,
    val extraFields: List<String> = emptyList(),
)

object ForgeBridgeCodec {
    const val MAX_FRAME_BYTES = 20
    val HANDSHAKE_QUERY: ByteArray = "Q".toByteArray(Charsets.US_ASCII)

    fun encodeAsciiFrame(text: String): ByteArray {
        val ascii = text.filter { it.code in 0x20..0x7E }.take(MAX_FRAME_BYTES)
        return ascii.toByteArray(Charsets.US_ASCII)
    }

    fun parseHandshakeReply(bytes: ByteArray): ForgeHandshakeReply? {
        val text = bytes.toString(Charsets.US_ASCII).trim()
        if (!text.startsWith("H")) return null
        val parts = text.drop(1).split(",")
        if (parts.size < 3) return null
        return ForgeHandshakeReply(
            protocolVersion = parts[0],
            faceId = parts[1],
            faceVersion = parts[2],
            extraFields = parts.drop(3),
        )
    }
}
