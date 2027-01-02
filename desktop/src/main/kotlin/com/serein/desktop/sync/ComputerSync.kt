package com.serein.desktop.sync

import com.serein.desktop.data.OtherDevices
import com.serein.desktop.data.Store
import com.serein.desktop.data.computerName
import com.serein.devices.DeviceApp
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceStore
import com.serein.devices.IPAD_FROM_MAC
import com.serein.sync.DriveFolder
import com.serein.sync.GoogleAccount
import com.serein.sync.Month
import com.serein.sync.SentHistory
import com.serein.sync.Secrets
import com.serein.sync.SignInNeeded
import com.serein.sync.SyncActions
import com.serein.sync.SyncControl
import com.serein.sync.monthOf
import com.serein.sync.monthRange
import com.serein.sync.monthStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.util.UUID

/** The iPad's id for other devices. Each Mac has its own, because two Macs can have different iPads. */
internal fun ipadId(ownId: String): String = UUID.nameUUIDFromBytes("ipad:$ownId".toByteArray()).toString()

/** What this computer sends: its own history, and the iPad's if it has one. Websites stay here. */
internal fun histories(own: Store, devices: DeviceStore): List<SentHistory> = buildList {
    own.months()?.let { (months, asOf) ->
        add(SentHistory(devices.ownId, computerName(), DeviceKind.COMPUTER, asOf, own.apps().map { DeviceApp(it.id, it.label, it.counts) }, months) { own.month(it) })
    }
    val ipad = devices.devices().firstOrNull { it.id == IPAD_FROM_MAC } ?: return@buildList
    val range = devices.range(ipad.id) ?: return@buildList
    add(SentHistory(ipadId(devices.ownId), ipad.name, ipad.kind, ipad.asOf, devices.apps(ipad.id), monthOf(range.first)..monthOf(range.last)) { month ->
        val at = monthRange(month)
        Month(devices.visits(ipad.id, at.first, at.last + 1).filter { it.startedAt in at },
            devices.oldDays(ipad.id, monthStart(month).toEpochDay() until monthStart(month + 1).toEpochDay()))
    })
}

/** Sync on a computer. It runs every 15 minutes while Serein does. */
class ComputerSync(private val store: Store, private val devices: OtherDevices, private val save: () -> Unit, private val removeIpad: () -> Unit) : SyncActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = javaClass.getResource("/google-client.json")?.readText()
    override var unavailable: String? = if (client == null) "This Serein was built without google-client.json, so it can't sign in to Google. The README says how to add it." else null
        private set

    // The keychain is only opened once sync is used, because macOS can ask the person about it.
    private val secrets = object : Secrets {
        private val real by lazy { computerSecrets(devices.store) }
        override fun get(name: String) = real.get(name)
        override fun set(name: String, value: String?) = real.set(name, value)
    }
    private val google = client?.let { text ->
        try { GoogleSignIn(text, secrets, { Desktop.getDesktop().browse(it) }) } catch (e: Exception) {
            unavailable = "google-client.json can't be read. Download it again, for a client of the type Desktop app."
            null
        }
    }
    val control = SyncControl(devices.store, secrets, DriveFolder(google ?: object : GoogleAccount { override fun token(rejected: String?): String = throw SignInNeeded() }),
        histories = { save(); histories(store, devices.store) }, ownIds = setOf(ipadId(devices.store.ownId)),
        onRemoved = { if (it == ipadId(devices.store.ownId)) removeIpad() })

    fun start() {
        if (google != null) scope.launch {
            delay(20_000)   // signing in to the computer is busy enough
            while (true) { control.sync(); delay(15 * 60_000) }
        }
    }

    override fun turnOn() {
        val google = google ?: return
        scope.launch {
            control.signIn { if (!google.isSignedIn) google.signIn() }
        }
    }
    override fun startOver() { scope.launch { control.startOver() } }
    override fun invite() { scope.launch { control.invite() } }
    override fun stopInviting() = control.stopInviting()
    override fun enterCode(code: String) { scope.launch { control.enterCode(code) } }
    override fun syncNow() { scope.launch { control.sync(full = true) } }
    override fun turnOff() { scope.launch { control.turnOff() } }
    override fun deleteEverything() { scope.launch { control.deleteEverything() } }

    /** With [onlyIfOld], not when the last time was under a minute ago. */
    fun syncNow(onlyIfOld: Boolean) {
        if (!onlyIfOld || System.currentTimeMillis() - (control.state.value.lastSync ?: 0) > 60_000) scope.launch { control.sync() }
    }

    /** A device was removed here. With sync, it's removed everywhere. */
    fun removed(id: String) = tell { devices.store.noteRemoval(if (id == IPAD_FROM_MAC) ipadId(devices.store.ownId) else id) }
    fun ipadWanted() = tell { devices.store.undoRemoval(ipadId(devices.store.ownId)) }

    private fun tell(note: () -> Unit) { scope.launch { if (control.wasOn && control.isPaired) { note(); control.sync() } } }
}
