package com.serein.sync

import com.serein.devices.DeviceApp
import com.serein.devices.DeviceDay
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceVisit
import com.serein.devices.csvCell
import com.serein.devices.csvQuote
import com.serein.devices.csvSplit
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

// What is inside the files, before they're sealed. Months are counted from January 1970 and go by UTC,
// so they're the same months on every device, wherever it is.

fun monthOf(at: Long): Int = Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).let { it.year * 12 + it.monthValue - 1 - 1970 * 12 }
fun monthStart(month: Int): LocalDate = LocalDate.of(1970, 1, 1).plusMonths(month.toLong())
fun monthRange(month: Int): LongRange =
    monthStart(month).toEpochDay() * DAY until monthStart(month + 1).toEpochDay() * DAY
private const val DAY = 24 * 3_600_000L

class Month(val visits: List<DeviceVisit>, val oldDays: List<DeviceDay>) {
    /** Always in the same order, so the same month always gives the same file. */
    internal fun write(): ByteArray = buildString {
        append("serein-month,$FORMAT\n")
        visits.sortedWith(compareBy({ it.startedAt }, { it.app })).forEach { append("v,${csvCell(it.app)},${it.startedAt},${it.endedAt},${it.millis}\n") }
        oldDays.sortedWith(compareBy({ it.day }, { it.app })).forEach { append("o,${csvCell(it.app)},${it.day},${it.millis}\n") }
    }.toByteArray()

    companion object {
        internal fun read(data: ByteArray): Month {
            val visits = ArrayList<DeviceVisit>()
            val oldDays = ArrayList<DeviceDay>()
            lines(data, "serein-month").forEach { row ->
                when (row[0]) {
                    "v" -> visits += DeviceVisit(row[1], row[2].toLong(), row[3].toLong(), row[4].toLong())
                        .also { require(it.startedAt >= 0 && it.endedAt > it.startedAt && it.millis in 0..it.endedAt - it.startedAt) }
                    "o" -> oldDays += DeviceDay(row[1], row[2].toLong(), row[3].toLong())
                }
            }
            return Month(visits, oldDays)
        }
    }
}

/** What a device says about itself. [months] has the name of the file with each month. The highest [revision] is the newest. */
internal class About(val id: String, val revision: Long, val name: String, val kind: DeviceKind, val asOf: Long, val apps: List<DeviceApp>, val months: Map<Int, String>) {
    fun write(): ByteArray = buildString {
        append("serein-device,$FORMAT\n")
        append("device,${csvCell(id)},$revision,${csvQuote(name)},${kind.name},$asOf\n")
        apps.forEach { append("app,${csvCell(it.id)},${csvQuote(it.name)},${it.counted}\n") }
        months.toSortedMap().forEach { (month, file) -> append("month,$month,$file\n") }
    }.toByteArray()

    companion object {
        fun read(data: ByteArray): About {
            var about: List<String>? = null
            val apps = ArrayList<DeviceApp>()
            val months = HashMap<Int, String>()
            lines(data, "serein-device").forEach { row ->
                when (row[0]) {
                    "device" -> about = row
                    "app" -> apps += DeviceApp(row[1], row[2], row[3].toBooleanStrict())
                    "month" -> months[row[1].toInt()] = row[2]
                }
            }
            val (_, id, revision, name, kind) = requireNotNull(about)
            return About(id, revision.toLong(), name.trim().take(60).ifEmpty { "Device" },
                DeviceKind.values().firstOrNull { it.name == kind } ?: DeviceKind.COMPUTER, about!![5].toLong(), apps, months)
        }
    }
}

/** A device here has a newer Serein, with files that this one can't read. */
class NewerVersion : Exception("Update Serein here to keep syncing.")

private const val FORMAT = 1

private fun lines(data: ByteArray, title: String): Sequence<List<String>> {
    val all = String(data).trimEnd('\n').split('\n')
    val (found, format) = all[0].split(',')
    require(found == title)
    if (format.toInt() > FORMAT) throw NewerVersion()
    return all.asSequence().drop(1).map(::csvSplit)
}

internal fun pack(data: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(data) } }.toByteArray()
internal fun unpack(data: ByteArray): ByteArray = GZIPInputStream(data.inputStream()).use { it.readBytes() }
