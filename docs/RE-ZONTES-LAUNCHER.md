# RE notes: Zontes head unit (`Launcher.bin`) live telemetry extraction

Reverse-engineered specification of the Zontes TFT dashboard binary (`Launcher.bin`) and a
**read-only, non-intrusive** method to stream live vehicle telemetry over the head unit's Wi-Fi
telnet interface without disrupting the instrument cluster.

## 1. Binary & hardware summary

| Property | Value |
|---|---|
| File | `Launcher.bin` (128 MB, ELF 64-bit LSB executable, ARM aarch64, **non-PIE**, unstripped) |
| SHA-256 | `020cf5f5ebddf1c55c4fd7b7f2a9644e37293a03b7c2b3eda908c1922a19b630` |
| Framework | Qt 5.12.5 (`libQt5SerialPort.so.5`) + Allwinner SDK |
| Telemetry source | `/dev/ttyS2` at **115200 8N1**, no flow control (`SerialPortWriterReader::mSerialPortInit` @ `0x5dde30`) |
| Network telemetry IPC | **None.** `SocketUpdate` is OTA-only; `ECUIControl` (`EASY_Server` `QLocalServer`) handles EasyConn projection HUD only. |
| MCU keepalive | `SerialPortWriterReader::mSend_Tick()` (`0x5d82f0`) periodically writes 13 bytes: `55 AE 00 00 00 05 05 00 00 00 00 00 00`. |

> **Do not read `/dev/ttyS2` directly while `Launcher.bin` is running**, and do not kill
> `Launcher.bin`: competing readers split the UART stream and corrupt both the cluster and your
> frames, while stopping `Launcher.bin` stops the dash UI and MCU keepalive ticks.

## 2. Fixed in-memory targets (non-PIE)

Because `Launcher.bin` is compiled as a non-PIE executable (`ET_EXEC`), its `.bss` addresses are
**constant across reboots** (for this binary build):

| Symbol | Virtual Address | 4 KB Page (`skip`) | Offset in Page | Size | Recommended? |
|---|---:|---:|---:|---:|---|
| `Update_pro_receive_buf` | `0x07eac1a8` | `32428` (`0x7eac`) | `424` (`0x1a8`) | 114 bytes (`0x72`) | **Yes (primary)** |
| `SerialManager::data` | `0x07ea9c70` | `32425` (`0x7ea9`) | `3184` (`0xc70`) | 776 bytes (`0x308`) | Secondary fallback |
| `SerialManager::Qrdata` | `0x07ea9c48` | `32425` (`0x7ea9`) | `3144` (`0xc48`) | PKE / QR struct | Optional (PKE info) |

If you ever update head-unit firmware to a newer `Launcher.bin`, re-verify the addresses with:

```sh
nm -C Launcher.bin | grep -E 'Update_pro_receive_buf|SerialManager::data'
```

### Automatic address resolution across firmware builds (DAASH)

On other firmware builds (or other Zontes 368/703 dashes), `Update_pro_receive_buf` may live at a
different address. DAASH ([`BikeCluster.kt`](../app/src/main/java/cx/exc/daash/BikeCluster.kt) +
[`LauncherElf.kt`](../app/src/main/java/cx/exc/daash/LauncherElf.kt)) handles this automatically
while staying 100% read-only and without needing `nm`/`readelf` on the dash:

1. **Cached / known address first:** Starts at the last saved address (default `0x07eac1a8`).
2. **ELF symbol lookup (`/proc/<pid>/exe`):** If 50 consecutive reads fail validation, DAASH reads
   only the ELF header and symbol-table slices via page-aligned `dd ... | gzip | base64` (under
   64 KB for the 128 MB `Launcher.bin`), resolving `Update_pro_receive_buf` even when the MCU is
   silent:
   - `.dynsym` first (smallest read; survives `strip`)
   - `.symtab` second (unstripped fallback for non-exported globals)
   - `PT_DYNAMIC` (`DT_SYMTAB`/`DT_STRTAB` + `DT_HASH` or `DT_GNU_HASH`) if section headers are
     stripped
   - Supports little-endian ELF32/ELF64, both non-PIE (`ET_EXEC`) and PIE (`ET_DYN`, deriving the
     runtime load bias from `/proc/<pid>/maps`)
