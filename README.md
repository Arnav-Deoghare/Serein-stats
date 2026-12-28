# Serein Stats

A native Android screen-time and usage-analytics app, built with Kotlin and Jetpack Compose. Serein reads on-device usage stats to show daily, weekly, yearly and lifetime app usage, unlocks, and a timeline of each day. It keeps its own log of every visit to an app, so your history survives after Android deletes its own.

Serein is designed as a companion to **Zen Launcher**, syncing app-limit state via broadcast intents.

All usage data stays on your device — no accounts, no servers. See [PRIVACY.md](PRIVACY.md).

## Install

Serein isn't on the Play Store yet — grab the signed APK directly from [Releases](https://github.com/Arnav-Deoghare/Serein-stats/releases/latest):

1. Download the APK (`serein-<version>.apk`) from the latest release
2. Android will likely block the install at first since it's from outside the Play Store — when prompted, go to **Settings → allow installs from this source** (the exact wording depends on whether you downloaded it via Chrome, Files, etc.) and try installing again
3. Open Serein — it'll ask for the **Usage Access** permission, since that's how it reads app usage stats. Grant it under **Settings → Usage access → Serein**, then return to the app
4. That's it — Serein starts tracking from that point on

Every release is signed with the same key, so future updates install cleanly over old ones without needing to uninstall first. Serein tells you when there is an update (see [Updates](#updates)).

## Serein for Windows

Serein also records screen time on a Windows PC. For now it keeps its own history, separate from the phone's.

Double-click `run-windows.bat`. It builds Serein, installs it for your account (no admin rights needed) and opens it. Run it again to update. It needs JDK 17: `winget install EclipseAdoptium.Temurin.17.JDK`.

- Serein stays by the clock and records while it's running. Closing the window doesn't stop it; **Quit** in the icon's menu does. **Settings → Start with Windows** starts it when you sign in.
- An app counts while its window is in front, the PC is unlocked and the display is on. Counting stops five minutes after the last key press or mouse move, unless a video, call or game is keeping the display on.
- **Settings → Widget** puts a small card on the desktop with today's total and top three apps. It sits behind your windows, or above them if you choose. Drag it anywhere, and click it to open Serein. Anyone who can see your desktop can read it.
- It counts only from the moment it's installed, and time on a website is part of the browser's.
- **Websites**: click Chrome, Edge or Brave in a day's apps to see its sites. This needs the Driftlog extension, from a `Driftlog` folder next to this one: on the browser's extensions page, turn on **Developer mode** and load that folder with **Load unpacked**, or press its reload button if it's already loaded from there. **Settings → Websites** shows which browsers are connected. Driftlog only says which site is in front; Serein does the timing. If you move the Driftlog folder, run `run-windows.bat` again.
- The history is in `%LOCALAPPDATA%\Serein`. `serein.db` has the same tables as the Android app's database, `sites.db` has the same tables for time per website, and `windows.db` has what only a PC needs: where programs are, and Serein's settings here.
- Updating from the first version moves the history over and leaves a copy of the old one in that folder, named `serein-before-upgrade-` and the date.
- **Settings → Save a backup** writes the history to a file with the same contents as the phone's, plus the websites, but the two can't be restored into each other.

The code is in `desktop/`, a separate Gradle build that shares nothing with the Android app's build: `data/` has the recorder, database and backup, `windows/` asks Windows what's on screen, and `ui/` has the screens. `browser/` has the small program that a browser starts to pass the open site on. `gradlew -p desktop test` runs its tests.

## Features

- An **overview** when you open it, laid out like Samsung's Digital Wellbeing: today's total, your top three apps and your most used categories
- A **Week** view, one tap away: pick a day, swipe back through weeks, and see which apps took the time and how often you unlocked the phone
- A **Year** view, one year at a time, with a bar for each month, the share of the year you spent on your phone, daily averages and your most used apps. It goes back as far as the days Serein has saved
- A **Timeline** of each day: usage by hour, first and last use, and every visit in order
- Per-app detail screens: times opened, average and longest visit, hourly breakdown
- Day, week, month and year charts for each app
- Every visit saved to the millisecond and never deleted (see [How usage is recorded](#how-usage-is-recorded))
- **App timers**: set a daily limit for an app, see the time left, and get a warning five minutes before and when it's reached. Serein only warns and never blocks
- This week against the same time last week, for each app
- **Go to a date**: open any day in your history from a calendar
- A home screen **widget** with today's total and your most used apps
- **Backup**: save the whole history to a file and restore it on any phone, or have Serein save one every week in a folder you pick
- **Recording**: see when Serein last recorded, stop the phone from interrupting it, and see which days are missing
- **Apps that count**: choose which apps are part of your screen time
- Light and dark themes that follow the phone, plus Dark Tan, Ink on Paper, Slate Blue and Forest
- Broadcast receiver for `com.zen.launcher.LIMIT_UPDATE`, to sync app-limit state with Zen Launcher

## Tech stack

- Kotlin, Jetpack Compose, Material 3
- Room (persistence)
- `UsageStatsManager` / `UsageEvents` for on-device usage data
- Gradle (Kotlin DSL), KSP for Room's annotation processing

## Requirements

- Android 8.0 (API 26) or newer
- The **Usage Access** permission (`PACKAGE_USAGE_STATS`), granted manually from Settings — Serein prompts for this on first launch
- JDK 17 and the Android SDK to build

## Run it on your phone (Windows)

1. Run `setup.bat` once. It checks Java and the Android SDK.
2. On the phone, turn on **Developer options → Wireless debugging**, on the same Wi-Fi as the laptop.
3. Double-click `run.bat`. It finds the phone, builds the latest code, installs it and opens Serein. The first time, it offers to pair the phone: you only type the 6-digit code.

When it's done, `run.bat` stays open with a short menu: install again, connect, pair, or live logs. It uses real phones only, no emulator.

Builds from `run.bat` are signed with the laptop's debug key and GitHub releases with the release key, so Android won't install one over the other.

## Building

```bash
git clone https://github.com/Arnav-Deoghare/Serein-stats.git
cd Serein-stats
./gradlew installDebug
```

On first launch, Serein will ask you to grant Usage Access under **Settings → Usage access**. Enable it there, then return to the app.

## Project structure

```
app/src/main/kotlin/com/serein/stats/
├── ui/         MainActivity + all Compose screens, theming
├── data/       UsageHelper (recording and reading usage), VisitBuilder (Android's log
│               to visits), the Room database, Backup
├── receiver/   ZenBroadcastReceiver — syncs limit state from Zen Launcher
├── widget/     The home screen widget
├── update/     Update check against GitHub Releases
└── worker/     records usage when Serein isn't open, weekly backups, app timer warnings
```

## How usage is recorded

Android logs each time a screen of an app opens or closes and the display turns on or off, but keeps that log for only about ten days. Serein copies it into its own database when you open it and every few hours in the background.

- An app counts while one of its screens is in front and the display is on. When the display turns off, everything stops counting, even if an app never reported closing.
- Days run from midnight to midnight. Serein doesn't use Android's ready-made daily totals, because those run for 24 hours from an arbitrary time.
- Everything is recorded, and which apps count is decided when showing it. Home screens and parts of Android without an icon are left out by default. **Settings → Apps that count** changes that, for past days too.
- Days saved by versions before the visit log only have a total for each app, so they have no timeline.

- If the phone stops Serein in the background for longer than Android keeps its log, what was in between is lost. Serein notes the gap, marks those days in the week view, and leaves them out of averages. **Settings → Recording** helps prevent it.
- **Compared with usual** sets today against the seven days before it up to the same time of day. An earlier day is set against the seven full days before it.

Two tables do the work: `visits` has one row per visit, and `day_totals` adds them up per app and day so that years stay fast to show. In a test with five years of heavy use (about 550,000 visits), the database was 40 MB and a backup file 8 MB.

A backup is a zip of CSV files. Restoring adds to the history on the phone and never replaces it.

`./gradlew testDebugUnitTest` checks backups, restores and the upgrade from every older version of the database, without a phone or emulator. When you change a table in `AppDatabase.kt`, raise the version, add a migration, and add the old version to `MigrationTest`.

## App timers

Android doesn't tell apps like Serein when another app opens, so Serein checks its usage log at the earliest moment a limit could be reached (`worker/Timers.kt`). For an app that's on screen, the warning is on time. For one that you open with only a few minutes left, it can be up to ten minutes late.

The checks use exact alarms (`USE_EXACT_ALARM`). Google Play only allows that permission for alarm and calendar apps, so it has to go before Serein could be published there. The same goes for `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, which Google Play restricts and Serein uses under **Settings → Recording**.

The widget is updated each time Serein records, and about every 15 minutes while the phone is in use. It never wakes the phone.

## Versions and releases

`.github/workflows/release.yml` builds, signs and publishes Serein:

| Push to | Result | Tag and APK name |
| --- | --- | --- |
| `develop` | Test build (GitHub pre-release) | `v1.0.0-dev.202612121130`, `serein-1.0.0-dev.202612121130.apk` |
| `main` | Stable release | `v1.0.0-202612121200`, `serein-1.0.0-202612121200.apk` |

Pull requests are only built and tested. The base version is `versionName` in `app/build.gradle.kts` and changes only when you edit it. The timestamp (India time) is added by GitHub Actions, so don't push version tags by hand.

## Updates

| Build | What Serein does |
| --- | --- |
| Stable, from `main` | Checks when you open it, at most once an hour. A newer stable release has to be installed before you can go on. If it can't be downloaded, you can continue without it that time. |
| Test, from `develop` | Never checks on its own. **Settings → Software update** finds newer test builds and stable releases. |
| From `run.bat` | Never checks. Run `run.bat` again. |

## License

Not yet specified.