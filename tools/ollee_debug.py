#!/usr/bin/env python3
"""OpenOllee PC BLE Debugger & Interactive CLI.

Connects directly from your PC's Bluetooth adapter to an Ollee Watch over BLE
(Nordic UART Service + Forge Bridge) to test and debug every watch feature,
inspect live TX/RX CRC-16 frames, and probe undocumented OAP targets.

Backends:
  - bleak (cross-platform: Linux, macOS, Windows) — used automatically if installed
  - bluez (Linux BlueZ over python-dbus + PyGObject) — built-in zero-install fallback
"""

from __future__ import annotations

import argparse
import asyncio
import datetime
import os
import shlex
import sys
import threading
import time
from abc import ABC, abstractmethod
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

# Ensure `tools/` is on sys.path when invoked as `python3 tools/ollee_debug.py`
sys.path.insert(0, str(Path(__file__).resolve().parent))

import ollee_protocol as proto


# ---- Discovered Device Model ----

@dataclass(frozen=True)
class DiscoveredDevice:
    address: str
    name: str
    rssi: int | None
    uuids: tuple[str, ...] = ()

    @property
    def advertises_nus(self) -> bool:
        return any(u.lower() == proto.UUID_NUS_SERVICE for u in self.uuids)

    @property
    def is_likely_ollee(self) -> bool:
        lower = self.name.lower()
        return "ollee" in lower or lower == "crs"


# ---- Abstract BLE Transport ----

NotifyCallback = Callable[[str, bytes], None]


class BleTransport(ABC):
    name: str = "unknown"

    @abstractmethod
    async def scan(self, timeout: float = 6.0, include_all: bool = False) -> list[DiscoveredDevice]:
        ...

    @abstractmethod
    async def connect(self, address: str, on_notify: NotifyCallback) -> None:
        ...

    @abstractmethod
    async def disconnect(self) -> None:
        ...

    @abstractmethod
    def has_characteristic(self, uuid: str) -> bool:
        ...

    @abstractmethod
    async def write_characteristic(self, uuid: str, data: bytes) -> None:
        ...

    def debug_info(self) -> str:
        return self.name


# ---- Backend 1: bleak (Cross-Platform) ----

class BleakTransport(BleTransport):
    name = "bleak"

    def __init__(self, adapter: str | None = None) -> None:
        import bleak  # type: ignore[import-not-found]

        self._bleak = bleak
        self._adapter = adapter
        self._client = None
        self._chars: dict[str, object] = {}

    async def scan(self, timeout: float = 6.0, include_all: bool = False) -> list[DiscoveredDevice]:
        kwargs = {"timeout": timeout, "return_adv": True}
        if self._adapter:
            kwargs["adapter"] = self._adapter
        found = await self._bleak.BleakScanner.discover(**kwargs)
        results: list[DiscoveredDevice] = []
        for device, adv in found.values():
            name = (adv.local_name or device.name or "").strip()
            uuids = tuple(u.lower() for u in (adv.service_uuids or []))
            entry = DiscoveredDevice(
                address=device.address,
                name=name or "Unnamed BLE Device",
                rssi=adv.rssi,
                uuids=uuids,
            )
            if include_all or entry.is_likely_ollee or entry.advertises_nus:
                results.append(entry)
        results.sort(
            key=lambda d: (
                d.is_likely_ollee,
                d.advertises_nus,
                d.rssi if d.rssi is not None else -999,
            ),
            reverse=True,
        )
        return results

    async def connect(self, address: str, on_notify: NotifyCallback) -> None:
        kwargs = {}
        if self._adapter:
            kwargs["adapter"] = self._adapter
        client = self._bleak.BleakClient(address, **kwargs)
        await client.connect()
        self._client = client
        self._chars.clear()

        for service in client.services:
            for char in service.characteristics:
                self._chars[char.uuid.lower()] = char

        if proto.UUID_NUS_RX not in self._chars or proto.UUID_NUS_TX not in self._chars:
            await self.disconnect()
            raise RuntimeError(
                f"Device {address} does not expose Nordic UART Service ({proto.UUID_NUS_SERVICE})"
            )

        def make_cb(char_uuid: str):
            def _cb(_sender: object, data: bytearray) -> None:
                on_notify(char_uuid, bytes(data))

            return _cb

        await client.start_notify(proto.UUID_NUS_TX, make_cb(proto.UUID_NUS_TX))
        if proto.UUID_FORGE_TX in self._chars:
            await client.start_notify(proto.UUID_FORGE_TX, make_cb(proto.UUID_FORGE_TX))

    async def disconnect(self) -> None:
        if self._client is not None:
            try:
                if self._client.is_connected:
                    await self._client.disconnect()
            finally:
                self._client = None
                self._chars.clear()

    def has_characteristic(self, uuid: str) -> bool:
        return uuid.lower() in self._chars

    def debug_info(self) -> str:
        mtu = getattr(self._client, "mtu_size", None) if self._client else None
        rx = self._chars.get(proto.UUID_NUS_RX)
        tx = self._chars.get(proto.UUID_NUS_TX)
        rx_props = getattr(rx, "properties", []) if rx else []
        tx_props = getattr(tx, "properties", []) if tx else []
        return f"bleak (mtu={mtu}, rx={rx_props}, tx={tx_props})"

    async def write_characteristic(self, uuid: str, data: bytes) -> None:
        if self._client is None:
            raise RuntimeError("Not connected")
        char = self._chars.get(uuid.lower())
        if char is None:
            raise RuntimeError(f"Characteristic {uuid} not found")
        props = getattr(char, "properties", [])
        use_response = "write" in props
        await self._client.write_gatt_char(char, data, response=use_response)


# ---- Backend 2: Linux BlueZ over D-Bus (Zero-install fallback) ----

