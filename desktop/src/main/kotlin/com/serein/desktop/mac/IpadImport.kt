package com.serein.desktop.mac

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

/** An app being used on the iPad. */
data class IpadVisit(val app: String, val startedAt: Long, val endedAt: Long)

/** How far bringing in the iPad's time has come, for Settings. */
sealed interface IpadStatus {
    /** The iPad was removed from All devices. */
    data object Off : IpadStatus
    /** macOS doesn't let Serein read the folder yet. */
    data object NoAccess : IpadStatus
    /** The folder can be read, but no iPad has sent anything to this Mac. */
    data object NoIpad : IpadStatus
    /** Apple changed its files, so Serein can't read them. */
    data object Unreadable : IpadStatus
    /** [until] is the last moment that the iPad has told this Mac about. */
    data class Found(val name: String, val until: Long) : IpadStatus
}

/**
 * Brings in the iPad's visits. An iPad app can't see which apps are used, but with Share Across
 * Devices on, the iPad sends its Screen Time to the Mac through iCloud, often hours later. The Mac
 * keeps it for about four weeks in [biome], which is ~/Library/Biome.
 *
 * Nothing is read unless [wanted]. [saved] has the visits between two moments that were brought in before, and [save] adds new ones.
 */
class IpadImport(private val biome: File, private val wanted: () -> Boolean, private val saved: (Long, Long) -> List<IpadVisit>,
    private val save: (name: String, until: Long, visits: List<IpadVisit>) -> Unit) {

    @Volatile var status: IpadStatus? = null
        private set
    private var seen: Any? = null

    /** Reads what is new. Nothing is read when the files are still the same. */
    @Synchronized
    fun run() {
        status = try { read() } catch (e: UnknownFormat) {
            System.err.println("Serein can't read the iPad's time: ${e.message}")
            seen = null
            IpadStatus.Unreadable
        } catch (e: java.io.IOException) {
            status ?: IpadStatus.NoAccess   // macOS replaced a file meanwhile, so the next try has it
        }
    }

    private fun read(): IpadStatus {
        if (!wanted()) { seen = null; return IpadStatus.Off }
        val devices = File(biome, "streams/restricted/App.InFocus/remote")
        // Without access this folder can't even be listed. Without any other device it isn't there.
        if (File(biome, "streams/restricted").list() == null) return IpadStatus.NoAccess
        val folders = devices.listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }
        val files = folders.associateWith(::filesIn)
        val now = files.values.flatten().map { Triple(it.path, it.length(), it.lastModified()) }
        status?.let { if (now == seen) return it }

        val peers = peers()
        val ipads = folders.filter { isIpad(peers[it.name], peers.values) }
            .associateWith { folder -> files.getValue(folder).flatMap { readSwitches(it.readBytes()) } }
            // Another Mac, when it isn't known what the device is.
            .filterValues { switches -> switches.isNotEmpty() && switches.none { it.app == "com.apple.finder" } }
        seen = now
        if (ipads.isEmpty()) return IpadStatus.NoIpad

        val visits = ipads.values.flatMap(::visitsFrom)
        val until = ipads.values.maxOf { switches -> switches.maxOf { it.at } }
        val name = ipads.keys.firstNotNullOfOrNull { peers[it.name]?.name } ?: "iPad"
        save(name, until, if (visits.isEmpty()) visits else withoutPartsOf(saved(visits.minOf { it.startedAt } - LONGEST_VISIT, visits.maxOf { it.endedAt }), visits))
        return IpadStatus.Found(name, until)
    }

    /** Named by the moment they were made. Others, such as the folder of deleted records, are something else. */
    private fun filesIn(device: File) = device.listFiles { file -> file.isFile && file.name.all(Char::isDigit) }.orEmpty().sortedBy { it.name.toLong() }

    // ── Which device is the iPad ──────────────────────────────

    internal class Peer(val name: String?, val platform: Int?)

    /** Apple's list of the devices that send something to this Mac. Empty when it can't be read. */
    private fun peers(): Map<String, Peer> {
        val list = File(biome, "sync/sync.db")
        // A copy, so that nothing of Apple's is ever changed or locked.
        val folder = Files.createTempDirectory("serein").toFile()
        try {
            for (end in listOf("", "-wal")) File(list.path + end).takeIf { it.exists() }?.copyTo(File(folder, "sync.db$end"))
            DriverManager.getConnection("jdbc:sqlite:" + File(folder, "sync.db").path).use { db ->
                db.createStatement().executeQuery("SELECT * FROM DevicePeer").use { rows ->
                    val columns = (1..rows.metaData.columnCount).map { rows.metaData.getColumnName(it) }
                    return buildMap {
                        while (rows.next()) {
                            val name = if ("name" in columns) rows.getString("name")?.takeIf { it.isNotBlank() } else null
                            put(rows.getString("device_identifier") ?: continue, Peer(name, rows.getInt("platform").takeIf { !rows.wasNull() }))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            return emptyMap()
        } finally {
            folder.deleteRecursively()
        }
    }
}

/** People have seen iPads listed as 1 and as 2, which is also what iPhones are. 4 is a Mac and 5 an Apple TV. */
internal fun isIpad(peer: IpadImport.Peer?, all: Collection<IpadImport.Peer>): Boolean {
    val name = peer?.name.orEmpty()
    return when {
        name.contains("iPad", ignoreCase = true) -> true
        listOf("iPhone", "Mac", "Watch", "Apple TV").any { name.contains(it, ignoreCase = true) } -> false
        peer?.platform == null || peer.platform == 1 -> true
        else -> peer.platform == 2 && all.none { it.platform == 1 || it.name.orEmpty().contains("iPad", ignoreCase = true) }
    }
}

/** When an iPad stops sending, the app it had open seems to stay open for days. Nobody knows when that really ended. */
private const val LONGEST_VISIT = 4 * 60 * 60_000L

/** The home screen, the lock screen and the clock while charging. They still end the visit before them. */
private fun isSystem(app: String) = app.startsWith("com.apple.springboard", ignoreCase = true) ||
    app == "com.apple.SleepLockScreen" || app == "com.apple.ClockAngel"

/** A visit ends when its app leaves the front or another one comes. One that is still going on comes with a later import. */
internal fun visitsFrom(switches: List<Switch>): List<IpadVisit> = buildList {
    var open: Switch? = null
    for (switch in switches.sortedBy { it.at }) {
        val last = open
        if (last != null && (switch.inFront || switch.app == last.app)) {
            if (switch.inFront && switch.app == last.app) continue   // said twice
            if (switch.at - last.at in 1..LONGEST_VISIT && !isSystem(last.app)) add(IpadVisit(last.app, last.at, switch.at))
            open = null
        }
        if (switch.inFront) open = switch
    }
}

/** Apple deletes its oldest records, so a visit can come back without its start. That part is already [saved]. */
internal fun withoutPartsOf(saved: List<IpadVisit>, visits: List<IpadVisit>): List<IpadVisit> {
    val byApp = saved.groupBy { it.app }
    return visits.filter { new -> byApp[new.app].orEmpty().none { it.startedAt < new.startedAt && new.startedAt < it.endedAt } }
}
