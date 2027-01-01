package com.serein.stats.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingTest : HistoryTest() {

    /** Serein last recorded [daysAgo] days ago at 20:00, with the display last going off at 9:30. */
    private suspend fun recordedUntil(daysAgo: Long) {
        logUse("a.mail", daysAgo + 1, 9, 30)
        logUse("a.mail", daysAgo, 9, 30)
        UsageHelper.sync(ctx)
        dao.setSyncState(dao.syncState()!!.copy(readAt = at(daysAgo, 20)))
    }

    @Test fun `days Android deleted before they were read are marked`() = runBlocking {
        recordedUntil(6)
        clearLog()
        logUse("a.mail", 2, 14, 10)
        logUse("a.mail", 1, 9, 10)
        UsageHelper.sync(ctx)

        assertEquals(listOf(Gap(at(6, 20), at(2, 14))), dao.gaps())
        assertEquals(
            listOf(Coverage.FULL, Coverage.PARTLY, Coverage.NONE, Coverage.NONE, Coverage.NONE, Coverage.PARTLY, Coverage.FULL, Coverage.FULL),
            UsageHelper.getDays(ctx).map { it.coverage })
        // What was recorded before the gap is still there.
        assertEquals(30, day(6).minutes)
    }

    @Test fun `no gap while the log goes back far enough`() = runBlocking {
        recordedUntil(6)
        logUse("a.mail", 3, 14, 10)
        UsageHelper.sync(ctx)
        UsageHelper.sync(ctx)
        assertTrue(dao.gaps().isEmpty())
        assertNotNull(UsageHelper.lastRecorded(ctx))
    }

    @Test fun `an empty log records nothing`() = runBlocking {
        recordedUntil(3)
        clearLog()
        UsageHelper.sync(ctx)
        assertEquals(at(3, 20), UsageHelper.lastRecorded(ctx))
    }

    @Test fun `a restored backup fills a gap`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        dao.addGaps(listOf(Gap(at(4, 0), at(2, 0))))
        save(visit(1, 5, 9, 10), visit(1, 4, 9, 10), visit(1, 1, 9, 10))
        assertEquals(Coverage.FULL, day(4).coverage)
        assertEquals(Coverage.NONE, day(3).coverage)
    }

    @Test fun `a day with only apps that don't count was still recorded`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail", counted = true))
        dao.addApp(AppRecord(2, "b.home", "Home", counted = false))
        save(visit(1, 3, 9, 10), visit(2, 2, 9, 10), visit(1, 1, 9, 10))
        assertEquals(0, day(2).minutes)
        assertEquals(Coverage.FULL, day(2).coverage)
    }

    @Test fun `yesterday up to this time leaves out what came later`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        save(visit(1, 2, 9, 10), visit(1, 1, 9, 10), visit(1, 1, 11, 20), visit(1, 1, 18, 30))
        // Halfway through the second visit.
        assertEquals(20 * MINUTE, UsageHelper.getYesterdayByNow(ctx, at(0, 11, 10)))
        assertNull(UsageHelper.getYesterdayByNow(ctx, at(1, 11)))
        dao.addGaps(listOf(Gap(at(1, 13), at(1, 15))))
        assertNull(UsageHelper.getYesterdayByNow(ctx, at(0, 11, 10)))
    }

    @Test fun `stalled after two days without a background run`() {
        val day = 86_400_000L
        Recording.startWatching(ctx, now = 10 * day)
        Recording.startWatching(ctx, now = 20 * day)
        assertFalse(Recording.isStalled(ctx, now = 12 * day))
        assertTrue(Recording.isStalled(ctx, now = 12 * day + 1))
        Recording.ranInBackground(ctx, now = 12 * day)
        assertFalse(Recording.isStalled(ctx, now = 14 * day))
    }

    // ── Compared with your average ────────────────────────────

    @Test fun `today is compared with the same time on earlier days`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        // Every day 60 minutes at 8:00 and 120 at 18:00, and day 5 is the first.
        save(*(1L..5L).flatMap { listOf(visit(1, it, 8, 60), visit(1, it, 18, 120)) }.toTypedArray())
        suspend fun by(hour: Int, minute: Int = 0) = UsageHelper.getUsual(ctx, at(0, 0), now = at(0, hour, minute))!! / MINUTE
        assertEquals(0, by(7))
        assertEquals(30, by(8, 30))
        assertEquals(60, by(12))
        assertEquals(180, by(23))
    }

    @Test fun `an earlier day is compared with the full days before it`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        // Day 20 is the first. Up to day 10 it's 100 minutes a day, after that 10.
        save(*(1L..20L).map { visit(1, it, 8, if (it >= 10) 100 else 10) }.toTypedArray())
        assertEquals(100 * MINUTE, UsageHelper.getUsual(ctx, at(9, 0)))
        assertEquals(10 * MINUTE, UsageHelper.getUsual(ctx, at(1, 0)))
        // Days 18 and 19 are too few, and the first day may have started halfway.
        assertNull(UsageHelper.getUsual(ctx, at(17, 0)))
        assertNotNull(UsageHelper.getUsual(ctx, at(16, 0)))
    }

    @Test fun `days with lost usage don't lower the average`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        dao.addGaps(listOf(Gap(at(3, 12), at(2, 0))))
        save(visit(1, 7, 8, 60), visit(1, 6, 8, 60), visit(1, 5, 8, 60), visit(1, 4, 8, 60), visit(1, 3, 8, 6))
        assertEquals(60 * MINUTE, UsageHelper.getUsual(ctx, at(1, 0)))
    }

    @Test fun `apps that don't count are left out of the average`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail", counted = true))
        dao.addApp(AppRecord(2, "b.home", "Home", counted = false))
        save(*(1L..5L).flatMap { listOf(visit(1, it, 8, 20), visit(2, it, 9, 50)) }.toTypedArray())
        assertEquals(20 * MINUTE, UsageHelper.getUsual(ctx, at(0, 0), now = at(0, 12)))
        assertEquals(20 * MINUTE, UsageHelper.getUsual(ctx, at(1, 0)))
    }
}