class BluezDbusTransport(BleTransport):
    name = "bluez-dbus"

    def __init__(self, adapter: str | None = None) -> None:
        import dbus  # type: ignore[import-not-found]
        import dbus.mainloop.glib  # type: ignore[import-not-found]
        from gi.repository import GLib  # type: ignore[import-not-found]

        self._dbus = dbus
        self._glib = GLib
        dbus.mainloop.glib.threads_init()
        dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
        self._bus = dbus.SystemBus()
        self._adapter_name = adapter
        self._adapter_path = self._resolve_adapter_path(adapter)

        self._mainloop = None
        self._loop_thread: threading.Thread | None = None

        self._device_path: str | None = None
        self._chars: dict[str, tuple[str, set[str], int | None]] = {}  # uuid -> (obj_path, flags, mtu)
        self._signal_matches: list[object] = []
        self._notify_fds: list[int] = []
        self._notify_modes: dict[str, str] = {}
        self._asyncio_loop: asyncio.AbstractEventLoop | None = None

    def _ensure_glib_loop(self) -> None:
        if self._mainloop is None:
            self._mainloop = self._glib.MainLoop()
            self._loop_thread = threading.Thread(target=self._mainloop.run, daemon=True)
            self._loop_thread.start()

    def _get_objects(self) -> dict:
        om = self._dbus.Interface(
            self._bus.get_object("org.bluez", "/"),
            "org.freedesktop.DBus.ObjectManager",
        )
        return om.GetManagedObjects()

    def _resolve_adapter_path(self, adapter: str | None) -> str:
        if adapter:
            return adapter if adapter.startswith("/") else f"/org/bluez/{adapter}"
        for path, ifaces in self._get_objects().items():
            if "org.bluez.Adapter1" in ifaces:
                return str(path)
        return "/org/bluez/hci0"

    def _collect_devices(self, include_all: bool) -> list[DiscoveredDevice]:
        results: list[DiscoveredDevice] = []
        prefix = self._adapter_path + "/"
        for path, ifaces in self._get_objects().items():
            if not str(path).startswith(prefix):
                continue
            dev = ifaces.get("org.bluez.Device1")
            if not dev:
                continue
            address = str(dev.get("Address", ""))
            if not address:
                continue
            name = str(dev.get("Name") or dev.get("Alias") or "").strip()
            rssi_raw = dev.get("RSSI")
            rssi = int(rssi_raw) if rssi_raw is not None else None
            uuids = tuple(str(u).lower() for u in dev.get("UUIDs", []))
            entry = DiscoveredDevice(
                address=address,
                name=name or "Unnamed BLE Device",
                rssi=rssi,
                uuids=uuids,
            )
            if include_all or entry.is_likely_ollee or entry.advertises_nus:
                results.append(entry)
        results.sort(
            key=lambda d: (
                d.is_likely_ollee,
                d.advertises_nus,
                d.rssi if d.rssi is not None else -999,
            ),
            reverse=True,
        )
        return results

    async def scan(self, timeout: float = 6.0, include_all: bool = False) -> list[DiscoveredDevice]:
        adapter_iface = self._dbus.Interface(
            self._bus.get_object("org.bluez", self._adapter_path),
            "org.bluez.Adapter1",
        )
        try:
            adapter_iface.SetDiscoveryFilter({"Transport": self._dbus.String("le")})
        except Exception:
            pass
        started = False
        try:
            adapter_iface.StartDiscovery()
            started = True
        except Exception as exc:
            if "InProgress" not in str(exc):
                raise
        try:
            await asyncio.sleep(timeout)
            return self._collect_devices(include_all=include_all)
        finally:
            if started:
                try:
                    adapter_iface.StopDiscovery()
                except Exception:
                    pass

    def _find_device_path(self, address: str) -> str | None:
        target = address.upper()
        prefix = self._adapter_path + "/"
        for path, ifaces in self._get_objects().items():
            if not str(path).startswith(prefix):
                continue
            dev = ifaces.get("org.bluez.Device1")
            if dev and str(dev.get("Address", "")).upper() == target:
                return str(path)
        return None

    async def connect(self, address: str, on_notify: NotifyCallback) -> None:
        dev_path = self._find_device_path(address)
        if dev_path is None:
            # Trigger a brief LE discovery so BlueZ populates the device object
            await self.scan(timeout=4.0, include_all=True)
            dev_path = self._find_device_path(address)
        if dev_path is None:
            raise RuntimeError(
                f"Device {address} not found by BlueZ on {self._adapter_path}. "
                "Wake the watch (press a button) and try scanning again."
            )

        dev_obj = self._bus.get_object("org.bluez", dev_path)
        dev_iface = self._dbus.Interface(dev_obj, "org.bluez.Device1")
        props_iface = self._dbus.Interface(dev_obj, "org.freedesktop.DBus.Properties")

        if not bool(props_iface.Get("org.bluez.Device1", "Connected")):
            try:
                await asyncio.to_thread(lambda: dev_iface.Connect(timeout=12))
            except Exception as exc:
                err_str = str(exc)
                if "InProgress" in err_str:
                    raise RuntimeError(
                        "BlueZ still has a previous connection attempt in progress. "
                        "Wait a few seconds, wake Bluetooth on the watch, and retry."
                    ) from None
                if "NoReply" in err_str or "br-connection-page-timeout" in err_str or "le-connection-abort-by-local" in err_str:
                    try:
                        await asyncio.to_thread(dev_iface.Disconnect)
                    except Exception:
                        pass
                    raise RuntimeError(
                        f"Timed out connecting to {address} — make sure BLE is awake/advertising on the watch "
                        "(press/trigger Bluetooth on the watch) and retry."
                    ) from None
                raise

        self._device_path = dev_path

        # Wait for GATT service resolution
        deadline = time.monotonic() + 15.0
        while time.monotonic() < deadline:
            if bool(props_iface.Get("org.bluez.Device1", "ServicesResolved")):
                break
            await asyncio.sleep(0.15)
        else:
            await self.disconnect()
            raise RuntimeError("Timed out waiting for BlueZ GATT service discovery")

        self._chars.clear()
        prefix = dev_path + "/"
        for path, ifaces in self._get_objects().items():
            if not str(path).startswith(prefix):
                continue
            ch = ifaces.get("org.bluez.GattCharacteristic1")
            if not ch:
                continue
            uuid = str(ch.get("UUID", "")).lower()
            flags = {str(f) for f in ch.get("Flags", [])}
            mtu_raw = ch.get("MTU")
            mtu = int(mtu_raw) if mtu_raw is not None else None
            self._chars[uuid] = (str(path), flags, mtu)

        if proto.UUID_NUS_RX not in self._chars or proto.UUID_NUS_TX not in self._chars:
            await self.disconnect()
            raise RuntimeError(
                f"Device {address} does not expose Nordic UART Service ({proto.UUID_NUS_SERVICE})"
            )

        loop = asyncio.get_running_loop()
        self._asyncio_loop = loop

        def subscribe(char_uuid: str) -> None:
            cpath, _, _ = self._chars[char_uuid]
            c_iface = self._dbus.Interface(
                self._bus.get_object("org.bluez", cpath),
                "org.bluez.GattCharacteristic1",
            )

            # Prefer AcquireNotify (direct SOCK_SEQPACKET fd) so back-to-back notifications
            # are never coalesced/dropped by D-Bus PropertiesChanged, and we see exact ATT MTU.
            try:
                fd_obj, acq_mtu = c_iface.AcquireNotify({})
                raw_fd = fd_obj.take()
                mtu_int = int(acq_mtu)
                os.set_blocking(raw_fd, False)
                self._notify_fds.append(raw_fd)
                self._notify_modes[char_uuid] = f"acquire-notify(mtu={mtu_int})"

                def _on_fd_readable(fd: int = raw_fd, u: str = char_uuid, buf_sz: int = max(mtu_int, 517)) -> None:
                    try:
                        chunk = os.read(fd, buf_sz)
                    except BlockingIOError:
                        return
                    except OSError:
                        loop.remove_reader(fd)
                        return
                    if not chunk:
                        loop.remove_reader(fd)
                        return
                    on_notify(u, chunk)

                loop.call_soon_threadsafe(loop.add_reader, raw_fd, _on_fd_readable)
                return
            except Exception as acq_err:
                self._notify_modes[char_uuid] = f"start-notify(acquire_err={type(acq_err).__name__})"

            def _on_props_changed(iface: str, changed: dict, _invalidated: list) -> None:
                if iface == "org.bluez.GattCharacteristic1" and "Value" in changed:
                    raw = bytes(int(b) for b in changed["Value"])
                    loop.call_soon_threadsafe(on_notify, char_uuid, raw)

            self._ensure_glib_loop()
            match = self._bus.add_signal_receiver(
                _on_props_changed,
                signal_name="PropertiesChanged",
                dbus_interface="org.freedesktop.DBus.Properties",
                path=cpath,
            )
            self._signal_matches.append(match)
            c_iface.StartNotify()

        await asyncio.to_thread(subscribe, proto.UUID_NUS_TX)
        if proto.UUID_FORGE_TX in self._chars:
            await asyncio.to_thread(subscribe, proto.UUID_FORGE_TX)

    async def disconnect(self) -> None:
        loop = self._asyncio_loop
        for fd in self._notify_fds:
            if loop is not None:
                try:
                    loop.remove_reader(fd)
                except Exception:
                    pass
            try:
                os.close(fd)
            except OSError:
                pass
        self._notify_fds.clear()
        self._notify_modes.clear()

        for uuid in (proto.UUID_NUS_TX, proto.UUID_FORGE_TX):
            entry = self._chars.get(uuid)
            if entry:
                try:
                    c_iface = self._dbus.Interface(
                        self._bus.get_object("org.bluez", entry[0]),
                        "org.bluez.GattCharacteristic1",
                    )
                    c_iface.StopNotify()
                except Exception:
                    pass

        for match in self._signal_matches:
            try:
                match.remove()
            except Exception:
                pass
        self._signal_matches.clear()

        if self._device_path is not None:
            try:
                dev_iface = self._dbus.Interface(
                    self._bus.get_object("org.bluez", self._device_path),
                    "org.bluez.Device1",
                )
                await asyncio.to_thread(dev_iface.Disconnect)
            except Exception:
                pass
            self._device_path = None
        self._chars.clear()
        if self._mainloop is not None:
            try:
                self._mainloop.quit()
            except Exception:
                pass
            self._mainloop = None

    def has_characteristic(self, uuid: str) -> bool:
        return uuid.lower() in self._chars

    def debug_info(self) -> str:
        rx = self._chars.get(proto.UUID_NUS_RX)
        tx = self._chars.get(proto.UUID_NUS_TX)
        rx_info = f"flags={sorted(rx[1])}, mtu={rx[2]}" if rx else "missing"
        tx_mode = self._notify_modes.get(proto.UUID_NUS_TX, "none")
        tx_info = f"flags={sorted(tx[1])}, mtu={tx[2]}, {tx_mode}" if tx else "missing"
        return f"bluez-dbus (rx=[{rx_info}], tx=[{tx_info}])"

    async def write_characteristic(self, uuid: str, data: bytes) -> None:
        entry = self._chars.get(uuid.lower())
        if entry is None:
            raise RuntimeError(f"Characteristic {uuid} not found")
        cpath, flags, _ = entry
        write_type = "request" if "write" in flags else "command"
        c_iface = self._dbus.Interface(
            self._bus.get_object("org.bluez", cpath),
            "org.bluez.GattCharacteristic1",
        )
        payload = self._dbus.Array([self._dbus.Byte(b) for b in data], signature="y")
        options = {"type": self._dbus.String(write_type)}
        await asyncio.to_thread(c_iface.WriteValue, payload, options)


