package com.serein.desktop.windows

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/** Whether Windows is set to dark apps. Compose can tell too, but only with its drawing engine loaded. */
fun deviceIsDark(): Boolean = try {
    Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER,
        "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme") == 0
} catch (e: Throwable) {
    false   // never set, or not Windows
}
