"""Unit & end-to-end mock-watch tests for OpenOllee PC BLE debugger.

Verifies byte-for-byte parity with all golden vectors in
`app/src/test/java/dev/openollee/app/protocol/OlleeProtocolUnitTest.kt`.
"""

from __future__ import annotations

import asyncio
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import ollee_debug as dbg
import ollee_protocol as proto


class OlleeProtocolParityTests(unittest.TestCase):
    def test_crc16_ccitt_false_standard_vector(self) -> None:
        self.assertEqual(0x29B1, proto.crc16_ccitt_false(b"123456789"))

    def test_name_tag_golden_vector_for_hello(self) -> None:
        frame = proto.build_name_tag_frame("Hello ")
        expected = bytes([
            0x00, 0x0C, 0xAA, 0x55,
            0xC0, 0xC2,
            0x02, 0x2F,
            0x48, 0x65, 0x6C, 0x6C, 0x6F, 0x20,
        ])
        self.assertEqual(expected, frame)

    def test_clock_sync_hardware_golden_vector(self) -> None:
        # Matches OlleeProtocolUnitTest.clockSyncFrame_matchesHardwareGoldenVector
        payload = proto.encode_clock_payload_millideg(
            epoch_seconds=1783729820,
            utc_offset_seconds=-21600,
            lat_millideg=40140,
            lon_millideg=-105144,
        )
        frame = proto.encode_frame(proto.Target.SET_CLOCK, payload)
        self.assertEqual(
            "001AAA55FB5302239C8E516AA0ABFFFFCC9C00004865FEFF0300FFFF",
            proto.to_hex(frame, ""),
        )

    def test_frame_stream_assembler_fragmented_and_pipelined(self) -> None:
        f1 = proto.build_name_tag_frame("OLLEE ")
        f2 = proto.encode_read(proto.Target.GET_VERSION)
        stream = bytes([0x99, 0x12]) + f1 + f2

        asm = proto.FrameStreamAssembler()
        received = []
        for chunk in proto.split_chunks(stream, 7):
            received.extend(asm.ingest(chunk))

        self.assertEqual(2, len(received))
        self.assertTrue(received[0].crc_valid)
        self.assertEqual(proto.Target.SET_NAME_TAG, received[0].target)
        self.assertEqual(b"OLLEE ", received[0].payload)
        self.assertTrue(received[1].crc_valid)
        self.assertEqual(proto.Target.GET_VERSION, received[1].target)
        self.assertEqual(b"", received[1].payload)

    def test_frame_stream_assembler_recovers_valid_frames_after_truncated_frame(self) -> None:
        # Exact bytes from real hardware capture: truncated 20B 0x4B followed by intact 0x4C and 0x43
        stream = bytes.fromhex(
            "00 26 AA 55 C6 60 02 4B 00 00 01 0C 00 00 00 05 FF FF FF FF "
            "00 0A AA 55 F4 E3 02 4C 00 05 00 00 "
            "00 06 AA 55 03 CA 02 43"
        )
        asm = proto.FrameStreamAssembler()
        frames = asm.ingest(stream)
        self.assertEqual(3, len(frames))
        self.assertFalse(frames[0].crc_valid)
        self.assertEqual(0x4B, frames[0].target)
        self.assertTrue(frames[1].crc_valid)
        self.assertEqual(0x4C, frames[1].target)
        self.assertEqual(b"\x00\x05\x00\x00", frames[1].payload)
        self.assertTrue(frames[2].crc_valid)
        self.assertEqual(0x43, frames[2].target)
        self.assertEqual(b"", frames[2].payload)

    def test_device_info_parses_hw_fw_and_voltage(self) -> None:
        payload = bytearray(36)
        payload[8:16] = b"01.05.00"
        payload[16:24] = b"00.01.10"
        payload[34] = 0x0B
        payload[35] = 0x22  # 2850 mV

        info = proto.parse_version_reply(bytes(payload))
        self.assertEqual("01.05.00", info.hardware_version)
        self.assertEqual("00.01.10", info.firmware_version)
        self.assertEqual(2850, info.battery_millivolts)
        self.assertEqual(75, info.battery_percent)

    def test_alarm_roundtrip_and_mandatory_trailer(self) -> None:
        state = proto.WatchAlarmState(
            enabled=True,
            hourly_chime_enabled=True,
            snooze_enabled=True,
            hour=6,
            minute=45,
            day_mask=proto.WEEKDAYS_MASK,
            chime_id=3,
            snooze_minutes=10,
            hourly_active_hours_mask=0x0FFFC0,
        )
        payload = proto.encode_alarm_payload(state, play_now=True)
        self.assertEqual(33, len(payload))
        self.assertEqual(1, payload[0])
        self.assertEqual(6, payload[3])
        self.assertEqual(45, payload[4])
        self.assertEqual(1, payload[8])
        self.assertEqual(0xFF, payload[12])
        for i in range(5):
            self.assertEqual(bytes([0x0C, 0x00, 0x00, 0x00]), payload[13 + i * 4 : 17 + i * 4])

        readback = bytes([
            0x01, 0x01, 0x01, 6, 45,
            proto.WEEKDAYS_MASK, 3, 10,
            0xC0, 0xFF, 0x0F, 0xFF,
        ])
        self.assertEqual(state, proto.parse_alarm_readback(readback))

    def test_timers_codec(self) -> None:
        state = proto.WatchTimersState(
            quick_timer_seconds=20 * 3600 + 5 * 60,
            slot_durations_seconds=(60, 120, 300, 0, 0, 0, 0, 0, 0, 0),
        )
        payload = proto.encode_timers_payload(state, proto.TimerStartMode.START_SINGLE)
        self.assertEqual(44, len(payload))
        self.assertEqual(0x14, payload[0])
        self.assertEqual(0x05, payload[1])
        self.assertEqual(0x00, payload[2])
        self.assertEqual(0x01, payload[3])
        self.assertEqual(60, payload[4])
        self.assertEqual(0x2C, payload[12])
        self.assertEqual(0x01, payload[13])
        self.assertEqual(state, proto.parse_timers_readback(payload))

        short_readback = bytes([0x00, 0x05, 0x00, 0x00])
        preserved = proto.parse_timers_readback(short_readback, preserve_slots=state.slot_durations_seconds)
        self.assertIsNotNone(preserved)
        self.assertEqual(300, preserved.quick_timer_seconds)
        self.assertEqual(state.slot_durations_seconds, preserved.slot_durations_seconds)

    def test_faces_table_mutations(self) -> None:
        table = proto.default_faces_table()
        updated = (
            table.with_face_enabled(0x0B, False)
            .with_face_starred(0x0A, True)
            .with_ordered_ids([0x0A, 0x05])
        )
        by_id = {e.id: e for e in updated.entries}
        self.assertFalse(by_id[0x0B].enabled)
        self.assertTrue(by_id[0x0A].starred)
        self.assertEqual(1, by_id[0x0A].slot)
        self.assertEqual(2, by_id[0x05].slot)
        self.assertEqual(0x04, updated.raw_payload[0])

    def test_weekday_world_time_preserves_offset_and_badge(self) -> None:
        state = proto.WeekdayWorldTimeState(world_time_offset_seconds=32_400, badge_count=4)
        payload = proto.encode_weekday_world_time_payload(state)
        self.assertEqual(18, len(payload))
        self.assertEqual("00007E90", proto.to_hex(payload[:4], ""))
        self.assertEqual(b"4 4 4 4 4 4 4 ", payload[4:18])
        parsed = proto.parse_weekday_world_time_readback(payload, preserve_badge_count=0)
        self.assertIsNotNone(parsed)
        self.assertEqual(32_400, parsed.world_time_offset_seconds)
        self.assertEqual("11", proto.format_badge_cell(15))

    def test_watch_config_rmw(self) -> None:
        cfg = proto.default_watch_config().with_auto_sleep(False, 30).with_backlight_rgb(0xFF, 0x40, 0x00)
        self.assertFalse(cfg.auto_sleep_enabled)
        self.assertEqual(30, cfg.auto_sleep_seconds)
        self.assertEqual("#FF4000", cfg.backlight_hex)
        self.assertEqual(15, len(cfg.raw_bytes))

    def test_activity_and_forge_codecs(self) -> None:
        self.assertEqual(5, proto.parse_activity_count(bytes([0, 0, 0, 5])))
        rec = proto.parse_activity_record(
            bytes([
                0x00, 0x00, 0x00, 0x00,
                0x67, 0x5B, 0x10, 0x00,
                0x67, 0x5B, 0x1E, 0x10,
                0x00, 0x00, 0x04, 0xD2,
            ])
        )
        self.assertIsNotNone(rec)
        self.assertEqual(1234, rec.steps)

        reply = proto.parse_forge_handshake_reply(b"H1,gly,3")
        self.assertIsNotNone(reply)
        self.assertEqual("1", reply.protocol_version)
        self.assertEqual("gly", reply.face_id)
        self.assertEqual("3", reply.face_version)
        self.assertIsNone(proto.parse_forge_handshake_reply(b"BAD"))