def create_transport(backend: str = "auto", adapter: str | None = None) -> BleTransport:
    if backend in ("auto", "bleak"):
        try:
            return BleakTransport(adapter=adapter)
        except ImportError:
            if backend == "bleak":
                raise RuntimeError(
                    "Python package 'bleak' is not installed.\n"
                    "Install it with:\n"
                    "  sudo pacman -S python-bleak   # Arch Linux\n"
                    "or:\n"
                    "  python3 -m venv tools/.venv && tools/.venv/bin/pip install bleak"
                )
    if backend in ("auto", "bluez"):
        try:
            return BluezDbusTransport(adapter=adapter)
        except ImportError as exc:
            raise RuntimeError(
                "No BLE backend available (neither 'bleak' nor Linux 'dbus'+'gi').\n"
                "Install bleak in a venv:\n"
                "  python3 -m venv tools/.venv && tools/.venv/bin/pip install bleak"
            ) from exc
    raise ValueError(f"Unknown backend: {backend}")


# ---- Watch Session & Protocol Logger ----

@dataclass
class LogEntry:
    timestamp: str
    direction: str
    label: str
    crc_valid: bool | None
    raw: bytes
    summary: str

    def format_line(self) -> str:
        crc_tag = ""
        if self.crc_valid is True:
            crc_tag = " [CRC OK]"
        elif self.crc_valid is False:
            crc_tag = " [CRC FAIL!]"
        hex_str = proto.to_hex(self.raw)
        return f"[{self.timestamp}] {self.direction:<8} {self.label}{crc_tag} | {self.summary}\n    HEX: {hex_str}"


class OlleeWatchSession:
    def __init__(self, transport: BleTransport, verbose: bool = True) -> None:
        self.transport = transport
        self.verbose = verbose
        self.assembler = proto.FrameStreamAssembler()
        self.write_lock = asyncio.Lock()
        self.logs: list[LogEntry] = []

        # Cached watch state + loaded flags (prevent accidental default overwrite on RMW!)
        self.device_info: proto.WatchDeviceInfo | None = None
        self.name_tag: str | None = None
        self.alarm_state: proto.WatchAlarmState = proto.WatchAlarmState()
        self.alarm_loaded: bool = False
        self.timers_state: proto.WatchTimersState = proto.WatchTimersState()
        self.config_state: proto.WatchConfigState = proto.default_watch_config()
        self.config_loaded: bool = False
        self.weekday_wt_state: proto.WeekdayWorldTimeState = proto.WeekdayWorldTimeState()
        self.weekday_wt_loaded: bool = False
        self.faces_table: proto.WatchFacesTable = proto.default_faces_table()
        self.faces_loaded: bool = False
        self.forge_handshake: proto.ForgeHandshakeReply | None = None

        # Pending response waiters keyed by response target byte
        self._waiters: dict[int, list[asyncio.Future[proto.OlleeFrame]]] = {}
        self._forge_waiters: list[asyncio.Future[bytes]] = []

    @property
    def forge_available(self) -> bool:
        return self.transport.has_characteristic(proto.UUID_FORGE_RX)

    async def connect(self, address: str) -> None:
        self.assembler.reset()
        await self.transport.connect(address, self._on_notify)
        self._record(
            "INFO",
            "BLE",
            None,
            b"",
            f"Connected to {address} via {self.transport.debug_info()} "
            f"(Forge={'yes' if self.forge_available else 'no'})",
            force_print=True,
        )

    async def disconnect(self) -> None:
        await self.transport.disconnect()
        self._record("INFO", "BLE", None, b"", "Disconnected", force_print=True)

    def _record(
        self,
        direction: str,
        label: str,
        crc_valid: bool | None,
        raw: bytes,
        summary: str,
        force_print: bool = False,
    ) -> None:
        ts = datetime.datetime.now().strftime("%H:%M:%S.%f")[:-3]
        entry = LogEntry(ts, direction, label, crc_valid, raw, summary)
        self.logs.append(entry)
        if self.verbose or force_print:
            if raw:
                print(entry.format_line())
            else:
                print(f"[{ts}] {direction:<8} {label} | {summary}")

    def _on_notify(self, char_uuid: str, data: bytes) -> None:
        if char_uuid.lower() == proto.UUID_FORGE_TX:
            reply = proto.parse_forge_handshake_reply(data)
            ascii_txt = proto.to_printable_ascii(data)
            if reply is not None:
                self.forge_handshake = reply
                summary = f"Forge face={reply.face_id} proto={reply.protocol_version} ver={reply.face_version}"
            else:
                summary = f'Forge RX "{ascii_txt}"'
            self._record("FORGE_RX", "FORGE_TX", None, data, summary)
            while self._forge_waiters:
                fut = self._forge_waiters.pop(0)
                if not fut.done():
                    fut.set_result(data)
            return

        self._record("RAW_RX", "NUS_TX", None, data, f"Chunk ({len(data)}B)")
        for frame in self.assembler.ingest(data):
            self._handle_frame(frame)

    def _handle_frame(self, frame: proto.OlleeFrame) -> None:
        label = proto.describe_target(frame.target)
        summary = f"{len(frame.payload)}B payload" if frame.crc_valid else "CRC mismatch!"
        self._record("RX", label, frame.crc_valid, frame.raw_bytes, summary)

        if frame.crc_valid:
            self._update_cached_state(frame)

        waiters = self._waiters.get(frame.target)
        if waiters:
            while waiters:
                fut = waiters.pop(0)
                if not fut.done():
                    fut.set_result(frame)
                    break

    def _update_cached_state(self, frame: proto.OlleeFrame) -> None:
        t = frame.target
        if t == proto.response_target(proto.Target.GET_VERSION):
            self.device_info = proto.parse_version_reply(frame.payload)
        elif t == proto.response_target(proto.Target.GET_NAME_TAG):
            self.name_tag = proto.parse_name_tag_reply(frame.payload)
        elif t == proto.response_target(proto.Target.GET_ALARM):
            parsed = proto.parse_alarm_readback(frame.payload)
            if parsed is not None:
                self.alarm_state = parsed
                self.alarm_loaded = True
        elif t == proto.response_target(proto.Target.GET_TIMERS):
            parsed = proto.parse_timers_readback(
                frame.payload,
                preserve_slots=self.timers_state.slot_durations_seconds,
            )
            if parsed is not None:
                self.timers_state = parsed
        elif t == proto.response_target(proto.Target.GET_CONFIG):
            parsed = proto.parse_config_readback(frame.payload)
            if parsed is not None:
                self.config_state = parsed
                self.config_loaded = True
        elif t == proto.response_target(proto.Target.GET_WEEKDAYS_WORLD_TIME):
            parsed = proto.parse_weekday_world_time_readback(
                frame.payload, preserve_badge_count=self.weekday_wt_state.badge_count
            )
            if parsed is not None:
                self.weekday_wt_state = parsed
                self.weekday_wt_loaded = True
        elif t == proto.response_target(proto.Target.GET_FACES):
            table = proto.parse_faces_table(frame.payload)
            if table.entries:
                self.faces_table = table
                self.faces_loaded = True

    async def send_frame(self, target: int, frame: bytes, summary: str) -> None:
        async with self.write_lock:
            self._record("TX", proto.describe_target(target), True, frame, summary)
            for chunk in proto.split_chunks(frame, proto.DEFAULT_ATT_CHUNK_SIZE):
                await self.transport.write_characteristic(proto.UUID_NUS_RX, chunk)

    async def send_raw_nus(self, raw: bytes) -> None:
        async with self.write_lock:
            self._record("TX_RAW", "NUS_RX", None, raw, f"Raw {len(raw)}B")
            for chunk in proto.split_chunks(raw, proto.DEFAULT_ATT_CHUNK_SIZE):
                await self.transport.write_characteristic(proto.UUID_NUS_RX, chunk)

    async def request(
        self,
        target: int,
        payload: bytes = b"",
        summary: str | None = None,
        timeout: float = 6.0,
    ) -> proto.OlleeFrame | None:
        resp_target = proto.response_target(target)
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[proto.OlleeFrame] = loop.create_future()
        self._waiters.setdefault(resp_target, []).append(fut)

        frame = proto.encode_frame(target, payload)
        desc = summary or (
            f"Read {proto.describe_target(target)}"
            if not payload
            else f"Write {proto.describe_target(target)} ({len(payload)}B)"
        )
        await self.send_frame(target, frame, desc)

        try:
            return await asyncio.wait_for(fut, timeout=timeout)
        except asyncio.TimeoutError:
            waiters = self._waiters.get(resp_target, [])
            if fut in waiters:
                waiters.remove(fut)
            return None

    async def send_forge(self, data: bytes, timeout: float = 2.0) -> bytes | None:
        if not self.forge_available:
            raise RuntimeError("Forge service (C6FB0001) is not present on this watch")
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[bytes] = loop.create_future()
        self._forge_waiters.append(fut)
        async with self.write_lock:
            self._record(
                "FORGE_TX",
                "FORGE_RX",
                None,
                data,
                f'Forge TX "{proto.to_printable_ascii(data)}"',
            )
            await self.transport.write_characteristic(proto.UUID_FORGE_RX, data)
        try:
            return await asyncio.wait_for(fut, timeout=timeout)
        except asyncio.TimeoutError:
            if fut in self._forge_waiters:
                self._forge_waiters.remove(fut)
            return None

    def export_log(self, path: str) -> int:
        out = Path(path)
        lines = [entry.format_line() for entry in self.logs]
        out.write_text("\n".join(lines) + "\n", encoding="utf-8")
        return len(lines)


