#!/usr/bin/env python3
"""
Zontes head-unit (`Launcher.bin`) live telemetry extractor and packet decoder.

Reads `Update_pro_receive_buf` (fixed non-PIE address 0x07eac1a8, 114 bytes) from
a running `Launcher.bin` process via `/proc/<pid>/mem` over the head unit's Wi-Fi
telnet interface — 100% read-only and non-intrusive (does not contend for /dev/ttyS2).

Examples:
  # Stream live telemetry from the bike over Wi-Fi telnet (default 10 Hz):
  python3 scripts/zontes_telemetry.py --host 192.168.3.1

  # Stream as newline-delimited JSON (NDJSON):
  python3 scripts/zontes_telemetry.py --host 192.168.3.1 --json

  # Decode a captured 114-byte hex frame offline:
  python3 scripts/zontes_telemetry.py --hex 55ae0021...

  # Run built-in unit tests (including Launcher.bin's mockMgrData frame):
  python3 scripts/zontes_telemetry.py --self-test
"""

from __future__ import annotations

import argparse
import json
import re
import socket
import struct
import sys
import time
from dataclasses import asdict, dataclass
from typing import Any, Optional

# Fixed non-PIE virtual addresses for Launcher.bin
# (SHA-256: 020cf5f5ebddf1c55c4fd7b7f2a9644e37293a03b7c2b3eda908c1922a19b630)
UPDATE_BUF_VADDR = 0x07EAC1A8
UPDATE_BUF_PAGE = UPDATE_BUF_VADDR // 4096   # 32428 (0x7eac)
UPDATE_BUF_OFFSET = UPDATE_BUF_VADDR % 4096  # 424   (0x1a8)
FRAME_LEN = 114

# Telnet protocol constants (RFC 854)
IAC = 255
DONT = 254
DO = 253
WONT = 252
WILL = 251
SB = 250
SE = 240

GEAR_LABELS = {
    0: "ERR",
    1: "N",
    2: "1",
    3: "2",
    4: "3",
    5: "4",
    6: "5",
    7: "6",
}

TPMS_UNIT_LABELS = {0: "kPa", 1: "bar", 2: "psi"}
LANGUAGE_LABELS = {0: "zh", 1: "en", 2: "fr", 3: "es", 4: "pt"}
HEX_LINE_RE = re.compile(r"[0-9a-fA-F]{228,}")


@dataclass
class ZontesTelemetry:
    mcu_version: str
    mcu_debug_version: str
    speed_kmh: int
    rpm: int
    gear: str
    gear_raw: int
    odo_km: float
    trip_km: Optional[float]
    fuel_bars: Optional[int]
    coolant_bars: Optional[int]
    coolant_temp_c: Optional[float]
    battery_v: float
    avg_speed_kmh: Optional[int]
    avg_fuel_l_per_100km: Optional[float]
    instant_fuel_l_per_100km: Optional[float]
    range_km: Optional[int]
    maintenance_target_km: Optional[int]
    maintenance_remaining_km: Optional[int]
    altitude_m: Optional[int]
    clock: str
    unit_system: str
    riding_mode: str
    heated_grips_level: int
    oil_warning_state: int
    tpms_enabled: bool
    tpms_unit: str
    front_tire_state: int
    front_tire_kpa: Optional[int]
    front_tire_bar: Optional[float]
    front_tire_psi: Optional[float]
    front_tire_temp_c: Optional[int]
    front_tire_id: str
    rear_tire_state: int
    rear_tire_kpa: Optional[int]
    rear_tire_bar: Optional[float]
    rear_tire_psi: Optional[float]
    rear_tire_temp_c: Optional[int]
    rear_tire_id: str
    warnings: dict[str, bool]
    faults: dict[str, int]
    keys: dict[str, bool]
    signal_4g: int
    signal_gps: int
    vehicle_type: int
    language: str
    display_mode: int


