package com.serein.desktop.windows

import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser

/** Keeps the widget behind every other window, but in front of the desktop, also after Win+D. */
class WidgetLayer(window: Long) {
    private val window = HWND(Pointer(window))
    private var raised: Boolean? = null

    /** Call a few times a second. It only does something when the widget has to move. */
    fun update(onTop: Boolean) {
        val front = User32.INSTANCE.GetForegroundWindow()?.let(::classOf)
        // Win+D puts the desktop in front of everything except topmost windows.
        val raise = onTop || when (front) {
            in DESKTOP -> true
            // These are in front for a moment on the way to something else, and say nothing about the desktop.
            null, "Shell_TrayWnd", "Shell_SecondaryTrayWnd" -> raised ?: false
            else -> false
        }
        if (raise == raised) return
        raised = raise
        // Going to the bottom also ends being topmost.
        User32.INSTANCE.SetWindowPos(window, HWND(Pointer.createConstant(if (raise) TOPMOST else BOTTOM)), 0, 0, 0, 0,
            WinUser.SWP_NOACTIVATE or WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE)
    }

    private companion object {
        const val TOPMOST = -1L
        const val BOTTOM = 1L
        val DESKTOP = setOf("Progman", "WorkerW")
    }
}
