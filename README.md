# DAASH

DAASH puts Android Auto on your motorbike's dash, over Wi‑Fi. You need an Android phone (Android 10 or newer) and a dash that pairs with a QR code (EasyConn / Carbit). See the [list of bikes](docs/SUPPORTED-BIKES.md).

## What it does

- **Dash:** connect to the bike and choose what its screen shows: a dashboard with your speed, ride, bike battery and phone, Android Auto, or your phone's screen.
- **Five dashboard designs**, by day and night: Terminal (everything at once), Speed (only the speed, as big as it fits), Route (the next turn and its road, from Google Maps), Tour (how long you've been riding, km today, daylight and phone battery left) and Classic (a round speedometer and a clock with hands). Tap the one shown in the Dash tab to change it.
- **Bike battery:** on Zontes bikes with a keyless system, the dashboard can show the battery voltage. Enter the bike's PKE code in **Settings → Bikes → your bike**.
- **Ride:** search for a place with Google's suggestions, find the nearest petrol stations, set Home and Work on a map, see this ride's numbers, find your parked bike and look back at saved rides.
- **Settings:** bikes, handlebar buttons, connection and picture.

It has no ads, no account and no tracking. See [privacy](PRIVACY.md).

## Install

You need the Android SDK and a recent JDK. With the phone connected by USB:

```
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The maps, the search suggestions and the petrol stations need a Google Maps key, with Maps SDK for Android and Places API (New): put `MAPS_API_KEY=…` in `local.properties`. The rest works without one.

## First ride

1. Open the app. A short guide asks for the permissions and helps you prepare Android Auto. From version 17.4, that means starting its server by hand: in Android Auto's settings, tap **Version** 10 times, then **⋮ → Start head unit server**. Repeat the last step whenever you restart the phone.
2. On the dash, open the phone connection screen, so it shows a QR code.
3. Scan the code and tap **Connect**.

You can open the guide again from **Settings → Setup guide**.

Next time, just tap **Connect**.

If something goes wrong, go to **Settings → About and credits → View logs** and share them in an [issue](https://github.com/artiya4u/daash/issues). Hide anything private first.

## Licence

[AGPL‑3.0](LICENSE). Notices are in [NOTICE](NOTICE).
