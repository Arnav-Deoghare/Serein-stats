package com.serein.devices

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

enum class DeviceKind { PHONE, TABLET, COMPUTER, TV }

/** Another device whose history was brought here. Nothing is known about it after [asOf]. */
class Device(val id: String, val name: String, val kind: DeviceKind, val asOf: Long)

/** The id of an iPad whose history the Mac gets from Apple, without a backup file. */
const val IPAD_FROM_MAC = "ipad-from-mac"

/** [counted] is whether that device adds this app to its screen time. */
class DeviceApp(val id: String, val name: String, val counted: Boolean)

class DeviceVisit(val app: String, val startedAt: Long, val endedAt: Long, val millis: Long)

/** An app's total for a day that was saved without times. [day] is days since 1970-01-01. */
class DeviceDay(val app: String, val day: Long, val millis: Long)

/** The few things DeviceStore needs from a database, which Android and computers each do their own way. */
interface Sql : AutoCloseable {
    fun run(sql: String, vararg values: Any?)
    /** Columns count from 0. */
    fun <T> rows(sql: String, vararg values: Any?, read: (Row) -> T): List<T>
    /** All of [work] or, if it fails, none of it. */
    fun <T> transaction(work: () -> T): T

    interface Row {
        fun long(column: Int): Long
        fun text(column: Int): String
    }
}

/**
 * The history of other devices, in devices.db. It's kept apart from serein.db, so what this device
 * recorded itself never mixes with the rest. Times are milliseconds since 1970 (UTC).
 * On Android, this file is left out of the phone's own backup.
 */
class DeviceStore(private val db: Sql, private val zone: () -> ZoneId = ZoneId::systemDefault) : AutoCloseable {
    init {
        db.run("CREATE TABLE IF NOT EXISTS devices (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, asOf INTEGER NOT NULL)")
        // `key` stands for an app on one device, so the long table stays small.
        db.run("CREATE TABLE IF NOT EXISTS apps (`key` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, device TEXT NOT NULL, app TEXT NOT NULL, name TEXT NOT NULL, counted INTEGER NOT NULL, UNIQUE(device, app))")
        db.run("CREATE TABLE IF NOT EXISTS visits (`key` INTEGER NOT NULL, startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, millis INTEGER NOT NULL, PRIMARY KEY(startedAt, `key`))")
        db.run("CREATE TABLE IF NOT EXISTS old_days (`key` INTEGER NOT NULL, day INTEGER NOT NULL, millis INTEGER NOT NULL, PRIMARY KEY(day, `key`))")
        // `self` is about this device, and isn't a device in the list. A device in `revisions` has an id that it chose itself.
        db.run("CREATE TABLE IF NOT EXISTS self (name TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)")
        db.run("CREATE TABLE IF NOT EXISTS revisions (device TEXT NOT NULL PRIMARY KEY, revision INTEGER NOT NULL)")
        // For sync: which month files were sent or read, and which devices were removed (1) or wanted back (0).
        db.run("CREATE TABLE IF NOT EXISTS parts (device TEXT NOT NULL, month INTEGER NOT NULL, file TEXT NOT NULL, print TEXT NOT NULL, PRIMARY KEY(device, month))")
        db.run("CREATE TABLE IF NOT EXISTS removals (device TEXT NOT NULL PRIMARY KEY, removed INTEGER NOT NULL)")
    }

    // ── This device ───────────────────────────────────────────

    @Synchronized
    fun self(name: String): String? = db.rows("SELECT value FROM self WHERE name = ?", name) { it.text(0) }.singleOrNull()

    @Synchronized
    fun setSelf(name: String, value: String?) =
        if (value == null) db.run("DELETE FROM self WHERE name = ?", name) else db.run("INSERT OR REPLACE INTO self (name, value) VALUES (?, ?)", name, value)

    /**
     * Random, and made once for each time Serein is installed. It's in this file because neither a backup
     * nor Android's move to a new phone copies it, so no two devices ever share one.
     */
    val ownId: String
        @Synchronized get() = self("id") ?: UUID.randomUUID().toString().also { setSelf("id", it) }

    /** Counts what this device hands out, so that the newest is known without trusting any clock. */
    @Synchronized
    fun nextRevision(above: Long = 0): Long = (maxOf(self("revision")?.toLong() ?: 0, above) + 1).also { setSelf("revision", it.toString()) }

