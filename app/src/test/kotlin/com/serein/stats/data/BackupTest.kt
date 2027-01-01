package com.serein.stats.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupTest : HistoryTest() {
    private suspend fun backup() = ByteArrayOutputStream().also { Backup.write(ctx, it) }.toByteArray()
    private suspend fun restore(file: ByteArray) = Backup.restore(ctx, file.inputStream())

    /** As if Serein was installed again. */
    private fun startOver() {
        AppDatabase.close()
        ctx.deleteDatabase("serein.db")
    }

    private class Everything(val apps: List<AppRecord>, val visits: List<Visit>, val totals: List<DaySum>, val unlocks: List<Long>,
                             val old: List<DailyUsage>, val limits: List<Limit>, val gaps: List<Gap>, val checks: List<Long>)

    private suspend fun everything() = Everything(dao.apps(), dao.visitsBetween(0, Long.MAX_VALUE), dao.dayTotals(emptyList()),
        dao.unlocksAfter(-1, 1000), dao.oldDays("0000", "9999"), dao.limits(), dao.gaps(), dao.checksAfter(-1, 1000))

    private fun assertSame(expected: Everything, actual: Everything) {
        assertEquals(expected.apps, actual.apps)
        assertEquals(expected.visits, actual.visits)
        assertEquals(expected.totals, actual.totals)
        assertEquals(expected.unlocks, actual.unlocks)
        assertEquals(expected.old.map { it.copy(recordedAt = 0) }, actual.old.map { it.copy(recordedAt = 0) })
        assertEquals(expected.limits, actual.limits)
        assertEquals(expected.gaps, actual.gaps)
        assertEquals(expected.checks, actual.checks)
    }

    private suspend fun limit(target: String, daysAgo: Long, minutes: Int) =
        dao.setLimit(Limit(target, today.minusDays(daysAgo).toEpochDay(), minutes))

    private suspend fun fillHistory() {
        dao.addApp(AppRecord(1, "a.mail", "Mail, \"work\" and home", counted = false))
        dao.addApp(AppRecord(2, "b.maps", "Karten für Zürich 🗺"))
        dao.addUnlocks(listOf(Unlock(at(3, 9)), Unlock(at(2, 10))))
        dao.addOldDays(listOf(DailyUsage(today.minusDays(300).toString(), "b.maps", "Karten für Zürich 🗺", 42)))
        dao.setCategory(2, "WORK")
        dao.addChecks(listOf(ScreenCheck(at(3, 12)), ScreenCheck(at(2, 13))))
        limit("a.mail", 8, 60)
        limit("a.mail", 3, 30)
        limit(LimitTarget.TOTAL, 5, 240)
        limit(LimitTarget.of(Category.SOCIAL), 6, 90)
        limit(LimitTarget.of(Category.SOCIAL), 2, 0)
        dao.addGaps(listOf(Gap(at(9, 8), at(5, 12))))
        save(visit(1, 3, 9, 30), visit(2, 3, 11, 5), visit(1, 2, 10, 20))
    }

    @Test fun `a new phone gets everything back`() = runBlocking {
        fillHistory()
        val before = everything()
        val file = backup()
        startOver()
        assertEquals(0, dao.apps().size)

        val summary = restore(file)
        assertEquals(3, summary.visits)
        assertEquals(today.minusDays(300), summary.firstDay)
        assertSame(before, everything())
    }

    @Test fun `restoring twice changes nothing`() = runBlocking {
        fillHistory()
        val before = everything()
        val file = backup()
        restore(file)
        restore(file)
        assertSame(before, everything())
    }

    @Test fun `history on this phone is added to, never replaced`() = runBlocking {
        fillHistory()
        val file = backup()
        startOver()
        // Other ids, a newer visit, a longer version of a visit in the backup, and another limit.
        dao.addApp(AppRecord(1, "c.chat", "Chat"))
        dao.addApp(AppRecord(2, "a.mail", "Mail"))
        limit("a.mail", 1, 90)
        dao.setCategory(2, "SOCIAL")
        save(visit(1, 1, 9, 10), visit(2, 2, 10, 25))
        restore(file)

        val names = dao.apps().associate { it.id to it.packageName }
        assertEquals(
            listOf("a.mail" to 30L, "b.maps" to 5L, "a.mail" to 25L, "c.chat" to 10L),
            dao.visitsBetween(0, Long.MAX_VALUE).map { names[it.appId] to it.millis / MINUTE })
        // The limit set here stays, after the ones from before it.
        assertEquals(listOf(60, 30, 90), dao.limits().filter { it.target == "a.mail" }.map { it.minutes })
        assertEquals(mapOf("a.mail" to "SOCIAL", "b.maps" to "WORK", "c.chat" to null), dao.apps().associate { it.packageName to it.category })
        assertEquals(25 * MINUTE, dao.dayTotals(emptyList()).first { it.day == today.minusDays(2).toEpochDay() }.millis)
    }

    @Test fun `a longer visit in the backup wins`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        save(visit(1, 1, 9, 50))
        val file = backup()
        startOver()
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        save(visit(1, 1, 9, 10))
        restore(file)
        assertEquals(50 * MINUTE, dao.visitsBetween(0, Long.MAX_VALUE).single().millis)
        assertEquals(50 * MINUTE, dao.dayTotals(emptyList()).single { it.millis > 0 }.millis)
    }

    @Test fun `more visits than fit on one page`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        dao.addApp(AppRecord(2, "b.maps", "Maps"))
        // Two apps at the same moment, so pages also end between visits that start together.
        val visits = (0 until 6_001).flatMap { i -> (1L..2L).map { Visit(it, at(9, 0) + i * MINUTE, at(9, 0) + i * MINUTE + 5_000, 5_000) } }
        save(*visits.toTypedArray())
        val before = everything()
        val file = backup()
        startOver()
        assertEquals(12_002, restore(file).visits)
        assertSame(before, everything())
    }

    @Test fun `a damaged file changes nothing`() = runBlocking {
        fillHistory()
        val file = backup()
        startOver()
        dao.addApp(AppRecord(1, "c.chat", "Chat"))
        save(visit(1, 1, 9, 10))
        val before = everything()

        fun assertRefused(name: String, bytes: ByteArray) {
            assertThrows(name, BackupException::class.java) { runBlocking { restore(bytes) } }
            runBlocking { assertSame(before, everything()) }
        }
        // Cut off at many places, as an interrupted copy would leave it. What follows end.txt is only the zip's list of files.
        val end = String(file, Charsets.ISO_8859_1).indexOf("end.txt")
        for (tenth in 0..10) assertRefused("cut at $tenth/10", file.copyOf(end * tenth / 10))
        assertRefused("no end", rewrite(file) { name, text -> text.takeIf { name != "end.txt" } })
        assertRefused("lost visit", rewrite(file) { name, text ->
            if (name == "visits.csv") text.lines().filterIndexed { i, _ -> i != 1 }.joinToString("\n") else text })
        assertRefused("impossible visit", rewrite(file) { name, text ->
            if (name == "visits.csv") text.lines().let { it[0] + "\n1,5000,4000,10\n" + it.drop(2).joinToString("\n") } else text })
        assertRefused("newer", rewrite(file) { name, text -> if (name == "serein.txt") "Serein backup\n2\n" else text })
        assertRefused("another zip", rewrite(file) { name, text -> text.takeIf { name != "serein.txt" } })
        assertRefused("not a zip", "hello".toByteArray())
    }

    @Test fun `backups from before gaps were kept still work`() = runBlocking {
        fillHistory()
        val file = rewrite(backup()) { name, text -> text.takeIf { name != "gaps.csv" } }
        startOver()
        assertEquals(3, restore(file).visits)
        assertTrue(dao.gaps().isEmpty())
    }

    @Test fun `backups from before limits were kept bring back the timers`() = runBlocking {
        fillHistory()
        val file = rewrite(backup()) { name, text -> text.takeIf { name !in listOf("limits.csv", "checks.csv", "categories.csv") } }
        startOver()
        restore(file)
        restore(file)
        assertEquals(listOf(Limit("a.mail", today.toEpochDay(), 30)), dao.limits())
    }

    /** The same zip with files changed, or left out where [change] gives null. */
    private fun rewrite(file: ByteArray, change: (name: String, text: String) -> String?): ByteArray {
        val out = ByteArrayOutputStream()
        ZipInputStream(file.inputStream()).use { from ->
            ZipOutputStream(out).use { to ->
                generateSequence { from.nextEntry }.forEach { entry ->
                    val text = change(entry.name, from.readBytes().decodeToString()) ?: return@forEach
                    to.putNextEntry(ZipEntry(entry.name))
                    to.write(text.toByteArray())
                    to.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }
}
