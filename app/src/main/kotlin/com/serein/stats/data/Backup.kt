package com.serein.stats.data

import android.content.Context
import androidx.room.withTransaction
import com.serein.devices.COMPUTER_BACKUP
import com.serein.devices.PHONE_BACKUP
import com.serein.devices.countedCsv
import com.serein.devices.csvQuote
import com.serein.devices.csvSplit
import com.serein.devices.deviceCsv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Thrown when a file isn't a backup that this version can read. */
class BackupException(message: String) : Exception(message)

/**
 * The whole history as a zip of CSV files, which also open in a spreadsheet. Times are milliseconds
 * since 1970 (UTC). Restoring adds to what is already saved, and never makes anything smaller.
 */
object Backup {
    private const val FORMAT = 1
    private const val PAGE = 5_000

    class Summary(val visits: Int, val firstDay: LocalDate?)

    suspend fun write(ctx: Context, out: OutputStream): Summary = withContext(Dispatchers.IO) {
        val db = AppDatabase.get(ctx)
        val dao = db.usageDao()
        db.withTransaction {
            ZipOutputStream(out.buffered()).use { zip ->
                val writer = zip.bufferedWriter()
                suspend fun file(name: String, content: suspend (line: (String) -> Unit) -> Unit) {
                    zip.putNextEntry(ZipEntry(name))
                    content { writer.write(it); writer.write("\n") }
                    writer.flush()
                    zip.closeEntry()
                }

                file("serein.txt") { line -> line(PHONE_BACKUP); line("$FORMAT") }
                file("device.csv") { line -> deviceCsv(thisDeviceName(ctx), thisDeviceKind(ctx), System.currentTimeMillis()).forEach(line) }
                file("identity.csv") { line -> OtherDevices.identity(ctx).forEach(line) }
                file("apps.csv") { line ->
                    line("id,package,name,counted")
                    dao.apps().forEach { line("${it.id},${it.packageName},${csvQuote(it.label)},${it.counted ?: ""}") }
                }
                // Which apps are home screens is only known on this phone, so it's written down for other devices.
                file("counted.csv") { line -> countedCsv(UsageHelper.whatCounts(ctx)).forEach(line) }
                var visits = 0
                file("visits.csv") { line ->
                    line("app_id,started_at,ended_at,on_screen_ms")
                    var page = dao.visitsAfter(-1, -1, PAGE)
                    while (page.isNotEmpty()) {
                        page.forEach { line("${it.appId},${it.startedAt},${it.endedAt},${it.millis}") }
                        visits += page.size
                        page = dao.visitsAfter(page.last().startedAt, page.last().appId, PAGE)
                    }
                }
                file("unlocks.csv") { line ->
                    line("at")
                    var page = dao.unlocksAfter(-1, PAGE)
                    while (page.isNotEmpty()) {
                        page.forEach { line("$it") }
                        page = dao.unlocksAfter(page.last(), PAGE)
                    }
                }
                file("older_days.csv") { line ->
                    line("date,package,name,minutes")
                    dao.oldDays("0000", "9999").forEach {
                        line("${it.date},${it.packageName},${csvQuote(it.appLabel)},${it.durationMinutes}")
                    }
                }
                // Files that older versions of Serein don't know, and skip.
                file("checks.csv") { line ->
                    line("at")
                    var page = dao.checksAfter(-1, PAGE)
                    while (page.isNotEmpty()) {
                        page.forEach { line("$it") }
                        page = dao.checksAfter(page.last(), PAGE)
                    }
                }
                file("categories.csv") { line ->
                    line("package,category")
                    dao.apps().forEach { if (it.category != null) line("${it.packageName},${it.category}") }
                }
                file("limits.csv") { line ->
                    line("package_or_group,from,minutes_a_day")
                    dao.limits().forEach { line("${it.target},${LocalDate.ofEpochDay(it.fromDay)},${it.minutes}") }
                }
                file("gaps.csv") { line ->
                    line("started_at,ended_at")
                    dao.gaps().forEach { line("${it.startedAt},${it.endedAt}") }
                }
                file("timers.csv") { line ->
                    line("package,name,minutes_a_day")
                    // The timers set now, for older versions. limits.csv has them too, and more.
                    val names = dao.apps().associate { it.packageName to it.label }
                    dao.limits().associateBy { it.target }.values.filter { it.minutes > 0 && !it.target.startsWith("@") }
                        .forEach { line("${it.target},${csvQuote(names[it.target] ?: it.target)},${it.minutes}") }
                }
                // Written last, so a backup that was cut short can be told apart.
                file("end.txt") { line -> line("$visits") }
                Summary(visits, firstDay(dao))
            }
        }
    }