# ---- Parsing & Formatting Helpers for CLI Commands ----

def parse_int_auto(text: str) -> int:
    return int(text, 0)


def parse_duration(text: str) -> int:
    """Parse seconds ('90'), MM:SS ('05:00'), or HH:MM:SS ('1:30:00')."""
    if ":" not in text:
        return int(text)
    parts = [int(p) for p in text.split(":")]
    if len(parts) == 2:
        return parts[0] * 60 + parts[1]
    if len(parts) == 3:
        return parts[0] * 3600 + parts[1] * 60 + parts[2]
    raise ValueError(f"Invalid duration: {text!r}")


def parse_utc_offset(text: str) -> int:
    """Parse '+09:00', '-05:30', '+2', or raw seconds like '32400'."""
    s = text.strip()
    if ":" in s:
        sign = -1 if s.startswith("-") else 1
        body = s.lstrip("+-")
        h_str, m_str = body.split(":", 1)
        return sign * (int(h_str) * 3600 + int(m_str) * 60)
    val = int(s)
    # Treat small values like +2 or -5 as hours if prefixed with +/-? Keep explicit: raw seconds if abs > 18
    if s[0] in "+-" and abs(val) <= 18:
        return val * 3600
    return val


def parse_rgb_hex(text: str) -> tuple[int, int, int]:
    cleaned = text.strip().lstrip("#").removeprefix("0x").removeprefix("0X")
    if len(cleaned) != 6:
        raise ValueError(f"Expected 6-digit hex color like #38BDF8, got {text!r}")
    r = int(cleaned[0:2], 16)
    g = int(cleaned[2:4], 16)
    b = int(cleaned[4:6], 16)
    return r, g, b


def parse_day_mask(text: str) -> int:
    low = text.strip().lower()
    if low == "all":
        return proto.ALL_DAYS_MASK
    if low == "weekdays":
        return proto.WEEKDAYS_MASK
    if low == "weekend":
        return (1 << 6) | (1 << 7)
    if low == "none":
        return 0
    name_to_bit = {
        "mon": 1, "mo": 1, "1": 1,
        "tue": 2, "tu": 2, "2": 2,
        "wed": 3, "we": 3, "3": 3,
        "thu": 4, "th": 4, "4": 4,
        "fri": 5, "fr": 5, "5": 5,
        "sat": 6, "sa": 6, "6": 6,
        "sun": 7, "su": 7, "7": 7,
    }
    mask = 0
    for token in low.split(","):
        tok = token.strip()
        if not tok:
            continue
        if tok not in name_to_bit:
            raise ValueError(f"Unknown day {tok!r}; use mon,tue,wed,thu,fri,sat,sun or all/weekdays")
        mask |= 1 << name_to_bit[tok]
    return mask


def resolve_face_id(token: str, table: proto.WatchFacesTable) -> int:
    try:
        return parse_int_auto(token)
    except ValueError:
        pass
    needle = token.strip().lower()
    for entry in table.entries:
        if entry.label.lower() == needle or needle in entry.label.lower():
            return entry.id
    for fid, fname in proto.KNOWN_FACES.items():
        if fname.lower() == needle or needle in fname.lower():
            return fid
    raise ValueError(f"Unknown face {token!r}. Pass a hex ID (e.g. 0x0A) or face name.")


def print_version(info: proto.WatchDeviceInfo | None) -> None:
    if info is None:
        print("  Version/Battery: <not read>")
        return
    mv = f"{info.battery_millivolts} mV ({info.battery_millivolts / 1000:.2f} V, ~{info.battery_percent}%)" if info.battery_millivolts is not None else "unknown"
    print(f"  HW Version : {info.hardware_version or 'unknown'}")
    print(f"  FW Version : {info.firmware_version or 'unknown'}")
    print(f"  Battery    : {mv}")


def print_alarm(state: proto.WatchAlarmState) -> None:
    chime = (
        proto.CHIME_NAMES[state.chime_id]
        if 0 <= state.chime_id < len(proto.CHIME_NAMES)
        else f"Custom #{state.chime_id}"
    )
    days = ",".join(state.active_days()) or "none"
    hours = state.active_hours()
    hours_str = f"{hours[0]:02d}:00-{hours[-1]:02d}:00 ({len(hours)}h)" if hours else "none"
    print(f"  Alarm      : {'ON' if state.enabled else 'OFF'} at {state.hour:02d}:{state.minute:02d} ({days})")
    print(f"  Chime      : #{state.chime_id} ({chime}) | Snooze: {'ON' if state.snooze_enabled else 'OFF'} ({state.snooze_minutes}m)")
    print(f"  Hourly     : {'ON' if state.hourly_chime_enabled else 'OFF'} | Active hours: {hours_str} (mask 0x{state.hourly_active_hours_mask:06X})")


def print_timers(state: proto.WatchTimersState) -> None:
    print(f"  Quick Timer: {proto.format_duration(state.quick_timer_seconds)} ({state.quick_timer_seconds}s)")
    non_zero = [
        f"#{i + 1}={proto.format_duration(s)}"
        for i, s in enumerate(state.slot_durations_seconds)
        if s > 0
    ]
    print(f"  Intervals  : {', '.join(non_zero) if non_zero else '(all empty)'}")


def print_config(cfg: proto.WatchConfigState) -> None:
    mask = cfg.settings_bitmask
    bits_set = [i for i in range(32) if (mask >> i) & 1]
    print(f"  Bitmask    : 0x{mask:08X} (bits set: {bits_set})")
    print(f"  Auto-Sleep : {'ON' if cfg.auto_sleep_enabled else 'OFF'} ({cfg.auto_sleep_seconds}s)")
    print(f"  Backlight  : {cfg.backlight_hex or 'N/A (non-RGB payload)'}")
    print(f"  Raw ({len(cfg.raw_bytes):2d}B) : {proto.to_hex(cfg.raw_bytes)}")


