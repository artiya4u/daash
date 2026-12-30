# DAASH — Privacy & Permissions

_Last updated: 2026-12-27_

DAASH is a **local-first** app. It connects your phone to your motorbike's dash over
the bike's own Wi-Fi and shows Android Auto, a dashboard or your phone's screen on it. It has **no user accounts and no ads**. Bike profiles, trip
logs, and full diagnostic logs stay on your phone unless *you* choose to share
them.

This document explains what the app can access, why, and where data goes.

---

## Summary

- **No account, no sign-in.** The app never asks who you are.
- **No reports from us.** DAASH's own code has no analytics and sends no usage or crash reports. Logs leave the phone only
  when you share them. Google's QR scanner library (ML Kit), used to read the bike's QR code, can send Google
  [its own technical usage data](https://developers.google.com/ml-kit/android-data-disclosure); the picture itself is read on the phone.
- **Your ride data stays on the device** (bike profiles and trip GPS logs). The few features that do contact a server are listed in
  [Data that leaves the phone](#data-that-leaves-the-phone-other) and each one can be left unused.
- **A photo for the dashboard** is one you pick yourself; the app can't see the others. It keeps a small copy, without the
  place or date it was taken, only on this phone: not in Android's backup either.
- Other traffic that leaves the phone (not to us as “who you are”):
  - The **map of a saved ride** is Google Maps, loaded from **Google**.
  - **Android Auto** content (Google Maps, media) is handled by Google's Android
    Auto app under Google's own terms — this app only relays its video to the
    dash.

---

## Permissions

### Requested while using the app

| Permission | When | Why | What it does *not* mean |
| --- | --- | --- | --- |
| **Camera** | When you scan a bike's pairing QR code | Reads the T-Box QR shown on the dash | Not needed for normal streaming; frames are not recorded or uploaded |
| **Location (fine)** | With Wi-Fi actions, while recording a trip, and when you look for a place | Android requires location permission for Wi-Fi scanning/join; the trip computer reads GPS to record your ride; and places near you come first | See "Trip logging" below — this is the feature that *does* record location, locally and only when enabled |
| **Nearby Wi-Fi / network state** | When connecting to a saved or new bike | Finds and requests the bike's Wi-Fi access point and talks to the local T-Box | Not used to access unrelated networks or the internet on your behalf |
| **Bluetooth (scan/connect)** | On the Setup screen's Bluetooth helper | Reports whether the phone is paired to the bike so the handlebar media/call buttons work | Declared `neverForLocation`; not used to derive your location |
| **Microphone** | When Android Auto asks for it, while it is projected | Relays your helmet or phone microphone to Android Auto so “Ok Google” works | The app does not record or store audio. Only a connection from this phone itself can ask for it, never one from the Wi-Fi |
| **Notifications** | When starting mirroring / Android Auto (Android 13+) | Shows the required foreground-service status with controls to stop the session | Notifications stay on the phone |

### System confirmations and optional access

| Access | When | Why |
| --- | --- | --- |
| **Screen-capture approval** | Every time you start mirroring | Android requires you to approve capturing the display or a chosen app; the app cannot approve this silently |
| **Display over other apps** *(optional)* | Only if you enable seamless auto-resume, or going back to DAASH after setting off | Lets the foreground service relaunch Android Auto after a long stop with the screen off, and bring DAASH back to the front once Google Maps guides. If not granted, you get a tap-to-resume notification instead |

### Technical permissions granted by Android

Internet and network-state access, Wi-Fi state/change, Wi-Fi multicast (for
NSD/mDNS discovery of the dash), foreground-service types (media projection,
connected device, location, microphone), a wake lock, and closing background apps, used only for the official
CFMoto app when it blocks the connection to the dash. These keep the local T-Box
connection and the active projection alive. The manifest also declares package
visibility for Android Auto / Google Play services so the app can detect and
launch the installed Android Auto component — this does not grant access to your
Google account.

---

## Data the app stores on your phone

| Data | Where | Notes |
| --- | --- | --- |
| **Bike profiles** — SSID, Wi-Fi password, QR metadata, display name | App-private storage (`SharedPreferences`) | Stored in the app's sandbox on the device. It is **not** transmitted anywhere by the app. It is currently stored in plaintext within app-private storage (encryption at rest is a planned improvement); anyone with a rooted device could read it. It is **excluded from Android backups and phone-to-phone transfers** (since v2.4). |
| **Trip logs** — GPS route points, distance, duration, max/avg speed, timestamps | App-private storage | Created only when *Save my rides* is on, while the bike is connected. Listed in the **Ride** tab, where you can open one on a map, export it or delete it. Never uploaded by the app. They are **not** excluded from Android's own backup, so if you have Google's device backup on, Android may keep a copy in your Google account (see "Android backups"). |
| **Diagnostic log** | In-memory / app-private storage | A technical log for troubleshooting. Shared **only** when you tap **Share** on the log screen (**Settings → About and credits → View logs**) and pick a destination yourself. |

- **What the log keeps.** The current session, the five before it and the last crash report, in app-private storage.
  Bike Wi‑Fi passwords and serial numbers are masked, and Bluetooth and Wi‑Fi (MAC) addresses keep only their last two bytes.
  Your destinations, road names and position are not logged. The name of your bike's Wi‑Fi, your phone model and technical
  messages are. **Include passwords in shared logs** (Settings, off by default) turns the masking off.
- **Clear** on the log screen deletes all of it, also the copies made for sharing.
- The log is excluded from Android's backup and from phone-to-phone transfer.

### Trip logging (location history)

Unlike a pure connection app, DAASH includes a GPS **trip computer** that
**does record a location history** — your route and speed — while a trip is
being logged. This is a deliberate feature, it is **on-device only**, and you
control it:

- It records when *Save my rides* is enabled (Settings → Ride extras) while the dash is connected.
- Trips are stored locally and can be deleted individually.
- The route data is never sent to the project or any analytics service.

---

## Ride extras (v1.2)

- **Where did I park?** The bike's last GPS position when you disconnect from the dash is stored
  **on the phone**. Nothing leaves your device. Turn
  it off in Settings → Ride extras; turning it off deletes the saved spot.
- **Bike battery on the dashboard.** Only if you enter your bike's keyless (PKE) code. The app connects to the bike's
  keyless box over Bluetooth and reads the battery voltage, nothing else. The code and the box's Bluetooth address stay
  on the phone and are left out of Android's backups.
- **Bluetooth keyless remote (optional, Zontes bikes).** Only if you scan your bike's pairing QR code and enter its
  keyless password under **Bluetooth remote** (Dash tab or Garage). The app encrypts the derived per-bike key with
  Android Keystore on the phone (`pke_box.xml`, excluded from Android backups and transfers), talks directly to the bike
  over local Bluetooth LE with no internet, and never writes the key, password, challenge, or response token to logs.
- **Next turn on the dashboard.** Uses the navigation instructions Android Auto sends to the dash
  (next manoeuvre and distance). They stay on your phone and the dash.

## v2 additions

- **Trip names** ("Sants → Zona Franca"). For each saved trip the app asks OpenStreetMap's
  [Nominatim](https://nominatim.org) for the neighbourhood of its start and end points, **rounded to
  about 100 m** (three decimals), at most one request per second. The name is stored on the phone;
  nothing else about the trip is sent.
- **Head unit server check.** A connection attempt to `127.0.0.1:5277` on the phone itself; nothing
  leaves the device.

## v2.1 – v2.4 additions

- **Ride it again.** Tapping it on a saved ride opens Google Maps with its start, its end and up to nine points between them. Nothing is sent until you tap.
- **Home and Work on the map.** The map comes from Google. What you type in its search box is looked up with Android's address service (on most phones Google's), together with the area the map shows. The place you save stays on your phone, and goes to Google
  Maps when you ask for directions there. If you typed an address in an older version, opening it on the map looks it up
  with Android's address service.
- **Place search.** What you type in the search box goes to Google Maps when you tap **Go**. If Home or Work is an address you typed, tapping it
  sends that address to Google Maps, as you wrote it.
- **Updates.** The app asks GitHub's public API (`api.github.com`) for the latest
  DAASH release. GitHub receives the request like any website would, including your IP address.
  Nothing about you is sent.

## Android backups

DAASH allows Android's own backup. These are **excluded** from cloud backups and phone-to-phone
transfers: the bike's Wi‑Fi password (inside the saved QR), the phone-hotspot password, the bike's keyless code and the
logs. Everything else (for example saved trips, saved places and your settings) may be included if
backups are switched on for your phone; in that case Android stores them in your Google account under
Google's terms, not on any server of this project. After a restore you scan the bike's QR again.

## Data that leaves the phone (other)

- **Google Maps:** Opening a saved ride's map loads it from Google for the area
  you look at, under [Google's privacy policy](https://policies.google.com/privacy).
  The route is drawn on top of it by the app.
- **Android Auto:** Navigation and media run inside Google's Android Auto app;
  DAASH only receives and relays its video/audio to the dash. Anything
  Android Auto or its apps send is governed by Google's and those apps' terms.
- The **bike's Wi-Fi** is a local display transport and may have no internet.
  The app keeps it separate from your normal connectivity where Android allows.

---

## If a permission is denied

The app still opens. Only the related feature is unavailable: without **Camera**,
import a QR from a saved bike; without **Nearby Wi-Fi/Location**, the dash can't
be discovered or joined; without **Notifications**, projection can't run as a
managed foreground session; without **screen-capture approval**, mirroring can't
start; without **Location while logging**, trips won't record a route. Optional
seamless resume simply stays off unless granted.

---

## Contact

Open an issue at <https://github.com/artiya4u/daash/issues>.

CFMOTO, MotoPlay, EasyConn, Android Auto, and Google are trademarks of their
respective owners; this project is not affiliated with or endorsed by them.