    /** Adds the backup to the saved history. A file that turns out to be damaged changes nothing. */
    suspend fun restore(ctx: Context, input: InputStream): Summary = withContext(Dispatchers.IO) {
        val db = AppDatabase.get(ctx)
        val dao = db.usageDao()
        try {
            db.withTransaction {
                val ids = mutableMapOf<Long, Long>()   // id in the backup to id here
                var visits = 0
                var expected: Int? = null
                var recognised = false
                ZipInputStream(input.buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val reader = zip.bufferedReader()
                        if (entry.name == "serein.txt") {
                            val title = reader.readLine()
                            if (title == COMPUTER_BACKUP) throw BackupException("This backup is from a computer, so it can't be restored on a phone. You can add it under Home > All devices.")
                            if (title != PHONE_BACKUP) break
                            if (reader.readLine().toInt() > FORMAT) throw BackupException("This backup is from a newer version of Serein. Update Serein first.")
                            recognised = true
                            continue
                        }
                        if (!recognised) break
                        when (entry.name) {
                            "apps.csv" -> reader.rows(4) { page -> page.forEach { ids[it[0].toLong()] = restoreApp(dao, it) } }
                            "visits.csv" -> reader.rows(4) { page ->
                                restoreVisits(dao, page.map { visit(it, ids) })
                                visits += page.size
                            }
                            "unlocks.csv" -> reader.rows(1) { page -> dao.addUnlocks(page.map { Unlock(it[0].toLong()) }) }
                            "older_days.csv" -> reader.rows(4) { page -> restoreOldDays(dao, page) }
                            "gaps.csv" -> reader.rows(2) { page ->
                                dao.addGaps(page.map { row -> Gap(row[0].toLong(), row[1].toLong()).also { require(it.endedAt > it.startedAt) } })
                            }
                            "checks.csv" -> reader.rows(1) { page -> dao.addChecks(page.map { ScreenCheck(it[0].toLong()) }) }
                            // What was chosen on this phone stays, and so does a category from a newer version.
                            "categories.csv" -> reader.rows(2) { page ->
                                val here = dao.apps().associateBy { it.packageName }
                                page.forEach { (name, category) -> here[name]?.takeIf { it.category == null }?.let { dao.setCategory(it.id, category) } }
                            }
                            "limits.csv" -> reader.rows(3) { page ->
                                restoreLimits(dao, page.map { Limit(it[0], LocalDate.parse(it[1]).toEpochDay(), it[2].toInt().also { m -> require(m in 0..1439) }) })
                            }
                            // From before limits.csv. Without the day they were set, they apply from today on.
                            "timers.csv" -> reader.rows(3) { page ->
                                page.forEach { dao.addApp(AppRecord(packageName = it[0], label = it[1])) }
                                val known = dao.limits().map { it.target }.toSet()
                                page.filter { it[0] !in known }.forEach {
                                    dao.setLimit(Limit(it[0], LocalDate.now().toEpochDay(), it[2].toInt().also { m -> require(m in 1..1439) }))
                                }
                            }
                            "end.txt" -> expected = reader.readLine().toInt()
                        }
                    }
                }
                if (!recognised) throw BackupException("This isn't a Serein backup.")
                if (expected != visits) throw BackupException("This backup is damaged or incomplete, so nothing was restored.")

                val first = firstDay(dao)
                if (first != null) UsageHelper.rebuildTotals(ctx, first, lastDay(dao) ?: first)
                Summary(visits, first)
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("This backup is damaged or incomplete, so nothing was restored.")
        }
    }

    private suspend fun restoreApp(dao: UsageDao, row: List<String>): Long {
        val counted = row[3].toBooleanStrictOrNull()
        val added = dao.addApp(AppRecord(packageName = row[1], label = row[2], counted = counted))
        if (added > 0) return added
        val here = dao.apps().first { it.packageName == row[1] }
        if (here.counted == null && counted != null) dao.setCounted(here.id, counted)
        return here.id
    }

    /** A limit set on this phone stays as it is, so only what applied before the first one here is added. */
    private suspend fun restoreLimits(dao: UsageDao, limits: List<Limit>) {
        val first = dao.limits().groupBy { it.target }.mapValues { (_, here) -> here.minOf { it.fromDay } }
        limits.filter { it.fromDay < (first[it.target] ?: Long.MAX_VALUE) }.forEach { dao.setLimit(it) }
    }

    private fun visit(row: List<String>, ids: Map<Long, Long>): Visit {
        val visit = Visit(ids.getValue(row[0].toLong()), row[1].toLong(), row[2].toLong(), row[3].toLong())
        require(visit.startedAt >= 0 && visit.endedAt > visit.startedAt && visit.millis in 0..visit.endedAt - visit.startedAt)
        return visit
    }

    private suspend fun restoreVisits(dao: UsageDao, visits: List<Visit>) {
        dao.addVisits(visits).forEachIndexed { i, added ->
            // Already here. The one that was still running when the backup was made can be longer now.
            if (added < 0) visits[i].let { dao.extendVisit(it.appId, it.startedAt, it.endedAt, it.millis) }
        }
    }

    private suspend fun restoreOldDays(dao: UsageDao, rows: List<List<String>>) {
        val days = rows.map { DailyUsage(LocalDate.parse(it[0]).toString(), it[1], it[2], it[3].toLong()) }
        days.distinctBy { it.packageName }.forEach { dao.addApp(AppRecord(packageName = it.packageName, label = it.appLabel)) }
        dao.addOldDays(days).forEachIndexed { i, added ->
            if (added < 0) days[i].let { dao.raiseOldDay(it.date, it.packageName, it.durationMinutes) }
        }
    }

    private fun dateOf(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    private suspend fun firstDay(dao: UsageDao) =
        listOfNotNull(dao.firstVisit()?.let(::dateOf), dao.firstOldDay()?.let(LocalDate::parse)).minOrNull()
    private suspend fun lastDay(dao: UsageDao) =
        listOfNotNull(dao.lastVisit()?.let(::dateOf), dao.lastOldDay()?.let(LocalDate::parse)).maxOrNull()

    // ── CSV ───────────────────────────────────────────────────

    /** Skips the header, then hands over the rows a page at a time. */
    private suspend fun BufferedReader.rows(columns: Int, use: suspend (List<List<String>>) -> Unit) {
        readLine()
        val page = ArrayList<List<String>>(PAGE)
        while (true) {
            val line = readLine() ?: break
            page += csvSplit(line).also { require(it.size == columns) }
            if (page.size == PAGE) { use(page); page.clear() }
        }
        if (page.isNotEmpty()) use(page)
    }
}