def print_worldtime(wt: proto.WeekdayWorldTimeState) -> None:
    print(f"  World Time : {proto.format_utc_offset(wt.world_time_offset_seconds)} ({wt.world_time_offset_seconds}s)")
    print(f"  Weekdays   : {' | '.join(wt.weekday_labels)}")
    if wt.badge_count > 0:
        print(f"  Badge      : {wt.badge_count} (rendered cell '{proto.format_badge_cell(wt.badge_count)}')")


def print_faces(table: proto.WatchFacesTable) -> None:
    print(f"  Header     : {proto.to_hex(table.raw_payload[:6])}")
    print("  Slot  ID    State     Star  Name")
    print("  ----  ----  --------  ----  ----------------")
    for e in table.ordered_entries:
        st = "ENABLED " if e.enabled else "hidden  "
        star = " ★  " if e.starred else "    "
        print(f"  {e.slot:4d}  0x{e.id:02X}  {st}  {star}  {e.label}")


# ---- Interactive Command Dispatcher ----

HELP_TEXT = """
OpenOllee PC Debugger Commands:
  info / refresh                         Read all watch registers & show dashboard
  version                                Read HW/FW version & battery voltage (0x2A)
  nametag [TEXT]                         Read name tag (0x2E) or set 6-char ASCII tag (0x2F)
  sync-clock [LAT LON]                   Sync system time, UTC offset & coords (0x23)

  alarm                                  Read current alarm & hourly chime (0x2B)
  alarm set HH:MM [options...]           Write alarm (0x25):
      --on / --off                         Enable/disable alarm
      --days mon,tue,...|all|weekdays      Active days
      --chime 0..10                        Melody ID
      --snooze <min> | --no-snooze         Snooze duration or disable
      --hourly on|off                      Hourly chime toggle
  chime <0..10>                          Play live chime preview on watch

  timers                                 Read quick & interval timers (0x2C)
  timers quick <SEC|MM:SS> [save|start]  Write/start quick countdown timer (0x26)
  timers intervals <d1,d2,...> [save|start]
                                         Write/start up to 10 interval slots (0x26)

  faces                                  Read & display watch faces table (0x37)
  faces enable|disable <ID|NAME>         Show/hide a face via RMW (0x36)
  faces star|unstar <ID|NAME>            Toggle Favorite Glance star via RMW (0x36)
  faces order <ID1,ID2,...>              Set display slot order via RMW (0x36)

  nametag <TEXT>                         Set 6-char ASCII name tag (0x2F)
  worldtime                              Read world time & weekday labels (0x35)
  worldtime offset <±HH:MM|SEC>          Set world time offset (0x34, preserves labels)
  worldtime weekdays MO TU WE TH FR SA SU
                                         Set 7 two-char weekday cells (0x34)
  worldtime badge <0..11>                Push/clear notification badge (0x34)

  config                                 Read device config & RGB backlight (0x32)
  config autosleep <on|off> [5|10|30|60|120]
                                         Update auto-sleep via RMW (0x33)
  config rgb <#RRGGBB>                   Update RGB backlight color via RMW (0x33)
  config bit <0..31> <0|1>               Flip raw config bitmask bit via RMW (0x33)

  remote <backlight|clock|nametag|alarm|steps | B0 B1 B2>
                                         Send Remote I/O trigger (0x38)
  flash <#RRGGBB>                        Run full alert flash sequence & restore color

  activity [--commit]                    Drain activity step records (0x27/0x28).
                                         Safe by default: only sends 0x2D with --commit!

  forge handshake                        Send 'Q' on Forge bridge (C6FB0001)
  forge send <ASCII>                     Send raw 20-byte ASCII frame on Forge bridge

  read <TARGET>                          Send empty-payload read (e.g. read 0x2A)
  write <TARGET> [HEX...]                Send framed CRC-16 write (e.g. write 0x2F 48 69)
  probe <START> <END> [--delay 0.35]     Sweep read targets (skips 0x2D commit by default)
  raw <HEX...>                           Write unframed raw bytes directly to NUS RX

  verbose <on|off>                       Toggle live TX/RX hex frame dump
  save-log <PATH>                        Export timestamped TX/RX capture log
  help                                   Show this help
  quit / exit                            Disconnect and exit
""".strip()


