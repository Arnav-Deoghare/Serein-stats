package com.serein.devices

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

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
    }

    @Synchronized
    fun devices(): List<Device> = db.rows("SELECT id, name, kind, asOf FROM devices ORDER BY name, id") { row ->
        // A kind from a newer version is still a device.
        Device(row.text(0), row.text(1), DeviceKind.values().firstOrNull { it.name == row.text(2) } ?: DeviceKind.COMPUTER, row.long(3))
    }

    /**
     * Adds [visits] to what is saved for [device], which is created if it's new. A visit that is already
     * there only ever gets longer. With [replaceFrom], what was saved from that time on is dropped first.
     */
    @Synchronized
    fun add(device: Device, apps: List<DeviceApp>, visits: List<DeviceVisit>, oldDays: List<DeviceDay> = emptyList(), replaceFrom: Long? = null) = db.transaction {
        db.run("INSERT OR REPLACE INTO devices (id, name, kind, asOf) VALUES (?, ?, ?, ?)", device.id, device.name, device.kind.name, device.asOf)
        apps.forEach {
            db.run("INSERT OR IGNORE INTO apps (device, app, name, counted) VALUES (?, ?, ?, ?)", device.id, it.id, it.name, 0L)
            db.run("UPDATE apps SET name = ?, counted = ? WHERE device = ? AND app = ?", it.name, if (it.counted) 1L else 0L, device.id, it.id)
        }
        val keys = db.rows("SELECT app, `key` FROM apps WHERE device = ?", device.id) { it.text(0) to it.long(1) }.toMap()
        if (replaceFrom != null) db.run("DELETE FROM visits WHERE startedAt >= ? AND `key` IN (SELECT `key` FROM apps WHERE device = ?)", replaceFrom, device.id)
        visits.forEach {
            val key = keys.getValue(it.app)
            db.run("INSERT OR IGNORE INTO visits (`key`, startedAt, endedAt, millis) VALUES (?, ?, ?, ?)", key, it.startedAt, it.endedAt, it.millis)
            if (replaceFrom == null) db.run("UPDATE visits SET endedAt = ?, millis = ? WHERE startedAt = ? AND `key` = ? AND millis < ?", it.endedAt, it.millis, it.startedAt, key, it.millis)
        }
        oldDays.forEach { db.run("INSERT OR REPLACE INTO old_days (`key`, day, millis) VALUES (?, ?, ?)", keys.getValue(it.app), it.day, it.millis) }
    }

    @Synchronized
    fun remove(id: String) = db.transaction {
        listOf("visits", "old_days").forEach { db.run("DELETE FROM $it WHERE `key` IN (SELECT `key` FROM apps WHERE device = ?)", id) }
        db.run("DELETE FROM apps WHERE device = ?", id)
        db.run("DELETE FROM devices WHERE id = ?", id)
    }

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

    private companion object { const val LONGEST = 2 * 24 * 3_600_000L }
}
