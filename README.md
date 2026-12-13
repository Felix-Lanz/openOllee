# OpenOllee — Privacy-First Android Companion for Ollee Watch

An independent, open-source, clean-room Android companion app for the **Ollee Watch** (Casio F-91W / A158W / A168 smart module) built with **Kotlin, Jetpack Compose, Material 3, Room, and Android Health Connect**.

## Privacy Guarantees
- **Zero Ollee vendor servers or accounts** — your step history, presets, and notes live locally in Room SQLite.
- **Zero Google Play Services** — location sync uses Android's native `LocationManager` (with manual coordinate fallback), working out-of-the-box on GrapheneOS and de-Googled Android.
- **Offline-first by default** — zero network requests are ever made unless you explicitly enable the opt-in **Open-Meteo** weather toggle in *Settings → Privacy & Alerts*.

## Feature Parity & Hardware-Verified BLE Protocol
Communicates directly over the watch's Nordic UART Service (`6e400001-b5a3-f393-e0a9-e50e24dcca9e`) using framed CRC-16/CCITT-FALSE packets (`00 LEN AA 55 CRC16 02 TARGET PAYLOAD`):

| Feature | Target(s) | Notes |
|---|---|---|
| Firmware / HW Version & Battery Voltage | `0x2A` → `0x4A` | Hardware rev, firmware version, mV & % estimate |
| Time & Location Sync (Clock + Sun/Moon) | `0x23` → `0x43` | Epoch, UTC offset, native GPS or manual lat/lon |
| Watch Faces Manager | `0x37` / `0x36` | Toggle visibility, Favorite Glance star, reorder slots |
| Daily Alarm, Hourly Chime & Live Preview | `0x2B` / `0x25` | Days, snooze, melody selector, `playNow` chime test, 24h chime mask |
| Quick & 10-Slot Interval Timers | `0x2C` / `0x26` | Save / Start Single / Start Interval + local Room preset library |
| World Time & Weekday/Badge Register | `0x35` / `0x34` | Unified composer prevents badge updates from resetting World Time |
| 6-Char Name Tag | `0x2E` / `0x2F` | Read & write 6-char nameplate + optional Open-Meteo temp push |
| Device Settings & RGB Backlight | `0x32` / `0x33` | RMW auto-sleep timeout, `FF RR GG BB` color picker, raw 32-bit mask |
| Remote Watch Controls & Alert Flash | `0x38` | Backlight flash, Clock, Name Tag, Alarm, Steps triggers |
| Activity Step Drain & Health Connect | `0x27` / `0x28` / `0x2D` | Safe persist-before-commit into Room + local Health Connect sync + CSV export |
| Forge Custom Watchface Bridge | `C6FB0001-...` | `Q`/`H` handshake detection + raw 20-byte ASCII frame sender |
| BLE Protocol Inspector & Hex Console | Any `0x00..0xFF` | Live TX/RX frame log, CRC check, quick target probe, log export |

### Not Implemented (Undocumented / Unsafe)
- **OTA Firmware Flashing (`0x21`)** is omitted and blocked in the Protocol Inspector to avoid entering the STM32WB55 bootloader (`boot` screen) or bricking the watch.
- **Official Weather/Tide/Databank/Multi-Alarm BLE targets** are not yet publicly documented; use the built-in **BLE Protocol Inspector** or the PC debugger in [tools/README.md](tools/README.md) to test features directly from a computer.

## Building & Testing

Requires JDK 17+ and the Android SDK (`ANDROID_HOME` configured or `sdk.dir` set in `local.properties`).

```bash
./gradlew testDebugUnitTest assembleDebug
```

Install onto a USB-connected Android device:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For signed release builds, provide a keystore at `openollee-release.jks` (or set `OPENOLLEE_KEYSTORE_PATH`) along with `OPENOLLEE_STORE_PASS`, `OPENOLLEE_KEY_ALIAS`, and `OPENOLLEE_KEY_PASS`:
```bash
./gradlew assembleRelease
```
