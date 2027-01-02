package com.serein.sync

import com.serein.devices.Device
import com.serein.devices.DeviceApp
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceStore

/**
 * A history that this device sends: its own, and on a Mac also the iPad's. [asOf] is the last moment it knows about.
 * [months] are those that may have something in them, and [read] gives one of them.
 */
class SentHistory(val id: String, val name: String, val kind: DeviceKind, val asOf: Long, val apps: List<DeviceApp>, val months: IntRange, val read: suspend (Int) -> Month)

/** How a round of syncing ended. */
internal enum class Round {
    DONE,
    /** The folder now belongs to another key, because someone started over there. */
    OTHER_KEY,
    /** Someone deleted everything in Drive. */
    TURNED_OFF,
    /** This device was removed on another one. */
    REMOVED,
}

/**
 * Sends what is new here and reads what is new elsewhere. Every device only writes files of its own:
 *
 *   k-(key)               which key the folder belongs to. The newest one counts.
 *   d-(device)-(number)   what a device says about itself, with the names of its month files.
 *   m-(device)-(random)   one month of a device's visits.
 *   x-(device)            that device was removed.
 *   i-...                 an invite, see [Invite].
 *
 * A file is never changed. A new one takes its place, and the old one is deleted once nothing mentions it,
 * so a sync that is cut off halfway leaves everything as it was.
 */
