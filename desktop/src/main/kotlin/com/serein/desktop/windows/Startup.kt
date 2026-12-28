package com.serein.desktop.windows

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER

/** Whether Windows starts Serein when you sign in. Also listed in Task Manager, under Startup apps. */
object Startup {
    private const val RUN = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "Serein"

    /** The installed Serein.exe. Null while running from the source code. */
    private val program: String? = System.getProperty("jpackage.app-path")

    val available get() = program != null

    var enabled: Boolean
        get() = Advapi32Util.registryValueExists(HKEY_CURRENT_USER, RUN, NAME)
        set(on) = when {
            on -> Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, RUN, NAME, "\"$program\" --tray")
            enabled -> Advapi32Util.registryDeleteValue(HKEY_CURRENT_USER, RUN, NAME)
            else -> Unit
        }
}
