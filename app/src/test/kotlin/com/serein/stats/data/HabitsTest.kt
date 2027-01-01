package com.serein.stats.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Categories, limits, streaks, screen checks and what stands out in a week. */
class HabitsTest : HistoryTest() {
    private suspend fun limit(target: String, daysAgo: Long, minutes: Int) =
        dao.setLimit(Limit(target, today.minusDays(daysAgo).toEpochDay(), minutes))

    private suspend fun timer(target: String) = UsageHelper.getTimers(ctx).single { it.target == target }

    private suspend fun apps() {
        dao.addApp(AppRecord(1, "com.whatsapp", "WhatsApp"))
        dao.addApp(AppRecord(2, "a.mail", "Mail"))
    }

    // ── Categories ──

    @Test fun `a chosen category moves an app on every day, until it's taken back`() = runBlocking {
        apps()
        save(visit(1, 1, 9, 10), visit(2, 1, 10, 20))
        assertEquals(AppCategory(Category.OTHER, null), UsageHelper.getCategory(ctx, "a.mail"))

        UsageHelper.setCategory(ctx, "a.mail", Category.WORK)
        assertEquals(Category.WORK, UsageHelper.getCategory(ctx, "a.mail").now)
        assertEquals(mapOf("Mail" to Category.WORK, "WhatsApp" to Category.SOCIAL),
            UsageHelper.getDay(ctx, at(1, 0)).apps.associate { it.label to it.category })

        UsageHelper.setCategory(ctx, "a.mail", null)
        assertEquals(Category.OTHER, UsageHelper.getDay(ctx, at(1, 0)).apps.first { it.label == "Mail" }.category)
    }

    // ── Limits ──

    @Test fun `limits for an app, its category and everything each add up their own apps`() = runBlocking {
        apps()
        dao.addApp(AppRecord(3, "org.telegram.messenger", "Telegram"))
        dao.addApp(AppRecord(4, "b.launcher", "Launcher", counted = false))
        // At midnight, so it's in the past whenever this test runs.
        save(visit(1, 0, 0, 1), visit(2, 0, 0, 2), visit(3, 0, 0, 4), visit(4, 0, 0, 8))
        UsageHelper.setTimer(ctx, "com.whatsapp", 60)
        UsageHelper.setTimer(ctx, LimitTarget.of(Category.SOCIAL), 60)
        UsageHelper.setTimer(ctx, LimitTarget.TOTAL, 6)

        assertEquals(1 * MINUTE, timer("com.whatsapp").used)
        assertEquals(5 * MINUTE, timer("@SOCIAL").used)
        assertEquals("Social", timer("@SOCIAL").label)
        assertEquals(7 * MINUTE, timer("@total").used)
        assertEquals(0L, timer("@total").left)

        UsageHelper.setCategory(ctx, "a.mail", Category.SOCIAL)
        assertEquals(7 * MINUTE, timer("@SOCIAL").used)
        UsageHelper.setTimer(ctx, "@SOCIAL", 0)
        assertEquals(setOf("com.whatsapp", "@total"), UsageHelper.getTimers(ctx).map { it.target }.toSet())
    }

    @Test fun `a group from a newer version is left alone`() = runBlocking {
        limit("@SLEEP", 1, 30)
        assertTrue(UsageHelper.getTimers(ctx).isEmpty())
        assertEquals(1, dao.limits().size)
    }

    // ── Streaks ──

    @Test fun `a streak holds each day to the limit it had`() = runBlocking {
        apps()
        // 30 minutes a day until 3 days ago, 60 since.
        limit("a.mail", 6, 30)
        limit("a.mail", 3, 60)
        save(visit(2, 7, 9, 50), visit(2, 6, 9, 20), visit(2, 5, 9, 40), visit(2, 4, 9, 20), visit(2, 3, 9, 50), visit(2, 2, 9, 50), visit(1, 1, 9, 5))
        // Not opened yesterday at all, while the phone was in use.
        assertEquals(Streak(4, 4), timer("a.mail").streak)
    }

    @Test fun `days that weren't recorded don't count and don't end a streak`() = runBlocking {
        apps()
        limit("a.mail", 5, 30)
        dao.addGaps(listOf(Gap(at(4, 12), at(2, 0))))
        save(visit(2, 5, 9, 10), visit(2, 4, 9, 10), visit(2, 2, 9, 10), visit(2, 1, 9, 10))
        assertEquals(Streak(3, 3), timer("a.mail").streak)
    }

