# Privacy

Serein has no accounts, no sign-in, and no server. There is nothing to sign
up for. Here's exactly what that means in practice.

## What Serein reads

Serein uses Android's **Usage Access** permission to read how long apps run
in the foreground, when they're opened, how often the screen is
unlocked, and when it was turned on without unlocking. This is the same data Android's own Digital Wellbeing / Screen
Time features use. Serein cannot see what you do *inside* other apps —
messages, browsing content, etc. — only how much time is spent in each app.

### On Windows

Serein for Windows reads which program's window is in front, how long ago the
keyboard or mouse was last touched, and whether the PC is locked, its display is
off, or a program is keeping the display on. It saves the program's name, its
location on the PC, and when it was used, plus when the PC was unlocked. It
doesn't read window titles or what you type.

If you connect the Driftlog browser extension, Serein also saves which websites
you used in Chrome, Edge or Brave and when. It gets only the site's name, such as
`example.com`, never the full address or the page's title. Private windows are
always left out. Driftlog passes the name to Serein inside your PC, and nothing is
sent online for this. (Driftlog itself loads its fonts from Google when
you open it, which doesn't tell Google the sites.) Without the extension, a website only counts as time in the browser.

This history is stored in `%LOCALAPPDATA%\Serein` on the PC. It isn't encrypted,
so anyone who can open your files there can read it. Serein for Windows never
goes online, and shares nothing with the phone unless you move a backup file between
them yourself.

### On a Mac

Serein for Mac reads which app is in front, how long ago the keyboard or mouse was
last touched, and whether the Mac is locked, its display is off, or an app is keeping
the display on. It saves the app's name and id, its location, and when it was used,
plus when the Mac was unlocked. It doesn't read window titles or what you type.

If you let it read the `Biome` folder, Serein also saves which apps were used on your
iPad and when. macOS keeps that there for Screen Time, and Apple's iCloud brings it
from the iPad. The folder holds more than that, also from other devices on your Apple
Account. To find the iPad, Serein reads Apple's list of those devices and the app
records they sent, and saves only the iPad's. It never changes anything there.

This history is stored in `~/Library/Application Support/Serein` on the Mac. It isn't
encrypted. Serein for Mac never goes online. Removing the iPad under **Home → All
devices** deletes its history there and stops Serein from reading the folder.

## Where that data goes

Nowhere but your device. Serein stores everything in a local database on
your phone or computer. There is no backend server, no analytics SDK, and no network
request that sends your usage data anywhere. If you're offline, everything
except checking for updates works exactly the same.

## Checking for updates

Serein goes online for one thing: asking GitHub for the list of Serein
releases, and downloading the new version when you tap to install it.

- **Stable releases** (from `main`) check when you open Serein, at most once
  an hour. If there is a newer stable release, Serein asks you to install it
  before you go on.
- **Test builds** (from `develop`) only check when you open **Settings →
  Software update**.
- Copies installed from a laptop with `run.bat` never check.

No usage data is sent. GitHub sees your IP address, as it would if you opened
the releases page in a browser.

## Backup files

**Settings → Save a backup** writes your whole history to a file, in the place
you pick. The files aren't encrypted: anyone who can open one can see which apps
you used and when. They also hold your limits and the categories you chose.

**Settings → Weekly backup** does the same once a week, on its own, in a folder
you pick. It is off until you pick one. Serein keeps the four newest of these
files and deletes older ones it made, unless a new backup holds less history than
an old one. Turning it off leaves the files where they are. Serein doesn't send
them anywhere, but if another app syncs that folder, such as to a cloud service,
the backups go there too.

A backup also says which device it's from: its name, as set on that device, and whether
it's a phone, a tablet or a computer.

## All devices

**Home → All devices** can add up screen time from several devices. For that, you
pick a backup file from another device, and Serein keeps a copy of its history on
this one: which apps were used there and when. Serein doesn't send or fetch
anything itself. The copy isn't encrypted, isn't part of this device's backup files
or Android's own backup, and is deleted when you remove the device there.

## Home screen widget

If you add Serein's widget, today's screen time and most used apps are visible
to anyone who can see your home screen.

The same goes for the desktop widget in Serein for Windows and Mac: anyone who can see
your desktop, in person or while you share your screen, can see today's total and
top three apps. It is off until you turn it on in **Settings → Widget**.

## Running in the background

**Settings → Recording** can ask Android not to stop Serein in the background, so
no days are lost. This only affects when Serein may run, not what it reads.
Serein also stores when it last recorded and which stretches of time it missed.

## Android's own backup

Serein's local database is included in Android's own Auto Backup, which (if
you have it enabled on your device) saves it to your personal Google
account's private app-data storage — the same mechanism most Android apps
use for backup. Google, not Serein, controls and encrypts that storage;
Serein never sees or transmits it directly. Android
stops backing up an app's data above 25 MB, which takes a few years of history,
so keep a backup file as well. You can disable this for Serein
specifically in Android's Settings → Apps → Serein → Backup, or disable
device backups entirely in your system settings.

## Third parties

None. Serein doesn't use crash reporting, analytics, or advertising
services of any kind, and doesn't share your usage data with any third
party. GitHub is contacted only to check for and download updates, as above.

## Zen Launcher integration

If you also use Zen Launcher, Serein can receive a broadcast from it when
an app limit is hit, entirely on-device via Android's local broadcast
system — this never leaves your phone either.

## Changes

If this ever changes — for example, if a future version adds optional
cloud sync — this file will be updated first, and any such feature will be
opt-in, not on by default.