async def execute_command(session: OlleeWatchSession, line: str) -> bool:
    """Execute one REPL/CLI command. Returns False to exit."""
    tokens = shlex.split(line)
    if not tokens:
        return True
    cmd = tokens[0].lower()
    args = tokens[1:]

    if cmd in ("quit", "exit", "q"):
        return False

    if cmd in ("help", "?"):
        print(HELP_TEXT)
        return True

    if cmd == "verbose":
        if not args:
            print(f"Verbose logging is {'ON' if session.verbose else 'OFF'}")
        else:
            session.verbose = args[0].lower() in ("on", "1", "true", "yes")
            print(f"Verbose logging set to {'ON' if session.verbose else 'OFF'}")
        return True

    if cmd == "save-log":
        if not args:
            print("Usage: save-log <path>")
            return True
        count = session.export_log(args[0])
        print(f"Saved {count} log entries to {args[0]}")
        return True

    if cmd == "version":
        resp = await session.request(proto.Target.GET_VERSION)
        if resp is None:
            print("Timed out waiting for VERSION_BATTERY (0x4A)")
        else:
            print_version(session.device_info)
        return True

    if cmd == "temp":
        print("Note: 0x2E is actually GET_NAME_TAG on hardware (use 'nametag'). Reading 0x2E:")
        resp = await session.request(proto.Target.GET_NAME_TAG)
        if resp is None:
            print("Timed out waiting for NAME_TAG_DATA (0x4E)")
        else:
            print(f"  Name Tag (0x2E): {session.name_tag or proto.to_hex(resp.payload)}")
        return True

    if cmd in ("info", "refresh"):
        targets = [
            proto.Target.GET_VERSION,
            proto.Target.GET_NAME_TAG,
            proto.Target.GET_ALARM,
            proto.Target.GET_TIMERS,
            proto.Target.GET_CONFIG,
            proto.Target.GET_WEEKDAYS_WORLD_TIME,
            proto.Target.GET_FACES,
        ]
        for t in targets:
            await session.request(t, timeout=6.0)
        print("\n=== Watch Snapshot ===")
        print_version(session.device_info)
        print(f"  Name Tag   : {session.name_tag or '<none>'}")
        print_alarm(session.alarm_state)
        print_timers(session.timers_state)
        print_config(session.config_state)
        print_worldtime(session.weekday_wt_state)
        print_faces(session.faces_table)
        if session.forge_available:
            print(f"  Forge      : available (handshake={session.forge_handshake})")
        print()
        return True

    if cmd == "sync-clock":
        lat = float(args[0]) if len(args) >= 2 else 0.0
        lon = float(args[1]) if len(args) >= 2 else 0.0
        now_local = datetime.datetime.now().astimezone()
        epoch = int(now_local.timestamp())
        offset_sec = int(now_local.utcoffset().total_seconds()) if now_local.utcoffset() else 0
        payload = proto.encode_clock_payload(epoch, offset_sec, lat, lon)
        resp = await session.request(
            proto.Target.SET_CLOCK,
            payload,
            summary=f"Sync clock {now_local.isoformat(timespec='seconds')} ({lat:.3f}, {lon:.3f})",
        )
        print("Clock synced (ACK received)" if resp else "Clock frame sent (no ACK within timeout)")
        return True

    if cmd == "alarm":
        if not args or args[0].lower() == "read":
            resp = await session.request(proto.Target.GET_ALARM)
            if resp is None:
                print("Timed out waiting for ALARM_DATA (0x4B)")
            else:
                print_alarm(session.alarm_state)
            return True

        if args[0].lower() == "set":
            # Ensure we have current state for RMW
            if len(args) < 2:
                print("Usage: alarm set HH:MM [--on|--off] [--days ...] [--chime 0..10] [--snooze N|--no-snooze] [--hourly on|off]")
                return True
            h_str, m_str = args[1].split(":", 1)
            st = session.alarm_state
            enabled = st.enabled
            hourly = st.hourly_chime_enabled
            snooze_en = st.snooze_enabled
            snooze_min = st.snooze_minutes
            day_mask = st.day_mask
            chime_id = st.chime_id

            i = 2
            while i < len(args):
                tok = args[i].lower()
                if tok == "--on":
                    enabled = True
                elif tok == "--off":
                    enabled = False
                elif tok == "--no-snooze":
                    snooze_en = False
                elif tok == "--snooze" and i + 1 < len(args):
                    i += 1
                    snooze_en = True
                    snooze_min = int(args[i])
                elif tok == "--days" and i + 1 < len(args):
                    i += 1
                    day_mask = parse_day_mask(args[i])
                elif tok == "--chime" and i + 1 < len(args):
                    i += 1
                    chime_id = int(args[i])
                elif tok == "--hourly" and i + 1 < len(args):
                    i += 1
                    hourly = args[i].lower() in ("on", "1", "true", "yes")
                else:
                    raise ValueError(f"Unknown alarm option: {args[i]}")
                i += 1

            new_state = proto.WatchAlarmState(
                enabled=enabled,
                hourly_chime_enabled=hourly,
                snooze_enabled=snooze_en,
                hour=int(h_str),
                minute=int(m_str),
                day_mask=day_mask,
                chime_id=chime_id,
                snooze_minutes=snooze_min,
                hourly_active_hours_mask=st.hourly_active_hours_mask,
            )
            await session.request(
                proto.Target.SET_ALARM,
                proto.encode_alarm_payload(new_state, play_now=False),
                summary=f"Set alarm {new_state.hour:02d}:{new_state.minute:02d} enabled={new_state.enabled}",
            )
            await session.request(proto.Target.GET_ALARM)
            print_alarm(session.alarm_state)
            return True

        print("Usage: alarm | alarm set HH:MM [--on|--off] [--days ...] [--chime N]")
        return True

    if cmd == "chime":
        if not args:
            for idx, cname in enumerate(proto.CHIME_NAMES):
                print(f"  {idx:2d}: {cname}")
            print("Usage: chime <0..10>")
            return True
        chime_id = int(args[0])
        st = session.alarm_state
        preview_state = proto.WatchAlarmState(
            enabled=st.enabled,
            hourly_chime_enabled=st.hourly_chime_enabled,
            snooze_enabled=st.snooze_enabled,
            hour=st.hour,
            minute=st.minute,
            day_mask=st.day_mask,
            chime_id=chime_id,
            snooze_minutes=st.snooze_minutes,
            hourly_active_hours_mask=st.hourly_active_hours_mask,
        )
        await session.request(
            proto.Target.SET_ALARM,
            proto.encode_alarm_payload(preview_state, play_now=True),
            summary=f"Preview chime #{chime_id}",
        )
        return True

    if cmd == "timers":
        if not args or args[0].lower() == "read":
            resp = await session.request(proto.Target.GET_TIMERS)
            if resp is None:
                print("Timed out waiting for TIMERS_DATA (0x4C)")
            else:
                print_timers(session.timers_state)
            return True

        sub = args[0].lower()
        if sub == "quick" and len(args) >= 2:
            sec = parse_duration(args[1])
            mode_arg = args[2].lower() if len(args) >= 3 else "save"
            mode = proto.TimerStartMode.START_SINGLE if mode_arg == "start" else proto.TimerStartMode.SAVE
            new_state = proto.WatchTimersState(
                quick_timer_seconds=sec,
                slot_durations_seconds=session.timers_state.slot_durations_seconds,
            )
            await session.request(
                proto.Target.SET_TIMERS,
                proto.encode_timers_payload(new_state, mode),
                summary=f"Quick timer {proto.format_duration(sec)} ({mode.name})",
            )
            session.timers_state = new_state
            print_timers(new_state)
            return True

        if sub == "intervals" and len(args) >= 2:
            raw_slots = [parse_duration(x) for x in args[1].split(",") if x.strip()]
            if len(raw_slots) > proto.TIMER_SLOT_COUNT:
                raise ValueError(f"At most {proto.TIMER_SLOT_COUNT} interval slots supported")
            padded = tuple(raw_slots + [0] * (proto.TIMER_SLOT_COUNT - len(raw_slots)))
            mode_arg = args[2].lower() if len(args) >= 3 else "save"
            mode = proto.TimerStartMode.START_INTERVAL if mode_arg == "start" else proto.TimerStartMode.SAVE
            new_state = proto.WatchTimersState(
                quick_timer_seconds=session.timers_state.quick_timer_seconds,
                slot_durations_seconds=padded,
            )
            await session.request(
                proto.Target.SET_TIMERS,
                proto.encode_timers_payload(new_state, mode),
                summary=f"Interval timers ({len(raw_slots)} slots, {mode.name})",
            )
            session.timers_state = new_state
            print_timers(new_state)
            return True

        print("Usage: timers | timers quick <SEC|MM:SS> [save|start] | timers intervals <d1,d2,...> [save|start]")
        return True

    if cmd == "faces":
        if not args or args[0].lower() == "read":
            resp = await session.request(proto.Target.GET_FACES)
            if resp is None:
                print("Timed out waiting for FACES_DATA (0x57)")
            else:
                print_faces(session.faces_table)
            return True

        # Ensure latest table from watch before RMW
        resp = await session.request(proto.Target.GET_FACES, timeout=6.0)
        if not session.faces_loaded or (resp is not None and not resp.crc_valid):
            print("Refusing to write faces: could not read valid faces table from watch first.")
            return True
        sub = args[0].lower()
        if sub in ("enable", "disable") and len(args) >= 2:
            fid = resolve_face_id(" ".join(args[1:]), session.faces_table)
            updated = session.faces_table.with_face_enabled(fid, sub == "enable")
            await session.request(proto.Target.SET_FACES, updated.raw_payload, summary=f"{sub} face 0x{fid:02X}")
            session.faces_table = updated
            print_faces(updated)
            return True

        if sub in ("star", "unstar") and len(args) >= 2:
            fid = resolve_face_id(" ".join(args[1:]), session.faces_table)
            updated = session.faces_table.with_face_starred(fid, sub == "star")
            await session.request(proto.Target.SET_FACES, updated.raw_payload, summary=f"{sub} face 0x{fid:02X}")
            session.faces_table = updated
            print_faces(updated)
            return True

        if sub == "order" and len(args) >= 2:
            ids = [resolve_face_id(tok, session.faces_table) for tok in args[1].split(",") if tok.strip()]
            updated = session.faces_table.with_ordered_ids(ids)
            await session.request(proto.Target.SET_FACES, updated.raw_payload, summary="Reorder faces")
            session.faces_table = updated
            print_faces(updated)
            return True

        print("Usage: faces | faces enable|disable|star|unstar <ID|NAME> | faces order <ID1,ID2,...>")
        return True

    if cmd == "nametag":
        if not args or args[0].lower() == "read":
            resp = await session.request(proto.Target.GET_NAME_TAG)
            if resp is None:
                print("Timed out waiting for NAME_TAG_DATA (0x4E)")
            else:
                print(f'  Name Tag: "{session.name_tag or ""}"')
            return True
        text = proto.sanitize_name_tag(" ".join(args), pad_to_six=True)
        await session.request(
            proto.Target.SET_NAME_TAG,
            text.encode("ascii"),
            summary=f'Set Name Tag "{text}"',
        )
        session.name_tag = text.strip()
        print(f'Name tag set to "{text}"')
        return True

    if cmd == "worldtime":
        if not args or args[0].lower() == "read":
            resp = await session.request(proto.Target.GET_WEEKDAYS_WORLD_TIME)
            if resp is None:
                print("Timed out waiting for WEEKDAYS_WT_DATA (0x55)")
            else:
                print_worldtime(session.weekday_wt_state)
            return True

        resp = await session.request(proto.Target.GET_WEEKDAYS_WORLD_TIME, timeout=6.0)
        if not session.weekday_wt_loaded or (resp is not None and not resp.crc_valid):
            print("Refusing to write worldtime/weekdays: could not read valid current register from watch first.")
            return True
        sub = args[0].lower()
        cur = session.weekday_wt_state
        if sub == "offset" and len(args) >= 2:
            offset_sec = parse_utc_offset(args[1])
            updated = proto.WeekdayWorldTimeState(offset_sec, cur.weekday_labels, cur.badge_count)
        elif sub == "weekdays" and len(args) == 8:
            updated = proto.WeekdayWorldTimeState(cur.world_time_offset_seconds, tuple(args[1:8]), 0)
        elif sub == "badge" and len(args) >= 2:
            updated = proto.WeekdayWorldTimeState(cur.world_time_offset_seconds, cur.weekday_labels, max(0, int(args[1])))
        else:
            print("Usage: worldtime | worldtime offset <±HH:MM|SEC> | worldtime weekdays MO TU WE TH FR SA SU | worldtime badge <0..11>")
            return True

        await session.request(
            proto.Target.SET_WEEKDAYS_WORLD_TIME,
            proto.encode_weekday_world_time_payload(updated),
            summary=f"Write WorldTime/Weekdays ({proto.format_utc_offset(updated.world_time_offset_seconds)})",
        )
        session.weekday_wt_state = updated
        print_worldtime(updated)
        return True

    if cmd == "config":
        if not args or args[0].lower() == "read":
            resp = await session.request(proto.Target.GET_CONFIG)
            if resp is None:
                print("Timed out waiting for CONFIG_DATA (0x52)")
            else:
                print_config(session.config_state)
            return True

        resp = await session.request(proto.Target.GET_CONFIG, timeout=6.0)
        if not session.config_loaded or (resp is not None and not resp.crc_valid):
            print("Refusing to write config: could not read valid current config from watch first (prevents clobbering watch bitmask).")
            return True
        sub = args[0].lower()
        cfg = session.config_state
        if sub == "autosleep" and len(args) >= 2:
            en = args[1].lower() in ("on", "1", "true", "yes")
            period = int(args[2]) if len(args) >= 3 else cfg.auto_sleep_seconds
            if en and period not in proto.ALLOWED_AUTOSLEEP_SECONDS:
                period = 120
            updated = cfg.with_auto_sleep(en, period)
        elif sub == "rgb" and len(args) >= 2:
            r, g, b = parse_rgb_hex(args[1])
            updated = cfg.with_backlight_rgb(r, g, b)
        elif sub == "bit" and len(args) >= 3:
            bit_idx = int(args[1])
            en = args[2].lower() in ("1", "on", "true", "yes")
            updated = cfg.with_bit(bit_idx, en)
        else:
            print("Usage: config | config autosleep <on|off> [5|10|30|60|120] | config rgb <#RRGGBB> | config bit <0..31> <0|1>")
            return True

        await session.request(proto.Target.SET_CONFIG, updated.raw_bytes, summary="Write device config (RMW)")
        session.config_state = updated
        print_config(updated)
        return True

    if cmd == "remote":
        if not args:
            print(f"Usage: remote <{'|'.join(proto.REMOTE_ACTIONS.keys())} | B0 B1 B2>")
            return True
        if len(args) == 1 and args[0].lower() in proto.REMOTE_ACTIONS:
            b0, b1, b2 = proto.REMOTE_ACTIONS[args[0].lower()]
            label = args[0].lower()
        elif len(args) == 3:
            b0, b1, b2 = parse_int_auto(args[0]), parse_int_auto(args[1]), parse_int_auto(args[2])
            label = f"({b0},{b1},{b2})"
        else:
            print(f"Usage: remote <{'|'.join(proto.REMOTE_ACTIONS.keys())} | B0 B1 B2>")
            return True
        await session.request(
            proto.Target.SET_REMOTE_IO,
            bytes([b0 & 0xFF, b1 & 0xFF, b2 & 0xFF]),
            summary=f"Remote I/O {label}",
            timeout=1.5,
        )
        return True

    if cmd == "flash":
        if not args:
            print("Usage: flash <#RRGGBB>")
            return True
        r, g, b = parse_rgb_hex(args[0])
        resp = await session.request(proto.Target.GET_CONFIG, timeout=6.0)
        if not session.config_loaded or (resp is not None and not resp.crc_valid):
            print("Refusing to run flash: could not read valid current config from watch first (prevents clobbering watch bitmask/color).")
            return True
        original = session.config_state
        alert_cfg = original.with_backlight_rgb(r, g, b)
        await session.send_frame(
            proto.Target.SET_CONFIG,
            proto.build_config_write_frame(alert_cfg),
            f"Alert flash RGB #{r:02X}{g:02X}{b:02X}",
        )
        await session.send_frame(
            proto.Target.SET_REMOTE_IO,
            proto.build_remote_io_frame(*proto.REMOTE_ACTIONS["clock"]),
            "Alert flash: return to Clock face",
        )
        await asyncio.sleep(0.12)
        await session.send_frame(
            proto.Target.SET_REMOTE_IO,
            proto.build_remote_io_frame(*proto.REMOTE_ACTIONS["backlight"]),
            "Alert flash: trigger backlight",
        )
        if original.supports_rgb_backlight and original.backlight_rgb != (r, g, b):
            await asyncio.sleep(1.5)
            await session.send_frame(
                proto.Target.SET_CONFIG,
                proto.build_config_write_frame(original),
                "Alert flash: restore normal backlight color",
            )
        return True

    if cmd == "activity":
        commit = "--commit" in args
        count_resp = await session.request(proto.Target.GET_ACTIVITY_COUNT)
        if count_resp is None:
            print("Timed out waiting for ACTIVITY_COUNT (0x47)")
            return True
        count = proto.parse_activity_count(count_resp.payload)
        if count is None:
            print(f"Malformed activity count payload: {proto.to_hex(count_resp.payload)}")
            return True
        print(f"  Pending activity records on watch: {count}")
        records: list[proto.WatchActivityRecord] = []
        for idx in range(count):
            rec_resp = await session.request(proto.Target.GET_ACTIVITY_RECORD, timeout=10.0)
            if rec_resp is None:
                print(f"  Timed out at record {idx + 1}/{count}; aborting without commit.")
                return True
            rec = proto.parse_activity_record(rec_resp.payload)
            if rec is None:
                print(f"  Invalid record length ({len(rec_resp.payload)}B); aborting without commit.")
                return True
            records.append(rec)
            start_dt = datetime.datetime.fromtimestamp(rec.start_epoch_seconds).strftime("%Y-%m-%d %H:%M")
            end_dt = datetime.datetime.fromtimestamp(rec.end_epoch_seconds).strftime("%H:%M")
            print(f"    [{idx + 1:3d}] {start_dt}..{end_dt} | steps={rec.steps:<6d} | flags=0x{rec.type_flags:08X}")
        total_steps = sum(r.steps for r in records)
        print(f"  Total drained: {len(records)} records, {total_steps} steps")
        if commit and records:
            ack = await session.request(proto.Target.COMMIT_ACTIVITY, summary="COMMIT_ACTIVITY (0x2D)")
            print("  Committed (watch queue cleared)." if ack else "  Commit sent (no ACK within timeout).")
        elif records:
            print("  (Watch queue NOT cleared. Re-run with 'activity --commit' to clear it.)")
        return True

    if cmd == "forge":
        if not args:
            print("Usage: forge handshake | forge send <ASCII>")
            return True
        sub = args[0].lower()
        if sub == "handshake":
            reply_bytes = await session.send_forge(proto.FORGE_HANDSHAKE_QUERY)
            if reply_bytes is None:
                print("No Forge reply within timeout")
            else:
                parsed = proto.parse_forge_handshake_reply(reply_bytes)
                print(f"Forge reply: {parsed or proto.to_printable_ascii(reply_bytes)}")
            return True
        if sub == "send" and len(args) >= 2:
            data = proto.encode_forge_ascii_frame(" ".join(args[1:]))
            reply_bytes = await session.send_forge(data)
            if reply_bytes is not None:
                print(f'Forge reply: "{proto.to_printable_ascii(reply_bytes)}"')
            return True
        print("Usage: forge handshake | forge send <ASCII>")
        return True

    if cmd == "read":
        if not args:
            print("Usage: read <0xTARGET> (e.g. read 0x2A)")
            return True
        target = parse_int_auto(args[0])
        if target == proto.Target.ENTER_BOOTLOADER and "--allow-dangerous" not in args:
            print("Blocked: 0x21 enters STM32WB55 OTA bootloader ('boot' screen). Pass --allow-dangerous only if intentional.")
            return True
        resp = await session.request(target, timeout=6.0)
        if resp is None:
            print(f"No response for target 0x{target:02X}")
        else:
            print(
                f"Reply 0x{resp.target:02X} ({len(resp.payload)}B, crc_ok={resp.crc_valid}): "
                f"{proto.to_hex(resp.payload)} | ASCII: \"{proto.to_printable_ascii(resp.payload)}\""
            )
        return True

    if cmd == "write":
        if not args:
            print("Usage: write <0xTARGET> [HEX BYTES...]")
            return True
        target = parse_int_auto(args[0])
        allow_dangerous = "--allow-dangerous" in args
        hex_args = [a for a in args[1:] if a != "--allow-dangerous"]
        if target == proto.Target.ENTER_BOOTLOADER and not allow_dangerous:
            print("Blocked: 0x21 enters STM32WB55 OTA bootloader ('boot' screen). Pass --allow-dangerous only if intentional.")
            return True
        payload = proto.parse_hex_bytes(" ".join(hex_args)) if hex_args else b""
        resp = await session.request(target, payload, timeout=6.0)
        if resp is None:
            print(f"Sent write to 0x{target:02X} (no reply within timeout)")
        else:
            print(
                f"Reply 0x{resp.target:02X} ({len(resp.payload)}B, crc_ok={resp.crc_valid}): "
                f"{proto.to_hex(resp.payload)}"
            )
        return True

    if cmd == "raw":
        if not args:
            print("Usage: raw <HEX BYTES...>")
            return True
        raw = proto.parse_hex_bytes(" ".join(args))
        await session.send_raw_nus(raw)
        return True

    if cmd == "probe":
        if len(args) < 2:
            print("Usage: probe <0xSTART> <0xEND> [--delay 0.35] [--include-commit]")
            return True
        start = parse_int_auto(args[0])
        end = parse_int_auto(args[1])
        delay = 0.35
        include_commit = "--include-commit" in args
        if "--delay" in args:
            idx = args.index("--delay")
            delay = float(args[idx + 1])

        hits: list[tuple[int, proto.OlleeFrame]] = []
        print(f"Probing empty-payload reads 0x{start:02X}..0x{end:02X} (delay={delay}s)...")
        for t in range(start, end + 1):
            if t == proto.Target.ENTER_BOOTLOADER:
                print(f"  Skipping 0x{t:02X} (ENTER_BOOTLOADER — puts watch into OTA 'boot' mode!)")
                continue
            if t == proto.Target.COMMIT_ACTIVITY and not include_commit:
                print(f"  Skipping 0x{t:02X} (COMMIT_ACTIVITY clears watch step queue; pass --include-commit to include)")
                continue
            resp = await session.request(t, timeout=0.9)
            if resp is not None:
                hits.append((t, resp))
                print(
                    f"  HIT 0x{t:02X} -> 0x{resp.target:02X} ({len(resp.payload)}B): "
                    f"{proto.to_hex(resp.payload)} | \"{proto.to_printable_ascii(resp.payload)}\""
                )
            await asyncio.sleep(delay)
        print(f"Probe complete: {len(hits)} target(s) responded.")
        return True

    print(f"Unknown command: {cmd!r}. Type 'help' for available commands.")
    return True