    @Test fun `reaching the limit today ends it, and removing a limit starts over`() {
        val day = 100L
        val used = mapOf(95L to 10 * MINUTE, 96L to 10 * MINUTE, 98L to 10 * MINUTE, 99L to 30 * MINUTE, day to 40 * MINUTE)
        val recorded = (90L..100L).toSet()
        assertEquals(Streak(0, 5), streakOf(listOf(Limit("a", 95, 40)), used, recorded, day, overToday = true))
        assertEquals(Streak(2, 2), streakOf(listOf(Limit("a", 95, 40), Limit("a", 97, 0), Limit("a", 98, 40)), used, recorded, day, overToday = false))
        // Exactly the limit is reaching it.
        assertEquals(Streak(0, 4), streakOf(listOf(Limit("a", 95, 30)), used, recorded, day, overToday = false))
        assertEquals(Streak(0, 0), streakOf(listOf(Limit("a", day, 30)), used, recorded, day, overToday = false))
    }

    // ── Checks ──

    @Test fun `checks are recorded, and once more changes nothing`() = runBlocking {
        logUse("a.mail", 2, 9, 30)
        logCheck(2, 10); logCheck(1, 11); logCheck(1, 12)
        logUse("a.mail", 1, 13, 30)
        UsageHelper.sync(ctx)
        UsageHelper.sync(ctx)
        assertEquals(listOf(1, 2), listOf(2L, 1L).map { UsageHelper.getDay(ctx, at(it, 0)).checks })
        // Before the log starts, nobody knows.
        assertNull(UsageHelper.getDay(ctx, at(3, 0)).checks)
    }

    @Test fun `after an update, checks that are still in the log are added without touching the visits`() = runBlocking {
        logUse("a.mail", 3, 9, 30); logCheck(3, 10); logUse("a.mail", 2, 9, 30); logCheck(2, 11); logUse("a.mail", 1, 9, 30); logCheck(1, 14)
        UsageHelper.sync(ctx)
        // As the version before this one left it.
        dao.deleteChecksFrom(0)
        dao.setSyncState(dao.syncState()!!.copy(checksFrom = null))
        val visits = dao.visitsBetween(0, Long.MAX_VALUE)
        UsageHelper.sync(ctx)
        assertEquals(listOf(at(3, 10), at(2, 11), at(1, 14)), dao.checksAfter(-1, 10))
        assertEquals(visits, dao.visitsBetween(0, Long.MAX_VALUE))
        assertEquals(at(3, 9), dao.syncState()!!.checksFrom)
    }

    // ── First apps and nights ──

    @Test fun `the first app is the one that opens after each unlock`() {
        fun open(app: Long, at: Long, seconds: Long = 60) = Visit(app, at * 1000, (at + seconds) * 1000, seconds * 1000)
        val unlocks = listOf(100L, 200L, 300L, 400L).map { it * 1000 }
        val visits = listOf(open(1, 10), open(2, 99), open(1, 160), open(3, 201, 0), open(1, 202, 10), open(2, 401))
        // 300 was locked again without opening anything, and what flashed by after 200 doesn't count.
        assertEquals(listOf(2L, 1L, 2L), firstVisits(unlocks, visits).map { it.appId })
    }

    @Test fun `a week has its first apps and nights, next to the same days of the week before`() = runBlocking {
        apps()
        dao.addApp(AppRecord(4, "b.launcher", "Launcher", counted = false))
        // The last whole week, Monday to Sunday.
        val monday = today.dayOfWeek.value - 1L + 7
        dao.addUnlocks(listOf(at(monday, 8), at(monday, 10), at(monday - 1, 9)).map(::Unlock))
        save(visit(2, monday + 8, 9, 5),
            visit(1, monday + 7, 2, 30), visit(1, monday + 1, 23, 30),
            visit(2, monday, 1, 20), visit(4, monday, 3, 20), visit(2, monday, 4, 90), visit(2, monday, 8, 5), visit(1, monday, 10, 5),
            visit(4, monday - 1, 9, 1), Visit(2, at(monday - 1, 9, 2), at(monday - 1, 9, 5), 3 * MINUTE))

        val habits = UsageHelper.getWeekHabits(ctx, at(monday, 0))
        assertEquals(listOf("Mail" to 2, "WhatsApp" to 1), habits.firstApps.map { it.app.label to it.times })
        // Only until 5 am, and not the launcher.
        assertEquals(listOf(80 * MINUTE) + List(6) { 0L }, habits.nights)
        assertEquals(30 * MINUTE, habits.nightsBefore)
        assertNull(UsageHelper.getWeekHabits(ctx, at(monday + 7, 0)).nightsBefore)
    }
}