3. **Writable-memory scan fallback (`BikeCluster.Search`):** If the symbol is absent (e.g., a
   stripped or renamed binary), DAASH scans `Launcher`'s own writable `.data`/`.bss` mappings from
   `/proc/<pid>/maps` for a checksum-valid frame whose bytes change between polls. (If ELF confirms
   the symbol is still at the known address, the scan is skipped — the MCU is simply silent.)

Once found, the resolved virtual address is cached in `SharedPreferences` for future rides.

### Why `Update_pro_receive_buf` (`0x07eac1a8`) is the best source

1. **Torn-read protection via checksum:** Every cycle packet carries a header (`55 AE 00 21`) and
   an 8-bit payload checksum at `buf[7]`. If a `/proc/<pid>/mem` read catches a packet mid-write,
   the checksum fails and the client simply discards that sample (~100 ms until the next).
2. **Raw, unsmoothed, metric-native values:** Independent of the dash's metric/imperial toggle, UI
   needle damping, or whether the dash is in EasyConn projection mode (`UIECView`).
3. **Complete field coverage:** Includes warning light bitfields (`buf[0x1f]`) and handlebar
   switches (`buf[0x2c]`) that `Launcher.bin` keeps in heap-allocated `CMpParser` objects rather
   than copying into `SerialManager::data`.

## 3. MCU UART frame format (`Update_pro_receive_buf`, 114 bytes)

Decoded in `SerialPortWriterReader::mSerialPort_RecvHandle` (`0x5dd930`), `CMppCycle::CMppCycle`
(`0x5dee30`), `BaseView::Inform_num_base` (`0x553740`), and
`SerialPortWriterReader::mSerialPort_MSG_decode` (`0x5dbfd0`).

- **Framing:**
  - `buf[0..1]` = `0x55 0xAE` (sync header)
  - `buf[2]` = `0x00` (required; non-zero frames are discarded)
  - `buf[3]` = `0x21` (normal telemetry / QR packet) or `0x0A` (MCU OTA update)
  - `buf[5]` = payload length `L` (`0x68` = 104 in every frame captured from the 368G, so 112 bytes; up to `0x6A` = 106 for a 114-byte packet; total frame = `L + 8`, max 256). Always take the length from this byte
  - `buf[7]` = checksum = `sum(buf[8 .. L + 7]) & 0xFF`
  - `buf[11]` (`0x0b`):
    - `<= 0x43`: **Cycle vehicle telemetry packet** (114 bytes total)
    - `== 0x44`: **QR / PKE info packet** (`buf[0x0f..0x1e]` PKE string, `0x21..0x30` key1–4, `0x31..0x40` MCU ID, `0x41..0x50` IMSI, `0x51..0x54` CRC hex)
- **Endianness:** Multi-byte integers in `Update_pro_receive_buf` are **Big-Endian** (`pickU16FromH2L`, `pickU24FromH2L`). Values inside `SerialManager::data` are **Little-Endian** (aarch64).

### 3.1 Core vehicle telemetry

