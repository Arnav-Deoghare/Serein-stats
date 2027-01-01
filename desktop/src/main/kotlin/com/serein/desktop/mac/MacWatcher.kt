package com.serein.desktop.mac

import com.serein.desktop.data.App
import com.serein.desktop.data.DESKTOP
import com.serein.desktop.data.Sample
import com.serein.desktop.mac.ObjC.call
import com.serein.desktop.mac.ObjC.callInt
import com.sun.jna.platform.mac.CoreFoundation.CFDictionaryRef
import com.sun.jna.platform.mac.CoreFoundation.CFIndex
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import com.sun.jna.ptr.PointerByReference

/**
 * Asks macOS what is on screen. It needs no permission, and reads only which app is in front: never
 * window titles, which would show documents, chats and web pages.
 */
class MacWatcher {
    private val graphics = CoreGraphics.INSTANCE
    private val apps = mutableMapOf<String, App>()

    // Kept for as long as Serein runs, because they're used every second.
    private val lockedKey = CFStringRef.createCFString("CGSSessionScreenIsLocked")
    private val onConsoleKey = CFStringRef.createCFString("kCGSSessionOnConsoleKey")
    private val windowOwnerKey = CFStringRef.createCFString("kCGWindowOwnerPID")
    private val windowLayerKey = CFStringRef.createCFString("kCGWindowLayer")
    private val displayAssertions = listOf("PreventUserIdleDisplaySleep", "NoDisplaySleepAssertion").map(CFStringRef::createCFString)

    fun sample() = Sample(
        app = appInFront(),
        locked = isLocked(),
        displayOn = graphics.CGDisplayIsAsleep(graphics.CGMainDisplayID()) == 0,
        idleMillis = (graphics.CGEventSourceSecondsSinceLastEventType(THIS_SESSION, ANY_INPUT) * 1000).toLong(),
        watching = displayIsKeptOn(),
    )

    private fun appInFront(): App? = ObjC.pool {
        val front = ObjC.type("NSWorkspace").call("sharedWorkspace")?.call("frontmostApplication") ?: return@pool null
        val process = front.callInt("processIdentifier")
        // A program without a bundle, such as one started from Terminal, only has a file.
        val id = ObjC.text(front.call("bundleIdentifier"))
            ?: ObjC.text(front.call("executableURL")?.call("lastPathComponent")) ?: return@pool null
        // Finder is in front both for its own windows and for the empty desktop.
        if (id == FINDER && !hasWindow(process)) return@pool App(DESKTOP, "Desktop", null)
        apps.getOrPut(id) { App(id, ObjC.text(front.call("localizedName")) ?: id, ObjC.text(front.call("bundleURL")?.call("path"))) }
    }

    private fun hasWindow(process: Int): Boolean {
        val windows = graphics.CGWindowListCopyWindowInfo(ON_SCREEN_WITHOUT_DESKTOP, 0) ?: return true
        try {
            return (0 until windows.count).any {
                val window = CFDictionaryRef(com.sun.jna.platform.mac.CoreFoundation.INSTANCE.CFArrayGetValueAtIndex(windows, CFIndex(it.toLong())))
                window.number(windowOwnerKey) == process && window.number(windowLayerKey) == 0
            }
        } finally {
            windows.release()
        }
    }

    /** Locked, or switched to another person's account. */
    private fun isLocked(): Boolean {
        val session = graphics.CGSessionCopyCurrentDictionary() ?: return true   // nobody is signed in at the screen
        try {
            // Apple doesn't document the first one. It's only there while the screen is locked.
            return session.number(lockedKey) == 1 || session.number(onConsoleKey) == 0
        } finally {
            session.release()
        }
    }

    private fun displayIsKeptOn(): Boolean {
        val result = PointerByReference()
        if (PowerManagement.INSTANCE.IOPMCopyAssertionsStatus(result) != 0) return false
        val status = CFDictionaryRef(result.value ?: return false)
        try {
            return displayAssertions.any { (status.number(it) ?: 0) > 0 }
        } finally {
            status.release()
        }
    }

    private companion object {
        const val FINDER = "com.apple.finder"
        const val THIS_SESSION = 0             // kCGEventSourceStateCombinedSessionState
        const val ANY_INPUT = -1               // kCGAnyInputEventType
        const val ON_SCREEN_WITHOUT_DESKTOP = 1 or 16
    }
}
