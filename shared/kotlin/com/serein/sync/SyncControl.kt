package com.serein.sync

import com.serein.devices.DeviceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** Where the key and the sign-in are kept. Null removes one. */
interface Secrets {
    fun get(name: String): String?
    fun set(name: String, value: String?)
}

/**
 * What Settings shows. [invite] is the code for another device while it's open. [problem] is what to tell
 * the person, and [updated] changes whenever something from another device came in.
 */
data class SyncState(val mode: Mode, val lastSync: Long? = null, val invite: String? = null, val working: Boolean = false, val problem: String? = null,
                     val signIn: Boolean = false, val updated: Int = 0) {
    enum class Mode { OFF, NEEDS_CODE, ON }
}

/** Turning sync on and off, adding devices, and the sync itself. One for the whole app. Everything here waits for the network. */
class SyncControl(private val store: DeviceStore, private val secrets: Secrets, private val folder: SyncFolder,
                  private val histories: suspend () -> List<SentHistory>, private val ownIds: Set<String> = emptySet(), private val onRemoved: (id: String) -> Unit = {},
                  private val now: () -> Long = System::currentTimeMillis, private val wait: suspend (Long) -> Unit = ::delay) {
    private val one = Mutex()
    private val shown = MutableStateFlow(SyncState(
        when (store.self(MODE)) { "on" -> SyncState.Mode.ON; "code" -> SyncState.Mode.NEEDS_CODE; else -> SyncState.Mode.OFF },
        store.self(LAST)?.toLongOrNull()))
    val state: StateFlow<SyncState> = shown
    val isOn get() = state.value.mode == SyncState.Mode.ON
    /** Whether this device ever took part, so that others may have to know what is removed here. */
    val isPaired get() = secrets.get(KEY) != null
    @Volatile private var inviting: Job? = null

    /** Whether sync was ever turned on. Asking this never opens the keychain. */
    val wasOn get() = store.self(MODE) != null

    /** [signIn] makes sure that the person is signed in, and says why in an exception when that fails. Then turns sync on, if [then]. */
    suspend fun signIn(then: () -> Boolean = { true }, signIn: suspend () -> Unit) {
        var signedIn = false
        work { try { signIn(); signedIn = true } catch (e: CancellationException) { throw e } catch (e: IOException) { throw e } catch (e: Exception) { throw Told(e.message ?: "Signing in didn't work. Try again.") } }
        if (signedIn && then()) turnOn()
    }

    /** After signing in. Starts a new folder, or finds out that a code from another device is needed. */
    suspend fun turnOn() = work {
        val files = folder.list()
        val known = key()
        when (val owner = Syncer.ownerOf(files)) {
            null, Syncer.OFF -> begin(files)
            known?.label -> {
                // Removed elsewhere, and now wanted again.
                store.undoRemoval(store.ownId)
                show(SyncState.Mode.ON)
                round(full = true)
            }
            else -> { check(owner.isNotEmpty()); show(SyncState.Mode.NEEDS_CODE) }
        }
    }

    /** Deletes what every device put in Drive, and starts with a new key. All other devices need a code after this. */
    suspend fun startOver() = work { begin(folder.list()) }

    private suspend fun begin(files: List<RemoteFile>) {
        val key = SyncKey.create()
        secrets.set(KEY, Primitives.hex(key.bytes))
        store.forgetSent()
        // First the new key and then the rest, so another device never finds an empty folder in between.
        folder.create(Syncer.KEY + key.label, key.seal(Syncer.KEY + key.label, ByteArray(0)))
        files.forEach(folder::delete)
        show(SyncState.Mode.ON)
        round(full = true)
    }

    /** Shows a code for ten minutes, and lets in the device that it's typed on. */
    suspend fun invite() {
        val key = key()
        if (!isOn || key == null || state.value.invite != null) return
        val text = Invite.newCode()
        val code = Invite.Code(text)
        inviting = currentCoroutineContext().job
        shown.update { it.copy(invite = Invite.pretty(text), problem = null) }
        var message: String? = "Nobody used the code, so it no longer works."
        try {
            val until = now() + INVITE_OPEN
            while (now() < until) {
                wait(EVERY)
                try {
                    val files = folder.list()
                    val asked = files.firstOrNull { it.name == code.fromJoiner }?.let(folder::read) ?: continue
                    val answer = Invite.answer(code, asked, key) ?: continue
                    folder.create(code.fromHost, answer)
                    message = "The new device is paired. Its time shows up here within a few minutes."
                    break
                } catch (e: SignInNeeded) {
                    throw e
                } catch (e: IOException) { /* the network is back by the next look */ }
            }
        } catch (e: CancellationException) {
            message = null
            throw e
        } catch (e: SignInNeeded) {
            message = e.message
        } finally {
            inviting = null
            shown.update { it.copy(invite = null, problem = message) }
        }
    }

    fun stopInviting() { inviting?.cancel() }

    /** Takes the code that another device shows. */
    suspend fun enterCode(text: String) = work {
        val code = Invite.normalize(text)?.let(Invite::Code) ?: throw Told("A code has 12 letters and numbers. Check it and try again.")
        val me = Invite.OneTimeKey()
        folder.create(code.fromJoiner, Invite.ask(code, me))
        try {
            val until = now() + JOIN_WAITS
            var key: SyncKey? = null
            while (key == null && now() < until) {
                wait(EVERY)
                key = folder.list().firstOrNull { it.name == code.fromHost }?.let(folder::read)?.let { Invite.accept(code, me, it) }
            }
            if (key == null) throw Told("No device answered to that code. Check that it's still showing there, on the same Google account.")
            if (Syncer.ownerOf(folder.list()) != key.label) throw Told("That code is from before sync was started over. Ask for a new one.")
            secrets.set(KEY, Primitives.hex(key.bytes))
            store.forgetSent()
            store.undoRemoval(store.ownId)
            show(SyncState.Mode.ON)
        } finally {
            folder.list().filter { it.name == code.fromJoiner || it.name == code.fromHost }.forEach(folder::delete)
        }
        round(full = true)
    }

    /** Sends and reads what is new. Does nothing while sync is off. */
    suspend fun sync(full: Boolean = false) { if (isOn) work { if (isOn) round(full) } }

    /** Stops here. What was sent stays in Drive, and so does the key, so it can go on later without a code. */
    suspend fun turnOff() = one.withLock { stopInviting(); show(SyncState.Mode.OFF); shown.update { it.copy(problem = null, signIn = false) } }

    /** Deletes what every device put in Drive. They all stop syncing, and keep what they have. */
    suspend fun deleteEverything() = work {
        stopInviting()
        val files = folder.list()
        folder.create(Syncer.KEY + Syncer.OFF, ByteArray(1))
        files.forEach(folder::delete)
        secrets.set(KEY, null)
        store.forgetSent()
        show(SyncState.Mode.OFF)
        throw Told("Everything Serein had in your Drive is deleted. Your other devices stop syncing by themselves.")
    }

    private suspend fun round(full: Boolean) {
        val key = key() ?: return show(SyncState.Mode.NEEDS_CODE)
        val fullAgain = full || now() - (store.self(FULL)?.toLongOrNull() ?: 0) !in 0..DAY
        val message = when (Syncer(store, folder, key, histories, ownIds + store.ownId, onRemoved).run(fullAgain)) {
            Round.DONE -> {
                store.setSelf(LAST, now().toString())
                if (fullAgain) store.setSelf(FULL, now().toString())
                shown.update { it.copy(lastSync = now(), updated = it.updated + 1) }
                return
            }
            Round.OTHER_KEY -> { show(SyncState.Mode.NEEDS_CODE); "Sync was started over on another device. Enter a code from it to go on." }
            Round.TURNED_OFF -> { show(SyncState.Mode.OFF); "Sync was turned off, and its files deleted, on another device." }
            Round.REMOVED -> { show(SyncState.Mode.OFF); "This device was removed on another one, so it stopped syncing." }
        }
        throw Told(message)
    }

    private fun key(): SyncKey? = secrets.get(KEY)?.let { hex -> SyncKey(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) }

    private fun show(mode: SyncState.Mode) {
        store.setSelf(MODE, when (mode) { SyncState.Mode.ON -> "on"; SyncState.Mode.NEEDS_CODE -> "code"; SyncState.Mode.OFF -> "off" })
        shown.update { it.copy(mode = mode) }
    }

    /** Not a mistake, only something to tell the person. */
    private class Told(message: String) : Exception(message)

    /** One thing at a time, with every failure put in words. */
    private suspend fun work(block: suspend () -> Unit) = one.withLock {
        shown.update { it.copy(working = true, problem = null, signIn = false) }
        var problem: String? = null
        var signIn = false
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Told) {
            problem = e.message
        } catch (e: NewerVersion) {
            problem = e.message
        } catch (e: SignInNeeded) {
            problem = e.message
            signIn = true
        } catch (e: HttpProblem) {
            System.err.println("Serein couldn't sync: $e")
            problem = if (e.code == 403 && "storageQuota" in e.message.orEmpty()) "Your Google Drive is full." else "Google Drive answered with an error (${e.code}). Serein tries again later."
        } catch (e: IOException) {
            problem = "Google Drive can't be reached. Serein tries again later."
        } catch (e: Exception) {
            System.err.println("Serein couldn't sync: $e")
            problem = "Something in Drive couldn't be read. Serein tries again later."
        } finally {
            shown.update { it.copy(working = false, problem = problem, signIn = signIn) }
        }
    }

    private companion object {
        const val KEY = "sync_key"
        const val MODE = "sync"
        const val LAST = "last_sync"
        const val FULL = "last_full_sync"
        const val EVERY = 3_000L
        const val INVITE_OPEN = 10 * 60_000L
        const val JOIN_WAITS = 90_000L
        const val DAY = 24 * 3_600_000L
    }
}