class MockWatchTransport(dbg.BleTransport):
    """In-memory mock BLE watch verifying 20-byte chunked TX/RX and command flows."""

    name = "mock"

    def __init__(self) -> None:
        self._on_notify = None
        self._rx_asm = proto.FrameStreamAssembler()
        self.sent_frames: list[proto.OlleeFrame] = []
        self.config = proto.default_watch_config()
        self.activity_committed = False

    async def scan(self, timeout: float = 1.0, include_all: bool = False):
        return [dbg.DiscoveredDevice("AA:BB:CC:DD:EE:FF", "Ollee Watch", -45, (proto.UUID_NUS_SERVICE,))]

    async def connect(self, address: str, on_notify):
        self._on_notify = on_notify

    async def disconnect(self) -> None:
        self._on_notify = None

    def has_characteristic(self, uuid: str) -> bool:
        return uuid.lower() in {
            proto.UUID_NUS_RX,
            proto.UUID_NUS_TX,
            proto.UUID_FORGE_RX,
            proto.UUID_FORGE_TX,
        }

    def _emit_nus(self, frame: bytes) -> None:
        assert self._on_notify is not None
        # Deliberately split across 20-byte BLE ATT notifications
        for chunk in proto.split_chunks(frame, 20):
            self._on_notify(proto.UUID_NUS_TX, chunk)

    async def write_characteristic(self, uuid: str, data: bytes) -> None:
        if uuid.lower() == proto.UUID_FORGE_RX:
            if data == b"Q" and self._on_notify:
                self._on_notify(proto.UUID_FORGE_TX, b"H1,dbg,2")
            return

        for frame in self._rx_asm.ingest(data):
            self.sent_frames.append(frame)
            resp_t = proto.response_target(frame.target)
            if frame.target == proto.Target.GET_VERSION:
                payload = bytearray(36)
                payload[8:16] = b"01.05.00"
                payload[16:24] = b"00.01.10"
                payload[34:36] = bytes([0x0B, 0x54])  # 2900 mV
                self._emit_nus(proto.encode_frame(resp_t, bytes(payload)))
            elif frame.target == proto.Target.GET_CONFIG:
                self._emit_nus(proto.encode_frame(resp_t, self.config.raw_bytes))
            elif frame.target == proto.Target.SET_CONFIG:
                self.config = proto.WatchConfigState(frame.payload)
                self._emit_nus(proto.encode_frame(resp_t, b"\x00"))
            elif frame.target == proto.Target.GET_ACTIVITY_COUNT:
                self._emit_nus(proto.encode_frame(resp_t, bytes([0, 0, 0, 1])))
            elif frame.target == proto.Target.GET_ACTIVITY_RECORD:
                self._emit_nus(
                    proto.encode_frame(
                        resp_t,
                        bytes([
                            0, 0, 0, 0,
                            0x67, 0x5B, 0x10, 0x00,
                            0x67, 0x5B, 0x1E, 0x10,
                            0, 0, 0x01, 0x2C,  # 300 steps
                        ]),
                    )
                )
            elif frame.target == proto.Target.COMMIT_ACTIVITY:
                self.activity_committed = True
                self._emit_nus(proto.encode_frame(resp_t, b"\x00"))
            else:
                self._emit_nus(proto.encode_frame(resp_t, b"\x00"))


class MockSessionTests(unittest.TestCase):
    def test_session_end_to_end_commands(self) -> None:
        async def _run() -> None:
            transport = MockWatchTransport()
            session = dbg.OlleeWatchSession(transport, verbose=False)
            await session.connect("AA:BB:CC:DD:EE:FF")

            await dbg.execute_command(session, "version")
            self.assertIsNotNone(session.device_info)
            self.assertEqual("01.05.00", session.device_info.hardware_version)
            self.assertEqual(2900, session.device_info.battery_millivolts)

            await dbg.execute_command(session, "config rgb #112233")
            self.assertEqual("#112233", transport.config.backlight_hex)

            # Activity drain without --commit must NOT commit
            await dbg.execute_command(session, "activity")
            self.assertFalse(transport.activity_committed)

            # Activity drain WITH --commit commits
            await dbg.execute_command(session, "activity --commit")
            self.assertTrue(transport.activity_committed)

            await dbg.execute_command(session, "forge handshake")
            self.assertIsNotNone(session.forge_handshake)
            self.assertEqual("dbg", session.forge_handshake.face_id)

            await session.disconnect()

        asyncio.run(_run())


if __name__ == "__main__":
    unittest.main()
