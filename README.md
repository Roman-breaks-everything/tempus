# Tempus: stop doomscrolling on Android

Tempus is a free, open source app to stop doomscrolling: an app blocker and screen time limiter for Instagram, TikTok, Reddit and any other app you choose. The feed has no end, so Tempus gives it one.

- You decide before you scroll: Tempus asks how many minutes you want. Or tap “Don't open”.
- When the minutes are up, it closes the app.
- No jumping to the next feed: apps share one limit as a group. When it runs out, the whole group is closed for an hour.
- Limit only YouTube Shorts and keep the rest of YouTube.

**[Download the APK](https://github.com/Roman-breaks-everything/tempus-screen-time/releases/latest)** · Android 10 or newer · free, open source, no internet permission · built on and for Xiaomi HyperOS

<p>
  <img src="screenshots/picker.png" alt="Tempus asks how long to open Reddit for" width="260">
  <img src="screenshots/blocked.png" alt="Limit reached: the group of apps is closed until the time shown" width="260">
  <img src="screenshots/break.png" alt="Weekend mode: take a 5-minute break" width="260">
</p>
<p>
  <img src="screenshots/groups.png" alt="Tempus app groups with the session time left for social media and YouTube Shorts" width="200">
  <img src="screenshots/group_settings.png" alt="Group settings: session limit, daily limit, weekend days and the apps in the group" width="200">
  <img src="screenshots/stats.png" alt="Screen time stats by day, by hour and by app" width="200">
  <img src="screenshots/lock.png" alt="Time left in each group on the lock screen" width="200">
</p>

## How the app time limit works

Apps are put into groups. Each group has a **session limit** of 1 to 60 minutes.

1. When you open an app from a group, Tempus asks how long to open it for.
2. When that time is up, Tempus closes the app. You can open it again while some of the session limit is left.
3. When the session limit runs out, the group is closed for an hour. After that the whole limit is back.
4. Until the limit runs out, used time does not come back, however long you wait.
5. At midnight every group opens and its limit is full again, even in the middle of that hour.

A group can also have a **daily limit**: when it is reached, the group stays closed until tomorrow.

## Features

- **Time picker:** a slider that snaps to marks (1, 2, 3, 4, 5, 7, 10 … 60 minutes, or all that is left) and ticks on each mark. It starts where you left it last time.
- **YouTube Shorts as an app:** limit Shorts inside the YouTube app and the Vivaldi browser without limiting the rest of YouTube. This needs an accessibility service; there is a switch for it and a 10-minute pause for banking apps that refuse to open next to one.
- **Weekend mode:** on the days you choose the limits are off; after every 30 minutes in a group's apps, the group is closed for a 5-minute break.
- **Setup list** on first run and in settings: which system settings Tempus needs, what each one is for and whether it is on. If one is turned off later, Tempus says so in the app, in a notification and on the widgets.
- **Stats** by day, by hour and by app: time, times opened, blocks and how often you chose “Don't open”.
- **Home screen widgets:** screen time today with the time left in each group, and a small widget for a single number.

  <p>
    <img src="screenshots/widget.png" alt="Home screen widget: screen time today and the time left in each group" width="160">
    <img src="screenshots/widget_dark.png" alt="The same screen time widget in the dark theme" width="160">
  </p>

- **Lock screen:** optionally shows the time left, in one of three layouts. The line is there only while the phone is locked.
- **A clear notification shade:** the line with the time left can be hidden from the shade (Settings → Notification shade). Limit alerts and the lock screen line stay.
- **Appearance:** light, dark or system. **Language:** English, Russian or system.
- **Time left for other apps:** a panel or a launcher can read the state of your groups and show it. [Subter](https://github.com/Roman-breaks-everything/Subter) does. [Format](#group-state-for-other-apps)

## Install

Download the APK from the [latest release](https://github.com/Roman-breaks-everything/tempus-screen-time/releases/latest). Android 10 or newer.

## Setup

On first run Tempus lists the system settings it needs and opens the right screen for each. The names below are the ones HyperOS shows.

<p>
  <img src="screenshots/setup.png" alt="First setup: the list of permissions Tempus needs" width="200">
  <img src="screenshots/settings.png" alt="Tempus settings with the status of each permission" width="200">
</p>

Required:

- **Access to app usage data** (Tempus → Permit access to app usage data): to see which app is on screen and for how long.
- **Display over other apps** (Tempus → Allow display over other apps): to show the time picker and the “Limit reached” window over the app.
- **Notifications:** the time left in the notification shade, a warning a minute before the time is up, and a notice when a limit is back.

Optional:

- **Autostart:** so that Tempus comes back after a reboot. Tempus cannot read this setting, so the list asks you to check it yourself.
- **Battery saver → No restrictions:** not needed in normal use. In five and a half days on HyperOS 4 with the default “Battery saver (recommended)”, the system never froze Tempus. The item is there as a fix if Tempus ever stops working.
- **Accessibility service “Tempus: Shorts limit”:** only for the Shorts limit. It checks one thing: whether the Shorts player is on screen.

## Group state for other apps

Tempus gives the state of the groups to other apps, read only. Any app on the phone can read it: the names of the groups and the time left, nothing else. Nothing can be changed through it.

Query `content://am.hourlimit.state/groups` (the reading app needs `<queries>` for the package `am.hourlimit`). One row per group, in the order of the Groups tab:

| Column | Type | Meaning |
|---|---|---|
| `id` | string | permanent id of the group |
| `name` | string | the name you gave it |
| `state` | string | `open`, `locked` (session limit used up, closed for up to an hour), `day_done` (daily limit reached), `weekend` (weekend mode, no limits), `break` (weekend break), `off` (switched off) |
| `session_left_ms`, `session_limit_ms` | long | time left of the session limit and the limit itself; in weekend mode, the time until the break and 30 minutes |
| `day_left_ms`, `day_limit_ms` | long or NULL | the same for the daily limit; NULL when there is none |
| `opens_at` | long or NULL | when the group opens again, as `System.currentTimeMillis()`; NULL when it is open |
| `counting` | int | 1 while the time left is going down right now |
| `as_of` | long | the moment the row was computed, as `System.currentTimeMillis()` |

- The time a group can really be open for is the smaller of `session_left_ms` and `day_left_ms`. While `counting` is 1, both go down by `now - as_of`.
- Tempus calls `notifyChange` on the address when a group changes its state, starts or stops counting, or is edited. It does not do so every second.
- When Tempus cannot work (a required setting is off), the cursor is empty and its extras hold `working = false`.

## Build

```
./gradlew assembleRelease
```

Needs JDK 17 or newer and the Android SDK. Add `-Pdebuggable` for a debuggable build: it has a switch that shows the setup screen on every launch, and its files can be read over adb.

## Credits

Icon: “Hourglass” (Lorc) and “Death Skull” (sbed), [game-icons.net](https://game-icons.net), CC BY 3.0.

## License

[GPL-3.0](LICENSE). The icon art stays under CC BY 3.0, and the Inter font under the SIL Open Font License 1.1.
