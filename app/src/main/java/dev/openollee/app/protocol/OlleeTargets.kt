package dev.openollee.app.protocol

import java.util.UUID

/**
 * GATT UUIDs and OAP (Ollee Application Protocol) target identifiers.
 * Wire facts derived from clean-room community captures of the Ollee Watch One / EL.
 */
object OlleeTargets {
    // Nordic UART Service (primary watch command channel)
    val UUID_NUS_SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    val UUID_NUS_RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    val UUID_NUS_TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")

    // Standard Client Characteristic Configuration Descriptor
    val UUID_CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Ollee Forge Beta custom watchface BLE bridge
    val UUID_FORGE_SERVICE: UUID = UUID.fromString("c6fb0001-a37d-40ac-89be-887d25e1f5b3")
    val UUID_FORGE_RX: UUID = UUID.fromString("c6fb0002-a37d-40ac-89be-887d25e1f5b3")
    val UUID_FORGE_TX: UUID = UUID.fromString("c6fb0003-a37d-40ac-89be-887d25e1f5b3")

    const val COMMAND_STANDARD: Int = 0x02
    const val RESPONSE_OFFSET: Int = 0x20

    // Hardware-verified request targets
    /** DANGEROUS: reboots STM32WB55 into OTA bootloader ('boot' screen). Blocked in Protocol Inspector. */
    const val ENTER_BOOTLOADER: Int = 0x21
    const val SET_CLOCK: Int = 0x23
    const val SET_ALARM: Int = 0x25
    const val SET_TIMERS: Int = 0x26
    const val GET_ACTIVITY_COUNT: Int = 0x27
    const val GET_ACTIVITY_RECORD: Int = 0x28
    const val GET_VERSION: Int = 0x2A
    const val GET_ALARM: Int = 0x2B
    const val GET_TIMERS: Int = 0x2C
    const val COMMIT_ACTIVITY: Int = 0x2D
    const val GET_NAME_TAG: Int = 0x2E
    const val SET_NAME_TAG: Int = 0x2F
    const val GET_CONFIG: Int = 0x32
    const val SET_CONFIG: Int = 0x33
    const val SET_WEEKDAYS_WORLD_TIME: Int = 0x34
    const val GET_WEEKDAYS_WORLD_TIME: Int = 0x35
    const val SET_FACES: Int = 0x36
    const val GET_FACES: Int = 0x37
    const val SET_REMOTE_IO: Int = 0x38

    fun responseTarget(requestTarget: Int): Int = (requestTarget + RESPONSE_OFFSET) and 0xFF

    fun describeTarget(target: Int): String = when (target and 0xFF) {
        ENTER_BOOTLOADER -> "ENTER_BOOTLOADER (0x21) [DANGEROUS]"
        SET_CLOCK -> "SET_CLOCK (0x23)"
        SET_CLOCK + RESPONSE_OFFSET -> "ACK_SET_CLOCK (0x43)"
        SET_ALARM -> "SET_ALARM (0x25)"
        SET_ALARM + RESPONSE_OFFSET -> "ACK_SET_ALARM (0x45)"
        SET_TIMERS -> "SET_TIMERS (0x26)"
        SET_TIMERS + RESPONSE_OFFSET -> "ACK_SET_TIMERS (0x46)"
        GET_ACTIVITY_COUNT -> "GET_ACTIVITY_COUNT (0x27)"
        GET_ACTIVITY_COUNT + RESPONSE_OFFSET -> "ACTIVITY_COUNT (0x47)"
        GET_ACTIVITY_RECORD -> "GET_ACTIVITY_RECORD (0x28)"
        GET_ACTIVITY_RECORD + RESPONSE_OFFSET -> "ACTIVITY_RECORD (0x48)"
        GET_VERSION -> "GET_VERSION (0x2A)"
        GET_VERSION + RESPONSE_OFFSET -> "VERSION_BATTERY (0x4A)"
        GET_ALARM -> "GET_ALARM (0x2B)"
        GET_ALARM + RESPONSE_OFFSET -> "ALARM_DATA (0x4B)"
        GET_TIMERS -> "GET_TIMERS (0x2C)"
        GET_TIMERS + RESPONSE_OFFSET -> "TIMERS_DATA (0x4C)"
        COMMIT_ACTIVITY -> "COMMIT_ACTIVITY (0x2D)"
        COMMIT_ACTIVITY + RESPONSE_OFFSET -> "ACK_COMMIT_ACTIVITY (0x4D)"
        GET_NAME_TAG -> "GET_NAME_TAG (0x2E)"
        GET_NAME_TAG + RESPONSE_OFFSET -> "NAME_TAG_DATA (0x4E)"
        SET_NAME_TAG -> "SET_NAME_TAG (0x2F)"
        SET_NAME_TAG + RESPONSE_OFFSET -> "ACK_NAME_TAG (0x4F)"
        GET_CONFIG -> "GET_CONFIG (0x32)"
        GET_CONFIG + RESPONSE_OFFSET -> "CONFIG_DATA (0x52)"
        SET_CONFIG -> "SET_CONFIG (0x33)"
        SET_CONFIG + RESPONSE_OFFSET -> "ACK_SET_CONFIG (0x53)"
        SET_WEEKDAYS_WORLD_TIME -> "SET_WEEKDAYS_WT (0x34)"
        SET_WEEKDAYS_WORLD_TIME + RESPONSE_OFFSET -> "ACK_WEEKDAYS_WT (0x54)"
        GET_WEEKDAYS_WORLD_TIME -> "GET_WEEKDAYS_WT (0x35)"
        GET_WEEKDAYS_WORLD_TIME + RESPONSE_OFFSET -> "WEEKDAYS_WT_DATA (0x55)"
        SET_FACES -> "SET_FACES (0x36)"
        SET_FACES + RESPONSE_OFFSET -> "ACK_SET_FACES (0x56)"
        GET_FACES -> "GET_FACES (0x37)"
        GET_FACES + RESPONSE_OFFSET -> "FACES_DATA (0x57)"
        SET_REMOTE_IO -> "SET_REMOTE_IO (0x38)"
        SET_REMOTE_IO + RESPONSE_OFFSET -> "ACK_REMOTE_IO (0x58)"
        else -> "TARGET 0x%02X".format(target and 0xFF)
    }
}
