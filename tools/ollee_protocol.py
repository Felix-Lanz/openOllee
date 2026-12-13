"""Pure-Python implementation of the OpenOllee BLE protocol (OAP + Forge).

Mirrors the Kotlin codecs in `app/src/main/java/dev/openollee/app/protocol/` byte-for-byte
so you can test, inspect, and debug an Ollee Watch directly from a PC over BLE.
"""

from __future__ import annotations

import struct
from dataclasses import dataclass, field
from enum import IntEnum
from typing import Iterable


# ---- GATT UUIDs & OAP Targets ----

UUID_NUS_SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
UUID_NUS_RX = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
UUID_NUS_TX = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"

UUID_FORGE_SERVICE = "c6fb0001-a37d-40ac-89be-887d25e1f5b3"
UUID_FORGE_RX = "c6fb0002-a37d-40ac-89be-887d25e1f5b3"
UUID_FORGE_TX = "c6fb0003-a37d-40ac-89be-887d25e1f5b3"

COMMAND_STANDARD = 0x02
RESPONSE_OFFSET = 0x20
DEFAULT_ATT_CHUNK_SIZE = 20
MIN_FRAME_BYTES = 8


class Target(IntEnum):
    ENTER_BOOTLOADER = 0x21  # DANGEROUS: reboots watch into STM32WB55 OTA 'boot' mode!
    SET_CLOCK = 0x23
    SET_ALARM = 0x25
    SET_TIMERS = 0x26
    GET_ACTIVITY_COUNT = 0x27
    GET_ACTIVITY_RECORD = 0x28
    GET_VERSION = 0x2A
    GET_ALARM = 0x2B
    GET_TIMERS = 0x2C
    COMMIT_ACTIVITY = 0x2D
    GET_NAME_TAG = 0x2E
    SET_NAME_TAG = 0x2F
    GET_CONFIG = 0x32
    SET_CONFIG = 0x33
    SET_WEEKDAYS_WORLD_TIME = 0x34
    GET_WEEKDAYS_WORLD_TIME = 0x35
    SET_FACES = 0x36
    GET_FACES = 0x37
    SET_REMOTE_IO = 0x38


def response_target(request_target: int) -> int:
    return (request_target + RESPONSE_OFFSET) & 0xFF


