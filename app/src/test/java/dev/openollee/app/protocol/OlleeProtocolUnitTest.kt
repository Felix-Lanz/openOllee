package dev.openollee.app.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OlleeProtocolUnitTest {

    @Test
    fun crc16_matchesCcittFalseStandardVector() {
        val input = "123456789".toByteArray(Charsets.US_ASCII)
        assertEquals(0x29B1, OlleeFrameCodec.crc16CcittFalse(input))
    }

    @Test
    fun nameTagFrame_matchesGoldenVectorForHello() {
        val frame = NameTagCodec.buildWriteFrame("Hello ")
        val expected = byteArrayOf(
            0x00, 0x0C, 0xAA.toByte(), 0x55,
            0xC0.toByte(), 0xC2.toByte(),
            0x02, 0x2F,
            0x48, 0x65, 0x6C, 0x6C, 0x6F, 0x20,
        )
        assertArrayEquals(expected, frame)
    }

    @Test
    fun clockSyncFrame_matchesHardwareGoldenVector() {
        // Golden vector: now=1783729820, offset=-21600, lat=40140, lon=-105144
        val payload = ClockSyncCodec.encodePayloadMilliDeg(
            epochSeconds = 1783729820L,
            utcOffsetSeconds = -21600,
            latMilliDeg = 40140,
            lonMilliDeg = -105144,
        )
        val frame = OlleeFrameCodec.encode(OlleeTargets.SET_CLOCK, payload)
        assertEquals("001AAA55FB5302239C8E516AA0ABFFFFCC9C00004865FEFF0300FFFF", frame.toHexString(""))
    }

    @Test
    fun frameStreamAssembler_handlesFragmentedAndPipelinedFrames() {
        val f1 = NameTagCodec.buildWriteFrame("OLLEE ")
        val f2 = OlleeFrameCodec.encodeRead(OlleeTargets.GET_VERSION)
        val stream = byteArrayOf(0x99.toByte(), 0x12) + f1 + f2

        val assembler = FrameStreamAssembler()
        val received = mutableListOf<OlleeFrame>()
        for (chunk in OlleeFrameCodec.splitChunks(stream, 7)) {
            received.addAll(assembler.ingest(chunk))
        }

        assertEquals(2, received.size)
        assertTrue(received[0].crcValid)
        assertEquals(OlleeTargets.SET_NAME_TAG, received[0].target)
        assertEquals("OLLEE ", received[0].payload.toString(Charsets.US_ASCII))
        assertTrue(received[1].crcValid)
        assertEquals(OlleeTargets.GET_VERSION, received[1].target)
        assertEquals(0, received[1].payload.size)
    }

    @Test
    fun frameStreamAssembler_recoversValidFramesAfterTruncatedFrame() {
        // Real FW 00.01.11 capture: truncated 20B 0x4B followed by intact 0x4C and 0x43
        val stream = (
            "00 26 AA 55 C6 60 02 4B 00 00 01 0C 00 00 00 05 FF FF FF FF " +
                "00 0A AA 55 F4 E3 02 4C 00 05 00 00 " +
                "00 06 AA 55 03 CA 02 43"
            ).parseHexBytes()!!
        val assembler = FrameStreamAssembler()
        val frames = assembler.ingest(stream)

        assertEquals(3, frames.size)
        assertFalse(frames[0].crcValid)
        assertEquals(0x4B, frames[0].target)
        assertTrue(frames[1].crcValid)
        assertEquals(0x4C, frames[1].target)
        assertArrayEquals(byteArrayOf(0x00, 0x05, 0x00, 0x00), frames[1].payload)
        assertTrue(frames[2].crcValid)
        assertEquals(0x43, frames[2].target)
        assertEquals(0, frames[2].payload.size)
    }

    @Test
    fun deviceInfoCodec_parsesHardwareFirmwareAndVoltage() {
        val payload = ByteArray(36)
        "01.05.00".toByteArray(Charsets.US_ASCII).copyInto(payload, 8)
        "00.01.10".toByteArray(Charsets.US_ASCII).copyInto(payload, 16)
        // 2850 mV = 0x0B22 BE
        payload[34] = 0x0B
        payload[35] = 0x22

        val info = DeviceInfoCodec.parseVersionReply(payload)
        assertEquals("01.05.00", info.hardwareVersion)
        assertEquals("00.01.10", info.firmwareVersion)
        assertEquals(2850, info.batteryMillivolts)
        assertEquals(75, info.batteryPercent)
    }

    @Test
    fun alarmCodec_roundTripAndMandatoryTrailer() {
        val state = WatchAlarmState(
            enabled = true,
            hourlyChimeEnabled = true,
            snoozeEnabled = true,
            hour = 6,
            minute = 45,
            dayMask = WatchAlarmState.WEEKDAYS_MASK,
            chimeId = 3,
            snoozeMinutes = 10,
            hourlyActiveHoursMask = 0x0FFFC0,
        )
        val writePayload = AlarmCodec.encodePayload(state, playNow = true)
        assertEquals(33, writePayload.size)
        assertEquals(1, writePayload[0].toInt())
        assertEquals(6, writePayload[3].toInt())
        assertEquals(45, writePayload[4].toInt())
        assertEquals(1, writePayload[8].toInt()) // playNow
        assertEquals(0xFF.toByte(), writePayload[12])
        // Verify 5x LE u32 = 0x0000000C trailer
        for (i in 0 until 5) {
            assertEquals(0x0C.toByte(), writePayload[13 + i * 4])
            assertEquals(0x00.toByte(), writePayload[14 + i * 4])
            assertEquals(0x00.toByte(), writePayload[15 + i * 4])
            assertEquals(0x00.toByte(), writePayload[16 + i * 4])
        }

        // Simulate 12-byte 0x4B readback (no playNow byte)
        val readback = byteArrayOf(
            0x01, 0x01, 0x01, 6, 45,
            WatchAlarmState.WEEKDAYS_MASK.toByte(), 3, 10,
            0xC0.toByte(), 0xFF.toByte(), 0x0F, 0xFF.toByte(),
        )
        val parsed = AlarmCodec.parseReadback(readback)
        assertEquals(state, parsed)
    }

    @Test
    fun timerCodec_encodesQuickTimerAndTenSlots() {
        val state = WatchTimersState(
            quickTimerSeconds = 20 * 3600 + 5 * 60, // 20h05m00s
            slotDurationsSeconds = listOf(60, 120, 300, 0, 0, 0, 0, 0, 0, 0),
        )
        val payload = TimerCodec.encodePayload(state, TimerStartMode.START_SINGLE)
        assertEquals(44, payload.size)
        assertEquals(0x14, payload[0].toInt() and 0xFF) // 20h
        assertEquals(0x05, payload[1].toInt() and 0xFF) // 5m
        assertEquals(0x00, payload[2].toInt() and 0xFF) // 0s
        assertEquals(0x01, payload[3].toInt() and 0xFF) // START_SINGLE
        // Slot 0 = 60s LE
        assertEquals(60, payload[4].toInt() and 0xFF)
        assertEquals(0, payload[5].toInt() and 0xFF)
        // Slot 2 = 300s = 0x012C LE
        assertEquals(0x2C, payload[12].toInt() and 0xFF)
        assertEquals(0x01, payload[13].toInt() and 0xFF)

        val roundTrip = TimerCodec.parseReadback(payload)
        assertEquals(state, roundTrip)

        // Real FW 00.01.11 4-byte 0x4C readback preserves previously configured interval slots
        val shortReadback = byteArrayOf(0x00, 0x05, 0x00, 0x00)
        val preserved = TimerCodec.parseReadback(shortReadback, preserveSlots = state.slotDurationsSeconds)
        assertNotNull(preserved)
        assertEquals(300, preserved!!.quickTimerSeconds)
        assertEquals(state.slotDurationsSeconds, preserved.slotDurationsSeconds)
    }

    @Test
    fun facesTableCodec_preservesHeaderAndMutatesEnabledStarredOrder() {
        val table = FacesTableCodec.defaultTable()
        val updated = table
            .withFaceEnabled(KnownWatchFace.TEMPERATURE.id, false)
            .withFaceStarred(KnownWatchFace.STEP_COUNTER.id, true)
            .withOrderedIds(listOf(KnownWatchFace.STEP_COUNTER.id, KnownWatchFace.ALARM.id))

        val temp = updated.entries.first { it.id == KnownWatchFace.TEMPERATURE.id }
        val steps = updated.entries.first { it.id == KnownWatchFace.STEP_COUNTER.id }
        val alarm = updated.entries.first { it.id == KnownWatchFace.ALARM.id }

        assertFalse(temp.enabled)
        assertTrue(steps.starred)
        assertEquals(1, steps.slot)
        assertEquals(2, alarm.slot)
        assertEquals(0x04, updated.rawPayload[0].toInt())

        // FW 00.01.11 newly added faces
        assertEquals(KnownWatchFace.MULTI_ALARM, KnownWatchFace.byId(0x13))
        assertEquals(KnownWatchFace.WEATHER, KnownWatchFace.byId(0x14))
        assertEquals(KnownWatchFace.DATABANK, KnownWatchFace.byId(0x15))
    }

    @Test
    fun weekdayWorldTimeCodec_preservesOffsetAcrossBadgeChanges() {
        val state = WeekdayWorldTimeState(
            worldTimeOffsetSeconds = 32_400, // +09:00 = 0x00007E90
            badgeCount = 4,
        )
        val payload = WeekdayWorldTimeCodec.encodePayload(state)
        assertEquals(18, payload.size)
        assertEquals("00007E90", payload.copyOfRange(0, 4).toHexString(""))
        assertEquals("4 4 4 4 4 4 4 ", String(payload, 4, 14, Charsets.US_ASCII))

        val parsed = WeekdayWorldTimeCodec.parseReadback(payload, preserveBadgeCount = 0)
        assertNotNull(parsed)
        assertEquals(32_400, parsed!!.worldTimeOffsetSeconds)
        assertEquals("11", WeekdayWorldTimeCodec.formatBadgeCell(15))
    }

    @Test
    fun watchConfigCodec_updatesAutoSleepAndRgbBacklightWithRmw() {
        val original = WatchConfigState.defaultConfig()
        val modified = original
            .withAutoSleep(enabled = false, periodSeconds = 30)
            .withBacklightRgb(0xFF, 0x40, 0x00)

        assertFalse(modified.autoSleepEnabled)
        assertEquals(30, modified.autoSleepSeconds)
        assertEquals(0xFFFF4000.toInt(), modified.backlightColorArgb)
        assertEquals(15, modified.rawBytes.size)
    }

    @Test
    fun activityAndForgeCodecs_parseValidPayloads() {
        val countBytes = byteArrayOf(0x00, 0x00, 0x00, 0x05)
        assertEquals(5L, ActivityRecordsCodec.parsePendingCount(countBytes))

        val recordBytes = byteArrayOf(
            0x00, 0x00, 0x00, 0x00, // typeFlags
            0x67, 0x5B, 0x10, 0x00, // startTs
            0x67, 0x5B, 0x1E, 0x10, // endTs
            0x00, 0x00, 0x04, 0xD2.toByte(), // steps = 1234
        )
        val rec = ActivityRecordsCodec.parseRecord(recordBytes)
        assertNotNull(rec)
        assertEquals(1234L, rec!!.steps)

        val forgeReply = ForgeBridgeCodec.parseHandshakeReply("H1,gly,3".toByteArray(Charsets.US_ASCII))
        assertNotNull(forgeReply)
        assertEquals("1", forgeReply!!.protocolVersion)
        assertEquals("gly", forgeReply.faceId)
        assertEquals("3", forgeReply.faceVersion)
        assertNull(ForgeBridgeCodec.parseHandshakeReply("BAD".toByteArray(Charsets.US_ASCII)))

        // Real FW 00.01.11 0x4E (GET_NAME_TAG) readback
        assertEquals("OLLEE ", NameTagCodec.parseReadback("OLLEE ".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun chimeMelodies_synthesizesEvangelionIntroHook() {
        assertEquals("Cruel Angel's Thesis", AlarmCodec.CHIME_NAMES[AlarmCodec.EVANGELION_CHIME_ID])
        val totalBeats = ChimeMelodies.EVANGELION_INTRO_NOTES.sumOf { it.beats }
        assertEquals(16.0, totalBeats, 1e-6) // 4 complete 4/4 bars

        val pcm = ChimeMelodies.synthesizePiezoPcm()
        assertTrue("Expected > 100k PCM samples for 4-bar 128 BPM melody", pcm.size > 100_000)
        assertTrue("Expected non-silent waveform", pcm.any { it.toInt() != 0 })
    }
}