# ---- Scanning & Auto-Selection ----

async def scan_and_print(transport: BleTransport, timeout: float, include_all: bool) -> list[DiscoveredDevice]:
    print(f"Scanning for BLE devices via {transport.name} ({timeout:.1f}s)...")
    devices = await transport.scan(timeout=timeout, include_all=include_all)
    if not devices:
        print("No matching Ollee watches found. Tip: wake the watch (press a button) or pass --all.")
        return []
    print(f"\nFound {len(devices)} device(s):")
    print("  #  Address            RSSI  NUS  Name")
    print("  -  -----------------  ----  ---  --------------------")
    for idx, dev in enumerate(devices, start=1):
        rssi_s = f"{dev.rssi:4d}" if dev.rssi is not None else " n/a"
        nus_s = "yes" if dev.advertises_nus else " no"
        tag = " [Ollee]" if dev.is_likely_ollee else ""
        print(f"  {idx}  {dev.address:<17}  {rssi_s}  {nus_s}  {dev.name}{tag}")
    print()
    return devices


async def resolve_address(transport: BleTransport, address: str | None, scan_timeout: float) -> str:
    if address:
        return address
    devices = await scan_and_print(transport, timeout=scan_timeout, include_all=False)
    if not devices:
        raise RuntimeError("No Ollee Watch found during scan. Pass MAC address explicitly or wake watch.")
    if len(devices) == 1:
        print(f"Auto-selecting {devices[0].name} ({devices[0].address})")
        return devices[0].address
    choice = input(f"Select watch [1-{len(devices)}] (default 1): ").strip()
    idx = int(choice) - 1 if choice else 0
    return devices[idx].address


