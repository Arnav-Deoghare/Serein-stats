package com.serein.desktop.sync

import com.serein.desktop.onMac
import com.serein.devices.DeviceStore
import com.serein.sync.Secrets
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.util.Base64

fun computerSecrets(store: DeviceStore): Secrets = when {
    onMac -> Keychain
    System.getProperty("os.name").startsWith("Windows") -> WindowsSecrets(store)
    else -> error("Serein only keeps a sign-in on Windows and macOS.")
}

/** In devices.db, locked by Windows so that only this person's account on this PC can open it. */
private class WindowsSecrets(private val store: DeviceStore) : Secrets {
    override fun get(name: String): String? = store.self("secret:$name")?.let {
        // Made on another PC or account, such as after copying the folder. Then it's as if there was none.
        try { String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(it))) } catch (e: com.sun.jna.platform.win32.Win32Exception) { null }
    }
    override fun set(name: String, value: String?) =
        store.setSelf("secret:$name", value?.let { Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(it.toByteArray())) })
}

/** The Mac's login keychain. macOS can ask once whether Serein may read it, and again after an update. */
private object Keychain : Secrets {
    private const val SERVICE = "Serein sync"
    private const val NOT_FOUND = -25300
    private val security = NativeLibrary.getInstance("Security")
    private val foundation = NativeLibrary.getInstance("CoreFoundation")
    /** Read once, so macOS isn't asked every time. */
    private val known = HashMap<String, String?>()

    @Synchronized
    override fun get(name: String): String? = known.getOrPut(name) { find(name) { _, text -> text } }

    @Synchronized
    override fun set(name: String, value: String?) {
        val data = value?.toByteArray()
        val changed = find(name) { item, _ ->
            check(if (data == null) call("SecKeychainItemDelete", item) else call("SecKeychainItemModifyAttributesAndData", item, null, data.size, data))
            true
        }
        if (changed == null && data != null) {
            val service = SERVICE.toByteArray()
            val account = name.toByteArray()
            check(call("SecKeychainAddGenericPassword", null, service.size, service, account.size, account, data.size, data, null))
        }
        known[name] = value
    }

    private fun <T> find(name: String, use: (item: Pointer, text: String) -> T): T? {
        val service = SERVICE.toByteArray()
        val account = name.toByteArray()
        val size = IntByReference()
        val data = PointerByReference()
        val item = PointerByReference()
        val status = call("SecKeychainFindGenericPassword", null, service.size, service, account.size, account, size, data, item)
        if (status == NOT_FOUND) return null
        check(status)
        try {
            return use(item.value, String(data.value.getByteArray(0, size.value)))
        } finally {
            call("SecKeychainItemFreeContent", null, data.value)
            foundation.getFunction("CFRelease").invokeVoid(arrayOf(item.value))
        }
    }

    private fun call(name: String, vararg values: Any?) = security.getFunction(name).invokeInt(values)
    private fun check(status: Int) { if (status != 0) throw java.io.IOException("The keychain answered $status.") }
}
