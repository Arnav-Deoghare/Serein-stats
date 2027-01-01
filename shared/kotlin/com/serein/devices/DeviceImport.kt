package com.serein.devices

import java.io.BufferedReader
import java.io.InputStream
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipInputStream

/** Why a file couldn't be added, in words for the person who picked it. */
class DeviceException(message: String) : Exception(message)

const val PHONE_BACKUP = "Serein backup"
const val COMPUTER_BACKUP = "Serein computer backup"

/** What one device's backup file says. [name] and [savedAt] are missing in files from before they were added. */
class DeviceHistory(val name: String?, val kind: DeviceKind, val savedAt: Long?, val apps: List<DeviceApp>, val visits: List<DeviceVisit>, val oldDays: List<DeviceDay>) {
    val asOf = savedAt ?: visits.maxOfOrNull { it.endedAt } ?: 0L
}

/** The two files in a backup that are only there for other devices. An older Serein skips them. */
fun deviceCsv(name: String, kind: DeviceKind, savedAt: Long) =
    sequenceOf("name,kind,saved_at", "${csvQuote(name)},${kind.name},$savedAt")
fun countedCsv(apps: List<Pair<String, Boolean>>) =
    sequenceOf("package,counts") + apps.asSequence().map { (app, counts) -> "${csvCell(app)},$counts" }

/** What isn't an app, for backups from before counted.csv. */
private val NOT_APPS = setOf("android", "com.android.systemui", "com.sec.android.app.launcher", "com.zen.launcher",
    "desktop", "lockapp.exe", "logonui.exe", "searchhost.exe", "searchapp.exe", "startmenuexperiencehost.exe",
    "shellexperiencehost.exe", "shellhost.exe", "textinputhost.exe")

/** Reads a backup file from Serein on any device, without restoring it. */
fun readHistory(input: InputStream): DeviceHistory = try {
    class App(val id: String, val name: String, val counted: Boolean?)
    val apps = LinkedHashMap<String, App>()   // by the number that visits.csv uses
    val visits = ArrayList<DeviceVisit>()
    val oldDays = ArrayList<DeviceDay>()
    val oldNames = HashMap<String, String>()
    val counts = HashMap<String, Boolean>()
    var title: String? = null
    var name: String? = null
    var kind: DeviceKind? = null
    var savedAt: Long? = null
    var expected: Int? = null
    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val reader = zip.bufferedReader()
            if (entry.name == "serein.txt") {
                title = reader.readLine()?.takeIf { it == PHONE_BACKUP || it == COMPUTER_BACKUP } ?: break
                if (reader.readLine().toInt() > 1) throw DeviceException("This file is from a newer version of Serein. Update Serein here first.")
                continue
            }
            if (title == null) break
            when (entry.name) {
                "device.csv" -> reader.csvRows(3) { row ->
                    name = row[0].trim().take(60).ifEmpty { null }
                    kind = DeviceKind.values().firstOrNull { it.name == row[1] }
                    savedAt = row[2].toLong()
                }
                "apps.csv" -> reader.csvRows(4) { apps[it[0]] = App(it[1], it[2], it[3].toBooleanStrictOrNull()) }
                "counted.csv" -> reader.csvRows(2) { counts[it[0]] = it[1].toBooleanStrict() }
                "visits.csv" -> reader.csvRows(4) { row ->
                    val (start, end, millis) = row.drop(1).map { it.toLong() }
                    require(start >= 0 && end > start && millis in 0..end - start)
                    visits += DeviceVisit(apps.getValue(row[0]).id, start, end, millis)
                }
                "older_days.csv" -> reader.csvRows(4) {
                    oldNames[it[1]] = it[2]
                    oldDays += DeviceDay(it[1], LocalDate.parse(it[0]).toEpochDay(), it[3].toLong() * 60_000)
                }
                "end.txt" -> expected = reader.readLine().toInt()
            }
        }
    }
    if (title == null) throw DeviceException("That isn't a Serein backup file.")
    if (expected != visits.size) throw DeviceException("That file is damaged or incomplete, so nothing was added.")
    val known = apps.values.associateBy { it.id }
    DeviceHistory(name, kind ?: if (title == COMPUTER_BACKUP) DeviceKind.COMPUTER else DeviceKind.PHONE, savedAt,
        (known.keys + oldNames.keys).map { id ->
            val app = known[id]
            DeviceApp(id, app?.name ?: oldNames.getValue(id), counts[id] ?: app?.counted ?: (id !in NOT_APPS))
        }, visits, oldDays)
} catch (e: DeviceException) {
    throw e
} catch (e: Exception) {
    throw DeviceException("That file is damaged or incomplete, so nothing was added.")
}