TARGET_NAMES: dict[int, str] = {
    Target.ENTER_BOOTLOADER: "ENTER_BOOTLOADER (0x21) [DANGEROUS]",
    Target.SET_CLOCK: "SET_CLOCK (0x23)",
    Target.SET_CLOCK + RESPONSE_OFFSET: "ACK_SET_CLOCK (0x43)",
    Target.SET_ALARM: "SET_ALARM (0x25)",
    Target.SET_ALARM + RESPONSE_OFFSET: "ACK_SET_ALARM (0x45)",
    Target.SET_TIMERS: "SET_TIMERS (0x26)",
    Target.SET_TIMERS + RESPONSE_OFFSET: "ACK_SET_TIMERS (0x46)",
    Target.GET_ACTIVITY_COUNT: "GET_ACTIVITY_COUNT (0x27)",
    Target.GET_ACTIVITY_COUNT + RESPONSE_OFFSET: "ACTIVITY_COUNT (0x47)",
    Target.GET_ACTIVITY_RECORD: "GET_ACTIVITY_RECORD (0x28)",
    Target.GET_ACTIVITY_RECORD + RESPONSE_OFFSET: "ACTIVITY_RECORD (0x48)",
    Target.GET_VERSION: "GET_VERSION (0x2A)",
    Target.GET_VERSION + RESPONSE_OFFSET: "VERSION_BATTERY (0x4A)",
    Target.GET_ALARM: "GET_ALARM (0x2B)",
    Target.GET_ALARM + RESPONSE_OFFSET: "ALARM_DATA (0x4B)",
    Target.GET_TIMERS: "GET_TIMERS (0x2C)",
    Target.GET_TIMERS + RESPONSE_OFFSET: "TIMERS_DATA (0x4C)",
    Target.COMMIT_ACTIVITY: "COMMIT_ACTIVITY (0x2D)",
    Target.COMMIT_ACTIVITY + RESPONSE_OFFSET: "ACK_COMMIT_ACTIVITY (0x4D)",
    Target.GET_NAME_TAG: "GET_NAME_TAG (0x2E)",
    Target.GET_NAME_TAG + RESPONSE_OFFSET: "NAME_TAG_DATA (0x4E)",
    Target.SET_NAME_TAG: "SET_NAME_TAG (0x2F)",
    Target.SET_NAME_TAG + RESPONSE_OFFSET: "ACK_NAME_TAG (0x4F)",
    Target.GET_CONFIG: "GET_CONFIG (0x32)",
    Target.GET_CONFIG + RESPONSE_OFFSET: "CONFIG_DATA (0x52)",
    Target.SET_CONFIG: "SET_CONFIG (0x33)",
    Target.SET_CONFIG + RESPONSE_OFFSET: "ACK_SET_CONFIG (0x53)",
    Target.SET_WEEKDAYS_WORLD_TIME: "SET_WEEKDAYS_WT (0x34)",
    Target.SET_WEEKDAYS_WORLD_TIME + RESPONSE_OFFSET: "ACK_WEEKDAYS_WT (0x54)",
    Target.GET_WEEKDAYS_WORLD_TIME: "GET_WEEKDAYS_WT (0x35)",
    Target.GET_WEEKDAYS_WORLD_TIME + RESPONSE_OFFSET: "WEEKDAYS_WT_DATA (0x55)",
    Target.SET_FACES: "SET_FACES (0x36)",
    Target.SET_FACES + RESPONSE_OFFSET: "ACK_SET_FACES (0x56)",
    Target.GET_FACES: "GET_FACES (0x37)",
    Target.GET_FACES + RESPONSE_OFFSET: "FACES_DATA (0x57)",
    Target.SET_REMOTE_IO: "SET_REMOTE_IO (0x38)",
    Target.SET_REMOTE_IO + RESPONSE_OFFSET: "ACK_REMOTE_IO (0x58)",
}


def describe_target(target: int) -> str:
    t = target & 0xFF
    return TARGET_NAMES.get(t, f"TARGET 0x{t:02X}")


# ---- Hex & ASCII Helpers ----

def to_hex(data: bytes | bytearray, sep: str = " ") -> str:
    return sep.join(f"{b:02X}" for b in data)


def to_printable_ascii(data: bytes | bytearray) -> str:
    return "".join(chr(b) if 0x20 <= b <= 0x7E else "." for b in data)


def parse_hex_bytes(text: str) -> bytes:
    cleaned = text.strip()
    for ch in (" ", "\t", "\n", "\r", ",", ":", "-"):
        cleaned = cleaned.replace(ch, "")
    if cleaned.lower().startswith("0x"):
        cleaned = cleaned[2:]
    if not cleaned:
        return b""
    if len(cleaned) % 2 != 0:
        raise ValueError(f"Odd number of hex digits: {text!r}")
    return bytes.fromhex(cleaned)


# ---- Framing & CRC-16/CCITT-FALSE ----

def crc16_ccitt_false(data: bytes | bytearray) -> int:
    crc = 0xFFFF
    for byte in data:
        crc ^= (byte & 0xFF) << 8
        for _ in range(8):
            if crc & 0x8000:
                crc = ((crc << 1) ^ 0x1021) & 0xFFFF
            else:
                crc = (crc << 1) & 0xFFFF
    return crc


@dataclass(frozen=True)
class OlleeFrame:
    command: int
    target: int
    payload: bytes
    crc_valid: bool
    raw_bytes: bytes = b""


def encode_frame(
    target: int,
    payload: bytes = b"",
    command: int = COMMAND_STANDARD,
) -> bytes:
    if not (0 <= target <= 0xFF):
        raise ValueError(f"Target out of range: {target}")
    if not (0 <= command <= 0xFF):
        raise ValueError(f"Command out of range: {command}")
    inner = bytes([command, target]) + bytes(payload)
    len_field = len(inner) + 4
    if len_field > 0xFF:
        raise ValueError(f"Frame payload too large for 1-byte LEN ({len_field})")
    crc = crc16_ccitt_false(inner)
    header = bytes([0x00, len_field, 0xAA, 0x55, (crc >> 8) & 0xFF, crc & 0xFF])
    return header + inner


