# DAASH

**[⬇ Download for Android](https://github.com/artiya4u/daash/releases/latest)** · [How to install](#install) · [Website](https://artiya4u.github.io/daash/)

DAASH shows Android Auto, or a dashboard of its own, on your motorbike's screen over Wi‑Fi. You need an Android phone (Android 10 or newer) and a bike whose dash pairs with a QR code (EasyConn / Carbit). See the [list of bikes](docs/SUPPORTED-BIKES.md).

On the **Zontes 368** and **703** ranges it can also show the bike's own readings: revs, engine temperature, fuel, tyres and more. It is made and tested on a 368G.

![Terminal: speed, revs, engine temperature, fuel, battery, tyres, economy, trip and odometer](docs/screenshots/terminal.png)

| Route | Classic |
|---|---|
| ![Route: the next turn, its distance and its road](docs/screenshots/route.png) | ![Classic: a round speedometer and rev counter](docs/screenshots/classic.png) |
| **Tour** | **Speed** |
| ![Tour: today's ride, tyres, fuel and economy](docs/screenshots/tour.png) | ![Speed: only the speed, as big as it fits](docs/screenshots/speed.png) |
| **Photo** | |
| ![Photo: your own picture behind the speed, the time and a few readings](docs/screenshots/photo.png) | Put your own picture behind it |

*Drawn by the design tool with example readings.*

## What DAASH adds

DAASH is built on [OpenCfMoto](https://github.com/zanderp/open-cfmoto), by way of [RideScreen AA](https://github.com/mgb1982/ridescreen-aa). These are the biggest changes since:

| | In DAASH |
|---|---|
| **About half the battery use** | While a dashboard is on the bike, Android Auto stops drawing the map nobody sees. Spoken directions and the next turn go on. [Measured on rides](#battery): about 1,390 mW before, 680 mW now. |
| **The bike's own readings** (Zontes 368 and 703) | Revs, engine temperature, fuel, battery, fuel economy, tyre pressure and temperature, trip and odometer, live over the bike's Wi‑Fi. No adapter to buy, and it only reads: nothing on the bike is changed. |
| **The bike's own tyre warnings** (Zontes 368 and 703) | A tyre turns yellow when the bike itself warns about it. On Terminal and Tour. |
| **Six new dashboards** | Each answers one question at a glance, by day and night. Yellow means do something: a turn is near, a tyre needs checking, a battery is running out. |
| **Your own photo on the dash** | Choose a picture, drag and pinch it into place, and it fills the whole screen. It gets darker behind the figures by itself, so they can always be read. The photo stays on your phone. |
| **Gauges that fit the bike** | Speed and revs go as far as each Zontes model does, or as far as you set for your bike. |
| **Back to the dashboard by itself** | Choose a destination and Android Auto comes up with the route. Once directions start, your dashboard returns. |
| **Calmer when the link drops** | Without the bike's Wi‑Fi, nothing more is drawn for it, and reconnecting waits until it is back. |
| **A simpler app** | Three tabs: Dash, Ride and Settings, and a setup guide with pictures. Material Design, light or dark as your phone is, or as you choose. In English and Thai. |

**From the original projects:** Android Auto on the dash, the connection to all these bikes, handlebar buttons, automatic reconnection, ride logging, the battery reading of keyless Zontes bikes, and the file format of the dashboards. DAASH wouldn't exist without them.

**Left out on purpose:** OpenCfMoto's own map and GPX, and RideScreen AA's maintenance log, fall detector, ride videos and watch app. If you want those, use the originals.

## What it does

- **Dash:** connect to the bike and choose what its screen shows: a dashboard, Android Auto, or your phone's screen. Tap the design shown to change it.
- **Ride:** search for a place, find the nearest petrol stations, set Home and Work on a map, find your parked bike, look back at saved rides and ride one again with Google Maps.
- **Settings:** bikes, handlebar buttons, connection and picture.
- **When Android Auto isn't running,** DAASH says so within seconds, shows the steps to start it, and goes on connecting once it runs.

| Dashboard | The question it answers |
|---|---|
| **Terminal** | How is everything? |
| **Route** | Where do I turn? |
| **Classic** | Can I just ride? |
| **Tour** | How is the day going? |
| **Speed** | How fast am I going? |
| **Photo** | Is this my bike? Your own picture, with only what every ride needs |

The bike's readings are for the Zontes 368G, 368K, 368E, 703F, 703T and 703RR. **Only the 368G is tested.** On the others, compare them with the bike's own dash first; if they are wrong or missing, please send the log in an [issue](https://github.com/artiya4u/daash/issues). Other bikes get the same dashboards without them. On Zontes bikes with a keyless system, the battery voltage can be shown too: enter the bike's PKE code in **Settings → Bikes → your bike**.

It has no ads, no account and no tracking. See [privacy](PRIVACY.md).

## Battery

Averages from the app's own log, on one phone with its screen off and a Zontes 368G, 26 December 2026:

| On the bike's screen | Power | Riding time measured |
|---|---|---|
| Dashboard, Android Auto still drawing behind it | about 1,390 mW | 33 min |
| Dashboard, Android Auto paused | about 680 mW | 15 min |

The rides weren't identical, and another phone will give other numbers. The pause is on by default. If Android Auto disconnects right after pausing, DAASH turns it off. You find it in **Settings → Advanced → Dash compatibility**.

## Install

You need a 64-bit phone with Android 10 or newer.

1. On your phone, open the [latest release](https://github.com/artiya4u/daash/releases/latest) and tap the file that ends in **.apk**, under Assets.
2. Open the downloaded file. Android asks once to allow installing apps from your browser: allow it, and go back.
3. If Play Protect warns that it doesn't know the app, tap **More details → Install anyway**. DAASH isn't on the Play Store; this page is its only home.

DAASH tells you when there is a new version. It installs over the old one and keeps your bikes and rides. [Obtainium](https://github.com/ImranR98/Obtainium) can also do that for you, with this page's address.

> **Coming from v0.0.1?** Uninstall it first: it was signed with another key, so Android won't update it. Your bikes and rides in the app are deleted with it. From v1.0.0 on, updates install over the app and keep everything.

### Build it yourself

You need the Android SDK and a recent JDK. With the phone connected by USB:

```
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The maps inside the app, the search suggestions and the petrol stations need a Google Maps key, with Maps SDK for Android and Places API (New): put `MAPS_API_KEY=…` in `local.properties`. **The APK published here has none,** as anyone could take it from there: it draws your rides without a map, you type the addresses of Home and Work, and searches open in Google Maps. A release build of your own takes `MAPS_API_KEY_RELEASE`, for the maps only. The rest works without one.

`./gradlew testDebugUnitTest` runs the tests, as GitHub does before each build.

## First ride

1. Open the app. A short guide asks for the permissions and helps you prepare Android Auto. From version 17.4, that means starting its server by hand: in Android Auto's settings, tap **Version** 10 times, then **⋮ → Start head unit server**. Repeat the last step whenever you restart the phone.
2. On the dash, open the phone connection screen, so it shows a QR code.
3. Scan the code and tap **Connect**.

You can open the guide again from **Settings → Setup guide**.

Next time, just tap **Connect**. Set your destination before you ride off.

If something goes wrong, go to **Settings → About and credits → View logs** and share them in an [issue](https://github.com/artiya4u/daash/issues). Hide anything private first.

## More

- [How the dashboards are designed](docs/design/dashes/README.md)
- [How the 368's readings are read](docs/RE-ZONTES-LAUNCHER.md)

## Licence

[AGPL‑3.0](LICENSE). Notices are in [NOTICE](NOTICE). DAASH isn't endorsed by the makers of the bikes, of Android Auto, or of the projects it is built on.
