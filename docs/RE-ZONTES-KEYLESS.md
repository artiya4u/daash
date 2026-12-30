# RE notes: Zontes keyless entry (BLE lock / unlock)

> How the official **Zontes Intelligence** phone app (`tayo.com.ZontesIntelligence`, v1.12,
> versionCode 3034) locks and unlocks the bike. Static analysis of the owner's own APK, pulled from
> the owner's own phone, for the owner's own bike. DAASH implements the optional offline Bluetooth
> remote in `PkeRemote.kt` without committing any keys or bike secrets.
>
> **Scope / safety.** This is an anti-theft system. Per the convention in the other RE notes, only
> the *mechanism* is written here; bike-specific secrets (PKE code / SN, MCU ID, derived keys) and
> the app's hardcoded master key are **redacted** — they are not in this file. This document is
> deliberately not enough, on its own, to unlock any bike. Do not add the redacted values to a file
> that is published.

## 1. Where the unlock happens: locally over BLE, not the cloud

The app has a cloud backend at `https://tayo.zontesmotor.com/zontespkeapp/api/…` (OAuth2 at
`/auth/oauth2/token`), but its endpoints are **account, bike list, sharing/authorization, alarm and
location history, and map purchases** — e.g. `…/motor/getMyMotorList`, `…/carData/getHomeData`,
`…/authorization/addAuthorization`, `…/message/getAlarmRecordList`. **No remote lock/unlock endpoint
exists.** The actual lock/unlock command is sent **over Bluetooth LE, phone → bike**, by
`tayo/com/ZontesIntelligence/blebluetooth/BlueToothOperateActivity.java`. (This matches the T-Box
findings in [RE-VEHICLE-TELEMETRY](RE-VEHICLE-TELEMETRY.md): the cloud/T-Box path carries tracking
and alarms, not the unlock command.)

## 2. BLE transport

Plain **Nordic UART Service** (NUS), text frames, no GATT-level encryption:

| Role | UUID |
|---|---|
| Service | `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` |
| RX — phone **writes** here | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` |
| TX — bike **notifies** here | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` |

The PKE module also advertises a custom service `0000A041-4A45-7665-4476-7272C0100700`. Firmware
update is a separate **Nordic Secure DFU** service (`258EAFA5-E914-47DA-95CA-C5AB0DC85B11`), handled
by `BlueToothOTAActivity` / `BlueToothWithOTAActivity`. T-Box 4G APN setup is `BlueToothAPNActivity`.

## 3. Frame format

ASCII, comma-separated, framed `*…#`. Two senders:

- Phone → bike: `*BT,<pkeCode>,…#`
- Bike → phone: `*AT,…,<group>,…#`

`<pkeCode>` is the 15-character PKE code / SN of the module (stored in SharedPreferences under
`pkeCode`; **redacted**). A reply whose **last field is `0`** means the operation failed.

## 4. The lock/unlock handshake (challenge–response)

Triggered by the buttons `lock_moto` / `unlock_moto` / `lock_oilbox` (fuel cap) / `lock_cushion`
(seat), or by widget deep links `lock_motor` / `unlock_motor` / `unlock_youxiang` (fuel cap) /
`unlock_zuodian` (seat).

**Step 1 — ask for a challenge.** Phone writes:

```
*BT,<pkeCode>,10,008#
```

**Step 2 — bike returns a nonce.** Bike notifies (group `008`):

```
*AT,…,008,<CHALLENGE>#
```

`<CHALLENGE>` is **4 bytes**, hex (the handler takes field 4, drops its last character, hex-decodes
to 4 bytes — `L0()` in the activity).

**Step 3 — phone computes the token.** In `BlueToothOperateActivity` + `a/vf9.java`:

1. **Per-bike base key** (16 bytes):
   `base = AES-ECB/NoPadding-Encrypt( bytes(McuID), MASTER_KEY )`
   - `McuID` = the bike's MCU ID, 32 hex chars → 16 bytes, from SharedPreferences `McuID`
     (`vf9.A()`; **redacted**).
   - `MASTER_KEY` = a **16-byte ASCII constant hardcoded in the app** (`vf9.h()` encrypt / `vf9.f()`
     decrypt), the **same for every bike and every install** (**value redacted**).
2. **Session key** = `base` with the 6-digit keyless Bluetooth password XORed into its **first 3
   bytes** (`MotorCtrlFragment` → `vf9.a()` / `j()`) and the 4-byte challenge XORed into its **last
   4 bytes** (`y0()` / `K()`):
   - `session[0..2] = base[0..2] XOR hexBytes(password)[0..2]`
   - `session[3..11] = base[3..11]`
   - `session[12..15] = base[12..15] XOR challenge[0..3]`
   Because `[0..2]` and `[12..15]` are disjoint, the password can be pre-folded into the stored
   `base` key at setup time.
3. **Plaintext** (16 bytes): the 15 ASCII bytes of `<pkeCode>` followed by one `0x00`.
4. **Token** = lowercase `hex( AES-ECB/NoPadding-Encrypt( plaintext, session ) )` (`vf9.i()` + `t0()`).

**Step 4 — send the action.** Phone writes:

```
*BT,<pkeCode>,10,001,<action>,<token>#
```

| `<action>` | Effect |
|---:|---|
| `1` | Lock the bike |
| `2` | Unlock the bike |
| `5` | Open the fuel cap (oilbox) |
| `6` | Release the seat (cushion) |

**Step 5 — status.** Bike notifies group `001` (or `7`): fields carry the action and its new state
(`1` = locked, `2` = unlocked), which only drive the button icons/colours in the UI.

## 5. Security observations (as-is, not advice)

- All crypto is **AES-ECB, no IV, no padding, no MAC**. The only freshness is the 4-byte (32-bit)
  challenge, and it is mixed into the **key**, not the plaintext; the plaintext is static (SN + 0).
- The master key is **global and hardcoded**, so the whole per-bike secret is the **MCU ID**. Note
  that `RE-ZONTES-LAUNCHER.md` §3 shows the MCU ID (and key1–4) also travel in the dash's own serial
  `0x44` PKE packet — i.e. the per-bike secret is not only in the app. Treat the MCU ID like a key.
- The BLE link itself is unauthenticated NUS; the challenge–response is the only barrier.

## 6. Source map (in the decompiled app)

| What | Where |
|---|---|
| Handshake, frame parsing, action codes | `tayo/com/ZontesIntelligence/blebluetooth/BlueToothOperateActivity.java` |
| AES (`h`=enc master, `f`=dec master, `i`=enc w/ key), hex `c0/d/e`, stored `pkeCode` `E()` / `McuID` `A()` | `a/vf9.java` |
| Session-key mix `y0()`, hex `L0()`/`t0()` | `BlueToothOperateActivity` |
| NUS UUIDs, SP key name `pkeCode` | `a/lz0.java`, `…/blebluetooth/uart/UARTService.java` |
| DFU / APN / key-management screens | `BlueToothOTAActivity`, `BlueToothAPNActivity`, `BlueToothWithKeyActivity` |

*Method: APK pulled with `adb`, decompiled with `jadx`. No frames were sent to any bike; this is
static reading only.*