/**
 * Saves [history] as a new device, or as a newer history of one that is already here. Returns what to
 * tell the person. [startsHere] gives when this device's own visits started, between two times.
 *
 * No backup has an id in it, because Android could copy that to a new phone. Visits say enough: two
 * devices never start several at the same millisecond.
 */
fun DeviceStore.import(history: DeviceHistory, startsHere: (from: Long, to: Long) -> List<Long>): String {
    if (history.visits.isEmpty() && history.oldDays.isEmpty()) throw DeviceException("There is no screen time in that file yet.")
    val starts = history.visits.map { it.startedAt }.filter(::tellsDevicesApart).toSet()
    val from = history.visits.minOfOrNull { it.startedAt } ?: 0
    val to = history.visits.maxOfOrNull { it.startedAt } ?: 0
    fun same(others: List<Long>) = starts.isNotEmpty() && others.toSet().count { it in starts } >= minOf(SAME_VISITS, starts.size)
    if (same(startsHere(from, to))) throw DeviceException("That file is from this device. Its time already counts here.")

    val saved = devices()
    val name = history.name ?: if (history.kind == DeviceKind.COMPUTER) "Computer" else "Phone"
    val known = saved.firstOrNull { same(starts(it.id, from, to)) }
        // Serein was installed again there and started over, so the new history begins after the old one.
        ?: saved.firstOrNull { it.name == name && it.kind == history.kind && (range(it.id)?.last ?: 0) <= from }
    if (known != null && known.asOf > history.asOf) throw DeviceException("You already have a newer history from ${known.name}.")
    val taken = saved.filter { it.id != known?.id }.map { it.name }.toSet()
    val free = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { it !in taken }
    // An old file without a name doesn't undo the one that is known.
    val device = Device(known?.id ?: UUID.randomUUID().toString(), if (history.name == null && known != null) known.name else free, history.kind, history.asOf)
    add(device, history.apps, history.visits, history.oldDays, replaceFrom = from)
    return if (known == null) "Added ${device.name}." else "Updated ${device.name}."
}

/** Visits are split at midnight, so several devices can have one that starts right then. */
private fun tellsDevicesApart(startedAt: Long) = startedAt % (15 * 60_000L) != 0L
private const val SAME_VISITS = 3

// ── CSV, as in the backup files ───────────────────────────────

fun csvQuote(text: String) = "\"" + text.replace(Regex("[\\r\\n]+"), " ").replace("\"", "\"\"") + "\""

/** Quoted only when it has to be. A phone's package name never does, but a program's file name can have a comma. */
fun csvCell(text: String) = if (text.any { it in ",\"\r\n" }) csvQuote(text) else text

fun csvSplit(line: String): List<String> {
    if ('"' !in line) return line.split(',')
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        when {
            ch == '"' && quoted && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            ch == '"' -> quoted = !quoted
            ch == ',' && !quoted -> { cells += cell.toString(); cell.clear() }
            else -> cell.append(ch)
        }
        i++
    }
    return cells + cell.toString()
}

/** Skips the header, then hands over each row. */
private inline fun BufferedReader.csvRows(columns: Int, use: (List<String>) -> Unit) {
    readLine()
    while (true) use(csvSplit(readLine() ?: break).also { require(it.size == columns) })
}