    // ── Other devices ─────────────────────────────────────────

    @Synchronized
    fun devices(): List<Device> = db.rows("SELECT id, name, kind, asOf FROM devices ORDER BY name, id") { row ->
        // A kind from a newer version is still a device.
        Device(row.text(0), row.text(1), DeviceKind.values().firstOrNull { it.name == row.text(2) } ?: DeviceKind.COMPUTER, row.long(3))
    }

    /**
     * Adds [visits] to what is saved for [device], which is created if it's new. A visit that is already
     * there only ever gets longer. With [replaceDays], each day that [visits] has anything on is replaced, and
     * the other days stay: a device that lost some of its history doesn't take it away here too.
     */
    @Synchronized
    fun add(device: Device, apps: List<DeviceApp>, visits: List<DeviceVisit>, oldDays: List<DeviceDay> = emptyList(), replaceDays: Boolean = false) =
        db.transaction { put(device, apps, visits, oldDays, replaceDays) }

    private fun put(device: Device, apps: List<DeviceApp>, visits: List<DeviceVisit>, oldDays: List<DeviceDay>, replaceDays: Boolean) {
        db.run("INSERT OR REPLACE INTO devices (id, name, kind, asOf) VALUES (?, ?, ?, ?)", device.id, device.name, device.kind.name, device.asOf)
        apps.forEach {
            db.run("INSERT OR IGNORE INTO apps (device, app, name, counted) VALUES (?, ?, ?, ?)", device.id, it.id, it.name, 0L)
            db.run("UPDATE apps SET name = ?, counted = ? WHERE device = ? AND app = ?", it.name, if (it.counted) 1L else 0L, device.id, it.id)
        }
        val keys = db.rows("SELECT app, `key` FROM apps WHERE device = ?", device.id) { it.text(0) to it.long(1) }.toMap()
        // Days by UTC, which are the same wherever the two devices are.
        if (replaceDays) visits.map { it.startedAt / DAY }.distinct().forEach {
            db.run("DELETE FROM visits WHERE startedAt >= ? AND startedAt < ? AND `key` IN (SELECT `key` FROM apps WHERE device = ?)", it * DAY, (it + 1) * DAY, device.id)
        }
        visits.forEach {
            val key = keys.getValue(it.app)
            db.run("INSERT OR IGNORE INTO visits (`key`, startedAt, endedAt, millis) VALUES (?, ?, ?, ?)", key, it.startedAt, it.endedAt, it.millis)
            if (!replaceDays) db.run("UPDATE visits SET endedAt = ?, millis = ? WHERE startedAt = ? AND `key` = ? AND millis < ?", it.endedAt, it.millis, it.startedAt, key, it.millis)
        }
        oldDays.forEach { db.run("INSERT OR REPLACE INTO old_days (`key`, day, millis) VALUES (?, ?, ?)", keys.getValue(it.app), it.day, it.millis) }
    }

    @Synchronized
    fun remove(id: String) = db.transaction {
        listOf("visits", "old_days").forEach { db.run("DELETE FROM $it WHERE `key` IN (SELECT `key` FROM apps WHERE device = ?)", id) }
        db.run("DELETE FROM apps WHERE device = ?", id)
        listOf("revisions", "parts").forEach { db.run("DELETE FROM $it WHERE device = ?", id) }
        db.run("DELETE FROM devices WHERE id = ?", id)
    }

    /** The number of the newest history from a device, or 0 if it never came with one. */
    @Synchronized
    fun revision(id: String): Long = db.rows("SELECT revision FROM revisions WHERE device = ?", id) { it.long(0) }.singleOrNull() ?: 0

    @Synchronized
    internal fun setRevision(id: String, revision: Long) = db.run("INSERT OR REPLACE INTO revisions (device, revision) VALUES (?, ?)", id, revision)

    /** Gives a device another id, and keeps all its history. */
    @Synchronized
    internal fun rename(from: String, to: String) = db.transaction {
        db.run("UPDATE devices SET id = ? WHERE id = ?", to, from)
        db.run("UPDATE apps SET device = ? WHERE device = ?", to, from)
        listOf("revisions", "parts").forEach { db.run("DELETE FROM $it WHERE device = ?", from) }
    }

