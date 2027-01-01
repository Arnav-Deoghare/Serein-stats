package com.serein.desktop

import com.serein.desktop.data.Sample
import com.serein.desktop.mac.MacStartup
import com.serein.desktop.mac.MacWatcher
import com.serein.desktop.mac.macIsDark
import com.serein.desktop.windows.Startup
import com.serein.desktop.windows.WindowsWatcher
import java.io.File

// Everything that differs between Windows and a Mac is chosen here. The rest of Serein is the same on both.

val onMac = System.getProperty("os.name").startsWith("Mac")

/** What this computer is called next to other devices. */
val thisComputer = if (onMac) "This Mac" else "This PC"

/** Where Serein keeps its history. */
fun sereinFolder(): File {
    val home = System.getProperty("user.home")
    return if (onMac) File(home, "Library/Application Support/Serein") else File(System.getenv("LOCALAPPDATA") ?: home, "Serein")
}

/** Looks at what is on screen. Call it again for every look. */
fun watcher(): () -> Sample = if (onMac) MacWatcher()::sample else WindowsWatcher()::sample

fun deviceIsDark() = if (onMac) macIsDark() else com.serein.desktop.windows.deviceIsDark()

/** Whether Serein starts when you sign in. Null when it isn't installed, so it can't. */
var startsAtSignIn: Boolean?
    get() = if (onMac) MacStartup.enabled else if (Startup.available) Startup.enabled else null
    set(value) { if (onMac) MacStartup.enabled = value else Startup.enabled = value == true }
