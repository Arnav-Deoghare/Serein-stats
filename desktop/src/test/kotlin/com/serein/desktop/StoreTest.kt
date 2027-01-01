package com.serein.desktop

import com.serein.desktop.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 28)
    private val chrome = App("chrome.exe", "Chrome", "C:\\chrome.exe")
    private val odd = App("a, b.exe", "Say \"hi\", Zürich", null)
    private val desktop = App(DESKTOP, "Desktop", null)

    private fun at(date: LocalDate, minute: Int) = date.atStartOfDay(zone).toInstant().toEpochMilli() + minute * 60_000L
    private fun visit(app: App, date: LocalDate, minute: Int, minutes: Int) =
        Visit(app.id, at(date, minute), at(date, minute + minutes), minutes * 60_000L)
    private fun store(file: File? = null) = Store(file, zone = { zone })
    private fun Store.add(app: App, date: LocalDate, minute: Int, minutes: Int) = save(app, visit(app, date, minute, minutes))
    private fun Store.fill() {
        add(chrome, day.minusDays(1), 1430, 10)
        add(chrome, day, 0, 5); add(odd, day, 60, 90); add(chrome, day, 200, 20); add(desktop, day, 300, 60)
        unlocked(at(day, 0))
    }
    private fun Store.summary(date: LocalDate = day) = day(date).apps.map { Triple(it.app.label, it.millis / 60_000, it.opens) }

    @Test fun `a day adds up its own visits, without the desktop`() {
        val store = store().apply { fill() }
        assertEquals(listOf(Triple(odd.label, 90L, 1), Triple("Chrome", 25L, 2)), store.summary())
        assertEquals(115 * 60_000L, store.day(day).millis)
        assertEquals(1, store.day(day).unlocks)
        assertEquals(listOf(Triple("Chrome", 10L, 1)), store.summary(day.minusDays(1)))
        assertEquals(day.minusDays(1), store.firstDay())
    }

    @Test fun `time used by a moment leaves out what came later and the desktop`() {
        val store = store().apply { fill() }
        // Halfway through the second visit, and after everything.
        assertEquals(50 * 60_000L, store.usedBy(day.atTime(1, 45)))
        assertEquals(115 * 60_000L, store.usedBy(day.atTime(23, 0)))
        // The history starts in the middle of this day.
        assertEquals(null, store.usedBy(day.minusDays(1).atTime(23, 50)))
    }

    @Test fun `choosing which apps count changes past days`() {
        val store = store().apply { fill() }
        store.setCounted(store.apps().first { it.id == DESKTOP }.key, true)
        store.setCounted(store.apps().first { it.id == chrome.id }.key, false)
        assertEquals(listOf(odd.label, "Desktop"), store.summary().map { it.first })
    }

    @Test fun `history is still there after a restart`() {
        val file = folder.newFile("serein.db").also { it.delete() }
        store(file).use { it.fill(); it.setSetting("theme", "DARK") }
        store(file).use {
            assertEquals(2, it.summary().size)
            assertEquals("DARK", it.setting("theme"))
            it.add(chrome, day, 500, 5)
            assertEquals(3, it.day(day).apps.first { a -> a.app.id == chrome.id }.opens)
        }
    }

    @Test fun `an empty history`() {
        assertEquals(null, store().firstDay())
        assertTrue(store().day(day).apps.isEmpty())
    }

    // ── The same storage as the Android app ───────────────────

    /** What the Android app's entities make, as Room describes its tables. */
    private val android = mapOf(
        "apps" to "id INTEGER 1 1, packageName TEXT 1 0, label TEXT 1 0, counted INTEGER 0 0, category TEXT 0 0",
        "visits" to "appId INTEGER 1 2, startedAt INTEGER 1 1, endedAt INTEGER 1 0, millis INTEGER 1 0",
        "day_totals" to "day INTEGER 1 1, appId INTEGER 1 2, millis INTEGER 1 0, opens INTEGER 1 0",
        "unlocks" to "at INTEGER 1 1",
        "sync_state" to "id INTEGER 1 1, readFrom INTEGER 1 0, readAt INTEGER 0 0, checksFrom INTEGER 0 0",
        "gaps" to "startedAt INTEGER 1 1, endedAt INTEGER 1 0",
        "daily_usage" to "date TEXT 1 1, packageName TEXT 1 2, appLabel TEXT 1 0, durationMinutes INTEGER 1 0, recordedAt INTEGER 1 0",
        "checks" to "at INTEGER 1 1",
        "limits" to "target TEXT 1 1, fromDay INTEGER 1 2, minutes INTEGER 1 0",
    )
    private val androidIndices = setOf("index_apps_packageName apps 1 packageName",
        "index_visits_appId_startedAt visits 0 appId,startedAt", "index_day_totals_appId_day day_totals 0 appId,day")

    private fun Store.assertLikeAndroid() {
        val tables = query("SELECT name FROM main.sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'") { it.getString(1) }
        assertEquals(android, tables.associateWith { table ->
            query("SELECT name, type, \"notnull\", pk FROM pragma_table_info(?) ORDER BY cid", table) { "${it.getString(1)} ${it.getString(2)} ${it.getInt(3)} ${it.getInt(4)}" }.joinToString()
        })
        val indices = tables.flatMap { table ->
            query("SELECT name, \"unique\" FROM pragma_index_list(?) WHERE origin = 'c'", table) { it.getString(1) to it.getInt(2) }.map { (name, unique) ->
                "$name $table $unique " + query("SELECT name FROM pragma_index_info(?) ORDER BY seqno", name) { it.getString(1) }.joinToString(",")
            }
        }
        assertEquals(androidIndices, indices.toSet())
        assertEquals(Store.TABLES.toSet(), query("SELECT sql FROM main.sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%'") { it.getString(1) }.toSet())
        assertEquals(Store.VERSION, query("PRAGMA main.user_version") { it.getInt(1) }.single())
    }

    /** Every day added up from the visits themselves. */
    private fun Store.assertTotalsMatch() {
        val visits = query("SELECT appId, startedAt, millis FROM visits") { Triple(it.getLong(1), it.getLong(2), it.getLong(3)) }
        val expected = visits.groupBy { java.time.Instant.ofEpochMilli(it.second).atZone(zone).toLocalDate().toEpochDay() to it.first }
            .mapValues { (_, all) -> all.sumOf { it.third } to all.count { it.third >= 1000 } }
        assertEquals(expected, query("SELECT day, appId, millis, opens FROM day_totals") {
            (it.getLong(1) to it.getLong(2)) to (it.getLong(3) to it.getInt(4))
        }.toMap())
    }

    @Test fun `the tables are the Android app's`() {
        store().assertLikeAndroid()
        val source = File("../app/src/main/kotlin/com/serein/stats/data/AppDatabase.kt").readText()
        assertTrue("The Android app's tables changed, so change Store.TABLES too.", "version = ${Store.VERSION}," in source)
    }

    @Test fun `days add up after midnight, a growing visit and a very short one`() {
        val store = store()
        var now = at(day, -2)
        val recorder = Recorder(store) { zone }
        repeat(600) { recorder.tick(now, Sample(if (it % 100 < 60) chrome else odd)); now += 1_000; if (it % 50 == 0) store.assertTotalsMatch() }
        recorder.stop()
        store.save(odd, Visit(odd.id, now, now + 400, 400))
        store.assertTotalsMatch()
        assertEquals(2, store.query("SELECT DISTINCT day FROM day_totals") { it.getLong(1) }.size)
        assertEquals(now + 400, store.query("SELECT readAt FROM sync_state") { it.getLong(1) }.single())
    }

    @Test fun `a history from the first version is kept, with a copy`() {
        val file = File(folder.root, "serein.db")
        java.sql.DriverManager.getConnection("jdbc:sqlite:${file.path}").use { db ->
            db.createStatement().use { sql ->
                sql.execute("PRAGMA journal_mode=WAL")
                listOf("CREATE TABLE apps (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL UNIQUE, label TEXT NOT NULL, counted INTEGER, path TEXT)",
                    "CREATE TABLE visits (appId INTEGER NOT NULL, startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, millis INTEGER NOT NULL, PRIMARY KEY(startedAt, appId))",
                    "CREATE INDEX index_visits_appId_startedAt ON visits (appId, startedAt)",
                    "CREATE TABLE unlocks (at INTEGER NOT NULL PRIMARY KEY)",
                    "CREATE TABLE settings (name TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)",
                    "PRAGMA user_version=1",
                    "INSERT INTO apps VALUES (1, 'chrome.exe', 'Chrome', NULL, 'C:\\chrome.exe'), (4, 'game.exe', 'Game', 0, NULL), (5, 'desktop', 'Desktop', 1, NULL)",
                    "INSERT INTO visits VALUES (1, ${at(day, -10)}, ${at(day, 0)}, 600000), (1, ${at(day, 0)}, ${at(day, 5)}, 290000), (4, ${at(day, 5)}, ${at(day, 9)}, 240000), (5, ${at(day, 9)}, ${at(day, 10)}, 60000)",
                    "INSERT INTO unlocks VALUES (${at(day, 0)}), (${at(day, 7)})",
                    "INSERT INTO settings VALUES ('widget', 'yes'), ('theme', 'DARK')").forEach { sql.execute(it) }
            }
        }
        repeat(2) {   // the second time there is nothing left to upgrade
            store(file).use { store ->
                store.assertLikeAndroid()
                store.assertTotalsMatch()
                assertEquals(4, store.query("SELECT COUNT(*) FROM visits") { it.getInt(1) }.single())
                assertEquals(listOf("yes", "DARK"), listOf(store.setting("widget"), store.setting("theme")))
                assertEquals(listOf(AppRecord(1, "chrome.exe", "Chrome", "C:\\chrome.exe", null), AppRecord(4, "game.exe", "Game", null, false),
                    AppRecord(5, "desktop", "Desktop", null, true)), store.apps())
                assertEquals(listOf(Triple("Chrome", 4L, 1), Triple("Desktop", 1L, 1)), store.summary())
                assertEquals(2, store.day(day).unlocks)
                assertEquals(at(day, 10), store.query("SELECT readAt FROM sync_state") { it.getLong(1) }.single())
            }
        }
        val copy = folder.root.listFiles()!!.single { it.name.startsWith("serein-before-upgrade-") }
        java.sql.DriverManager.getConnection("jdbc:sqlite:${copy.path}").use { db ->
            db.createStatement().executeQuery("SELECT (SELECT COUNT(*) FROM visits), (SELECT COUNT(*) FROM settings), (SELECT path FROM apps WHERE id = 1)").use {
                assertEquals(listOf("4", "2", "C:\\chrome.exe"), (1..3).map { i -> it.getString(i) })
            }
        }
    }

    @Test fun `version 4 keeps everything, and its limits apply from today`() {
        val file = File(folder.root, "serein.db")
        store(file).use { store ->
            store.fill()
            store.setCounted(1, false)
            // Back to the tables of version 4.
            listOf("DROP TABLE checks", "DROP TABLE limits", "ALTER TABLE apps DROP COLUMN category", "ALTER TABLE sync_state DROP COLUMN checksFrom",
                "CREATE TABLE `app_limits` (`packageName` TEXT NOT NULL, `appLabel` TEXT NOT NULL, `dailyLimitMinutes` INTEGER NOT NULL, PRIMARY KEY(`packageName`))",
                "INSERT INTO app_limits VALUES ('chrome.exe', 'Chrome', 60), ('gone.exe', 'Gone', 0)", "PRAGMA main.user_version=4").forEach { store.run(it) }
        }
        repeat(2) {
            store(file).use { store ->
                store.assertLikeAndroid()
                store.assertTotalsMatch()
                assertEquals(5, store.query("SELECT COUNT(*) FROM visits") { it.getInt(1) }.single())
                assertEquals(listOf(false, null, null), store.apps().map { it.counted })
                assertEquals(at(day, 360), store.query("SELECT readAt FROM sync_state") { it.getLong(1) }.single())
                assertEquals(listOf(Triple("chrome.exe", store.today(), 60)), store.query("SELECT target, fromDay, minutes FROM limits") { Triple(it.getString(1), it.getLong(2), it.getInt(3)) })
            }
        }
    }

    // ── Backup ────────────────────────────────────────────────

    private fun Store.backup(sites: Store = store()) = ByteArrayOutputStream().also { Backup.write(this, sites, it) }.toByteArray()

    @Test fun `another computer gets everything back, and twice changes nothing`() {
        val old = store().apply { fill(); setCounted(apps().first { it.id == odd.id }.key, false) }
        val new = store().apply { add(desktop, day, 900, 1) }   // other keys for the same apps
        repeat(2) { assertEquals(5, Backup.restore(new, store(), old.backup().inputStream())) }
        assertEquals(old.summary(), new.summary())
        assertEquals(old.day(day).unlocks, new.day(day).unlocks)
        new.add(odd, day, 1000, 1)
        assertEquals(old.summary(), new.summary())
    }

    @Test fun `a backup has the phone's files, and brings back older days, gaps and timers`() {
        val old = store().apply {
            fill()
            run("INSERT INTO daily_usage VALUES (?, 'old.exe', 'Old, one', 45, 1), (?, 'chrome.exe', 'Chrome', 400, 1)", day.minusDays(30).toString(), day.toString())
            run("INSERT INTO gaps VALUES (5, 9)")
            run("INSERT INTO limits VALUES ('chrome.exe', ?, 90), ('chrome.exe', ?, 60), ('@total', ?, 300)", day.toEpochDay() - 9, day.toEpochDay(), day.toEpochDay())
            run("INSERT INTO checks VALUES (7)")
            run("UPDATE apps SET category = 'WORK' WHERE packageName = 'chrome.exe'")
        }
        val zip = java.util.zip.ZipInputStream(old.backup().inputStream())
        val files = generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString().lines() }
        assertEquals(listOf("serein.txt", "device.csv", "apps.csv", "counted.csv", "visits.csv", "unlocks.csv", "older_days.csv", "checks.csv", "categories.csv", "limits.csv", "gaps.csv", "timers.csv",
            "sites.csv", "site_visits.csv", "end.txt"), files.keys.toList())
        assertTrue("1,chrome.exe,\"Chrome\"," in files.getValue("apps.csv"))
        assertEquals(listOf("date,package,name,minutes", "2026-11-28,old.exe,\"Old, one\",45", "2026-12-28,chrome.exe,\"Chrome\",400", ""), files["older_days.csv"])
        assertEquals(listOf("started_at,ended_at", "5,9", ""), files["gaps.csv"])
        assertEquals(listOf("package,name,minutes_a_day", "chrome.exe,\"Chrome\",60", ""), files["timers.csv"])

        val new = store()
        repeat(2) { Backup.restore(new, store(), old.backup().inputStream()) }
        assertEquals(listOf(90, 60, 300), new.query("SELECT minutes FROM limits ORDER BY fromDay, target DESC") { it.getInt(1) })
        assertEquals(listOf("WORK"), new.query("SELECT category FROM apps WHERE category IS NOT NULL") { it.getString(1) })
        for (table in listOf("gaps", "checks")) assertEquals(1, new.query("SELECT COUNT(*) FROM $table") { it.getInt(1) }.single())
        assertEquals(listOf(Triple("Old, one", 45L, 0)), new.summary(day.minusDays(30)))
        assertEquals(400L, new.summary().first { it.first == "Chrome" }.second)   // the older total is higher
        assertEquals(day.minusDays(30), new.firstDay())
    }

    @Test fun `the longer version of a visit wins`() {
        val short = store().apply { add(chrome, day, 0, 5) }
        val long = store().apply { add(chrome, day, 0, 50) }
        Backup.restore(short, store(), long.backup().inputStream())
        short.assertTotalsMatch()
        assertEquals(50L, short.summary().single().second)
        Backup.restore(long, store(), store().apply { add(chrome, day, 0, 5) }.backup().inputStream())
        assertEquals(50L, long.summary().single().second)
    }

    @Test fun `a damaged file or a phone's backup changes nothing`() {
        val file = store().apply { fill() }.backup()
        val store = store().apply { add(chrome, day, 700, 7) }
        val before = store.summary()
        fun refused(bytes: ByteArray) = assertThrows(BackupException::class.java) { Backup.restore(store, store(), bytes.inputStream()) }
            .also { assertEquals(before, store.summary()); assertEquals(1, store.apps().size) }
        val end = String(file, Charsets.ISO_8859_1).indexOf("end.txt")
        for (tenth in 0..10) refused(file.copyOf(end * tenth / 10))
        refused("hello".toByteArray())
        val phone = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { it.putNextEntry(ZipEntry("serein.txt")); it.write("Serein backup\n1\n".toByteArray()) }
        }.toByteArray()
        assertTrue(refused(phone).message!!.contains("phone"))
    }

    @Test fun `a Mac and a Windows PC don't restore each other's backup`() {
        val store = store().apply { fill() }
        for (mac in listOf(true, false)) {
            val file = ByteArrayOutputStream().also { Backup.write(store, store(), it, mac) }.toByteArray()
            val error = assertThrows(BackupException::class.java) { Backup.restore(store(), store(), file.inputStream(), !mac) }
            assertTrue(error.message!!.contains(if (mac) "a Mac" else "a Windows PC"))
            assertEquals(5, Backup.restore(store(), store(), file.inputStream(), mac))
        }
    }

    @Test fun `websites are in the backup, and one from before websites still works`() {
        fun Store.sites() = query("SELECT packageName, startedAt, millis FROM visits JOIN apps ON id = appId ORDER BY startedAt") {
            Triple(it.getString(1), it.getLong(2), it.getLong(3))
        }
        val site = App("chrome.exe/example.com", "example.com", null)
        val old = store().apply { fill() }
        val oldSites = store().apply { add(site, day, 0, 3); add(App("brave.exe/a.org", "a.org", null), day, 62, 9) }
        val file = old.backup(oldSites)
        val new = store()
        val newSites = store()
        repeat(2) { assertEquals(5, Backup.restore(new, newSites, file.inputStream())) }
        assertEquals(oldSites.sites(), newSites.sites())
        assertEquals("example.com", newSites.apps().first { it.id == site.id }.label)
        assertEquals(old.summary(), new.summary())
        newSites.assertTotalsMatch()

        // The same file as Serein wrote it before: without the two files, and one number at the end.
        fun rewrite(change: (String, ByteArray) -> ByteArray?) = ByteArrayOutputStream().also { out ->
            val zip = java.util.zip.ZipInputStream(file.inputStream())
            ZipOutputStream(out).use { to ->
                generateSequence { zip.nextEntry }.forEach { entry ->
                    change(entry.name, zip.readBytes())?.let { to.putNextEntry(ZipEntry(entry.name)); to.write(it) }
                }
            }
        }.toByteArray()
        val before = rewrite { name, bytes -> if (name.startsWith("site")) null else if (name == "end.txt") "5\n".toByteArray() else bytes }
        val sites = store()
        assertEquals(5, Backup.restore(store(), sites, before.inputStream()))
        assertTrue(sites.sites().isEmpty())
        // A missing website visit changes neither history.
        val cut = rewrite { name, bytes -> if (name == "site_visits.csv") bytes.decodeToString().lines().first().toByteArray() else bytes }
        val untouched = store()
        assertThrows(BackupException::class.java) { Backup.restore(untouched, sites, cut.inputStream()) }
        assertTrue(untouched.apps().isEmpty() && sites.apps().isEmpty())
    }

    @Test fun `the rules for pausing are kept, and start as they always were`() {
        Store(null).use { store ->
            assertEquals(PauseRules(idleMinutes = 5, watchingCounts = true, whenLocked = true, whenDisplayOff = true), store.pauseRules())
            listOf(PauseRules(null, false, false, false), PauseRules(30, true, false, true)).forEach {
                store.setPauseRules(it)
                assertEquals(it, store.pauseRules())
            }
        }
    }
}
