# Tempus

Screen-time limiter for Android, built for Xiaomi HyperOS. English and Russian UI.

- **Groups of apps** with a session limit and an optional daily limit. The session limit only goes down; when it runs out, the group is closed for one hour from that moment, then the whole limit is back.
- **YouTube Shorts as an app:** limit Shorts inside YouTube and browsers without limiting the rest. Uses an accessibility service, with a switch and a 10-minute pause for apps that refuse to work next to one.
- **Setup list:** on first run and in settings: which system settings Tempus needs, what each is for and whether it is on. If one gets turned off later, Tempus says so in the app, in a notification and on the widgets.
- **Ask before opening:** when you open an app from a group, Tempus asks how long to open it for.
- **Weekend mode:** on chosen days the limits are off; after every 30 minutes in the group, a 5-minute break.
- **Stats** by day, by hour and by app.
- **Home screen widgets:** screen time today with the time left in each group, and a small one for a single number.
- **Lock screen:** optionally shows the time left, in one of three layouts.
- **Light, dark or system appearance.**

<p>
  <img src="screenshots/groups.png" width="200">
  <img src="screenshots/group_settings.png" width="200">
  <img src="screenshots/stats.png" width="200">
  <img src="screenshots/settings.png" width="200">
</p>
<p>
  <img src="screenshots/picker.png" width="260">
  <img src="screenshots/break.png" width="260">
  <img src="screenshots/widget.png" width="160">
  <img src="screenshots/widget_dark.png" width="160">
</p>

## Install

Ready APK: [release/tempus-5.10.apk](release/tempus-5.10.apk).

## Build

```
./gradlew assembleRelease
```

Needs JDK 17+ and Android SDK 37. Min Android 10.

## Permissions

Usage access (to see which app is open) and display over other apps (to show the prompt and the block screen). The Shorts limit also needs the Tempus accessibility service. On HyperOS, also allow autostart and set battery to “No restrictions”, otherwise the system may pause Tempus.
