package com.serein.desktop.mac

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation
import com.sun.jna.platform.mac.CoreFoundation.CFArrayRef
import com.sun.jna.platform.mac.CoreFoundation.CFBooleanRef
import com.sun.jna.platform.mac.CoreFoundation.CFDictionaryRef
import com.sun.jna.platform.mac.CoreFoundation.CFNumberRef
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import com.sun.jna.ptr.PointerByReference

// macOS functions that JNA doesn't include. They're public because JNA can't use private ones.

interface CoreGraphics : Library {
    fun CGSessionCopyCurrentDictionary(): CFDictionaryRef?
    fun CGEventSourceSecondsSinceLastEventType(state: Int, type: Int): Double
    fun CGMainDisplayID(): Int
    fun CGDisplayIsAsleep(display: Int): Int
    fun CGWindowListCopyWindowInfo(options: Int, relativeTo: Int): CFArrayRef?

    companion object { val INSTANCE: CoreGraphics = Native.load("CoreGraphics", CoreGraphics::class.java) }
}

interface PowerManagement : Library {
    fun IOPMCopyAssertionsStatus(status: PointerByReference): Int

    companion object { val INSTANCE: PowerManagement = Native.load("IOKit", PowerManagement::class.java) }
}

/** A number or a yes or no in a dictionary, as a number. Null when it isn't there. */
internal fun CFDictionaryRef.number(key: CFStringRef): Int? {
    val value = CoreFoundation.INSTANCE.CFDictionaryGetValue(this, key) ?: return null
    return when (CoreFoundation.INSTANCE.CFGetTypeID(value)) {
        CoreFoundation.BOOLEAN_TYPE_ID -> if (CFBooleanRef(value).booleanValue()) 1 else 0
        CoreFoundation.NUMBER_TYPE_ID -> CFNumberRef(value).intValue()
        else -> null
    }
}

/** Calls to the Mac's own classes, such as `NSWorkspace`. Everything made inside [pool] is cleaned up after it. */
internal object ObjC {
    // Foundation brings these along, and AppKit has the classes for apps.
    private val foundation = NativeLibrary.getInstance("Foundation")
    private val appKit = NativeLibrary.getInstance("AppKit")
    private val getClass = foundation.getFunction("objc_getClass")
    private val selector = foundation.getFunction("sel_registerName")
    private val send = foundation.getFunction("objc_msgSend")
    private val selectors = java.util.concurrent.ConcurrentHashMap<String, Pointer>()

    private fun arguments(target: Pointer, method: String, values: Array<out Any?>) =
        arrayOf(target, selectors.getOrPut(method) { selector.invokePointer(arrayOf(method)) }, *values)

    fun type(name: String): Pointer = getClass.invokePointer(arrayOf(name)) ?: error("macOS has no $name")
    fun Pointer.call(method: String, vararg values: Any?): Pointer? = send.invokePointer(arguments(this, method, values))
    fun Pointer.callInt(method: String): Int = send.invokeInt(arguments(this, method, emptyArray()))

    fun text(string: Pointer?): String? = string?.call("UTF8String")?.getString(0, "UTF-8")
    fun string(text: String): Pointer = type("NSString").call("stringWithUTF8String:", text.toByteArray() + 0)!!

    fun <T> pool(work: () -> T): T {
        val pool = type("NSAutoreleasePool").call("new")
        try { return work() } finally { pool?.call("drain") }
    }
}

/** Whether the Mac is set to dark now, also when it changes by itself in the evening. */
fun macIsDark(): Boolean = try {
    ObjC.pool { with(ObjC) {
        text(type("NSUserDefaults").call("standardUserDefaults")?.call("stringForKey:", string("AppleInterfaceStyle"))) == "Dark"
    } }
} catch (e: Throwable) {
    false
}
