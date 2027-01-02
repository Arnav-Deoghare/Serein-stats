package com.serein.desktop.data

import com.serein.devices.DeviceDay
import com.serein.devices.DeviceVisit
import com.serein.devices.Span
import com.serein.devices.Use
import com.serein.sync.Month
import com.serein.sync.monthOf
import com.serein.sync.monthRange
import com.serein.sync.monthStart
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class AppRecord(val key: Long, val id: String, val label: String, val path: String?, val counted: Boolean?) {
    val counts get() = counted ?: (id !in NOT_COUNTED)
}

data class AppUse(val app: AppRecord, val millis: Long, val opens: Int)

/** Use on one day, most used app first. */
data class DayUse(val date: LocalDate, val apps: List<AppUse>, val unlocks: Int) {
    val millis = apps.sumOf { it.millis }
}

/** The empty desktop and the parts of Windows or macOS around it, which are like a phone's home screen. */
const val DESKTOP = "desktop"
private val NOT_COUNTED = setOf(DESKTOP, "lockapp.exe", "logonui.exe", "searchhost.exe", "searchapp.exe",
    "startmenuexperiencehost.exe", "shellexperiencehost.exe", "shellhost.exe", "textinputhost.exe",
    "com.apple.loginwindow", "com.apple.ScreenSaver.Engine", "com.apple.dock", "com.apple.Spotlight",
    "com.apple.notificationcenterui", "com.apple.controlcenter")

/**
 * The history on this computer. serein.db has exactly the tables of the Android app (see
 * data/AppDatabase.kt there): `visits` has every visit, `day_totals` adds them up per app and day, and
 * which apps count is decided when reading. What only a computer has, which is where programs are and
 * Serein's settings here, is in windows.db next to it, or mac.db on a Mac.
 *
 * sites.db is a second one with the same tables, where every "app" is a website in a browser, such as
 * "chrome.exe/example.com". That time is part of the browser's own, so it's never added to a day's total.
 */
class Store(file: File?, windows: File? = file?.resolveSibling("windows.db"), private val zone: () -> ZoneId = ZoneId::systemDefault) : VisitSink, AutoCloseable {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite:" + (file?.path ?: ":memory:"))
    private val keys = mutableMapOf<String, Long>()

    init {
        run("ATTACH ? AS windows", windows?.path ?: ":memory:")
        run("PRAGMA main.journal_mode=WAL")
        run("PRAGMA windows.journal_mode=WAL")
        run("PRAGMA main.synchronous=NORMAL")
        run("PRAGMA windows.synchronous=NORMAL")
        run("CREATE TABLE IF NOT EXISTS windows.programs (packageName TEXT NOT NULL PRIMARY KEY, path TEXT)")
        run("CREATE TABLE IF NOT EXISTS windows.settings (name TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)")
        val version = query("PRAGMA main.user_version") { it.getInt(1) }.single()
        // The first Serein for Windows had tables of its own, with a number that the Android app has used too.
        val first = query("SELECT COUNT(*) FROM main.sqlite_master WHERE name = 'settings'") { it.getInt(1) }.single() > 0 &&
            query("SELECT COUNT(*) FROM pragma_table_info('apps') WHERE name = 'path'") { it.getInt(1) }.single() > 0
        when {
            first -> upgrade(file)
            version == 0 -> transaction { createTables() }
            version == 4 -> transaction { upgradeFrom4() }
            else -> check(version == VERSION) { "This history was saved by another version of Serein." }
        }
    }

    private fun createTables() {
        TABLES.forEach { run(it) }
        run("PRAGMA main.user_version=$VERSION")
    }

