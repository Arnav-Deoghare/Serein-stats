package com.serein.desktop.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary

/** What kind of window it is, such as "Progman" for the desktop. This isn't its title. */
internal fun classOf(window: HWND): String {
    val name = CharArray(256)
    return String(name, 0, User32.INSTANCE.GetClassName(window, name, name.size))
}

// Windows functions that JNA doesn't include. They're public because JNA can't use private ones.

interface Power : StdCallLibrary {
    fun PowerSettingRegisterNotification(setting: Guid.GUID, flags: Int, recipient: Subscription, handle: PointerByReference): Int
    fun CallNtPowerInformation(level: Int, input: Pointer?, inputSize: Int, output: Pointer, outputSize: Int): Int

    interface Callback : StdCallLibrary.StdCallCallback {
        fun invoke(context: Pointer?, type: Int, setting: Pointer?): Int
    }

    @Structure.FieldOrder("callback", "context")
    class Subscription : Structure() {
        @JvmField var callback: Callback? = null
        @JvmField var context: Pointer? = null
    }

    companion object { val INSTANCE: Power = Native.load("powrprof", Power::class.java) }
}

interface Sessions : StdCallLibrary {
    fun WTSQuerySessionInformationW(server: Pointer?, session: Int, what: Int, buffer: PointerByReference, size: IntByReference): Boolean
    fun WTSFreeMemory(memory: Pointer)

    companion object { val INSTANCE: Sessions = Native.load("wtsapi32", Sessions::class.java) }
}