def _u16_be(buf: bytes, off: int) -> int:
    return (buf[off] << 8) | buf[off + 1]


def _u24_be(buf: bytes, off: int) -> int:
    return (buf[off] << 16) | (buf[off + 1] << 8) | buf[off + 2]


def _u32_be(buf: bytes, off: int) -> int:
    return (buf[off] << 24) | (buf[off + 1] << 16) | (buf[off + 2] << 8) | buf[off + 3]


def calc_checksum(buf: bytes) -> int:
    """Return Launcher.bin frame checksum: sum(buf[8 : 8 + buf[5]]) & 0xFF."""
    payload_len = buf[5]
    end = 8 + payload_len
    if end > len(buf):
        raise ValueError(f"Frame too short for payload_len={payload_len} (have {len(buf)})")
    return sum(buf[8:end]) & 0xFF


def decode_frame(buf: bytes, verify_header: bool = True, verify_checksum: bool = True) -> ZontesTelemetry:
    """Decode a 114-byte Zontes MCU cycle telemetry packet."""
    if len(buf) < FRAME_LEN:
        raise ValueError(f"Expected at least {FRAME_LEN} bytes, got {len(buf)}")

    if verify_header:
        if buf[0] != 0x55 or buf[1] != 0xAE:
            raise ValueError(f"Bad sync header: {buf[0]:02x} {buf[1]:02x} (expected 55 ae)")
        if buf[2] != 0x00 or buf[3] != 0x21:
            raise ValueError(f"Unexpected frame type: buf[2..3]={buf[2]:02x} {buf[3]:02x}")
        if buf[0x0B] > 0x43:
            raise ValueError(f"Non-telemetry packet subtype: buf[0x0b]=0x{buf[0x0b]:02x}")

    if verify_checksum:
        expected = calc_checksum(buf)
        if buf[7] != expected:
            raise ValueError(f"Checksum mismatch: got 0x{buf[7]:02x}, expected 0x{expected:02x}")

    vtype = buf[0x5E] & 0x0F
    max_rpm = 13000 if vtype == 3 else 10000

    speed_raw = _u16_be(buf, 0x0F)
    speed_kmh = min(speed_raw, 299)

    odo_raw = _u24_be(buf, 0x11)
    odo_km = round(odo_raw * 0.1, 1)

    gear_raw = buf[0x15]
    gear = GEAR_LABELS.get(gear_raw, "--")

    rpm = min(_u16_be(buf, 0x16), max_rpm)

    trip_raw = _u24_be(buf, 0x18)
    trip_km = None if trip_raw in (0, 0xFFFFFF) else round(trip_raw * 0.1, 1)

    fuel_raw = buf[0x1B]
    fuel_bars = None if fuel_raw >= 0xFE else fuel_raw

    coolant_bars_raw = buf[0x1C]
    coolant_bars = None if coolant_bars_raw == 0xFF else coolant_bars_raw

    battery_v = round(buf[0x1E] * 0.1 + 0.2, 2)

    light1 = buf[0x1F]
    unit_imperial = bool((buf[0x24] >> 1) & 1)

    year = _u16_be(buf, 0x25)
    month, day, hour, minute = buf[0x27], buf[0x28], buf[0x29], buf[0x2A]
    clock = f"{year:04d}-{month:02d}-{day:02d} {hour:02d}:{minute:02d}"

    key_byte = buf[0x2C]
    keys = {
        "mode_short": (key_byte & 0x03) == 0x01,
        "mode_long": (key_byte & 0x03) == 0x02,
        "set_down_short": (key_byte & 0x0C) == 0x04,
        "set_down_long": (key_byte & 0x0C) == 0x08,
        "ok_up_short": (key_byte & 0x30) == 0x10,
        "ok_up_long": (key_byte & 0x30) == 0x20,
        "back": (key_byte & 0xC0) == 0x40,
    }

    avg_speed_raw = _u16_be(buf, 0x31)
    avg_speed = None if avg_speed_raw >= 0xFFFE else avg_speed_raw

    avg_fuel_raw = _u16_be(buf, 0x33)
    avg_fuel = None if avg_fuel_raw in (0, 0xFFFE, 0xFFFF) else round(avg_fuel_raw * 0.1, 1)

    inst_fuel_raw = _u16_be(buf, 0x35)
    inst_fuel = None if inst_fuel_raw in (0, 0xFFFE, 0xFFFF) else round(inst_fuel_raw * 0.1, 1)

    range_raw = _u24_be(buf, 0x37)
    range_km = None if range_raw > 0xFFFD else range_raw

    light2 = buf[0x3A]

    tpms_state_byte = buf[0x3B]
    front_state = tpms_state_byte & 0x03
    rear_state = (tpms_state_byte >> 4) & 0x03

    f_kpa_raw = _u16_be(buf, 0x3C)
    r_kpa_raw = _u16_be(buf, 0x3E)
    f_kpa = None if f_kpa_raw == 0xFFFF else f_kpa_raw
    r_kpa = None if r_kpa_raw == 0xFFFF else r_kpa_raw

    f_temp_raw = buf[0x48]
    r_temp_raw = buf[0x49]
    f_temp_c = None if f_temp_raw == 0xFF else f_temp_raw - 50
    r_temp_c = None if r_temp_raw == 0xFF else r_temp_raw - 50

    tpms_warn = buf[0x4E]
    maint_raw = _u16_be(buf, 0x53)
    maint_target = None if maint_raw in (0, 0xFFFE, 0xFFFF) else maint_raw
    maint_rem = None if maint_target is None else maint_target - int(odo_raw // 10)

    cfg55 = buf[0x55]
    pke56 = buf[0x56]
    st59 = buf[0x59]
    st5b = buf[0x5B]

    alt_raw = _u16_be(buf, 0x5C)
    alt_mag = alt_raw & 0x7FFF
    if alt_mag >= 0x7FFE:
        altitude_m = None
    else:
        altitude_m = -alt_mag if (alt_raw & 0x8000) else alt_mag

    grips_oil = buf[0x62]
    coolant_k10 = _u16_be(buf, 0x65)
    coolant_temp_c = None if coolant_k10 in (0, 0xFFFF) else round(coolant_k10 * 0.1 - 273.0, 1)

    warnings = {
        "maintenance": bool(light1 & 0x01),
        "low_battery": bool(light1 & 0x02),
        "abs": bool(light1 & 0x04),
        "left_turn": bool(light1 & 0x08),
        "right_turn": bool(light1 & 0x10),
        "high_beam": bool(light1 & 0x20),
        "check_engine": bool(light1 & 0x80),
        "tcs_off": bool(light2 & 0x08),
        "tcs_active": bool(st59 & 0x80),
        "coolant_overheat": bool(st59 & 0x08),
        "parking_sidestand": bool(st59 & 0x01),
        "pke_comm_error": bool(st59 & 0x04),
        "key_battery_low": bool(pke56 & 0x80),
        "steering_lock_fault": bool(st5b & 0x01),
        "ecu_locked": bool(st5b & 0x80),
        "tpms_warning": bool(tpms_warn & 0x04),
        "tpms_front_alert": bool(tpms_warn & 0x09),
        "tpms_rear_alert": bool(tpms_warn & 0x12),
        "rear_abs_off": not bool((cfg55 >> 1) & 1),
    }

    faults = {
        "tpms": buf[0x4F],
        "ecu": buf[0x50],
        "lcm": 0 if buf[0x51] == 0xFF else buf[0x51],
        "dvr": buf[0x63],
        "pke": _u16_be(buf, 0x67),
    }

    return ZontesTelemetry(
        mcu_version=f"{buf[0x0D]}.{buf[0x0E]}",
        mcu_debug_version=f"{buf[0x6D]}.{buf[0x6E]}",
        speed_kmh=speed_kmh,
        rpm=rpm,
        gear=gear,
        gear_raw=gear_raw,
        odo_km=odo_km,
        trip_km=trip_km,
        fuel_bars=fuel_bars,
        coolant_bars=coolant_bars,
        coolant_temp_c=coolant_temp_c,
        battery_v=battery_v,
        avg_speed_kmh=avg_speed,
        avg_fuel_l_per_100km=avg_fuel,
        instant_fuel_l_per_100km=inst_fuel,
        range_km=range_km,
        maintenance_target_km=maint_target,
        maintenance_remaining_km=maint_rem,
        altitude_m=altitude_m,
        clock=clock,
        unit_system="imperial" if unit_imperial else "metric",
        riding_mode="SPORT" if ((st59 >> 5) & 0x03) == 1 else "ECO",
        heated_grips_level=grips_oil & 0x07,
        oil_warning_state=(grips_oil >> 3) & 0x07,
        tpms_enabled=bool((cfg55 >> 2) & 1),
        tpms_unit=TPMS_UNIT_LABELS.get((cfg55 >> 4) & 0x03, "kPa"),
        front_tire_state=front_state,
        front_tire_kpa=f_kpa,
        front_tire_bar=None if f_kpa is None else round(f_kpa * 0.01, 2),
        front_tire_psi=None if f_kpa is None else round(f_kpa * 0.1450368, 1),
        front_tire_temp_c=f_temp_c,
        front_tire_id=f"{_u32_be(buf, 0x40):08x}",
        rear_tire_state=rear_state,
        rear_tire_kpa=r_kpa,
        rear_tire_bar=None if r_kpa is None else round(r_kpa * 0.01, 2),
        rear_tire_psi=None if r_kpa is None else round(r_kpa * 0.1450368, 1),
        rear_tire_temp_c=r_temp_c,
        rear_tire_id=f"{_u32_be(buf, 0x44):08x}",
        warnings=warnings,
        faults=faults,
        keys=keys,
        signal_4g=buf[0x57],
        signal_gps=buf[0x58],
        vehicle_type=vtype,
        language=LANGUAGE_LABELS.get(buf[0x6C], str(buf[0x6C])),
        display_mode=buf[0x14],
    )


def format_summary(t: ZontesTelemetry) -> str:
    cool = f"{t.coolant_temp_c:.1f}C" if t.coolant_temp_c is not None else "--"
    fuel = f"{t.fuel_bars}/8" if t.fuel_bars is not None else "--"
    rng = f"{t.range_km}km" if t.range_km is not None else "--"
    fp = f"{t.front_tire_bar:.2f}bar/{t.front_tire_temp_c}C" if t.front_tire_bar is not None else "--"
    rp = f"{t.rear_tire_bar:.2f}bar/{t.rear_tire_temp_c}C" if t.rear_tire_bar is not None else "--"
    active_warn = [k for k, v in t.warnings.items() if v]
    warn_str = f" WARN=[{','.join(active_warn)}]" if active_warn else ""
    return (
        f"SPD={t.speed_kmh:3d}km/h RPM={t.rpm:5d} GEAR={t.gear:>3s} "
        f"FUEL={fuel} RNG={rng} COOL={cool} BATT={t.battery_v:.1f}V "
        f"ODO={t.odo_km:.1f}km MODE={t.riding_mode} TPMS=F:{fp} R:{rp}{warn_str}"
    )


def _strip_telnet_iac(sock: socket.socket, data: bytes) -> bytes:
    """Strip Telnet IAC negotiations and refuse DO/WILL options cleanly."""
    out = bytearray()
    i = 0
    n = len(data)
    while i < n:
        b = data[i]
        if b == IAC and i + 1 < n:
            cmd = data[i + 1]
            if cmd == IAC:
                out.append(IAC)
                i += 2
            elif cmd in (DO, DONT, WILL, WONT) and i + 2 < n:
                opt = data[i + 2]
                if cmd == DO:
                    sock.sendall(bytes([IAC, WONT, opt]))
                elif cmd == WILL:
                    sock.sendall(bytes([IAC, DONT, opt]))
                i += 3
            elif cmd == SB:
                j = i + 2
                while j + 1 < n and not (data[j] == IAC and data[j + 1] == SE):
                    j += 1
                i = j + 2
            else:
                i += 2
        else:
            out.append(b)
            i += 1
    return bytes(out)


def build_remote_command(interval_ms: int, use_od: bool = False) -> str:
    """Build the single-line BusyBox command that streams 114-byte hex frames."""
    hex_cmd = "od -An -tx1 -v | tr -d ' \\n'" if use_od else "hexdump -ve '1/1 \"%02x\"'"
    sleep_cmd = f"usleep {interval_ms * 1000}" if interval_ms < 1000 else f"sleep {interval_ms // 1000}"
    return (
        f"P=$(pidof Launcher); "
        f"while [ -r /proc/$P/mem ]; do "
        f"dd if=/proc/$P/mem bs=4096 skip={UPDATE_BUF_PAGE} count=1 2>/dev/null "
        f"| dd bs=1 skip={UPDATE_BUF_OFFSET} count={FRAME_LEN} 2>/dev/null "
        f"| {hex_cmd}; echo; {sleep_cmd}; done\n"
    )


def stream_telnet(host: str, port: int, interval_ms: int, as_json: bool, use_od: bool) -> None:
    print(f"Connecting to {host}:{port} ...", file=sys.stderr)
    with socket.create_connection((host, port), timeout=5.0) as sock:
        sock.settimeout(0.3)
        # Reach a shell: answer "login:" with root (passwordless on the 368G), or land straight on a prompt.
        text = ""
        logged_in = False
        deadline = time.monotonic() + 8.0
        while not text.rstrip().endswith(("#", "$")):
            if time.monotonic() > deadline:
                raise SystemExit(f"No shell prompt from the head unit; last output: {text[-80:]!r}")
            try:
                chunk = sock.recv(4096)
            except socket.timeout:
                continue
            if not chunk:
                raise SystemExit("Connection closed by head unit before a shell prompt.")
            text += _strip_telnet_iac(sock, chunk).decode("ascii", errors="ignore")
            if "assword:" in text:
                raise SystemExit("The head unit asks for a password; giving up.")
            if not logged_in and text.rstrip().endswith("login:"):
                sock.sendall(b"root\r\n")
                logged_in = True
                text = ""

        cmd = build_remote_command(interval_ms=interval_ms, use_od=use_od)
        sock.sendall(cmd.encode("ascii"))
        print("Streaming telemetry (Ctrl-C to stop)...", file=sys.stderr)

        sock.settimeout(5.0)
        buf = ""
        while True:
            try:
                chunk = sock.recv(4096)
            except socket.timeout:
                continue
            if not chunk:
                print("Connection closed by head unit.", file=sys.stderr)
                break
            text = _strip_telnet_iac(sock, chunk).decode("ascii", errors="ignore")
            buf += text
            while "\n" in buf:
                line, buf = buf.split("\n", 1)
                m = HEX_LINE_RE.search(line)
                if not m:
                    continue
                raw = bytes.fromhex(m.group(0)[: FRAME_LEN * 2])
                try:
                    t = decode_frame(raw)
                except ValueError:
                    continue
                if as_json:
                    print(json.dumps(asdict(t)), flush=True)
                else:
                    print(format_summary(t), flush=True)


def run_self_test() -> None:
    # 1. Craft a complete synthetic 114-byte telemetry frame and validate every formula
    pkt = bytearray(FRAME_LEN)
    pkt[0:4] = bytes([0x55, 0xAE, 0x00, 0x21])
    pkt[5] = 0x6A  # 106 payload bytes -> 114 total
    pkt[0x0B] = 0x01
    pkt[0x0D], pkt[0x0E] = 2, 14           # MCU v2.14
    struct.pack_into(">H", pkt, 0x0F, 87)  # 87 km/h
    pkt[0x11:0x14] = (123456).to_bytes(3, "big")  # 12345.6 km ODO
    pkt[0x14] = 1
    pkt[0x15] = 4                          # Gear 3 (1=N, 2=1, 3=2, 4=3)
    struct.pack_into(">H", pkt, 0x16, 6450)       # 6450 RPM
    pkt[0x18:0x1B] = (456).to_bytes(3, "big")     # 45.6 km Trip
    pkt[0x1B] = 5                          # 5/8 fuel bars
    pkt[0x1C] = 4                          # 4/8 coolant bars
    pkt[0x1E] = 140                        # 140 * 0.1 + 0.2 = 14.2 V
    pkt[0x1F] = 0x28                       # left_turn (0x08) | high_beam (0x20)
    pkt[0x24] = 0x00                       # metric
    struct.pack_into(">HBBBB", pkt, 0x25, 2026, 6, 15, 14, 35)
    pkt[0x2C] = 0x14                       # set_down_short (0x04) | ok_up_short (0x10)
    struct.pack_into(">H", pkt, 0x31, 62)  # 62 km/h avg speed
    struct.pack_into(">H", pkt, 0x33, 42)  # 4.2 L/100km avg fuel
    struct.pack_into(">H", pkt, 0x35, 51)  # 5.1 L/100km instant fuel
    pkt[0x37:0x3A] = (280).to_bytes(3, "big")     # 280 km range
    pkt[0x3A] = 0x08                       # TCS OFF
    pkt[0x3B] = 0x11                       # Front & Rear TPMS valid (state=1)
    struct.pack_into(">HH", pkt, 0x3C, 250, 290)  # 250 kPa F, 290 kPa R
    struct.pack_into(">II", pkt, 0x40, 0x11223344, 0x55667788)
    pkt[0x48], pkt[0x49] = 75, 82          # 25 C F, 32 C R
    struct.pack_into(">H", pkt, 0x53, 15000)      # maintenance at 15000 km
    pkt[0x55] = 0x16                       # rear ABS on (b1), TPMS on (b2), bar (b4=1)
    pkt[0x56] = 0x80                       # key battery low
    pkt[0x57], pkt[0x58] = 4, 3            # 4G=4, GPS=3
    pkt[0x59] = 0x20                       # SPORT mode (b5=1)
    struct.pack_into(">H", pkt, 0x5C, 0x8000 | 45)  # -45 m altitude
    pkt[0x5E] = 0x03                       # vehicle type 3 (13000 RPM)
    pkt[0x62] = (1 << 3) | 2               # oil solid (1), grips level 2
    struct.pack_into(">H", pkt, 0x65, 3615)       # 3615 * 0.1 - 273.0 = 88.5 C
    pkt[0x6C] = 1                          # English
    pkt[0x6D], pkt[0x6E] = 1, 7
    pkt[7] = calc_checksum(bytes(pkt))

    t = decode_frame(bytes(pkt))
    assert t.mcu_version == "2.14", t.mcu_version
    assert t.speed_kmh == 87
    assert t.odo_km == 12345.6
    assert t.gear == "3"
    assert t.rpm == 6450
    assert t.trip_km == 45.6
    assert t.fuel_bars == 5
    assert t.coolant_bars == 4
    assert t.battery_v == 14.2
    assert t.coolant_temp_c == 88.5
    assert t.avg_speed_kmh == 62
    assert t.avg_fuel_l_per_100km == 4.2
    assert t.instant_fuel_l_per_100km == 5.1
    assert t.range_km == 280
    assert t.maintenance_remaining_km == 15000 - 12345
    assert t.altitude_m == -45
    assert t.front_tire_kpa == 250 and t.front_tire_bar == 2.5
    assert t.rear_tire_kpa == 290 and t.rear_tire_temp_c == 32
    assert t.front_tire_id == "11223344" and t.rear_tire_id == "55667788"
    assert t.riding_mode == "SPORT"
    assert t.heated_grips_level == 2 and t.oil_warning_state == 1
    assert t.warnings["left_turn"] and t.warnings["high_beam"] and not t.warnings["right_turn"]
    assert t.warnings["tcs_off"] and t.warnings["key_battery_low"]
    assert t.keys["set_down_short"] and t.keys["ok_up_short"]
    assert t.language == "en"

    # 2. Verify torn-frame checksum rejection
    bad = bytearray(pkt)
    bad[0x0F] ^= 0xFF
    try:
        decode_frame(bytes(bad))
        raise AssertionError("Expected checksum failure")
    except ValueError:
        pass

    # 3. Verify Launcher.bin's exact mockMgrData() 114-byte packet (header/checksum skipped as mock has 0xff header)
    mock_hex = (
        "55aeffffffffffff55aa23ffff0b090000000001010300000010c7ff08288f00"
        "0a1967800f07cd10170f150000000000000020037811fe000216020000000000"
        "0000000000000000000000000000000000000000000000000000000000000000"
        "000000010000000000000000000000000000"
    )
    mt = decode_frame(bytes.fromhex(mock_hex), verify_header=False, verify_checksum=False)
    assert mt.mcu_version == "11.9"
    assert mt.gear == "2"          # raw=3 -> 2nd gear
    assert mt.trip_km == 429.5     # 0x0010c7 = 4295 * 0.1
    assert mt.fuel_bars is None    # 0xff = invalid
    assert mt.coolant_bars == 8
    assert mt.battery_v == 14.5    # 0x8f = 143 * 0.1 + 0.2
    assert mt.avg_speed_kmh == 32  # 0x0020
    assert mt.range_km == 534      # 0x000216
    assert mt.faults["dvr"] == 1   # buf[0x63] = 1

    print("All self-tests passed!")
    print("Sample decoded frame:", format_summary(t))


def main() -> int:
    ap = argparse.ArgumentParser(description="Zontes Launcher.bin telemetry extractor & decoder")
    ap.add_argument("--host", help="Head unit IP address (e.g. 192.168.3.1)")
    ap.add_argument("--port", type=int, default=23, help="Telnet port (default: 23)")
    ap.add_argument("--interval-ms", type=int, default=100, help="Poll interval in ms (default: 100)")
    ap.add_argument("--use-od", action="store_true", help="Use BusyBox 'od' instead of 'hexdump'")
    ap.add_argument("--hex", dest="hex_str", help="Decode a 114-byte hex frame offline")
    ap.add_argument("--file", help="Decode a binary 114-byte dump file offline")
    ap.add_argument("--no-verify", action="store_true", help="Skip header/checksum verification")
    ap.add_argument("--json", action="store_true", help="Output JSON")
    ap.add_argument("--self-test", action="store_true", help="Run built-in decoder tests")
    args = ap.parse_args()

    if args.self_test:
        run_self_test()
        return 0

    if args.hex_str:
        raw = bytes.fromhex(re.sub(r"\s+", "", args.hex_str))
        t = decode_frame(raw, verify_header=not args.no_verify, verify_checksum=not args.no_verify)
        print(json.dumps(asdict(t), indent=2) if args.json else format_summary(t))
        return 0

    if args.file:
        with open(args.file, "rb") as f:
            raw = f.read(FRAME_LEN)
        t = decode_frame(raw, verify_header=not args.no_verify, verify_checksum=not args.no_verify)
        print(json.dumps(asdict(t), indent=2) if args.json else format_summary(t))
        return 0

    if args.host:
        try:
            stream_telnet(args.host, args.port, args.interval_ms, args.json, args.use_od)
        except KeyboardInterrupt:
            return 0
        return 0

    ap.print_help()
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