    /** [name], or "[name] (2)" when another device than [id] has it. */
    @Synchronized
    internal fun freeName(name: String, id: String?): String {
        val taken = devices().filter { it.id != id }.map { it.name }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { it !in taken }
    }

    // ── For sync ──────────────────────────────────────────────

    /** The file that a month is in, and for what was sent, the fingerprint of what's inside. An empty month has no file. */
    class Part(val file: String, val print: String)

    @Synchronized
    fun parts(id: String): Map<Int, Part> = db.rows("SELECT month, file, print FROM parts WHERE device = ?", id) { it.long(0).toInt() to Part(it.text(1), it.text(2)) }.toMap()

    private fun putParts(id: String, parts: Map<Int, Part>) = parts.forEach { (month, part) ->
        db.run("INSERT OR REPLACE INTO parts (device, month, file, print) VALUES (?, ?, ?, ?)", id, month.toLong(), part.file, part.print)
    }

    /** Saves what came from [device] in one step. */
    @Synchronized
    internal fun receive(device: Device, revision: Long, apps: List<DeviceApp>, visits: List<DeviceVisit>, oldDays: List<DeviceDay>, parts: Map<Int, Part>) = db.transaction {
        put(Device(device.id, freeName(device.name, device.id), device.kind, device.asOf), apps, visits, oldDays, replaceDays = true)
        setRevision(device.id, revision)
        putParts(device.id, parts)
        // A device that was added by hand, before backups had an id, and turns out to be this one.
        val starts = lazy { starts(device.id, 0, Long.MAX_VALUE).toSet() }
        devices().filter { it.id != device.id && it.id != IPAD_FROM_MAC && revision(it.id) == 0L && noOldDays(it.id) }.forEach { other ->
            val theirs = starts(other.id, 0, Long.MAX_VALUE)
            if (theirs.size >= 3 && starts.value.containsAll(theirs)) {
                listOf("apps", "devices").forEach { table ->
                    if (table == "apps") db.run("DELETE FROM visits WHERE `key` IN (SELECT `key` FROM apps WHERE device = ?)", other.id)
                    db.run("DELETE FROM $table WHERE ${if (table == "apps") "device" else "id"} = ?", other.id)
                }
                db.run("UPDATE devices SET name = ? WHERE id = ?", freeName(device.name, device.id), device.id)
            }
        }
    }

    private fun noOldDays(id: String) = db.rows("SELECT COUNT(*) FROM old_days WHERE `key` IN (SELECT `key` FROM apps WHERE device = ?)", id) { it.long(0) }.single() == 0L

    @Synchronized
    fun sentPrint(id: String): String? = self("sent:$id")

    @Synchronized
    internal fun saveSent(id: String, print: String, parts: Map<Int, Part>) = db.transaction { putParts(id, parts); setSelf("sent:$id", print) }

    /** Everything is sent and read again, such as with a new key. */
    @Synchronized
    internal fun forgetSent() = db.transaction {
        db.run("DELETE FROM parts")
        db.run("DELETE FROM self WHERE name LIKE 'sent:%'")
    }

    /** Devices whose removal, or the undoing of it, other devices should know about. */
    @Synchronized
    fun removals(): Map<String, Boolean> = db.rows("SELECT device, removed FROM removals") { it.text(0) to (it.long(1) != 0L) }.toMap()

    /** Remembers that a device was removed here, so that sync doesn't bring it back and removes it elsewhere. */
    @Synchronized
    fun noteRemoval(id: String) = db.run("INSERT OR REPLACE INTO removals (device, removed) VALUES (?, 1)", id)

    @Synchronized
    fun undoRemoval(id: String) = db.run("INSERT OR REPLACE INTO removals (device, removed) VALUES (?, 0)", id)

    @Synchronized
    internal fun removalTold(id: String, removed: Boolean) = db.run("DELETE FROM removals WHERE device = ? AND removed = ?", id, if (removed) 1L else 0L)

    // ── Reading ───────────────────────────────────────────────

    /** The days between two that were saved without times. */
    @Synchronized
    fun oldDays(id: String, days: LongRange): List<DeviceDay> = db.rows(
        "SELECT app, day, millis FROM old_days JOIN apps USING (`key`) WHERE device = ? AND day >= ? AND day <= ?", id, days.first, days.last) { DeviceDay(it.text(0), it.long(1), it.long(2)) }

