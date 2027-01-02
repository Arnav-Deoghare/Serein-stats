# Serein Stats

A native Android screen-time and usage-analytics app, built with Kotlin and Jetpack Compose. Serein reads on-device usage stats to show daily, weekly, yearly and lifetime app usage, unlocks, and a timeline of each day. It keeps its own log of every visit to an app, so your history survives after Android deletes its own.

Serein is designed as a companion to **Zen Launcher**, syncing app-limit state via broadcast intents.

All usage data stays on your device — no Serein account, no servers. Optional [sync](#sync) goes encrypted through your own Google Drive. See [PRIVACY.md](PRIVACY.md).

## Install

Serein isn't on the Play Store yet — grab the signed APK directly from [Releases](https://github.com/Arnav-Deoghare/Serein-stats/releases/latest):

1. Download the APK (`serein-<version>.apk`) from the latest release
2. Android will likely block the install at first since it's from outside the Play Store — when prompted, go to **Settings → allow installs from this source** (the exact wording depends on whether you downloaded it via Chrome, Files, etc.) and try installing again
3. Open Serein — it'll ask for the **Usage Access** permission, since that's how it reads app usage stats. Grant it under **Settings → Usage access → Serein**, then return to the app
4. That's it — Serein starts tracking from that point on

Every release is signed with the same key, so future updates install cleanly over old ones without needing to uninstall first. Serein tells you when there is an update (see [Updates](#updates)).

## Serein for Windows

Serein also records screen time on a Windows PC. It keeps its own history, separate from the phone's, and [All devices](#all-devices) adds them up.

Double-click `run-windows.bat`. It builds Serein, installs it for your account (no admin rights needed) and opens it. Run it again to update. It needs JDK 17: `winget install EclipseAdoptium.Temurin.17.JDK`.

- Serein stays by the clock and records while it's running. Closing the window doesn't stop it; **Quit** in the icon's menu does. **Settings → Start with Windows** starts it when you sign in.
- An app counts while its window is in front, the PC is unlocked and the display is on. Counting stops five minutes after the last key press or mouse move, unless a video, call or game is keeping the display on. **Settings → Pause counting** changes each of these: how long without a touch (1 minute to an hour, or never), and whether videos, a locked PC and a dark display count. Time asleep never counts.
- **Settings → Widget** puts a small card on the desktop with today's total and top three apps. It sits behind your windows, or above them if you choose. Drag it anywhere, and click it to open Serein. Anyone who can see your desktop can read it. Serein uses the least memory until you first open its window; closing the window doesn't give all of it back until Serein restarts.
- Categories, limits and screen checks are only on the phone for now. The PC's database has a place for them but doesn't fill it.
- It counts only from the moment it's installed, and time on a website is part of the browser's.
- **Websites**: click Chrome, Edge or Brave in a day's apps to see its sites. This needs the Driftlog extension, from a `Driftlog` folder next to this one: on the browser's extensions page, turn on **Developer mode** and load that folder with **Load unpacked**, or press its reload button if it's already loaded from there. **Settings → Websites** shows which browsers are connected. Driftlog only says which site is in front; Serein does the timing. If you move the Driftlog folder, run `run-windows.bat` again.
- The history is in `%LOCALAPPDATA%\Serein`. `serein.db` has the same tables as the Android app's database, `sites.db` has the same tables for time per website, and `windows.db` has what only a PC needs: where programs are, and Serein's settings here.
- Updating from the first version moves the history over and leaves a copy of the old one in that folder, named `serein-before-upgrade-` and the date.
- **Settings → Save a backup** writes the history to a file with the same contents as the phone's, plus the websites, but the two can't be restored into each other. Add it under **Home → All devices** instead.

The code is in `desktop/`, a separate Gradle build. It shares the look and the All devices page with the Android app, in `shared/`: `data/` has the recorder, database and backup, `windows/` and `mac/` ask the computer what's on screen, `Computer.kt` picks between them, and `ui/` has the screens. `browser/` has the small program that a browser starts to pass the open site on. `gradlew -p desktop test` runs its tests.

## Serein for Mac

Serein records screen time on a Mac too, and brings in your iPad's. It's the same program as on Windows, with the same history format, and it also keeps its own history.

On the Mac, run `bash run-mac.command` in this folder. It builds Serein, puts it in Applications and opens it. Run it again to update. It needs JDK 17, from [adoptium.net](https://adoptium.net). An app for a Mac can only be built on a Mac. `bash gradlew -p desktop packageDmg` makes a `.dmg`, which other Macs block when they download it, because it isn't signed with a paid Apple developer account.

- Serein is in the menu bar and has no Dock icon. Opening it again in Finder brings its window up.
- The same pause rules apply as on Windows. It needs no permission to record the Mac.
- Time per website isn't there yet, because Driftlog's helper only runs on Windows. The widget is an ordinary window that others cover, unless you keep it on top.
- The history is in `~/Library/Application Support/Serein`, with `mac.db` in place of `windows.db`.

**iPad**: an iPad app can't see which apps you use, but the iPad can send its Screen Time to the Mac through iCloud, and Serein reads it there and shows it as a device of its own under **Home → All devices**.

1. On both the iPad and the Mac, signed in to the same Apple Account, turn on **Screen Time → Share Across Devices** in Settings. The first time can take a day.
2. In Serein on the Mac, open **Settings → iPad** and choose the `Biome` folder, which opens by itself. macOS can ask again after you update Serein.

Serein looks for new iPad time every 15 minutes, but Apple often sends it hours late. macOS keeps about four weeks, so Serein has to run at least that often. Apple counts an app as used while it's in front, even if nobody touches the iPad. Visits longer than four hours are left out, because when an iPad stops sending, its last app seems to stay open for days. Apple doesn't document these files (`mac/Segb.kt` reads them), so a macOS update can break this. Serein then says so in Settings and doesn't guess. If you remove the iPad there, it stays away until you turn it on again in **Settings → iPad**.

## All devices

**Home → All devices**, on the phone, the PC and the Mac, shows your screen time on every device for a day, a week or all time.

- **Include all devices** switches the big total between every device added up and only the one you're on.
- **Overlap counted once** is the same total without counting a moment twice. If you use the PC for an hour with the phone on for 20 minutes of it, that's 1 h 20 m added up and 1 h here, with 20 m noted as the overlap left out.
- **Add a device** takes a backup file from Serein on the other device. Pick a newer file later to update it. Each install has its own random id in its backups, so nothing counts twice. If a backup looks like a device you already have but its id doesn't match, Serein asks whether it's the same one. Each device says how far its history goes.
- On a Mac, [the iPad](#serein-for-mac) is added by itself. Sync brings it to the PC and phone.
- Without [sync](#sync), Serein sends nothing between devices. You move the file yourself, such as with Quick Share or a cable.

Other devices' history is in `devices.db`, apart from this device's own, and isn't part of its backups. The code is in `shared/kotlin/com/serein/devices/` and both apps compile it.

## Sync

**Settings → Sync** keeps All devices up to date by itself, through a hidden folder in your own Google Drive. It's off until you turn it on. Files are encrypted before they leave the device, so Google can't read them. Websites aren't synced.

1. On the first device, press **Turn on sync** and sign in to Google.
2. There, press **Add a device** to get a code. It works for 10 minutes, while Serein stays open.
3. On the next device, turn on sync with the same Google account and type the code.

Computers sync every 15 minutes, the phone about once an hour, and both when you open All devices. Removing a device in All devices removes it everywhere.

**Setting it up in a build of your own**: Serein needs a Google Cloud project, which is free. People who install a build from you don't need one.

1. Create a project, enable the **Google Drive API**, and set up **Google Auth Platform** as External with the scope `https://www.googleapis.com/auth/drive.appdata`.
2. On its Branding page, fill in the home page, privacy policy and authorized domain, or **Publish app** stays grey. Then publish it. In Testing, Google signs everyone out after 7 days.
3. Create a **Desktop app** client, download its JSON and save it as `desktop/src/main/resources/google-client.json` before you build. Git ignores that file. Each computer that builds Serein needs it.
4. Create an **Android** client with the package name `com.serein.stats` and the SHA-1 of the key that signs your build (`gradlew :app:signingReport`). A debug build and a release build each need their own.

The code is in `shared/kotlin/com/serein/sync/`, which both apps compile: `Crypto.kt` has the pairing code and encryption, `Folder.kt` talks to Drive, and `Syncer.kt` decides what to send and fetch.

## Features

- An **overview** when you open it: today's total as a sun over yesterday's reflection, both sized by the time used, then your top three apps and your most used categories
- A **Week** view, one tap away: seven suns over the week before, then the day you pick, with the apps that took the time
- **Unlocks**: how often you unlocked the phone, how often you only checked the screen, and which app you went to first
- **Late nights**: use between midnight and 5 AM, week by week
- A **Year** view, one year at a time, with a sun for each month, the share of the year you spent on your phone, daily averages and your most used apps. It goes back as far as the days Serein has saved
- A **Timeline** of each day: usage by hour, first and last use, and every visit in order
- Per-app detail screens: times opened, average and longest visit, hourly breakdown
- Day, week, month and year charts for each app
- Every visit saved to the millisecond and never deleted (see [How usage is recorded](#how-usage-is-recorded))
- **Timers**: set a daily limit for an app, a category or your total screen time, see the time left and how many days in a row you kept it, and get a warning five minutes before and when it's reached. Serein only warns and never blocks
- **Categories**: each app gets one by itself, and you can choose another on the app's page
- This week against the same time last week, for each app
- **Go to a date**: open any day in your history from a calendar
- A home screen **widget** with today's total and your most used apps
- **Backup**: save the whole history to a file and restore it on any phone, or have Serein save one every week in a folder you pick
- **Recording**: see when Serein last recorded, stop the phone from interrupting it, and see which days are missing
- **Apps that count**: choose which apps are part of your screen time
- Serein's own light and dark themes, which follow the phone, plus Dark Tan, Ink on Paper, Slate Blue and Forest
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
├── ui/         MainActivity + all Compose screens
├── data/       UsageHelper (recording and reading usage), VisitBuilder (Android's log
│               to visits), the Room database, Categories, Backup
├── receiver/   ZenBroadcastReceiver — syncs limit state from Zen Launcher
├── widget/     The home screen widget
├── update/     Update check against GitHub Releases
└── worker/     records usage when Serein isn't open, weekly backups, timer warnings
```

The colors, fonts, shapes and the All devices page are in `shared/`, which the Windows app uses too.

## How usage is recorded

Android logs each time a screen of an app opens or closes and the display turns on or off, but keeps that log for only about ten days. Serein copies it into its own database when you open it and every few hours in the background.

- An app counts while one of its screens is in front and the display is on. When the display turns off, everything stops counting, even if an app never reported closing.
- Days run from midnight to midnight. Serein doesn't use Android's ready-made daily totals, because those run for 24 hours from an arbitrary time.
- Everything is recorded, and which apps count is decided when showing it. Home screens and parts of Android without an icon are left out by default. **Settings → Apps that count** changes that, for past days too.
- Days saved by versions before the visit log only have a total for each app, so they have no timeline.

- If the phone stops Serein in the background for longer than Android keeps its log, what was in between is lost. Serein notes the gap, marks those days in the week view, and leaves them out of averages. **Settings → Recording** helps prevent it.
- **Compared with usual** sets today against the seven days before it up to the same time of day. An earlier day is set against the seven full days before it.

- A **screen check** is when the display turned on and off again without an unlock. A notification that lights the display counts too, because Android's log doesn't say what turned it on.
- A **timer streak** counts the days in a row that stayed within the limit that applied on that day. Limits from before this was added count from the day of the update.

Two tables do most of the work: `visits` has one row per visit, and `day_totals` adds them up per app and day so that years stay fast to show. `checks` has the screen checks, and `limits` has every limit with the day it started. In a test with five years of heavy use (about 550,000 visits), the database was 40 MB and a backup file 8 MB.

A backup is a zip of CSV files. Restoring adds to the history on the phone and never replaces it.

`./gradlew testDebugUnitTest` checks backups, restores and the upgrade from every older version of the database, without a phone or emulator. When you change a table in `AppDatabase.kt`, raise the version, add a migration, and add the old version to `MigrationTest`.

## Timers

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