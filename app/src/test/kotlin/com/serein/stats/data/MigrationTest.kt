package com.serein.stats.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Opens databases as older versions of Serein left them. Room checks every table against the current
 * version when it opens one, so a wrong upgrade fails here instead of on a phone.
 */
class MigrationTest : HistoryTest() {

    /** Creates the database of an older version. The statements are the ones Room made for that version. */
    private fun oldDatabase(version: Int, vararg statements: String) {
        val file = ctx.getDatabasePath("serein.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            statements.forEach(db::execSQL)
            db.version = version
        }
    }

    @Test fun `version 1 keeps its days and limits`() = runBlocking {
        oldDatabase(1, SESSIONS, LIMITS,
            "INSERT INTO usage_sessions (packageName, appLabel, date, durationMinutes, recordedAt) VALUES ('a.mail', 'Mail', '2024-02-29', 20, 1)",
            "INSERT INTO usage_sessions (packageName, appLabel, date, durationMinutes, recordedAt) VALUES ('a.mail', 'Mail', '2024-02-29', 15, 2)",
            "INSERT INTO app_limits VALUES ('a.mail', 'Mail', 45)")

        val app = dao.apps().single()
        assertEquals("a.mail" to "Mail", app.packageName to app.label)
        val day = java.time.LocalDate.of(2024, 2, 29).toEpochDay()
        assertEquals(35 * MINUTE, dao.totalsOn(day, emptyList()).single().millis)
        assertEquals(Limit("a.mail", today.toEpochDay(), 45), dao.limits().single())
    }

    @Test fun `version 2 keeps every day of every app`() = runBlocking {
        oldDatabase(2, SESSIONS, LIMITS, DAILY,
            "INSERT INTO daily_usage VALUES ('2025-12-31', 'a.mail', 'Mail', 60, 1)",
            "INSERT INTO daily_usage VALUES ('2026-01-01', 'a.mail', 'Mail', 30, 1)",
            "INSERT INTO daily_usage VALUES ('2026-01-01', 'b.maps', 'Maps', 5, 1)",
            // The same day in both tables: the daily one is the better record.
            "INSERT INTO usage_sessions (packageName, appLabel, date, durationMinutes, recordedAt) VALUES ('a.mail', 'Mail', '2026-01-01', 99, 2)")

        val newYear = java.time.LocalDate.of(2026, 1, 1).toEpochDay()
        assertEquals(listOf(DaySum(newYear - 1, 60 * MINUTE), DaySum(newYear, 35 * MINUTE)), dao.dayTotals(emptyList()))
        assertEquals(3, dao.oldDays("0000", "9999").size)
        assertNull(dao.syncState())
    }

    @Test fun `version 3 keeps everything and notes when it last recorded`() = runBlocking {
        oldDatabase(3, LIMITS, DAILY, *VERSION_3,
            "INSERT INTO apps VALUES (7, 'a.mail', 'Mail', 0)",
            "INSERT INTO visits VALUES (7, 1000, 5000, 3500)",
            "INSERT INTO visits VALUES (7, 8000, 9000, 1000)",
            "INSERT INTO day_totals VALUES (0, 7, 4500, 2)",
            "INSERT INTO unlocks VALUES (900)",
            "INSERT INTO sync_state VALUES (1, 6000)",
            "INSERT INTO app_limits VALUES ('a.mail', 'Mail', 45)",
            "INSERT INTO daily_usage VALUES ('2025-01-01', 'a.mail', 'Mail', 60, 1)")

        assertEquals(AppRecord(7, "a.mail", "Mail", false), dao.apps().single())
        assertEquals(listOf(Visit(7, 1000, 5000, 3500), Visit(7, 8000, 9000, 1000)), dao.visitsBetween(0, 10_000))
        assertEquals(DayTotal(0, 7, 4500, 2), dao.totalsOn(0, emptyList()).single())
        assertEquals(1, dao.countUnlocks(0, 1000))
        assertEquals(SyncState(1, readFrom = 6000, readAt = 9000), dao.syncState())
        assertEquals(Limit("a.mail", today.toEpochDay(), 45), dao.limits().single())
        assertEquals(1, dao.oldDays("0000", "9999").size)
        assertEquals(emptyList<Gap>(), dao.gaps())
    }

