package dev.openollee.app.protocol

/**
 * Device settings & RGB backlight register (`0x32` read -> `0x52`, `0x33` write -> `0x53`).
 *
 * Layout (hardware-verified RMW preserving untouched bytes):
 * - Bytes `0..3`: big-endian uint32 settings bitmask (`BIT_AUTOSLEEP = 6`)
 * - Bytes `4..7`: big-endian uint32 auto-sleep timeout in seconds (`5, 10, 30, 60, 120`)
 * - Bytes `8..11`: (on 15-byte RGB backlight firmware) `0xFF RR GG BB` backlight color
 * - Bytes `12..14`: remaining firmware settings preserved verbatim on read-modify-write.
 */
data class WatchConfigState(
    val rawBytes: ByteArray,
) {
    val settingsBitmask: Int
        get() = readBe32(rawBytes, 0)

    val autoSleepEnabled: Boolean
        get() = isBitSet(BIT_AUTOSLEEP)

    val autoSleepSeconds: Int
        get() = readBe32(rawBytes, 4)

    val supportsRgbBacklight: Boolean
        get() = rawBytes.size >= BACKLIGHT_OFFSET + 4

    /** ARGB color integer (`0xFFRRGGBB`) if the watch config payload carries RGB backlight bytes. */
    val backlightColorArgb: Int?
        get() = if (supportsRgbBacklight) {
            val a = rawBytes[BACKLIGHT_OFFSET].toInt() and 0xFF
            val r = rawBytes[BACKLIGHT_OFFSET + 1].toInt() and 0xFF
            val g = rawBytes[BACKLIGHT_OFFSET + 2].toInt() and 0xFF
            val b = rawBytes[BACKLIGHT_OFFSET + 3].toInt() and 0xFF
            ((if (a == 0) 0xFF else a) shl 24) or (r shl 16) or (g shl 8) or b
        } else {
            null
        }

    fun isBitSet(bitIndex: Int): Boolean {
        require(bitIndex in 0..31)
        return ((settingsBitmask ushr bitIndex) and 1) == 1
    }

    fun withBit(bitIndex: Int, enabled: Boolean): WatchConfigState {
        require(bitIndex in 0..31)
        val copy = rawBytes.copyOf()
        val updatedMask = if (enabled) {
            settingsBitmask or (1 shl bitIndex)
        } else {
            settingsBitmask and (1 shl bitIndex).inv()
        }
        writeBe32(copy, 0, updatedMask)
        return WatchConfigState(copy)
    }

    fun withAutoSleep(enabled: Boolean, periodSeconds: Int): WatchConfigState {
        require(!enabled || periodSeconds in ALLOWED_AUTOSLEEP_SECONDS) {
            "Auto-sleep period must be one of $ALLOWED_AUTOSLEEP_SECONDS when enabled"
        }
        val copy = withBit(BIT_AUTOSLEEP, enabled).rawBytes.copyOf()
        writeBe32(copy, 4, periodSeconds)
        return WatchConfigState(copy)
    }

    fun withBacklightRgb(red: Int, green: Int, blue: Int): WatchConfigState {
        val targetSize = maxOf(rawBytes.size, RGB_CONFIG_SIZE)
        val copy = rawBytes.copyOf(targetSize)
        copy[BACKLIGHT_OFFSET] = 0xFF.toByte()
        copy[BACKLIGHT_OFFSET + 1] = (red and 0xFF).toByte()
        copy[BACKLIGHT_OFFSET + 2] = (green and 0xFF).toByte()
        copy[BACKLIGHT_OFFSET + 3] = (blue and 0xFF).toByte()
        return WatchConfigState(copy)
    }

    fun withBacklightColorArgb(argb: Int): WatchConfigState = withBacklightRgb(
        red = (argb ushr 16) and 0xFF,
        green = (argb ushr 8) and 0xFF,
        blue = argb and 0xFF,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WatchConfigState) return false
        return rawBytes.contentEquals(other.rawBytes)
    }

    override fun hashCode(): Int = rawBytes.contentHashCode()

    companion object {
        const val MIN_CONFIG_SIZE = 8
        const val RGB_CONFIG_SIZE = 15
        const val BACKLIGHT_OFFSET = 8
        const val BIT_AUTOSLEEP = 6
        val ALLOWED_AUTOSLEEP_SECONDS = listOf(5, 10, 30, 60, 120)

        fun defaultConfig(): WatchConfigState {
            val bytes = ByteArray(RGB_CONFIG_SIZE)
            // Default: autosleep enabled (bit 6), 120s timeout, cyan-teal backlight
            writeBe32(bytes, 0, 1 shl BIT_AUTOSLEEP)
            writeBe32(bytes, 4, 120)
            bytes[8] = 0xFF.toByte()
            bytes[9] = 0x00
            bytes[10] = 0xFF.toByte()
            bytes[11] = 0xCC.toByte()
            return WatchConfigState(bytes)
        }

        private fun readBe32(src: ByteArray, offset: Int): Int =
            ((src[offset].toInt() and 0xFF) shl 24) or
                ((src[offset + 1].toInt() and 0xFF) shl 16) or
                ((src[offset + 2].toInt() and 0xFF) shl 8) or
                (src[offset + 3].toInt() and 0xFF)

        private fun writeBe32(dst: ByteArray, offset: Int, value: Int) {
            dst[offset] = ((value ushr 24) and 0xFF).toByte()
            dst[offset + 1] = ((value ushr 16) and 0xFF).toByte()
            dst[offset + 2] = ((value ushr 8) and 0xFF).toByte()
            dst[offset + 3] = (value and 0xFF).toByte()
        }
    }
}

object WatchConfigCodec {
    fun parseReadback(payload: ByteArray): WatchConfigState? {
        if (payload.size < WatchConfigState.MIN_CONFIG_SIZE) return null
        return WatchConfigState(payload.copyOf())
    }

    fun buildWriteFrame(config: WatchConfigState): ByteArray =
        OlleeFrameCodec.encode(OlleeTargets.SET_CONFIG, config.rawBytes)
}
