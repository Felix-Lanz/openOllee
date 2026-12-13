# OpenOllee PC BLE Debugger

Connect directly from your PC's Bluetooth adapter to an Ollee Watch over BLE to test every feature, watch live TX/RX CRC-16 frames, export captures, and probe undocumented OAP targets — no Android phone required.

## Backends
- **Linux (Zero install):** Uses your system's BlueZ D-Bus stack (`python-dbus` + `PyGObject`) automatically if `bleak` is not installed.
- **Cross-platform (`bleak`):** Automatically preferred when installed:
  ```bash
  # Arch Linux
  sudo pacman -S python-bleak
  # Or in a local virtualenv (Linux / macOS / Windows)
  python3 -m venv tools/.venv
  tools/.venv/bin/pip install bleak
  ```

## Quick Start

1. **Wake the watch** (press a watch button so it advertises BLE) and make sure your phone isn't currently connected to it (BLE allows one central connection at a time).
2. **Scan for the watch:**
   ```bash
   python3 tools/ollee_debug.py scan
   # Or show all nearby BLE devices if the watch uses a custom name:
   python3 tools/ollee_debug.py scan --all
   ```
3. **Open the interactive debugger REPL** (auto-scans if you omit the MAC address):
   ```bash
   python3 tools/ollee_debug.py repl
   # Or connect directly to a known address:
   python3 tools/ollee_debug.py repl AA:BB:CC:DD:EE:FF
   ```
4. **Or run a single one-shot command:**
   ```bash
   python3 tools/ollee_debug.py cmd info
   python3 tools/ollee_debug.py cmd -a AA:BB:CC:DD:EE:FF flash "#38BDF8"
   ```

## Example REPL Session

```text
ollee> info                                  # Read version, battery, temp, alarm, timers, config, faces
ollee> sync-clock 52.520 13.405              # Sync PC clock, UTC offset & optional lat/lon
ollee> nametag OLLEE                         # Set 6-char name tag (0x2F)
ollee> chime 4                               # Live-preview alarm melody #4 on watch
ollee> alarm set 07:30 --on --days weekdays  # Update alarm (RMW) & read back
ollee> timers quick 05:00 start              # Start 5-minute countdown timer
ollee> faces                                 # List watch faces table
ollee> faces star "Step Counter"             # Star Step Counter face (RMW)
ollee> config rgb #FF4000                    # Change RGB backlight color (RMW)
ollee> flash #00FF88                         # Full alert flash sequence + restore
ollee> activity                              # Drain steps safely (does NOT clear watch queue)
ollee> activity --commit                     # Drain steps and commit (0x2D)
ollee> read 0x2E                             # Raw target read
ollee> write 0x38 00 00 01                   # Raw framed CRC-16 write
ollee> probe 0x22 0x3F                       # Sweep read targets (auto-skips 0x21 bootloader & 0x2D commit)
ollee> save-log session.log                  # Export timestamped TX/RX capture
```

## Packet Sniffing on Linux
To inspect raw HCI / ATT packets alongside the debugger:
```bash
sudo btmon
# Or capture to a btsnoop file for Wireshark:
sudo btmon -w ollee.btsnoop
```

## Protocol Parity Tests
Verifies byte-for-byte parity with all golden vectors in `OlleeProtocolUnitTest.kt`:
```bash
python3 -m unittest discover -s tools -p 'test_*.py' -v
```
