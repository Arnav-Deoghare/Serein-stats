package com.serein.desktop.windows

import com.serein.desktop.data.App
import com.serein.desktop.data.DESKTOP
import com.serein.desktop.data.Sample
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.Version
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File

/**
 * Asks Windows what is on screen. It needs no permission or admin rights, and reads only which
 * program is in front: never window titles, which would show documents, chats and web pages.
 */
class WindowsWatcher {
    private val user32 = User32.INSTANCE
    private val apps = mutableMapOf<String, App>()

    @Volatile private var displayOn = true

    // Kept in a field: Windows calls it for as long as Serein runs, so it must not be cleaned up.
    private val displayChanged = object : Power.Callback {
        override fun invoke(context: Pointer?, type: Int, setting: Pointer?): Int {
            // A POWERBROADCAST_SETTING: a GUID, the length, then 0 for off, 1 for on and 2 for dimmed.
            if (type == PBT_POWERSETTINGCHANGE && setting != null) displayOn = setting.getInt(20) != 0
            return 0
        }
    }
    private val subscription = Power.Subscription().apply { callback = displayChanged; write() }

    init {
        val handle = PointerByReference()
        Power.INSTANCE.PowerSettingRegisterNotification(CONSOLE_DISPLAY_STATE, DEVICE_NOTIFY_CALLBACK, subscription, handle)
    }

    fun sample() = Sample(
        app = appInFront(),
        locked = isLocked(),
        displayOn = displayOn,
        idleMillis = idleMillis(),
        watching = displayIsKeptOn(),
    )

    // ── The program in front ──────────────────────────────────

    private fun appInFront(): App? {
        val window = user32.GetForegroundWindow() ?: return null
        when (classOf(window)) {
            in DESKTOP_WINDOWS -> return App(DESKTOP, "Desktop", null)
            in SWITCHING_WINDOWS -> return null
        }
        val process = processOf(window)
        val path = pathOf(process) ?: return null
        // Apps from the Microsoft Store are shown inside a window of Windows' own.
        if (path.endsWith("\\ApplicationFrameHost.exe", ignoreCase = true)) {
            var inside: String? = null
            user32.EnumChildWindows(window, { child, _ ->
                val owner = processOf(child)
                if (owner != process) inside = pathOf(owner)
                inside == null
            }, null)
            return inside?.let(::appAt)
        }
        return appAt(path)
    }

    private fun processOf(window: HWND) = IntByReference().also { user32.GetWindowThreadProcessId(window, it) }.value

    private fun pathOf(process: Int): String? {
        if (process == 0) return null
        val handle = Kernel32.INSTANCE.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, process) ?: return null
        try {
            val name = CharArray(1024)
            val length = IntByReference(name.size)
            return if (Kernel32.INSTANCE.QueryFullProcessImageName(handle, 0, name, length)) String(name, 0, length.value) else null
        } finally {
            Kernel32.INSTANCE.CloseHandle(handle)
        }
    }

    private fun appAt(path: String): App = apps.getOrPut(path) {
        val file = File(path)
        val label = NAMES[file.name.lowercase()] ?: descriptionOf(path) ?: file.nameWithoutExtension.replaceFirstChar { it.uppercase() }
        App(file.name.lowercase(), label, path)
    }

    /** The name a program gives itself, which Task Manager shows too. */
    private fun descriptionOf(path: String): String? = runCatching {
        val version = Version.INSTANCE
        val size = version.GetFileVersionInfoSize(path, null)
        if (size == 0) return null
        val info = Memory(size.toLong())
        if (!version.GetFileVersionInfo(path, 0, size, info)) return null
        val value = PointerByReference()
        val length = IntByReference()
        if (!version.VerQueryValue(info, "\\VarFileInfo\\Translation", value, length) || length.value < 4) return null
        val language = "%04x%04x".format(value.value.getShort(0).toInt() and 0xFFFF, value.value.getShort(2).toInt() and 0xFFFF)
        if (!version.VerQueryValue(info, "\\StringFileInfo\\$language\\FileDescription", value, length) || length.value == 0) return null
        value.value.getWideString(0).trim().ifEmpty { null }
    }.getOrNull()

    // ── Whether someone is there ──────────────────────────────

    private fun idleMillis(): Long {
        val info = WinUser.LASTINPUTINFO()
        if (!user32.GetLastInputInfo(info)) return 0
        // Both count milliseconds in 32 bits and start over every 49 days.
        return (Kernel32.INSTANCE.GetTickCount() - info.dwTime).toLong() and 0xFFFFFFFFL
    }

    /** Locked, or switched to another person's account. */
    private fun isLocked(): Boolean {
        val buffer = PointerByReference()
        if (!Sessions.INSTANCE.WTSQuerySessionInformationW(null, CURRENT_SESSION, SESSION_INFO_EX, buffer, IntByReference())) return false
        try {
            // A WTSINFOEXW: the level, then from byte 8 the session, its state and its flags.
            val info = buffer.value
            return info.getInt(0) == 1 && (info.getInt(12) != SESSION_ACTIVE || info.getInt(16) == SESSION_LOCKED)
        } finally {
            Sessions.INSTANCE.WTSFreeMemory(buffer.value)
        }
    }

    private fun displayIsKeptOn(): Boolean {
        val state = Memory(4)
        return Power.INSTANCE.CallNtPowerInformation(SYSTEM_EXECUTION_STATE, null, 0, state, 4) == 0 &&
            state.getInt(0) and ES_DISPLAY_REQUIRED != 0
    }

    private companion object {
        val CONSOLE_DISPLAY_STATE = Guid.GUID("{6FE69556-704A-47A0-8F24-C28D936FDA47}")
        const val DEVICE_NOTIFY_CALLBACK = 2
        const val PBT_POWERSETTINGCHANGE = 0x8013

        const val CURRENT_SESSION = -1
        const val SESSION_INFO_EX = 25
        const val SESSION_ACTIVE = 0
        const val SESSION_LOCKED = 0

        const val SYSTEM_EXECUTION_STATE = 16
        const val ES_DISPLAY_REQUIRED = 2

        val DESKTOP_WINDOWS = setOf("Progman", "WorkerW", "Shell_TrayWnd", "Shell_SecondaryTrayWnd")
        /** Alt+Tab and Task View, which are only in front for a moment. */
        val SWITCHING_WINDOWS = setOf("ForegroundStaging", "XamlExplorerHostIslandWindow", "MultitaskingViewFrame", "TaskSwitcherWnd")
        /** Programs whose own description isn't what people call them. */
        val NAMES = mapOf("explorer.exe" to "File Explorer", "windowsterminal.exe" to "Terminal", "msedge.exe" to "Edge",
            "chrome.exe" to "Chrome", "code.exe" to "VS Code")
    }
}
