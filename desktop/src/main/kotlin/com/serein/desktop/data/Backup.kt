package com.serein.desktop.data

import com.serein.devices.COMPUTER_BACKUP
import com.serein.devices.DeviceKind
import com.serein.devices.DeviceStore
import com.serein.devices.PHONE_BACKUP
import com.serein.devices.countedCsv
import com.serein.devices.csvCell
import com.serein.devices.csvQuote
import com.serein.devices.csvSplit
import com.serein.devices.deviceCsv
import com.serein.devices.identityCsv
import java.io.BufferedReader
import com.serein.desktop.onMac
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Thrown when a file isn't a backup that this version can read. */
class BackupException(message: String) : Exception(message)

/**
 * The whole history as a zip of CSV files, laid out like the Android app's backup. The first line is
 * different on purpose: the phone adds a backup to its own history, so it must refuse a computer's.
 * Two more files have the time per website. Restoring adds to what is already saved, and never makes anything smaller.
 */
object Backup {
    private const val FORMAT = 1

    /** Returns how many visits were written. [devices] knows this computer's id. */
    fun write(store: Store, sites: Store, out: OutputStream, mac: Boolean = onMac, devices: DeviceStore? = null): Int = store.transaction { sites.transaction {
        ZipOutputStream(out.buffered()).use { zip ->
            val writer = zip.bufferedWriter()
            fun file(name: String, lines: Sequence<String>) {
                zip.putNextEntry(ZipEntry(name))
                lines.forEach { writer.write(it); writer.write("\n") }
                writer.flush()
                zip.closeEntry()
            }
            fun visitsIn(store: Store) = store.query("SELECT appId, startedAt, endedAt, millis FROM visits ORDER BY startedAt, appId") {
                "${it.getLong(1)},${it.getLong(2)},${it.getLong(3)},${it.getLong(4)}"
            }
            val visits = visitsIn(store)
            val siteVisits = visitsIn(sites)
            file("serein.txt", sequenceOf(COMPUTER_BACKUP, "$FORMAT", if (mac) "mac" else "windows"))
            file("device.csv", deviceCsv(computerName(), DeviceKind.COMPUTER, System.currentTimeMillis()))
            if (devices != null) file("identity.csv", identityCsv(devices.ownId, devices.nextRevision()))
            file("apps.csv", sequenceOf("id,package,name,counted") +
                store.apps().asSequence().map { "${it.key},${csvCell(it.id)},${csvQuote(it.label)},${it.counted ?: ""}" })
            file("counted.csv", countedCsv(store.apps().map { it.id to it.counts }))
            file("visits.csv", sequenceOf("app_id,started_at,ended_at,on_screen_ms") + visits)
            file("unlocks.csv", sequenceOf("at") + store.query("SELECT at FROM unlocks ORDER BY at") { "${it.getLong(1)}" })
            file("older_days.csv", sequenceOf("date,package,name,minutes") +
                store.query("SELECT date, packageName, appLabel, durationMinutes FROM daily_usage ORDER BY date, packageName") {
                    "${it.getString(1)},${csvCell(it.getString(2))},${csvQuote(it.getString(3))},${it.getLong(4)}"
                })
            // Categories, limits and checks can't be set on a computer yet, but its history has a place for them.
            file("checks.csv", sequenceOf("at") + store.query("SELECT at FROM checks ORDER BY at") { "${it.getLong(1)}" })
            file("categories.csv", sequenceOf("package,category") +
                store.query("SELECT packageName, category FROM apps WHERE category IS NOT NULL ORDER BY id") { "${csvCell(it.getString(1))},${it.getString(2)}" })
            file("limits.csv", sequenceOf("package_or_group,from,minutes_a_day") +
                store.query("SELECT target, fromDay, minutes FROM limits ORDER BY fromDay, target") {
                    "${csvCell(it.getString(1))},${LocalDate.ofEpochDay(it.getLong(2))},${it.getInt(3)}"
                })
            file("gaps.csv", sequenceOf("started_at,ended_at") +
                store.query("SELECT startedAt, endedAt FROM gaps ORDER BY startedAt") { "${it.getLong(1)},${it.getLong(2)}" })
            file("timers.csv", sequenceOf("package,name,minutes_a_day") +
                store.query("SELECT target, COALESCE(label, target), minutes FROM limits l LEFT JOIN apps ON packageName = target WHERE minutes > 0 AND target NOT LIKE '@%' AND fromDay = (SELECT MAX(fromDay) FROM limits WHERE target = l.target)") {
                    "${csvCell(it.getString(1))},${csvQuote(it.getString(2))},${it.getInt(3)}"
                })
            file("sites.csv", sequenceOf("id,browser_and_site,name") +
                sites.apps().asSequence().map { "${it.key},${csvCell(it.id)},${csvQuote(it.label)}" })
            file("site_visits.csv", sequenceOf("site_id,started_at,ended_at,on_screen_ms") + siteVisits)
            // Written last, so a backup that was cut short can be told apart.
            file("end.txt", sequenceOf("${visits.size}", "${siteVisits.size}"))
            visits.size
        }
    } }