internal class Syncer(private val store: DeviceStore, private val folder: SyncFolder, private val key: SyncKey,
                      private val histories: suspend () -> List<SentHistory>, private val ownIds: Set<String>, private val onRemoved: (id: String) -> Unit) {

    /** With [full], every month is compared with what was sent. Otherwise only the last two are, and any that's missing. */
    suspend fun run(full: Boolean): Round {
        val files = folder.list()
        when (ownerOf(files)) {
            // The folder is empty after someone removed Serein from their Drive. Everything is sent again.
            null -> folder.create(KEY + key.label, key.seal(KEY + key.label, ByteArray(0)))
            key.label -> Unit
            OFF -> return Round.TURNED_OFF
            else -> return Round.OTHER_KEY
        }
        val byName = files.associateBy { it.name }

        val asked = store.removals()
        asked.forEach { (id, removed) ->
            val marker = removedFile(id)
            if (removed) {
                if (marker !in byName) folder.create(marker, key.seal(marker, id.toByteArray()))
                files.filter { it.name.startsWith(aboutPrefix(id)) || it.name.startsWith(monthPrefix(id)) }.forEach(folder::delete)
            } else byName[marker]?.let(folder::delete)
            store.removalTold(id, removed)   // from now on, the marker says it
        }
        fun isRemoved(id: String) = asked[id] ?: (removedFile(id) in byName)
        if (isRemoved(store.ownId)) return Round.REMOVED
        store.devices().filter { isRemoved(it.id) }.forEach { store.remove(it.id) }

        val sent = histories()
        sent.forEach { if (isRemoved(it.id)) onRemoved(it.id) else send(it, files, full) }
        receive(files, ownIds + sent.map { it.id }, ::isRemoved)

        // Invites that nobody finished. Compared by the folder's own clock, as this device's can be wrong.
        val now = files.maxOfOrNull { it.createdAt }?.let(java.time.Instant::parse)
        files.filter { it.name.startsWith(Invite.PREFIX) && java.time.Instant.parse(it.createdAt).plusSeconds(3_600) < now }.forEach(folder::delete)
        return Round.DONE
    }

    private suspend fun send(history: SentHistory, files: List<RemoteFile>, full: Boolean) {
        val there = files.filter { it.name.startsWith(monthPrefix(history.id)) }.map { it.name }.toSet()
        val before = store.parts(history.id)
        val now = HashMap(before)
        for (month in history.months) {
            val last = before[month]
            if (!full && last != null && (last.file in there || last.file.isEmpty()) && month < history.months.last - 1) continue
            val content = history.read(month)
            val data = if (content.visits.isEmpty() && content.oldDays.isEmpty()) null else content.write()
            val print = data?.let { Primitives.hex(Primitives.sha256(it)) } ?: ""
            if (last != null && last.print == print && (last.file in there || data == null)) continue
            val name = if (data == null) "" else monthPrefix(history.id) + Primitives.hex(Primitives.randomBytes(8))
            if (data != null) folder.create(name, key.seal(name, pack(data)))
            now[month] = DeviceStore.Part(name, print)
        }
        // The name and the apps can change without any visit. Compared as they'd be written, but without the number and the time.
        fun about(revision: Long, asOf: Long) = About(history.id, revision, history.name, history.kind, asOf, history.apps, now.filterValues { it.file.isNotEmpty() }.mapValues { it.value.file })
        val print = Primitives.hex(Primitives.sha256(about(0, 0).write()))
        val abouts = files.filter { it.name.startsWith(aboutPrefix(history.id)) }
        val newest = abouts.maxByOrNull { numberOf(it) }
        if (newest == null || print != store.sentPrint(history.id)) {
            // Above what is there too, in case this device forgot how far it was.
            val revision = store.nextRevision(above = newest?.let(::numberOf) ?: 0)
            val name = aboutPrefix(history.id) + revision
            folder.create(name, key.seal(name, pack(about(revision, history.asOf).write())))
            store.saveSent(history.id, print, now)
            abouts.forEach(folder::delete)
        } else {
            abouts.filter { it !== newest }.forEach(folder::delete)
        }
        val used = now.values.map { it.file }.toSet()
        files.filter { it.name in there && it.name !in used }.forEach(folder::delete)
    }

    private fun receive(files: List<RemoteFile>, mine: Set<String>, isRemoved: (String) -> Boolean) {
        val byName = files.associateBy { it.name }
        val abouts = files.filter { it.name.startsWith(ABOUT) }.groupBy { it.name.substringBeforeLast('-') }.values.map { all -> all.maxByOrNull(::numberOf)!! }
        for (file in abouts) {
            if (mine.any { file.name.startsWith(aboutPrefix(it)) }) continue
            val about = About.read(unpack(open(file) ?: continue))
            if (file.name != aboutPrefix(about.id) + about.revision || about.id in mine || isRemoved(about.id)) continue
            if (about.revision <= store.revision(about.id)) continue
            val read = store.parts(about.id)
            val apps = about.apps.map { it.id }.toSet()
            // All months first, so a device is never shown with half of its news.
            val news = about.months.filter { (month, name) -> read[month]?.file != name }
                .mapValues { (_, name) -> byName[name]?.let(::open)?.let { Month.read(unpack(it)) } }
            // One was replaced just now. The next round finds the new one.
            if (news.values.any { it == null }) continue
            require(news.values.all { month -> month!!.visits.all { it.app in apps } && month.oldDays.all { it.app in apps } })
            store.receive(Device(about.id, about.name, about.kind, about.asOf), about.revision, about.apps,
                news.values.flatMap { it!!.visits }, news.values.flatMap { it!!.oldDays }, about.months.mapValues { DeviceStore.Part(it.value, "") })
        }
    }

    /** Null when it's gone, or when it wasn't made with this key. */
    private fun open(file: RemoteFile): ByteArray? = folder.read(file)?.let { key.open(file.name, it) }

    private fun aboutPrefix(id: String) = "$ABOUT${key.tag("device:$id")}-"
    private fun monthPrefix(id: String) = "$MONTH${key.tag("device:$id")}-"
    private fun removedFile(id: String) = REMOVED + key.tag("device:$id")
    private fun numberOf(file: RemoteFile) = file.name.substringAfterLast('-').toLongOrNull() ?: 0

    companion object {
        const val KEY = "k-"
        const val OFF = "off"
        private const val ABOUT = "d-"
        private const val MONTH = "m-"
        private const val REMOVED = "x-"

        /** The label of the key that the folder belongs to, [OFF], or null when it's new. */
        fun ownerOf(files: List<RemoteFile>): String? = files.filter { it.name.startsWith(KEY) }.maxByOrNull { it.createdAt }?.name?.removePrefix(KEY)
    }
}
