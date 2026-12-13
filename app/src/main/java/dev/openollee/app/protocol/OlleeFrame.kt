package dev.openollee.app.protocol

/**
 * Ollee NUS framing codec:
 * `00 LEN AA 55 CRC_HI CRC_LO CMD TARGET PAYLOAD...`
 *
 * - `LEN` = `inner.size + 4` (covers `AA 55 CRC_HI CRC_LO` + `CMD TARGET PAYLOAD`)
 * - Total frame bytes = `LEN + 2`
 * - CRC is CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF, no reflection, no xor-out) over `inner`.
 */
object OlleeFrameCodec {
    const val DEFAULT_ATT_CHUNK_SIZE: Int = 20
    const val MIN_FRAME_BYTES: Int = 8

    fun crc16CcittFalse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFF
        for (i in offset until offset + length) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc
    }

    fun encode(
        target: Int,
        payload: ByteArray = ByteArray(0),
        command: Int = OlleeTargets.COMMAND_STANDARD,
    ): ByteArray {
        require(target in 0..0xFF) { "Target must fit in one byte: $target" }
        require(command in 0..0xFF) { "Command must fit in one byte: $command" }
        val innerSize = 2 + payload.size
        val lenField = innerSize + 4
        require(lenField <= 0xFF) { "Frame payload too large for 1-byte LEN ($lenField)" }

        val inner = ByteArray(innerSize)
        inner[0] = command.toByte()
        inner[1] = target.toByte()
        System.arraycopy(payload, 0, inner, 2, payload.size)

        val crc = crc16CcittFalse(inner)
        val out = ByteArray(6 + innerSize)
        out[0] = 0x00
        out[1] = lenField.toByte()
        out[2] = 0xAA.toByte()
        out[3] = 0x55
        out[4] = ((crc ushr 8) and 0xFF).toByte()
        out[5] = (crc and 0xFF).toByte()
        System.arraycopy(inner, 0, out, 6, innerSize)
        return out
    }

    fun encodeRead(target: Int): ByteArray = encode(target, ByteArray(0))

    fun splitChunks(frame: ByteArray, chunkSize: Int = DEFAULT_ATT_CHUNK_SIZE): List<ByteArray> {
        require(chunkSize > 0) { "Chunk size must be positive" }
        if (frame.isEmpty()) return emptyList()
        val chunks = ArrayList<ByteArray>((frame.size + chunkSize - 1) / chunkSize)
        var pos = 0
        while (pos < frame.size) {
            val end = minOf(pos + chunkSize, frame.size)
            chunks.add(frame.copyOfRange(pos, end))
            pos = end
        }
        return chunks
    }

    fun parseSingleFrame(bytes: ByteArray): OlleeFrame? {
        if (bytes.size < MIN_FRAME_BYTES) return null
        if (bytes[0] != 0x00.toByte() || bytes[2] != 0xAA.toByte() || bytes[3] != 0x55.toByte()) {
            return null
        }
        val expectedCrc = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)
        val computedCrc = crc16CcittFalse(bytes, offset = 6, length = bytes.size - 6)
        val command = bytes[6].toInt() and 0xFF
        val target = bytes[7].toInt() and 0xFF
        val payload = bytes.copyOfRange(8, bytes.size)
        return OlleeFrame(
            command = command,
            target = target,
            payload = payload,
            crcValid = (expectedCrc == computedCrc),
            rawBytes = bytes.copyOf(),
        )
    }
}

data class OlleeFrame(
    val command: Int,
    val target: Int,
    val payload: ByteArray,
    val crcValid: Boolean,
    val rawBytes: ByteArray = ByteArray(0),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OlleeFrame) return false
        return command == other.command &&
            target == other.target &&
            crcValid == other.crcValid &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = command
        result = 31 * result + target
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + crcValid.hashCode()
        return result
    }
}

/**
 * Stateful reassembler for fragmented 20-byte BLE TX notifications.
 * Handles leading junk bytes, multi-chunk frames, and pipelined back-to-back frames.
 */
class FrameStreamAssembler {
    private var buf = ByteArray(512)
    private var length = 0

    fun ingest(chunk: ByteArray): List<OlleeFrame> {
        if (chunk.isEmpty()) return emptyList()
        ensureCapacity(length + chunk.size)
        System.arraycopy(chunk, 0, buf, length, chunk.size)
        length += chunk.size

        val frames = mutableListOf<OlleeFrame>()
        while (true) {
            val frame = tryExtractNext() ?: break
            frames.add(frame)
        }
        return frames
    }

    fun reset() {
        length = 0
    }

    private fun tryExtractNext(): OlleeFrame? {
        while (length >= 4) {
            var start = 0
            // Search for `00 ?? AA 55`
            while (start + 4 <= length) {
                if (buf[start] == 0x00.toByte() &&
                    buf[start + 2] == 0xAA.toByte() &&
                    buf[start + 3] == 0x55.toByte()
                ) {
                    break
                }
                start++
            }

            if (start + 4 > length) {
                // Keep at most the last 3 bytes in case a header straddles the boundary
                val keepFrom = maxOf(0, length - 3)
                compact(keepFrom)
                return null
            }

            if (start > 0) {
                compact(start)
            }

            val lenField = buf[1].toInt() and 0xFF
            if (lenField < 6) {
                // Minimum valid LEN is 6 (AA 55 + 2-byte CRC + CMD + TARGET)
                compact(1)
                continue
            }

            val totalBytes = lenField + 2
            if (length < totalBytes) {
                return null
            }

            val frameBytes = buf.copyOfRange(0, totalBytes)
            val parsed = OlleeFrameCodec.parseSingleFrame(frameBytes)
            if (parsed != null && parsed.crcValid) {
                compact(totalBytes)
                return parsed
            }
            if (parsed != null) {
                // Frame failed CRC (e.g. truncated frame followed by next valid frame).
                // Only drop the 4-byte header so any embedded next `00 ?? AA 55` frame is recovered.
                compact(4)
                return parsed
            }
            compact(1)
        }
        return null
    }

    private fun ensureCapacity(required: Int) {
        if (required <= buf.size) return
        val nextSize = maxOf(buf.size * 2, required)
        buf = buf.copyOf(nextSize)
    }

    private fun compact(dropCount: Int) {
        if (dropCount <= 0) return
        val remaining = (length - dropCount).coerceAtLeast(0)
        if (remaining > 0) {
            System.arraycopy(buf, dropCount, buf, 0, remaining)
        }
        length = remaining
    }
}

fun ByteArray.toHexString(separator: String = " "): String =
    joinToString(separator) { "%02X".format(it.toInt() and 0xFF) }

fun ByteArray.toPrintableAscii(): String =
    map { b ->
        val c = b.toInt() and 0xFF
        if (c in 0x20..0x7E) c.toChar() else '.'
    }.joinToString("")

fun String.parseHexBytes(): ByteArray? {
    val clean = replace(Regex("[\\s,:-]+"), "").removePrefix("0x").removePrefix("0X")
    if (clean.isEmpty()) return ByteArray(0)
    if (clean.length % 2 != 0) return null
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val hi = Character.digit(clean[i * 2], 16)
        val lo = Character.digit(clean[i * 2 + 1], 16)
        if (hi < 0 || lo < 0) return null
        out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
}