def encode_read(target: int) -> bytes:
    return encode_frame(target, b"")


def split_chunks(frame: bytes, chunk_size: int = DEFAULT_ATT_CHUNK_SIZE) -> list[bytes]:
    if chunk_size <= 0:
        raise ValueError("chunk_size must be positive")
    if not frame:
        return []
    return [frame[i : i + chunk_size] for i in range(0, len(frame), chunk_size)]


def parse_single_frame(data: bytes) -> OlleeFrame | None:
    if len(data) < MIN_FRAME_BYTES:
        return None
    if data[0] != 0x00 or data[2] != 0xAA or data[3] != 0x55:
        return None
    expected_crc = (data[4] << 8) | data[5]
    computed_crc = crc16_ccitt_false(data[6:])
    return OlleeFrame(
        command=data[6],
        target=data[7],
        payload=bytes(data[8:]),
        crc_valid=(expected_crc == computed_crc),
        raw_bytes=bytes(data),
    )


class FrameStreamAssembler:
    """Stateful reassembler for fragmented 20-byte BLE TX notifications."""

    def __init__(self) -> None:
        self._buf = bytearray()

    def reset(self) -> None:
        self._buf.clear()

    def ingest(self, chunk: bytes | bytearray) -> list[OlleeFrame]:
        if not chunk:
            return []
        self._buf.extend(chunk)
        frames: list[OlleeFrame] = []
        while True:
            frame = self._try_extract_next()
            if frame is None:
                break
            frames.append(frame)
        return frames

    def _try_extract_next(self) -> OlleeFrame | None:
        while len(self._buf) >= 4:
            start = 0
            while start + 4 <= len(self._buf):
                if (
                    self._buf[start] == 0x00
                    and self._buf[start + 2] == 0xAA
                    and self._buf[start + 3] == 0x55
                ):
                    break
                start += 1

            if start + 4 > len(self._buf):
                keep_from = max(0, len(self._buf) - 3)
                del self._buf[:keep_from]
                return None

            if start > 0:
                del self._buf[:start]

            len_field = self._buf[1]
            if len_field < 6:
                del self._buf[:1]
                continue

            total_bytes = len_field + 2
            if len(self._buf) < total_bytes:
                return None

            frame_bytes = bytes(self._buf[:total_bytes])
            parsed = parse_single_frame(frame_bytes)
            if parsed is not None and parsed.crc_valid:
                del self._buf[:total_bytes]
                return parsed
            if parsed is not None:
                # Frame failed CRC (e.g. truncated frame followed by next valid frame).
                # Keep bytes after the 4-byte header so any embedded next frame is still recovered.
                del self._buf[:4]
                return parsed
            del self._buf[:1]
        return None


# ---- Device Info & Clock Sync ----

@dataclass(frozen=True)
class WatchDeviceInfo:
    hardware_version: str | None
    firmware_version: str | None
    battery_millivolts: int | None

    @property
    def battery_percent(self) -> int | None:
        if self.battery_millivolts is None:
            return None
        pct = round(((self.battery_millivolts - 2400) / 600.0) * 100.0)
        return max(0, min(100, pct))


def _extract_ascii(data: bytes, offset: int, length: int) -> str | None:
    if len(data) < offset + length:
        return None
    segment = data[offset : offset + length]
    if any(not (0x20 <= b <= 0x7E) for b in segment):
        return None
    return segment.decode("ascii").strip()


def parse_version_reply(payload: bytes) -> WatchDeviceInfo:
    hw = _extract_ascii(payload, 8, 8)
    fw = _extract_ascii(payload, 16, 8)
    mv = ((payload[34] << 8) | payload[35]) if len(payload) >= 36 else None
    return WatchDeviceInfo(hardware_version=hw, firmware_version=fw, battery_millivolts=mv)


def parse_name_tag_reply(payload: bytes) -> str | None:
    if not payload:
        return None
    text = payload.decode("ascii", errors="replace").strip()
    return text or None