    /** Adds the backup to the saved history. A file that turns out to be damaged changes nothing. */
    fun restore(store: Store, sites: Store, input: InputStream, mac: Boolean = onMac): Int = try {
        store.transaction { sites.transaction {
            val keys = mutableMapOf<Long, Long>()   // key in the backup to key here
            val siteKeys = mutableMapOf<Long, Long>()
            var visits = 0
            var siteVisits = 0
            var expected: Int? = null
            var expectedSites = 0
            var recognised = false
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val reader = zip.bufferedReader()
                    if (entry.name == "serein.txt") {
                        val title = reader.readLine()
                        if (title == PHONE_BACKUP) throw BackupException("This backup is from your phone. This computer keeps its own history, so it can't be restored here. You can add it under Home > All devices.")
                        if (title != COMPUTER_BACKUP) break
                        if (reader.readLine().toInt() > FORMAT) throw BackupException("This backup is from a newer version of Serein. Update Serein first.")
                        // Backups from before Serein for Mac have no third line.
                        val fromMac = reader.readLine() == "mac"
                        if (fromMac != mac) throw BackupException("This backup is from a ${if (fromMac) "Mac" else "Windows PC"}, so it can't be restored here. You can add it under Home > All devices.")
                        recognised = true
                        continue
                    }
                    if (!recognised) break
                    when (entry.name) {
                        "apps.csv" -> reader.rows(4) { keys[it[0].toLong()] = restoreApp(store, it) }
                        "visits.csv" -> reader.rows(4) { restoreVisit(store, keys, it); visits++ }
                        "sites.csv" -> reader.rows(3) { siteKeys[it[0].toLong()] = restoreApp(sites, it + "") }
                        "site_visits.csv" -> reader.rows(4) { restoreVisit(sites, siteKeys, it); siteVisits++ }
                        "unlocks.csv" -> reader.rows(1) { store.unlocked(it[0].toLong()) }
                        "older_days.csv" -> reader.rows(4) { restoreOldDay(store, it) }
                        "gaps.csv" -> reader.rows(2) { row ->
                            val (start, end) = row.map { it.toLong() }
                            require(end > start)
                            store.run("INSERT OR IGNORE INTO gaps (startedAt, endedAt) VALUES (?, ?)", start, end)
                        }
                        "checks.csv" -> reader.rows(1) { store.run("INSERT OR IGNORE INTO checks (at) VALUES (?)", it[0].toLong()) }
                        // What was chosen here stays as it is, and so does a limit that is already set.
                        "categories.csv" -> reader.rows(2) {
                            store.run("UPDATE apps SET category = ? WHERE packageName = ? AND category IS NULL", it[1], it[0])
                        }
                        "limits.csv" -> {
                            val first = store.query("SELECT target, MIN(fromDay) FROM limits GROUP BY target") { it.getString(1) to it.getLong(2) }.toMap()
                            reader.rows(3) { (target, from, minutes) ->
                                val day = LocalDate.parse(from).toEpochDay()
                                require(minutes.toInt() in 0..1439)
                                if (day < (first[target] ?: Long.MAX_VALUE)) store.run("INSERT OR REPLACE INTO limits (target, fromDay, minutes) VALUES (?, ?, ?)", target, day, minutes.toInt())
                            }
                        }
                        // From before limits.csv. Without the day they were set, they apply from today on.
                        "timers.csv" -> reader.rows(3) {
                            require(it[2].toInt() in 1..1439)
                            store.run("INSERT OR IGNORE INTO apps (packageName, label) VALUES (?, ?)", it[0], it[1])
                            store.run("INSERT INTO limits (target, fromDay, minutes) SELECT ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM limits WHERE target = ?)",
                                it[0], store.today(), it[2].toInt(), it[0])
                        }
                        "end.txt" -> {
                            expected = reader.readLine().toInt()
                            expectedSites = reader.readLine()?.toInt() ?: 0   // backups from before websites have one line
                        }
                    }
                }
            }
            if (!recognised) throw BackupException("This isn't a Serein backup.")
            if (expected != visits || expectedSites != siteVisits) throw BackupException("This backup is damaged or incomplete, so nothing was restored.")
            store.rebuildTotals()
            sites.rebuildTotals()
            visits
        } }
    } catch (e: BackupException) {
        throw e
    } catch (e: Exception) {
        throw BackupException("This backup is damaged or incomplete, so nothing was restored.")
    }

    private fun restoreVisit(store: Store, keys: Map<Long, Long>, row: List<String>) {
        val (start, end, millis) = row.drop(1).map { it.toLong() }
        require(start >= 0 && end > start && millis in 0..end - start)
        store.putVisit(keys.getValue(row[0].toLong()), start, end, millis)
    }

    private fun restoreApp(store: Store, row: List<String>): Long {
        val counted = row[3].toBooleanStrictOrNull()?.let { if (it) 1 else 0 }
        store.run("INSERT INTO apps (packageName, label, counted) VALUES (?, ?, ?) ON CONFLICT(packageName) DO UPDATE SET counted = COALESCE(counted, excluded.counted)",
            row[1], row[2], counted)
        return store.query("SELECT id FROM apps WHERE packageName = ?", row[1]) { it.getLong(1) }.single()
    }

    private fun restoreOldDay(store: Store, row: List<String>) {
        store.run("INSERT OR IGNORE INTO apps (packageName, label) VALUES (?, ?)", row[1], row[2])
        store.run("INSERT INTO daily_usage (date, packageName, appLabel, durationMinutes, recordedAt) VALUES (?, ?, ?, ?, ?) ON CONFLICT(date, packageName) DO UPDATE SET durationMinutes = MAX(durationMinutes, excluded.durationMinutes)",
            LocalDate.parse(row[0]).toString(), row[1], row[2], row[3].toLong(), System.currentTimeMillis())
    }

    // ── CSV ───────────────────────────────────────────────────

    /** Skips the header, then hands over each row. */
    private fun BufferedReader.rows(columns: Int, use: (List<String>) -> Unit) {
        readLine()
        while (true) use(csvSplit(readLine() ?: break).also { require(it.size == columns) })
    }
}