| Field | Packet Offset | Raw Type (BE) | `SerialManager::data` Offset | Scaling / Units / Invalid Sentinel |
|---|---|---|---|---|
| MCU Version | `0x0d..0x0e` | `u8, u8` | `+0x000` (u32), `+0x004` (u32) | `v{major}.{minor}` |
| MCU Debug Ver | `0x6d..0x6e` | `u8, u8` | `+0x008` (u32), `+0x00c` (u32) | debug version |
| **Speed** | `0x0f..0x10` | `u16` (CMp #1) | `+0x050` (i32, smoothed) | **km/h** (integer, clamped `0..299`; `× 0.62137` for mph) |
| **Odometer (ODO)** | `0x11..0x13` | `u24` (CMp #2) | `+0x064` (i32, integer km/mi) | **0.1 km** (`raw * 0.1` km; `raw // 10` clamped `<= 999999`) |
| Display Mode | `0x14` | `u8` (CMp #3) | `+0x068` (i32) | Current dash UI mode |
| **Gear** | `0x15` | `u8` (CMp #4) | `+0x06c` (i32) | **`0` = Error**, **`1` = N (Neutral)**, **`2..7` = Gears 1–6**, `0xFF` = invalid/startup. The 368G sent `0` in every snapshot so far, idling too, as it has no gears. DAASH shows `1..7` only, so nothing on a 368G; not yet checked on a bike with gears (703) |
| **RPM** | `0x16..0x17` | `u16` (CMp #5) | `+0x078` (i32, smoothed) | **RPM** (clamped `0..13000` if `vehicle_type == 3`, else `0..10000`) |
| **Trip** | `0x18..0x1a` | `u24` (CMp #6) | `+0x090` (i32, unit-converted) | **0.1 km** (`raw * 0.1` km; `0` or `0xFFFFFF` = invalid) |
| **Fuel Level Bars** | `0x1b` | `u8` (CMp #7) | `+0x09c` (i32) | `0..8` bars (`<= 1` = low-fuel warning; `0xFE`/`0xFF` = invalid) |
| **Coolant Temp Bars** | `0x1c` | `u8` (CMp #8) | `+0x098` (i32) | `0..8` bars (`0xFF` = invalid) |
| **Battery Voltage** | `0x1e` | `u8` (CMp #10) | `+0x0a4` (`f32` V), `+0x0a8` (u32 raw) | **`V = raw * 0.1 + 0.2`** (verified at `0x553c48..0x553c74`) |
| **Coolant Temp (°C)** | `0x65..0x66` | `u16` | `+0x198` (u32 raw) | **`°C = raw * 0.1 - 273.0`** (0.1 K; `0` or `0xFFFF` = invalid; verified at `0x5543cc..0x5543f4`) |
| **Average Speed** | `0x31..0x32` | `u16` (CMp #28) | `+0x0f8` (`QString`) | **km/h** (`0..255`; `0xFFFE`/`0xFFFF` = invalid) |
| **Average Fuel** | `0x33..0x34` | `u16` (CMp #29) | `+0x100` (i32, only refreshed in `AvgFuel_base`) | **`L/100km = raw * 0.1`** (UK MPG = `282.3 / (raw * 0.1)`; `0`/`0xFFFE` = invalid). Shown on dash when **`speed <= 4 km/h`**. |
| **Instant Fuel** | `0x35..0x36` | `u16` (CMp #30) | `+0x104` (i32) | **`L/100km = raw * 0.1`** (UK MPG = `282.3 / (raw * 0.1)`; `0`/`0xFFFE` = invalid). Shown on dash when **`speed > 4 km/h`**. |
| **Fuel Range (DTE)** | `0x37..0x39` | `u24` (CMp #31) | `+0x108` (i32, unit-converted) | **km** (`> 0xFFFD` / `0xFFFF` = invalid) |
| **Altitude** | `0x5c..0x5d` | `u16` (sign+mag) | `+0x110` (u8 sign), `+0x114` (u32 mag) | bit 15 = sign (`1` = negative), bits 0..14 = **meters** (`0x7FFE`/`0x7FFF` = invalid) |
| **Maintenance Target** | `0x53..0x54` | `u16` | `+0x128` (u32) | Target ODO in **km** (`remaining = target - odo_km`; `0`/`0xFFFE` = invalid) |
| **Clock Date / Time** | `0x25..0x2a` | `u16, u8×4` (CMp #17–21) | `+0xc4, +0xc8, +0xcc, +0xe0, +0xe4` | `Year (4-digit), Month, Day, Hour, Minute` |

### 3.2 TPMS (Tire Pressure Monitoring System)

| Field | Packet Offset | Raw Type (BE) | `SerialManager::data` Offset | Scaling / Meaning |
|---|---|---|---|---|
| **TPMS State & Batt** | `0x3b` | `u8` bitfield | `+0x12e` (u16), `+0x12c` (u8), `+0x130` (u16), `+0x12d` (u8) | b0..1 = Front state, b3 = Front batt flag, b4..5 = Rear state, b7 = Rear batt flag (`0`=unlearned, `1`/`2`=valid, `3`=learning/invalid) |
| **Front / Rear Pressure** | `0x3c..0x3d` / `0x3e..0x3f` | `u16` each | `+0x134` / `+0x138` (u32) | **kPa** (`bar = raw * 0.01`, `psi = raw * 0.1450368`; `0xFFFF` = invalid) |
| **Front / Rear Sensor ID** | `0x40..0x43` / `0x44..0x47` | `u32` each | `+0x13c` / `+0x140` (u32) | 32-bit hex ID (`%08x`) |
| **Front / Rear Tire Temp** | `0x48` / `0x49` | `u8` each | `+0x144` / `+0x148` (u32) | **`°C = raw - 50`** (`0xFF` = invalid) |
| **TPMS Warning Flags** | `0x4e` | `u8` bitfield | `+0x150..0x156` (u8×7) | b0/b3/b5 = Front alert, b1/b4/b6 = Rear alert (any one paints that wheel red: `UISport::Tire` @ `0x533050`, `…_F_Wheel_red` / `…_R_Wheel_red`; what sets the three apart isn't known), b2 = TPMS warning icon `(!)`. Seen on the 368G: `0x1c` with 28.7 / 29.4 psi |
| **TPMS Config / Unit** | `0x55` | `u8` bitfield | `+0x179` (b2), `+0x17a` (b4..5) | b2 = TPMS enabled, b4..5 = display unit (`0`=kPa, `1`=bar, `2`=psi) |

### 3.3 Warning lights, riding mode, switches, faults & config

| Byte | Offset | Bit(s) | `SerialManager::data` | Meaning |
|---|---:|---|---|---|
| **Light1** | `0x1f` | b0 | *(CMp #11 only)* | Maintenance wrench |
| | | b1 | *(CMp #11 only)* | Low battery warning |
| | | b2 | *(CMp #11 only)* | ABS warning |
| | | b3 | *(CMp #11 only)* | Left turn signal |
| | | b4 | *(CMp #11 only)* | Right turn signal |
| | | b5 | *(CMp #11 only)* | High beam |
| | | b7 | *(CMp #11 only)* | Check Engine (EFI / MIL) |
| **Unit / Flags** | `0x24` | b1 | `+0x0d5` (u8) | `0` = Metric (km/h, km, °C), `1` = Imperial (mph, mi, °F) |
| **Handlebar Keys** | `0x2c` | b0..1 | *(CMp #23 only)* | `1` = MODE short, `2` = MODE long |
| | | b2..3 | *(CMp #23 only)* | `1` (`0x04`) = SET/DOWN short, `2` (`0x08`) = SET/DOWN long |
| | | b4..5 | *(CMp #23 only)* | `1` (`0x10`) = OK/UP short, `2` (`0x20`) = OK/UP long |
| | | b6..7 | *(CMp #23 only)* | `1` (`0x40`) = BACK |
| **Light2** | `0x3a` | b1 / b3 | `+0x120` / `+0x124` (u32) | b3 = **TCS OFF** indicator (`night_icon_4_1.png`) |
| **Fault Codes** | `0x4f, 0x50, 0x51, 0x63, 0x67..0x68` | `u8×4, u16` | `+0x158` TPMS, `+0x15c` ECU, `+0x160` LCM, `+0x168` DVR, `+0x164` PKE | `0` (or `0xFF` for LCM) = no fault |
| **System Config** | `0x55` | b1, b2, b4..5, b6, b7 | `+0x186, +0x179, +0x17a, +0x181, +0x21c` | b1 = Rear ABS enabled (`0` = rear ABS off icon), b2 = TPMS on, b4..5 = TPMS unit, b6 = TCS enabled, b7 = BT enabled |
| **PKE / Keyless** | `0x56` | b7, b6, b0..5 | `+0x298` (`~b7`), `+0x299` (b6), `+0x29c` (b0..5) | b7 = **Key battery low** (`~b7 == 0` shows `"The key battery is low"`), b6 = PKE blink, b0..3 = key presence bits |
| **4G / GPS Signal** | `0x57` / `0x58` | `u8` / `u8` | `+0x2a0` / `+0x2a2` (i16) | `0x57` = 4G cellular signal (`0..5`), `0x58` = GPS signal (`0..3`) |
| **Status / Mode** | `0x59` | b0, b2, b3, b5..6, b7 | `+0x2a8, +0x2b7, +0x2a4, +0x2ac` | b0 = **Parking/Sidestand**, b2 = **PKE comm error**, b3 = **Coolant overheat icon**, b5..6 = **Riding Mode** (`0` = Eco, `1` = Sport), b7 = **TCS active/warning** |
| **Lock / DVR** | `0x5b` | b0, b2, b4..5, b6, b7 | `+0x2b9, +0x2b5, +0x2b3, +0x2b0, +0x2b8` | b0 = **Steering lock fault**, b2 = water icon blink, b4..5 = DVR rec state, b6 = DVR trigger, b7 = **ECU locked** |
| **Vehicle Type** | `0x5e` | b0..3, b7 | `+0x11c`, `+0x118`, `+0x7c` (`type != 3`) | `type == 3` -> 13000 RPM / 122 °C scale; else 10000 RPM / 120 °C |
| **Assists** | `0x60` | b7, b6, b5, b4 | `+0x17c..+0x17f` | b7 = LCS on, b6 = QSS on, b5 = AutoLight on, b4 = AutoTime on |
| **Features** | `0x61` | b0, b3, b4 | `+0x182, +0x183, +0x185` | Hardware feature flags: b0 = has TCS, b3 = has QSS, b4 = has LCS |
| **Grips / Oil / Menu** | `0x62` | b0..2, b3..5, b7 | `+0x18c, +0x18d, +0x18f` | b0..2 = **Heated Grips** (`0..3`), b3..5 = **Oil Pressure warning** (`0`=off, `1`=solid, `2..3`=1 Hz blink, `4`=10 Hz blink), b7 = quick menu open |
| **Quick Menu / Model / Lang** | `0x69, 0x6b, 0x6c` | `u8×3` | `+0x19c, +0x170, +0x174/+0xd8` | `0x69` = quick menu item, `0x6b` = vehicle subtype, `0x6c` = UI language (`0`=ZH, `1`=EN, `2`=FR, `3`=ES, `4`=PT) |

## 4. Safe live extraction over Wi-Fi telnet

### 4.1 Quick 1-shot verification on the head unit

Telnet to the head unit (`192.168.3.1` on the 368G's own Wi-Fi, port `23`), log in as `root`
(no password), and run the following. The process is called `Launcher` on the bike; `Launcher.bin` is
only the name of the local copy.

```sh
P=$(pidof Launcher)
dd if=/proc/$P/mem bs=4096 skip=32428 count=1 2>/dev/null \
  | dd bs=1 skip=424 count=114 2>/dev/null \
  | hexdump -ve '1/1 "%02x"'; echo
```

*(If `hexdump` is missing from BusyBox, replace the last line with `od -An -tx1 -v | tr -d ' \n'; echo`.)*

You should see a **228-character hex line** starting with `55ae0021...`.

**Why `bs=4096 skip=32428 count=1`?**
`/proc/$P/mem` does not map offset `0` (`read()` at offset 0 fails with `EIO`), so the reader must
use `lseek()`. Reading a single 4 KB page (`0x07eac000 = 32428 * 4096`) performs **one single
`lseek` + `read(4096)`** syscall on `/proc/$P/mem`, then slices the 114 bytes starting at offset
`0x1a8` (`424`) from the pipe. The entire 114-byte `Update_pro_receive_buf` lies inside that single
page (`424 + 114 = 538 < 4096`).

### 4.2 Persistent 10 Hz stream over a single telnet connection

Rather than opening a new connection per poll, open **one TCP socket** to `<dash-ip>:23`, log in
as `root`, wait for the shell prompt, and send a single streaming loop:

```sh
P=$(pidof Launcher); while [ -r /proc/$P/mem ]; do dd if=/proc/$P/mem bs=4096 skip=32428 count=1 2>/dev/null | dd bs=1 skip=424 count=114 2>/dev/null | hexdump -ve '1/1 "%02x"'; echo; usleep 100000; done
```

- Bandwidth: 229 bytes × 10 Hz ≈ **2.3 KB/s**.
- Every line is self-validating (`55ae0021` prefix + `buf[7]` checksum).
- Test from a laptop immediately with [`scripts/zontes_telemetry.py`](../scripts/zontes_telemetry.py):

```sh
python3 scripts/zontes_telemetry.py --host 192.168.3.1
# or NDJSON output:
python3 scripts/zontes_telemetry.py --host 192.168.3.1 --json
```

### 4.3 Optional zero-fork C reader (`aarch64`)

If you want 20–50 Hz updates with near-zero CPU load on the head unit (no `dd` fork per tick), you
can cross-compile a tiny static C helper with `aarch64-linux-gnu-gcc -O2 -static` that calls
`pread(fd, buf, 114, 0x07eac1a8)` in a loop and writes validated 114-byte frames (or hex lines) to
stdout or a UDP socket.

## 5. Kotlin decoder snippet for DAASH

The app's own reader is [`BikeCluster.kt`](../app/src/main/java/cx/exc/daash/BikeCluster.kt)
(with ELF symbol resolution in [`LauncherElf.kt`](../app/src/main/java/cx/exc/daash/LauncherElf.kt)),
which decodes the fields the dash designs use from this frame.
The snippet below is the fuller reference.

Drop-in decoder matching `Launcher.bin`'s exact packet layout and scaling formulas:

```kotlin
package cx.exc.daash

data class ZontesTelemetry(
    val speedKmh: Int,
    val rpm: Int,
    val gear: String,            // "N", "1".."6", "ERR", or "--"
    val odoKm: Double,
    val tripKm: Double?,         // null when invalid
    val fuelBars: Int?,          // 0..8
    val coolantBars: Int?,       // 0..8
    val coolantTempC: Double?,   // °C
    val batteryVolts: Double,    // V
    val avgSpeedKmh: Int?,
    val avgFuelL100km: Double?,
    val instantFuelL100km: Double?,
    val rangeKm: Int?,
    val altitudeM: Int?,
    val frontTireKpa: Int?,
    val rearTireKpa: Int?,
    val frontTireTempC: Int?,
    val rearTireTempC: Int?,
    val ridingMode: String,      // "ECO" or "SPORT"
    val isImperial: Boolean,
    val heatedGripsLevel: Int,   // 0..3
    val oilWarningState: Int,    // 0=off, 1=solid, 2..3=slow blink, 4=fast blink
    val leftTurn: Boolean,
    val rightTurn: Boolean,
    val highBeam: Boolean,
    val absWarning: Boolean,
    val checkEngine: Boolean,
    val lowBattery: Boolean,
    val tcsOff: Boolean,
    val tcsActive: Boolean,
    val parkingSidestand: Boolean,
    val keyBatteryLow: Boolean,
)

object ZontesPacketDecoder {
    const val FRAME_LEN = 114

    fun decodeHex(hexLine: String): ZontesTelemetry? {
        val clean = hexLine.trim()
        if (clean.length < FRAME_LEN * 2) return null
        val bytes = ByteArray(FRAME_LEN)
        for (i in 0 until FRAME_LEN) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        return decode(bytes)
    }

    fun decode(buf: ByteArray, verifyChecksum: Boolean = true): ZontesTelemetry? {
        if (buf.size < FRAME_LEN) return null
        fun u8(i: Int) = buf[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        fun u24(i: Int) = (u8(i) shl 16) or (u8(i + 1) shl 8) or u8(i + 2)

        if (u8(0) != 0x55 || u8(1) != 0xAE || u8(2) != 0x00 || u8(3) != 0x21) return null
        val payloadLen = u8(5)
        if (payloadLen + 8 > buf.size || u8(0x0b) > 0x43) return null
        if (verifyChecksum) {
            var sum = 0
            for (i in 8 until payloadLen + 8) sum = (sum + u8(i)) and 0xFF
            if (sum != u8(7)) return null
        }

        val gearRaw = u8(0x15)
        val gearStr = when (gearRaw) {
            0 -> "ERR"
            1 -> "N"
            in 2..7 -> (gearRaw - 1).toString()
            else -> "--"
        }

        val tripRaw = u24(0x18)
        val fuelBarsRaw = u8(0x1b)
        val coolantBarsRaw = u8(0x1c)
        val light1 = u8(0x1f)
        val light2 = u8(0x3a)
        val avgSpeedRaw = u16(0x31)
        val avgFuelRaw = u16(0x33)
        val instFuelRaw = u16(0x35)
        val rangeRaw = u24(0x37)
        val fPress = u16(0x3c)
        val rPress = u16(0x3e)
        val fTemp = u8(0x48)
        val rTemp = u8(0x49)
        val pke = u8(0x56)
        val status59 = u8(0x59)
        val altRaw = u16(0x5c)
        val altMag = altRaw and 0x7FFF
        val gripsOil = u8(0x62)
        val coolantK10 = u16(0x65)

        return ZontesTelemetry(
            speedKmh = u16(0x0f).coerceIn(0, 299),
            rpm = u16(0x16),
            gear = gearStr,
            odoKm = u24(0x11) * 0.1,
            tripKm = if (tripRaw == 0 || tripRaw == 0xFFFFFF) null else tripRaw * 0.1,
            fuelBars = if (fuelBarsRaw >= 0xFE) null else fuelBarsRaw,
            coolantBars = if (coolantBarsRaw == 0xFF) null else coolantBarsRaw,
            coolantTempC = if (coolantK10 == 0 || coolantK10 == 0xFFFF) null else coolantK10 * 0.1 - 273.0,
            batteryVolts = u8(0x1e) * 0.1 + 0.2,
            avgSpeedKmh = if (avgSpeedRaw >= 0xFFFE) null else avgSpeedRaw,
            avgFuelL100km = if (avgFuelRaw == 0 || avgFuelRaw == 0xFFFE) null else avgFuelRaw * 0.1,
            instantFuelL100km = if (instFuelRaw == 0 || instFuelRaw == 0xFFFE) null else instFuelRaw * 0.1,
            rangeKm = if (rangeRaw > 0xFFFD) null else rangeRaw,
            altitudeM = if (altMag >= 0x7FFE) null else if ((altRaw and 0x8000) != 0) -altMag else altMag,
            frontTireKpa = if (fPress == 0xFFFF) null else fPress,
            rearTireKpa = if (rPress == 0xFFFF) null else rPress,
            frontTireTempC = if (fTemp == 0xFF) null else fTemp - 50,
            rearTireTempC = if (rTemp == 0xFF) null else rTemp - 50,
            ridingMode = if (((status59 ushr 5) and 0x3) == 1) "SPORT" else "ECO",
            isImperial = ((u8(0x24) ushr 1) and 1) == 1,
            heatedGripsLevel = gripsOil and 0x7,
            oilWarningState = (gripsOil ushr 3) and 0x7,
            leftTurn = (light1 and 0x08) != 0,
            rightTurn = (light1 and 0x10) != 0,
            highBeam = (light1 and 0x20) != 0,
            absWarning = (light1 and 0x04) != 0,
            checkEngine = (light1 and 0x80) != 0,
            lowBattery = (light1 and 0x02) != 0,
            tcsOff = (light2 and 0x08) != 0,
            tcsActive = (status59 and 0x80) != 0,
            parkingSidestand = (status59 and 0x01) != 0,
            keyBatteryLow = (pke and 0x80) != 0,
        )
    }
}
```
