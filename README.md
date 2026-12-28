# Tempus

Screen-time limiter for Android, built for Xiaomi HyperOS. English and Russian UI.

- **Groups of apps** with a session limit and an optional daily limit. When the session limit runs out, the group is closed for an hour, then the whole limit is back; until then, used time does not come back. At midnight the group opens and the limit is full again.
- **Ask before opening:** when you open an app from a group, Tempus asks how long to open it for: a slider that snaps to marks and ticks on each one.
- **YouTube Shorts as an app:** limit Shorts inside YouTube and browsers without limiting the rest. Uses an accessibility service, with a switch and a 10-minute pause for apps that refuse to work next to one.
- **Weekend mode:** on chosen days the limits are off; after every 30 minutes in the group, a 5-minute break.
- **Setup list** on first run and in settings: which system settings Tempus needs, what each is for and whether it is on. If one gets turned off later, Tempus says so in the app, in a notification and on the widgets.
- **Stats** by day, by hour and by app.
- **Home screen widgets:** screen time today with the time left in each group, and a small one for a single number.
- **Lock screen:** optionally shows the time left, in one of three layouts.
- **Light, dark or system appearance.**

<p>
  <img src="screenshots/groups.png" width="200">
  <img src="screenshots/group_settings.png" width="200">
  <img src="screenshots/stats.png" width="200">
  <img src="screenshots/settings.png" width="200">
  <img src="screenshots/setup.png" width="200">
</p>
<p>
  <img src="screenshots/picker.png" width="260">
  <img src="screenshots/blocked.png" width="260">
  <img src="screenshots/break.png" width="260">
</p>
<p>
  <img src="screenshots/widget.png" width="160">
  <img src="screenshots/widget_dark.png" width="160">
  <img src="screenshots/lock.png" width="260">
</p>

## Install

Download the APK from the [latest release](https://github.com/Roman-breaks-everything/tempus/releases/latest). Android 10 or newer.

## Build

```
./gradlew assembleRelease
```

Needs JDK 17+ and Android SDK 37. Add `-Pdebuggable` for a debuggable build: it can show the setup screen on every launch, and its files can be read over adb.

## Permissions

Tempus lists these on first run and opens the right system screen for each:

- **Usage access:** to see which app is on screen and for how long.
- **Display over other apps:** to show the time picker and the block screen.
- **Notifications:** the time left, and a warning when a limit is about to end.
- **Accessibility service** (optional): only for the Shorts limit.

On HyperOS, allow autostart so that Tempus comes back after a reboot. Setting battery to “No restrictions” is optional: on HyperOS 4 Tempus ran the same without it, so it is offered only as a fix if Tempus ever stops.