def encode_clock_payload_millideg(
    epoch_seconds: int,
    utc_offset_seconds: int,
    lat_millideg: int,
    lon_millideg: int,
) -> bytes:
    return struct.pack(
        "<IiiiHH",
        epoch_seconds & 0xFFFFFFFF,
        utc_offset_seconds,
        lat_millideg,
        lon_millideg,
        0x0003,
        0xFFFF,
    )


def encode_clock_payload(
    epoch_seconds: int,
    utc_offset_seconds: int,
    latitude_deg: float,
    longitude_deg: float,
) -> bytes:
    return encode_clock_payload_millideg(
        epoch_seconds=epoch_seconds,
        utc_offset_seconds=utc_offset_seconds,
        lat_millideg=int(latitude_deg * 1000.0),
        lon_millideg=int(longitude_deg * 1000.0),
    )


def build_clock_sync_frame(
    epoch_seconds: int,
    utc_offset_seconds: int,
    latitude_deg: float = 0.0,
    longitude_deg: float = 0.0,
) -> bytes:
    return encode_frame(
        Target.SET_CLOCK,
        encode_clock_payload(epoch_seconds, utc_offset_seconds, latitude_deg, longitude_deg),
    )


# ---- Alarm & Hourly Chime ----

ALL_DAYS_MASK = 0b11111110  # bits 1..7 (Mon..Sun)
WEEKDAYS_MASK = 0b00111110  # bits 1..5 (Mon..Fri)
DEFAULT_HOURLY_HOURS_MASK = 0x0FFFC0  # 06:00..19:00

CHIME_NAMES = [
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
]

DAY_NAMES = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]


@dataclass(frozen=True)
class WatchAlarmState:
    enabled: bool = False
    hourly_chime_enabled: bool = True
    snooze_enabled: bool = True
    hour: int = 7
    minute: int = 0
    day_mask: int = ALL_DAYS_MASK
    chime_id: int = 0
    snooze_minutes: int = 5
    hourly_active_hours_mask: int = DEFAULT_HOURLY_HOURS_MASK

    def active_days(self) -> list[str]:
        return [DAY_NAMES[i] for i in range(7) if (self.day_mask >> (i + 1)) & 1]

    def active_hours(self) -> list[int]:
        return [h for h in range(24) if (self.hourly_active_hours_mask >> h) & 1]


def parse_alarm_readback(payload: bytes) -> WatchAlarmState | None:
    if len(payload) < 12:
        return None
    hourly_mask = payload[8] | (payload[9] << 8) | (payload[10] << 16)
    return WatchAlarmState(
        enabled=payload[0] != 0,
        hourly_chime_enabled=payload[1] != 0,
        snooze_enabled=payload[2] != 0,
        hour=max(0, min(23, payload[3])),
        minute=max(0, min(59, payload[4])),
        day_mask=payload[5] & 0xFE,
        chime_id=payload[6],
        snooze_minutes=max(1, min(60, payload[7])),
        hourly_active_hours_mask=hourly_mask,
    )


def encode_alarm_payload(state: WatchAlarmState, play_now: bool = False) -> bytes:
    if not (0 <= state.hour <= 23):
        raise ValueError(f"Invalid hour {state.hour}")
    if not (0 <= state.minute <= 59):
        raise ValueError(f"Invalid minute {state.minute}")
    out = bytearray(33)
    out[0] = 1 if state.enabled else 0
    out[1] = 1 if state.hourly_chime_enabled else 0
    out[2] = 1 if state.snooze_enabled else 0
    out[3] = state.hour
    out[4] = state.minute
    out[5] = state.day_mask & 0xFE
    out[6] = state.chime_id & 0xFF
    out[7] = max(1, min(60, state.snooze_minutes))
    out[8] = 1 if play_now else 0
    out[9] = state.hourly_active_hours_mask & 0xFF
    out[10] = (state.hourly_active_hours_mask >> 8) & 0xFF
    out[11] = (state.hourly_active_hours_mask >> 16) & 0xFF
    out[12] = 0xFF
    # Mandatory 20-byte trailer: 5 x LE u32 = 0x0000000C
    for i in range(5):
        struct.pack_into("<I", out, 13 + i * 4, 0x0000000C)
    return bytes(out)


