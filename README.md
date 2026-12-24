# D‑AA‑SH

**DAASH** puts Android Auto on your motorbike's dash, over Wi‑Fi. You need an Android phone (Android 10 or newer) and a dash that pairs with a QR code (EasyConn / Carbit). See the [list of bikes](docs/SUPPORTED-BIKES.md).

## What it does

- **Dash:** connect to the bike and choose what its screen shows: a dashboard with your speed and ride data, Android Auto, a map with GPX routes, or your phone's screen.
- **Ride:** search for a place, see this ride's numbers, find your parked bike and look back at saved rides.
- **Settings:** bikes, handlebar buttons, connection, picture and help.

It has no ads, no account and no tracking. See [privacy](PRIVACY.md).

## Install

You need the Android SDK and a recent JDK. With the phone connected by USB:

```
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## First ride

1. Open the app and follow **Get started** in **Settings**.
2. Open the phone mirroring screen on the dash, so it shows a QR code.
3. In the **Dash** tab, tap **Pair your bike** and scan the code.

Next time, just tap **Connect**.

If something goes wrong, go to **Settings → Help → Share logs**.

## Licence

[AGPL‑3.0](LICENSE). Notices are in [NOTICE](NOTICE).