    @Test fun `version 3 without any usage opens too`() = runBlocking {
        oldDatabase(3, LIMITS, DAILY, *VERSION_3)
        assertNull(dao.syncState())
        assertEquals(emptyList<AppRecord>(), dao.apps())
    }

    @Test fun `version 4 keeps its limits, and an app that has only a limit`() = runBlocking {
        oldDatabase(4, LIMITS, DAILY, *VERSION_4,
            "INSERT INTO apps VALUES (7, 'a.mail', 'Mail', 1)",
            "INSERT INTO visits VALUES (7, 1000, 5000, 3500)",
            "INSERT INTO gaps VALUES (100, 900)",
            "INSERT INTO sync_state VALUES (1, 6000, 9000)",
            "INSERT INTO app_limits VALUES ('a.mail', 'Mail', 45)",
            "INSERT INTO app_limits VALUES ('b.maps', 'Maps', 20)",
            "INSERT INTO app_limits VALUES ('c.chat', 'Chat', 0)")

        assertEquals(listOf(Limit("a.mail", today.toEpochDay(), 45), Limit("b.maps", today.toEpochDay(), 20)), dao.limits())
        assertEquals(AppRecord(7, "a.mail", "Mail", true, category = null), dao.apps().first())
        assertEquals(listOf("Mail", "Maps"), dao.apps().map { it.label })
        assertEquals(SyncState(1, readFrom = 6000, readAt = 9000, checksFrom = null), dao.syncState())
        assertEquals(1, dao.visitsBetween(0, 10_000).size)
        assertEquals(listOf(Gap(100, 900)), dao.gaps())
        assertNull(dao.firstCheck())
    }

    private companion object {
        const val SESSIONS = "CREATE TABLE usage_sessions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, appLabel TEXT NOT NULL, date TEXT NOT NULL, durationMinutes INTEGER NOT NULL, recordedAt INTEGER NOT NULL)"
        const val LIMITS = "CREATE TABLE app_limits (packageName TEXT NOT NULL, appLabel TEXT NOT NULL, dailyLimitMinutes INTEGER NOT NULL, PRIMARY KEY(packageName))"
        const val DAILY = "CREATE TABLE daily_usage (date TEXT NOT NULL, packageName TEXT NOT NULL, appLabel TEXT NOT NULL, durationMinutes INTEGER NOT NULL, recordedAt INTEGER NOT NULL, PRIMARY KEY(date, packageName))"
        val VERSION_3 = arrayOf(
            "CREATE TABLE apps (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, label TEXT NOT NULL, counted INTEGER)",
            "CREATE UNIQUE INDEX index_apps_packageName ON apps (packageName)",
            "CREATE TABLE visits (appId INTEGER NOT NULL, startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, millis INTEGER NOT NULL, PRIMARY KEY(startedAt, appId))",
            "CREATE INDEX index_visits_appId_startedAt ON visits (appId, startedAt)",
            "CREATE TABLE day_totals (day INTEGER NOT NULL, appId INTEGER NOT NULL, millis INTEGER NOT NULL, opens INTEGER NOT NULL, PRIMARY KEY(day, appId))",
            "CREATE INDEX index_day_totals_appId_day ON day_totals (appId, day)",
            "CREATE TABLE unlocks (at INTEGER NOT NULL, PRIMARY KEY(at))",
            "CREATE TABLE sync_state (id INTEGER NOT NULL, readFrom INTEGER NOT NULL, PRIMARY KEY(id))")
        val VERSION_4 = VERSION_3.dropLast(1).toTypedArray() + arrayOf(
            "CREATE TABLE sync_state (id INTEGER NOT NULL, readFrom INTEGER NOT NULL, readAt INTEGER, PRIMARY KEY(id))",
            "CREATE TABLE gaps (startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, PRIMARY KEY(startedAt))")
    }
}
