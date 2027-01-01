package com.serein.stats.data

import android.app.Application
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUsageStatsManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A test with its own empty database. Days are counted back from today, and today itself is noon at the latest. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
abstract class HistoryTest {
    protected val ctx: Context = ApplicationProvider.getApplicationContext()
    protected val dao get() = AppDatabase.get(ctx).usageDao()
    protected val today: LocalDate = LocalDate.now()

    @Before fun setTheClock() { SystemClock.setCurrentTimeMillis(java.util.Date().time) }
    @After fun closeDatabase() = AppDatabase.close()

    protected fun at(daysAgo: Long, hour: Int, minute: Int = 0): Long =
        today.minusDays(daysAgo).atTime(LocalTime.of(hour, minute)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    protected fun visit(app: Long, daysAgo: Long, hour: Int, minutes: Int) =
        at(daysAgo, hour).let { Visit(app, it, it + minutes * MINUTE, minutes * MINUTE) }

    /** Saves visits the way recording does, with their totals. */
    protected suspend fun save(vararg visits: Visit) {
        dao.addVisits(visits.toList())
        UsageHelper.rebuildTotals(ctx, today.minusDays(400), today)
    }

    /** Puts an app being open into Android's usage log, with the display going off afterwards. */
    protected fun logUse(packageName: String, daysAgo: Long, hour: Int, minutes: Int) {
        log(VisitBuilder.DISPLAY_ON, at(daysAgo, hour), "android")
        log(VisitBuilder.RESUMED, at(daysAgo, hour), packageName)
        log(VisitBuilder.PAUSED, at(daysAgo, hour, minutes), packageName)
        log(VisitBuilder.DISPLAY_OFF, at(daysAgo, hour, minutes), "android")
    }

    /** The display comes on for a few seconds, and nobody unlocks the phone. */
    protected fun logCheck(daysAgo: Long, hour: Int) {
        log(VisitBuilder.DISPLAY_ON, at(daysAgo, hour), "android")
        log(VisitBuilder.DISPLAY_OFF, at(daysAgo, hour) + 4_000, "android")
    }

    private fun log(type: Int, at: Long, packageName: String) =
        usageLog().addEvent(ShadowUsageStatsManager.EventBuilder.buildEvent()
            .setEventType(type).setTimeStamp(at).setPackage(packageName).setClass("Main").build())

    private fun usageLog() = shadowOf(ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager)

    /** Android deletes everything in its log. */
    protected fun clearLog() = ShadowUsageStatsManager.reset()

    protected suspend fun day(daysAgo: Long) = UsageHelper.getDays(ctx).first { it.startMillis == at(daysAgo, 0) }

    protected companion object { const val MINUTE = 60_000L }
}