    @Synchronized
    fun apps(id: String): List<DeviceApp> = db.rows("SELECT app, name, counted FROM apps WHERE device = ? ORDER BY app", id) { DeviceApp(it.text(0), it.text(1), it.long(2) != 0L) }

    /** The visits on a device that were going on at some time from [from] up to [to], oldest first. */
    @Synchronized
    fun visits(id: String, from: Long, to: Long): List<DeviceVisit> = db.rows(
        "SELECT app, startedAt, endedAt, millis FROM visits JOIN apps USING (`key`) WHERE device = ? AND startedAt < ? AND endedAt > ? ORDER BY startedAt", id, to, from) {
        DeviceVisit(it.text(0), it.long(1), it.long(2), it.long(3))
    }

    /** When each visit on a device started, for recognising its history. */
    @Synchronized
    fun starts(id: String, from: Long, to: Long): List<Long> = db.rows(
        "SELECT startedAt FROM visits WHERE startedAt >= ? AND startedAt <= ? AND `key` IN (SELECT `key` FROM apps WHERE device = ?)", from, to, id) { it.long(0) }

    /** The first and last time that anything is known about. */
    @Synchronized
    fun range(id: String): LongRange? {
        val ends = db.rows("SELECT startedAt, endedAt FROM visits WHERE `key` IN (SELECT `key` FROM apps WHERE device = ?)", id) { it.long(0) to it.long(1) }
        return if (ends.isEmpty()) null else ends.minOf { it.first }..ends.maxOf { it.second }
    }

    /** The first day with any use on a device that counts. */
    @Synchronized
    fun firstDay(): LocalDate? = listOfNotNull(
        db.rows("SELECT COALESCE(MIN(startedAt), -1) FROM visits WHERE `key` IN (SELECT `key` FROM apps WHERE counted = 1)") { it.long(0) }.single().takeIf { it >= 0 }
            ?.let { Instant.ofEpochMilli(it).atZone(zone()).toLocalDate() },
        db.rows("SELECT COALESCE(MIN(day), -1) FROM old_days WHERE `key` IN (SELECT `key` FROM apps WHERE counted = 1)") { it.long(0) }.single().takeIf { it >= 0 }
            ?.let(LocalDate::ofEpochDay),
    ).minOrNull()

    /** What counts on a device from [first] up to, but not including, [end]. */
    @Synchronized
    fun use(id: String, first: LocalDate, end: LocalDate): Use {
        fun startOf(day: LocalDate) = day.atStartOfDay(zone()).toInstant().toEpochMilli()
        val from = startOf(first)
        val to = startOf(end)
        class Found(val key: Long, val span: Span)
        // A visit can cross midnight on a device that doesn't split them, so look back far enough to find those.
        val visits = db.rows("SELECT `key`, startedAt, endedAt, millis FROM visits WHERE startedAt >= ? AND startedAt < ? AND endedAt > ? AND `key` IN (SELECT `key` FROM apps WHERE device = ? AND counted = 1)",
            from - LONGEST, to, from, id) { Found(it.long(0), Span(it.long(1), it.long(2), it.long(3))) }
            .mapNotNull { found -> found.span.within(from, to)?.let { Found(found.key, it) } }
        val old = db.rows("SELECT `key`, day, millis FROM old_days WHERE day >= ? AND day < ? AND `key` IN (SELECT `key` FROM apps WHERE device = ? AND counted = 1)",
            first.toEpochDay(), end.toEpochDay(), id) { Triple(it.long(0), it.long(1), it.long(2)) }
        // The same rule as on the device itself: for each app and day, the higher of the two counts.
        val timed = if (old.isEmpty()) emptyMap() else visits.groupBy { it.key to Instant.ofEpochMilli(it.span.startedAt).atZone(zone()).toLocalDate().toEpochDay() }
            .mapValues { (_, found) -> found.sumOf { it.span.millis } }
        return Use(visits.map { it.span }, old.sumOf { (key, day, millis) -> maxOf(0, millis - (timed[key to day] ?: 0)) })
    }

    @Synchronized
    override fun close() = db.close()

    private companion object {
        const val DAY = 24 * 3_600_000L
        const val LONGEST = 2 * DAY
    }
}