def build_alarm_write_frame(state: WatchAlarmState, play_now: bool = False) -> bytes:
    return encode_frame(Target.SET_ALARM, encode_alarm_payload(state, play_now=play_now))


# ---- Countdown & Interval Timers ----

class TimerStartMode(IntEnum):
    SAVE = 0x00
    START_SINGLE = 0x01
    START_INTERVAL = 0x02


TIMER_SLOT_COUNT = 10
MAX_SLOT_SECONDS = 359_999


@dataclass(frozen=True)
class WatchTimersState:
    quick_timer_seconds: int = 300
    slot_durations_seconds: tuple[int, ...] = (0,) * TIMER_SLOT_COUNT


def format_duration(total_seconds: int) -> str:
    clamped = max(0, total_seconds)
    h = clamped // 3600
    m = (clamped % 3600) // 60
    s = clamped % 60
    return f"{h}:{m:02d}:{s:02d}" if h > 0 else f"{m:02d}:{s:02d}"


def encode_timers_payload(
    state: WatchTimersState,
    start_mode: TimerStartMode = TimerStartMode.SAVE,
) -> bytes:
    if len(state.slot_durations_seconds) != TIMER_SLOT_COUNT:
        raise ValueError(f"Expected {TIMER_SLOT_COUNT} timer slots")
    if state.quick_timer_seconds < 0:
        raise ValueError("quick_timer_seconds must be >= 0")
    out = bytearray(4 + TIMER_SLOT_COUNT * 4)
    out[0] = min(0xFF, state.quick_timer_seconds // 3600)
    out[1] = (state.quick_timer_seconds % 3600) // 60
    out[2] = state.quick_timer_seconds % 60
    out[3] = int(start_mode) & 0xFF
    for idx, raw_sec in enumerate(state.slot_durations_seconds):
        sec = max(0, min(MAX_SLOT_SECONDS, raw_sec))
        struct.pack_into("<I", out, 4 + idx * 4, sec)
    return bytes(out)


def build_timers_write_frame(
    state: WatchTimersState,
    start_mode: TimerStartMode = TimerStartMode.SAVE,
) -> bytes:
    return encode_frame(Target.SET_TIMERS, encode_timers_payload(state, start_mode))


def parse_timers_readback(
    payload: bytes,
    preserve_slots: tuple[int, ...] = (0,) * TIMER_SLOT_COUNT,
) -> WatchTimersState | None:
    if len(payload) < 4:
        return None
    quick = payload[0] * 3600 + payload[1] * 60 + payload[2]
    slots = [
        preserve_slots[i] if i < len(preserve_slots) else 0
        for i in range(TIMER_SLOT_COUNT)
    ]
    for i in range(TIMER_SLOT_COUNT):
        base = 4 + i * 4
        if base + 4 <= len(payload):
            (slots[i],) = struct.unpack_from("<I", payload, base)
    return WatchTimersState(quick_timer_seconds=quick, slot_durations_seconds=tuple(slots))


# ---- Watch Faces Table ----

KNOWN_FACES: dict[int, str] = {
    0x05: "Alarm",
    0x06: "World Time",
    0x07: "Stopwatch",
    0x08: "Set Clock",
    0x09: "Timer",
    0x0A: "Step Counter",
    0x0B: "Temperature",
    0x0C: "Heart Rate",
    0x0D: "Tally Counter",
    0x0E: "Flashlight",
    0x0F: "Ping",
    0x10: "Blackjack",
    0x11: "Sun & Moon",
    0x12: "Poker",
    0x13: "Multi-Alarm",
    0x14: "Weather",
    0x15: "Databank",
}

DEFAULT_FACE_IDS = [
    0x05, 0x07, 0x09, 0x11, 0x06, 0x0D, 0x08,
    0x0E, 0x0A, 0x0B, 0x0C, 0x0F, 0x10, 0x12,
]


@dataclass(frozen=True)
class WatchFaceEntry:
    id: int
    enabled: bool
    starred: bool
    slot: int

    @property
    def label(self) -> str:
        return KNOWN_FACES.get(self.id, f"Firmware Face (0x{self.id:02X})")


@dataclass(frozen=True)
class WatchFacesTable:
    raw_payload: bytes
    entries: tuple[WatchFaceEntry, ...]

    @property
    def ordered_entries(self) -> list[WatchFaceEntry]:
        return sorted(self.entries, key=lambda e: (e.slot, e.id))

    def with_face_enabled(self, face_id: int, enabled: bool) -> WatchFacesTable:
        updated = _mutate_face_byte(self.raw_payload, face_id, 2, 0x00 if enabled else 0x01)
        return parse_faces_table(updated)

    def with_face_starred(self, face_id: int, starred: bool) -> WatchFacesTable:
        updated = _mutate_face_byte(self.raw_payload, face_id, 4, 0x01 if starred else 0x00)
        return parse_faces_table(updated)

    def with_ordered_ids(self, ordered_face_ids: Iterable[int]) -> WatchFacesTable:
        buf = self.raw_payload
        for idx, face_id in enumerate(ordered_face_ids):
            buf = _mutate_face_byte(buf, face_id, 5, idx + 1)
        return parse_faces_table(buf)


def _mutate_face_byte(payload: bytes, face_id: int, field_index: int, value: int) -> bytes:
    buf = bytearray(payload)
    offset = 6
    while offset + 6 <= len(buf):
        if buf[offset] == face_id:
            buf[offset + field_index] = value & 0xFF
            break
        offset += 6
    return bytes(buf)


def parse_faces_table(payload: bytes) -> WatchFacesTable:
    entries: list[WatchFaceEntry] = []
    offset = 6
    while offset + 6 <= len(payload):
        entries.append(
            WatchFaceEntry(
                id=payload[offset],
                enabled=(payload[offset + 2] == 0),
                starred=(payload[offset + 4] != 0),
                slot=payload[offset + 5],
            )
        )
        offset += 6
    return WatchFacesTable(raw_payload=bytes(payload), entries=tuple(entries))


def default_faces_table() -> WatchFacesTable:
    raw = bytearray(6 + len(DEFAULT_FACE_IDS) * 6)
    raw[0] = 0x04
    for idx, face_id in enumerate(DEFAULT_FACE_IDS):
        base = 6 + idx * 6
        raw[base] = face_id
        raw[base + 1] = 0x01
        raw[base + 2] = 0x00
        raw[base + 3] = 0x01
        raw[base + 4] = 0x00
        raw[base + 5] = idx + 1
    return parse_faces_table(bytes(raw))


def build_faces_write_frame(table: WatchFacesTable) -> bytes:
    return encode_frame(Target.SET_FACES, table.raw_payload)


# ---- Device Config & RGB Backlight ----

MIN_CONFIG_SIZE = 8
RGB_CONFIG_SIZE = 15
BACKLIGHT_OFFSET = 8
BIT_AUTOSLEEP = 6
ALLOWED_AUTOSLEEP_SECONDS = (5, 10, 30, 60, 120)


@dataclass(frozen=True)
class WatchConfigState:
    raw_bytes: bytes

    @property
    def settings_bitmask(self) -> int:
        (val,) = struct.unpack_from(">I", self.raw_bytes, 0)
        return val

    @property
    def auto_sleep_enabled(self) -> bool:
        return self.is_bit_set(BIT_AUTOSLEEP)

    @property
    def auto_sleep_seconds(self) -> int:
        (val,) = struct.unpack_from(">I", self.raw_bytes, 4)
        return val

    @property
    def supports_rgb_backlight(self) -> bool:
        return len(self.raw_bytes) >= BACKLIGHT_OFFSET + 4

    @property
    def backlight_rgb(self) -> tuple[int, int, int] | None:
        if not self.supports_rgb_backlight:
            return None
        return (
            self.raw_bytes[BACKLIGHT_OFFSET + 1],
            self.raw_bytes[BACKLIGHT_OFFSET + 2],
            self.raw_bytes[BACKLIGHT_OFFSET + 3],
        )

    @property
    def backlight_hex(self) -> str | None:
        rgb = self.backlight_rgb
        if rgb is None:
            return None
        return f"#{rgb[0]:02X}{rgb[1]:02X}{rgb[2]:02X}"

    def is_bit_set(self, bit_index: int) -> bool:
        if not (0 <= bit_index <= 31):
            raise ValueError(f"bit_index out of range: {bit_index}")
        return ((self.settings_bitmask >> bit_index) & 1) == 1

    def with_bit(self, bit_index: int, enabled: bool) -> WatchConfigState:
        if not (0 <= bit_index <= 31):
            raise ValueError(f"bit_index out of range: {bit_index}")
        buf = bytearray(self.raw_bytes)
        mask = self.settings_bitmask
        if enabled:
            mask |= 1 << bit_index
        else:
            mask &= ~(1 << bit_index) & 0xFFFFFFFF
        struct.pack_into(">I", buf, 0, mask)
        return WatchConfigState(bytes(buf))

    def with_auto_sleep(self, enabled: bool, period_seconds: int) -> WatchConfigState:
        if enabled and period_seconds not in ALLOWED_AUTOSLEEP_SECONDS:
            raise ValueError(
                f"Auto-sleep period must be one of {ALLOWED_AUTOSLEEP_SECONDS} when enabled"
            )
        buf = bytearray(self.with_bit(BIT_AUTOSLEEP, enabled).raw_bytes)
        struct.pack_into(">I", buf, 4, period_seconds)
        return WatchConfigState(bytes(buf))

    def with_backlight_rgb(self, red: int, green: int, blue: int) -> WatchConfigState:
        target_size = max(len(self.raw_bytes), RGB_CONFIG_SIZE)
        buf = bytearray(self.raw_bytes)
        if len(buf) < target_size:
            buf.extend(b"\x00" * (target_size - len(buf)))
        buf[BACKLIGHT_OFFSET] = 0xFF
        buf[BACKLIGHT_OFFSET + 1] = red & 0xFF
        buf[BACKLIGHT_OFFSET + 2] = green & 0xFF
        buf[BACKLIGHT_OFFSET + 3] = blue & 0xFF
        return WatchConfigState(bytes(buf))


def default_watch_config() -> WatchConfigState:
    buf = bytearray(RGB_CONFIG_SIZE)
    struct.pack_into(">I", buf, 0, 1 << BIT_AUTOSLEEP)
    struct.pack_into(">I", buf, 4, 120)
    buf[8:12] = bytes([0xFF, 0x00, 0xFF, 0xCC])
    return WatchConfigState(bytes(buf))


def parse_config_readback(payload: bytes) -> WatchConfigState | None:
    if len(payload) < MIN_CONFIG_SIZE:
        return None
    return WatchConfigState(bytes(payload))


def build_config_write_frame(config: WatchConfigState) -> bytes:
    return encode_frame(Target.SET_CONFIG, config.raw_bytes)


# ---- World Time & Weekday / Badge Register ----

DEFAULT_WEEKDAYS = ("MO", "TU", "WE", "TH", "FR", "SA", "SU")
MAX_OFFSET_SECONDS = 64_800  # +/- 18h


@dataclass(frozen=True)
class WeekdayWorldTimeState:
    world_time_offset_seconds: int = 0
    weekday_labels: tuple[str, ...] = DEFAULT_WEEKDAYS
    badge_count: int = 0


def format_badge_cell(count: int) -> str:
    if count <= 0:
        return "  "
    if count <= 9:
        return f"{count} "
    if count <= 11:
        return str(count)
    return "11"


def format_utc_offset(offset_seconds: int) -> str:
    sign = "+" if offset_seconds >= 0 else "-"
    abs_sec = abs(offset_seconds)
    hours = abs_sec // 3600
    mins = (abs_sec % 3600) // 60
    return f"UTC{sign}{hours:02d}:{mins:02d}"


def encode_weekday_world_time_payload(state: WeekdayWorldTimeState) -> bytes:
    if len(state.weekday_labels) != 7:
        raise ValueError("Expected 7 weekday labels")
    offset = max(-MAX_OFFSET_SECONDS, min(MAX_OFFSET_SECONDS, state.world_time_offset_seconds))
    out = bytearray(18)
    struct.pack_into(">i", out, 0, offset)
    if state.badge_count > 0:
        badge = format_badge_cell(state.badge_count)
        cells = [badge] * 7
    else:
        cells = []
        for raw in state.weekday_labels:
            clean = "".join(ch for ch in raw if 0x20 <= ord(ch) <= 0x7E)[:2]
            cells.append(clean.ljust(2, " "))
    out[4:18] = "".join(cells).encode("ascii")
    return bytes(out)


def build_weekday_world_time_write_frame(state: WeekdayWorldTimeState) -> bytes:
    return encode_frame(Target.SET_WEEKDAYS_WORLD_TIME, encode_weekday_world_time_payload(state))


def parse_weekday_world_time_readback(
    payload: bytes,
    preserve_badge_count: int = 0,
) -> WeekdayWorldTimeState | None:
    if len(payload) < 4:
        return None
    (raw_offset,) = struct.unpack_from(">i", payload, 0)
    valid_offset = raw_offset if -MAX_OFFSET_SECONDS <= raw_offset <= MAX_OFFSET_SECONDS else 0
    if len(payload) >= 18:
        text = payload[4:18].decode("ascii", errors="replace")
        labels = tuple(text[i * 2 : i * 2 + 2] for i in range(7))
    else:
        labels = DEFAULT_WEEKDAYS
    return WeekdayWorldTimeState(
        world_time_offset_seconds=valid_offset,
        weekday_labels=labels,
        badge_count=preserve_badge_count,
    )


# ---- Activity Records, Name Tag, Remote I/O, Forge ----

@dataclass(frozen=True)
class WatchActivityRecord:
    type_flags: int
    start_epoch_seconds: int
    end_epoch_seconds: int
    steps: int


def parse_activity_count(payload: bytes) -> int | None:
    if len(payload) < 4:
        return None
    (count,) = struct.unpack_from(">I", payload, 0)
    return count


def parse_activity_record(payload: bytes) -> WatchActivityRecord | None:
    if len(payload) != 16:
        return None
    type_flags, start_ts, end_ts, steps = struct.unpack_from(">IIII", payload, 0)
    return WatchActivityRecord(
        type_flags=type_flags,
        start_epoch_seconds=start_ts,
        end_epoch_seconds=end_ts,
        steps=steps,
    )


def sanitize_name_tag(text: str, pad_to_six: bool = True) -> str:
    filtered = "".join(ch for ch in text if 0x20 <= ord(ch) <= 0x7E)[:6]
    return filtered.ljust(6, " ") if pad_to_six else filtered


def build_name_tag_frame(text: str, pad_to_six: bool = True) -> bytes:
    clean = sanitize_name_tag(text, pad_to_six=pad_to_six)
    return encode_frame(Target.SET_NAME_TAG, clean.encode("ascii"))


REMOTE_ACTIONS: dict[str, tuple[int, int, int]] = {
    "backlight": (0, 0, 1),
    "clock": (0, 3, 0),
    "nametag": (3, 0, 0),
    "alarm": (0, 1, 0),
    "steps": (0, 0, 3),
}


def build_remote_io_frame(b0: int, b1: int, b2: int) -> bytes:
    return encode_frame(Target.SET_REMOTE_IO, bytes([b0 & 0xFF, b1 & 0xFF, b2 & 0xFF]))


@dataclass(frozen=True)
class ForgeHandshakeReply:
    protocol_version: str
    face_id: str
    face_version: str
    extra_fields: tuple[str, ...] = field(default_factory=tuple)


FORGE_HANDSHAKE_QUERY = b"Q"


def encode_forge_ascii_frame(text: str) -> bytes:
    filtered = "".join(ch for ch in text if 0x20 <= ord(ch) <= 0x7E)[:20]
    return filtered.encode("ascii")


def parse_forge_handshake_reply(data: bytes) -> ForgeHandshakeReply | None:
    text = data.decode("ascii", errors="replace").strip()
    if not text.startswith("H"):
        return None
    parts = text[1:].split(",")
    if len(parts) < 3:
        return None
    return ForgeHandshakeReply(
        protocol_version=parts[0],
        face_id=parts[1],
        face_version=parts[2],
        extra_fields=tuple(parts[3:]),
    )