# ---- Main Entrypoint ----

async def run_repl(session: OlleeWatchSession) -> None:
    try:
        import readline  # noqa: F401
    except ImportError:
        pass

    print("Type 'help' for commands, 'info' to read all watch state, or 'quit' to exit.")
    while True:
        try:
            line = await asyncio.to_thread(input, "ollee> ")
        except (EOFError, KeyboardInterrupt):
            print()
            break
        try:
            keep_going = await execute_command(session, line)
            if not keep_going:
                break
        except Exception as exc:
            print(f"Error: {exc}")


async def async_main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        description="OpenOllee PC BLE Debugger — talk directly to an Ollee Watch from your PC."
    )
    parser.add_argument(
        "--backend",
        choices=("auto", "bleak", "bluez"),
        default="auto",
        help="BLE backend (default: auto — uses bleak if installed, else Linux BlueZ D-Bus)",
    )
    parser.add_argument(
        "--adapter",
        default=None,
        help="Bluetooth adapter name on Linux (e.g. hci0)",
    )
    parser.add_argument(
        "--quiet",
        action="store_true",
        help="Disable verbose live TX/RX hex frame logs",
    )

    sub = parser.add_subparsers(dest="subcommand")

    p_scan = sub.add_parser("scan", help="Scan for nearby Ollee watches")
    p_scan.add_argument("--all", action="store_true", dest="include_all", help="Show all BLE devices")
    p_scan.add_argument("--timeout", type=float, default=6.0, help="Scan duration in seconds")

    p_repl = sub.add_parser("repl", help="Connect to a watch and open interactive debugger")
    p_repl.add_argument("address", nargs="?", help="Watch BLE MAC address (auto-scans if omitted)")
    p_repl.add_argument("--scan-timeout", type=float, default=6.0)
    p_repl.add_argument("--no-init", action="store_true", help="Skip initial version read on connect")

    p_cmd = sub.add_parser("cmd", help="Connect, run one debugger command, and disconnect")
    p_cmd.add_argument("--address", "-a", default=None, help="Watch BLE MAC address (auto-scans if omitted)")
    p_cmd.add_argument("--scan-timeout", type=float, default=6.0)
    p_cmd.add_argument("command", nargs=argparse.REMAINDER, help="Debugger command (e.g. info, version, nametag HELLO)")

    args = parser.parse_args(argv)
    if not args.subcommand:
        parser.print_help()
        return 0

    transport = create_transport(backend=args.backend, adapter=args.adapter)

    if args.subcommand == "scan":
        await scan_and_print(transport, timeout=args.timeout, include_all=args.include_all)
        return 0

    if args.subcommand == "repl":
        address = await resolve_address(transport, args.address, args.scan_timeout)
        session = OlleeWatchSession(transport, verbose=not args.quiet)
        await session.connect(address)
        try:
            if not args.no_init:
                await execute_command(session, "version")
            await run_repl(session)
        finally:
            await session.disconnect()
        return 0

    if args.subcommand == "cmd":
        if not args.command:
            print("Provide a command to run, e.g.: ollee_debug.py cmd info")
            return 2
        address = await resolve_address(transport, args.address, args.scan_timeout)
        session = OlleeWatchSession(transport, verbose=not args.quiet)
        await session.connect(address)
        try:
            cmd_line = " ".join(shlex.quote(c) for c in args.command)
            await execute_command(session, cmd_line)
        finally:
            await session.disconnect()
        return 0

    return 0


def main() -> int:
    try:
        return asyncio.run(async_main(sys.argv[1:]))
    except KeyboardInterrupt:
        print("\nInterrupted.")
        return 130
    except Exception as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