    /** The same step as MIGRATION_4_5 in the Android app. */
    private fun upgradeFrom4() {
        run("ALTER TABLE main.apps ADD COLUMN `category` TEXT")
        run("ALTER TABLE main.sync_state RENAME TO old_sync_state")
        TABLES.filter { sql -> listOf("sync_state", "checks", "limits").any { "TABLE `$it`" in sql } }.forEach { run(it) }
        run("INSERT INTO main.sync_state (id, readFrom, readAt) SELECT id, readFrom, readAt FROM old_sync_state")
        run("INSERT OR IGNORE INTO main.apps (packageName, label) SELECT packageName, appLabel FROM app_limits WHERE dailyLimitMinutes > 0")
        run("INSERT INTO main.limits (target, fromDay, minutes) SELECT packageName, ?, dailyLimitMinutes FROM app_limits WHERE dailyLimitMinutes > 0", today())
        run("DROP TABLE main.old_sync_state")
        run("DROP TABLE main.app_limits")
        run("PRAGMA main.user_version=$VERSION")
    }

    internal fun today(): Long = LocalDate.now(zone()).toEpochDay()

    /** Moves a history from the first Serein for Windows over. A copy of it as it was stays next to it. */
    private fun upgrade(file: File?) {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))
        if (file != null) run("VACUUM main INTO ?", file.resolveSibling("serein-before-upgrade-$now.db").path)
        // Saved before anything is removed. The two files can't be changed in one step.
        transaction {
            run("INSERT OR REPLACE INTO windows.programs (packageName, path) SELECT packageName, path FROM main.apps")
            run("INSERT OR REPLACE INTO windows.settings (name, value) SELECT name, value FROM main.settings")
        }
        transaction {
            run("DROP INDEX main.index_visits_appId_startedAt")
            listOf("apps", "visits", "unlocks").forEach { run("ALTER TABLE main.$it RENAME TO old_$it") }
            createTables()
            run("INSERT INTO main.apps (id, packageName, label, counted) SELECT id, packageName, label, counted FROM old_apps")
            run("INSERT INTO main.visits (appId, startedAt, endedAt, millis) SELECT appId, startedAt, endedAt, millis FROM old_visits")
            run("INSERT INTO main.unlocks (at) SELECT at FROM old_unlocks")
            listOf("old_apps", "old_visits", "old_unlocks", "settings").forEach { run("DROP TABLE main.$it") }
            run("INSERT INTO main.sync_state (id, readFrom, readAt) SELECT 1, MAX(endedAt), MAX(endedAt) FROM main.visits HAVING COUNT(*) > 0")
            rebuildTotals()
        }
    }

    // ── Recording ─────────────────────────────────────────────

    @Synchronized
    override fun save(app: App, visit: Visit) = transaction {
        putVisit(keyOf(app), visit.startedAt, visit.endedAt, visit.millis)
        rebuildTotals(dateOf(visit.startedAt))
        // On a phone this is how far Android's log was read. Here, it's when something was last recorded.
        run("INSERT OR REPLACE INTO sync_state (id, readFrom, readAt) VALUES (1, ?, ?)", visit.endedAt, visit.endedAt)
    }

    @Synchronized
    override fun unlocked(at: Long) = run("INSERT OR IGNORE INTO unlocks (at) VALUES (?)", at)

    private fun keyOf(app: App): Long = keys.getOrPut(app.id) {
        run("INSERT INTO apps (packageName, label) VALUES (?, ?) ON CONFLICT(packageName) DO UPDATE SET label = excluded.label", app.id, app.label)
        run("INSERT OR REPLACE INTO windows.programs (packageName, path) VALUES (?, ?)", app.id, app.path)
        query("SELECT id FROM apps WHERE packageName = ?", app.id) { it.getLong(1) }.single()
    }

    /** A visit that is already there only ever gets longer. */
    internal fun putVisit(key: Long, startedAt: Long, endedAt: Long, millis: Long) = run(
        "INSERT INTO visits (appId, startedAt, endedAt, millis) VALUES (?, ?, ?, ?) ON CONFLICT(startedAt, appId) DO UPDATE SET endedAt = excluded.endedAt, millis = excluded.millis WHERE excluded.millis > millis",
        key, startedAt, endedAt, millis)

    /** Adds up every day again, such as after a restore. */
    internal fun rebuildTotals() {
        val days = query("SELECT MIN(startedAt), MAX(startedAt) FROM visits") { listOf(it.getLong(1), it.getLong(2)).takeIf { _ -> !it.wasNull() } }
            .single().orEmpty().map(::dateOf) +
            query("SELECT MIN(date), MAX(date) FROM daily_usage") { listOfNotNull(it.getString(1), it.getString(2)) }.single().map(LocalDate::parse)
        run("DELETE FROM day_totals")
        var day = days.minOrNull() ?: return
        while (day <= days.max()) { rebuildTotals(day); day = day.plusDays(1) }
    }

    /** Adds up the visits of one day, by the same rules as the Android app: a day in daily_usage counts where it's higher. */
    private fun rebuildTotals(date: LocalDate) {
        run("DELETE FROM day_totals WHERE day = ?", date.toEpochDay())
        run("""
            INSERT INTO day_totals (day, appId, millis, opens)
            SELECT ?, a.id, MAX(COALESCE(v.millis, 0), COALESCE(d.durationMinutes, 0) * 60000), COALESCE(v.opens, 0)
            FROM apps a
            LEFT JOIN (SELECT appId, SUM(millis) AS millis, SUM(millis >= $SHORTEST_OPEN) AS opens FROM visits
                WHERE startedAt >= ? AND startedAt < ? GROUP BY appId) v ON v.appId = a.id
            LEFT JOIN daily_usage d ON d.packageName = a.packageName AND d.date = ?
            WHERE v.appId IS NOT NULL OR d.date IS NOT NULL""",
            date.toEpochDay(), startOf(date), startOf(date.plusDays(1)), date.toString())
    }

    // ── Reading ───────────────────────────────────────────────

    @Synchronized
    fun apps(): List<AppRecord> = query("SELECT id, a.packageName, label, path, counted FROM apps a LEFT JOIN windows.programs p ON p.packageName = a.packageName ORDER BY id") {
        AppRecord(it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getInt(5).let { n -> if (it.wasNull()) null else n != 0 })
    }

    @Synchronized
    fun setCounted(key: Long, counted: Boolean) = run("UPDATE apps SET counted = ? WHERE id = ?", if (counted) 1 else 0, key)

    @Synchronized
    fun day(date: LocalDate): DayUse {
        val apps = apps().filter { it.counts }.associateBy { it.key }
        val uses = query("SELECT appId, millis, opens FROM day_totals WHERE day = ? AND millis > 0", date.toEpochDay()) {
            Triple(it.getLong(1), it.getLong(2), it.getInt(3))
        }.mapNotNull { (key, millis, opens) -> apps[key]?.let { AppUse(it, millis, opens) } }
        val unlocks = query("SELECT COUNT(*) FROM unlocks WHERE at >= ? AND at < ?", startOf(date), startOf(date.plusDays(1))) { it.getInt(1) }.single()
        return DayUse(date, uses.sortedByDescending { it.millis }, unlocks)
    }

    /** What was used on that day up to [moment]. Null when the history doesn't go back to the start of that day. */
    @Synchronized
    fun usedBy(moment: LocalDateTime): Long? {
        val date = moment.toLocalDate()
        val at = moment.atZone(zone()).toInstant().toEpochMilli()
        val first = query("SELECT MIN(startedAt) FROM visits") { it.getLong(1).takeIf { _ -> !it.wasNull() } }.single()
        if (first == null || startOf(date) <= first) return null
        val counted = apps().filter { it.counts }.map { it.key }.toSet()
        return query("SELECT appId, startedAt, endedAt, millis FROM visits WHERE startedAt >= ? AND startedAt < ?", startOf(date), at) {
            it.getLong(1) to if (it.getLong(3) <= at) it.getLong(4) else it.getLong(4) * (at - it.getLong(2)) / (it.getLong(3) - it.getLong(2))
        }.filter { it.first in counted }.sumOf { it.second }
    }

    /** What counts on this computer from [first] up to, but not including, [end]. */
    @Synchronized
    fun use(first: LocalDate, end: LocalDate): Use {
        val counted = apps().filter { it.counts }.map { it.key }.toSet()
        val total = query("SELECT appId, millis FROM day_totals WHERE day >= ? AND day < ?", first.toEpochDay(), end.toEpochDay()) {
            if (it.getLong(1) in counted) it.getLong(2) else 0
        }.sum()
        val spans = query("SELECT appId, startedAt, endedAt, millis FROM visits WHERE startedAt >= ? AND startedAt < ?", startOf(first), startOf(end)) {
            if (it.getLong(1) in counted) Span(it.getLong(2), it.getLong(3), it.getLong(4)) else null
        }.filterNotNull()
        return Use(spans, maxOf(0, total - spans.sumOf { it.millis }))
    }

    /** Everything in one month, for other devices. */
    @Synchronized
    fun month(month: Int): Month {
        val ids = apps().associate { it.key to it.id }
        val at = monthRange(month)
        val visits = query("SELECT appId, startedAt, endedAt, millis FROM visits WHERE startedAt BETWEEN ? AND ?", at.first, at.last) {
            DeviceVisit(ids.getValue(it.getLong(1)), it.getLong(2), it.getLong(3), it.getLong(4))
        }
        val old = query("SELECT packageName, date, durationMinutes FROM daily_usage WHERE date >= ? AND date < ?", monthStart(month).toString(), monthStart(month + 1).toString()) {
            DeviceDay(it.getString(1), LocalDate.parse(it.getString(2)).toEpochDay(), it.getLong(3) * 60_000)
        }
        return Month(visits, old)
    }

    /** The first and last month with anything in it, and the last moment that was recorded. */
    @Synchronized
    fun months(): Pair<IntRange, Long>? {
        val visits = query("SELECT MIN(startedAt), MAX(startedAt), MAX(endedAt) FROM visits") { row -> (1..3).map { row.getLong(it) }.takeIf { !row.wasNull() } }.single()
        val old = query("SELECT MIN(date), MAX(date) FROM daily_usage") { listOfNotNull(it.getString(1), it.getString(2)) }.single().map { startOf(LocalDate.parse(it)) }
        val ends = visits.orEmpty().take(2).map(::monthOf) + old.map { monthOf(it + 12 * 3_600_000L) }
        return if (ends.isEmpty()) null else ends.min()..ends.max() to (visits?.get(2) ?: old.max())
    }

    /** When each visit between two times started. */
    @Synchronized
    fun starts(from: Long, to: Long): List<Long> = query("SELECT startedAt FROM visits WHERE startedAt BETWEEN ? AND ?", from, to) { it.getLong(1) }

    @Synchronized
    fun firstDay(): LocalDate? = query("SELECT MIN(day) FROM day_totals WHERE millis > 0") { it.getLong(1).takeIf { _ -> !it.wasNull() } }
        .single()?.let(LocalDate::ofEpochDay)

    private fun dateOf(at: Long) = Instant.ofEpochMilli(at).atZone(zone()).toLocalDate()
    private fun startOf(date: LocalDate) = date.atStartOfDay(zone()).toInstant().toEpochMilli()

    // ── Settings ──────────────────────────────────────────────

    @Synchronized
    fun setting(name: String): String? = query("SELECT value FROM windows.settings WHERE name = ?", name) { it.getString(1) }.singleOrNull()

    @Synchronized
    fun setSetting(name: String, value: String) = run("INSERT OR REPLACE INTO windows.settings (name, value) VALUES (?, ?)", name, value)

    /** A rule that was never changed has its usual value. */
    fun pauseRules(): PauseRules {
        val usual = PauseRules()
        fun yes(name: String, otherwise: Boolean) = setting(name)?.let { it == "yes" } ?: otherwise
        return PauseRules(
            idleMinutes = when (val minutes = setting("pause_idle_minutes")) {
                "never" -> null
                else -> minutes?.toIntOrNull()?.takeIf { it > 0 } ?: usual.idleMinutes
            },
            watchingCounts = yes("watching_counts", usual.watchingCounts),
            whenLocked = yes("pause_locked", usual.whenLocked),
            whenDisplayOff = yes("pause_display_off", usual.whenDisplayOff),
        )
    }

    fun setPauseRules(rules: PauseRules) = transaction {
        fun put(name: String, on: Boolean) = setSetting(name, if (on) "yes" else "no")
        setSetting("pause_idle_minutes", rules.idleMinutes?.toString() ?: "never")
        put("watching_counts", rules.watchingCounts)
        put("pause_locked", rules.whenLocked)
        put("pause_display_off", rules.whenDisplayOff)
    }

    // ── SQL ───────────────────────────────────────────────────

    /** All of [work] or, if it fails, none of it. */
    @Synchronized
    fun <T> transaction(work: () -> T): T {
        db.autoCommit = false
        try {
            return work().also { db.commit() }
        } catch (e: Throwable) {
            db.rollback()
            keys.clear()
            throw e
        } finally {
            db.autoCommit = true
        }
    }

    internal fun run(sql: String, vararg values: Any?) {
        db.prepareStatement(sql).use { it.fill(values); it.execute() }
    }

    internal fun <T> query(sql: String, vararg values: Any?, read: (ResultSet) -> T): List<T> =
        db.prepareStatement(sql).use { statement ->
            statement.fill(values)
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(read(rows)) } }
        }

    private fun PreparedStatement.fill(values: Array<out Any?>) = values.forEachIndexed { i, value -> setObject(i + 1, value) }

    @Synchronized
    override fun close() = db.close()

    internal companion object {
        /** The Android app's version number and tables. Change them together with AppDatabase.kt there, and add a step in init. */
        const val VERSION = 5
        val TABLES = listOf(
            "CREATE TABLE `apps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `packageName` TEXT NOT NULL, `label` TEXT NOT NULL, `counted` INTEGER, `category` TEXT)",
            "CREATE UNIQUE INDEX `index_apps_packageName` ON `apps` (`packageName`)",
            "CREATE TABLE `visits` (`appId` INTEGER NOT NULL, `startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, `millis` INTEGER NOT NULL, PRIMARY KEY(`startedAt`, `appId`))",
            "CREATE INDEX `index_visits_appId_startedAt` ON `visits` (`appId`, `startedAt`)",
            "CREATE TABLE `day_totals` (`day` INTEGER NOT NULL, `appId` INTEGER NOT NULL, `millis` INTEGER NOT NULL, `opens` INTEGER NOT NULL, PRIMARY KEY(`day`, `appId`))",
            "CREATE INDEX `index_day_totals_appId_day` ON `day_totals` (`appId`, `day`)",
            "CREATE TABLE `unlocks` (`at` INTEGER NOT NULL, PRIMARY KEY(`at`))",
            "CREATE TABLE `sync_state` (`id` INTEGER NOT NULL, `readFrom` INTEGER NOT NULL, `readAt` INTEGER, `checksFrom` INTEGER, PRIMARY KEY(`id`))",
            "CREATE TABLE `gaps` (`startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, PRIMARY KEY(`startedAt`))",
            "CREATE TABLE `daily_usage` (`date` TEXT NOT NULL, `packageName` TEXT NOT NULL, `appLabel` TEXT NOT NULL, `durationMinutes` INTEGER NOT NULL, `recordedAt` INTEGER NOT NULL, PRIMARY KEY(`date`, `packageName`))",
            "CREATE TABLE `checks` (`at` INTEGER NOT NULL, PRIMARY KEY(`at`))",
            "CREATE TABLE `limits` (`target` TEXT NOT NULL, `fromDay` INTEGER NOT NULL, `minutes` INTEGER NOT NULL, PRIMARY KEY(`target`, `fromDay`))",
        )
        /** A shorter visit adds its time, but doesn't count as opening the app. The same as on the phone. */
        private const val SHORTEST_OPEN = 1_000
    }
}
