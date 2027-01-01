package com.serein.stats.data

import com.serein.stats.data.VisitBuilder.Companion.DISPLAY_OFF
import com.serein.stats.data.VisitBuilder.Companion.DISPLAY_ON
import com.serein.stats.data.VisitBuilder.Companion.PAUSED
import com.serein.stats.data.VisitBuilder.Companion.RESUMED
import com.serein.stats.data.VisitBuilder.Companion.SHUTDOWN
import com.serein.stats.data.VisitBuilder.Companion.STOPPED
import com.serein.stats.data.VisitBuilder.Companion.UNLOCKED
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class VisitBuilderTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val builder = VisitBuilder(zone)

    private fun at(time: String) = LocalDateTime.parse("2026-12-${if (time.length > 8) time else "20T$time"}")
        .atZone(zone).toInstant().toEpochMilli()

    private fun log(time: String, type: Int, app: String = "", screen: String = "Main") =
        builder.add(LogEvent(at(time), type, app, screen))

    /** App, start and seconds on screen of every visit. */
    private fun visits(now: String) = builder.finish(at(now)).sortedBy { it.startedAt }
        .map { Triple(it.packageName, it.startedAt, it.millis / 1000) }

    @Test fun `looking at the display without unlocking is a check`() {
        log("10:00:00", DISPLAY_ON); log("10:00:05", DISPLAY_OFF)
        // Unlocked, opened a call over the lock screen, and unlocked with a finger just before the display was on.
        log("10:10:00", DISPLAY_ON); log("10:10:02", UNLOCKED); log("10:11:00", DISPLAY_OFF)
        log("10:20:00", DISPLAY_ON); log("10:20:01", RESUMED, "phone"); log("10:22:00", DISPLAY_OFF)
        log("10:30:00", UNLOCKED); log("10:30:01", DISPLAY_ON); log("10:31:00", DISPLAY_OFF)
        log("10:40:00", DISPLAY_ON); log("10:41:00", SHUTDOWN); log("10:42:00", DISPLAY_OFF)
        log("10:50:00", DISPLAY_ON)
        assertEquals(listOf(at("10:00:00")), builder.checks)
        assertEquals(2, builder.unlocks.size)
    }

    @Test fun `one app after another`() {
        log("10:00:00", RESUMED, "a"); log("10:05:00", PAUSED, "a")
        log("10:05:00", RESUMED, "b"); log("10:05:01", STOPPED, "a"); log("10:06:00", PAUSED, "b")
        assertEquals(listOf(Triple("a", at("10:00:00"), 300L), Triple("b", at("10:05:00"), 60L)), visits("11:00:00"))
    }

    @Test fun `an app that never reports closing stops with the display`() {
        log("10:00:00", RESUMED, "a"); log("10:01:00", DISPLAY_OFF)
        log("14:00:00", DISPLAY_ON); log("14:00:01", RESUMED, "b"); log("14:01:01", PAUSED, "b")
        assertEquals(listOf(Triple("a", at("10:00:00"), 60L), Triple("b", at("14:00:01"), 60L)), visits("15:00:00"))
    }

    @Test fun `an app opened while the display is off counts from when it turns on`() {
        log("10:00:00", DISPLAY_OFF); log("10:10:00", RESUMED, "a")
        log("10:30:00", DISPLAY_ON); log("10:31:00", PAUSED, "a")
        assertEquals(listOf(Triple("a", at("10:30:00"), 60L)), visits("11:00:00"))
    }

    @Test fun `moving between an app's own screens is one visit without the gap`() {
        log("10:00:00", RESUMED, "a", "List"); log("10:01:00", PAUSED, "a", "List")
        log("10:01:01", RESUMED, "a", "Chat"); log("10:01:02", STOPPED, "a", "List"); log("10:02:01", PAUSED, "a", "Chat")
        assertEquals(listOf(Triple("a", at("10:00:00"), 120L)), visits("11:00:00"))
    }

    @Test fun `two resumed screens of one app are not counted twice`() {
        log("10:00:00", RESUMED, "a", "One"); log("10:01:00", RESUMED, "a", "Two")
        log("10:02:00", PAUSED, "a", "One"); log("10:03:00", PAUSED, "a", "Two")
        assertEquals(listOf(Triple("a", at("10:00:00"), 180L)), visits("11:00:00"))
    }

    @Test fun `a late stop does not close a newer copy of the same screen`() {
        log("10:00:00", RESUMED, "a"); log("10:01:00", PAUSED, "a")
        log("10:01:00", RESUMED, "a"); log("10:01:01", STOPPED, "a"); log("10:05:00", PAUSED, "a")
        assertEquals(listOf(Triple("a", at("10:00:00"), 300L)), visits("11:00:00"))
    }

    @Test fun `a visit across midnight belongs to both days`() {
        log("23:50:00", RESUMED, "a"); log("21T00:20:00", PAUSED, "a")
        assertEquals(listOf(Triple("a", at("23:50:00"), 600L), Triple("a", at("21T00:00:00"), 1200L)), visits("21T01:00:00"))
    }

    @Test fun `shutting down closes everything and an open app counts until now`() {
        log("10:00:00", RESUMED, "a"); log("10:02:00", SHUTDOWN)
        log("12:00:00", RESUMED, "b")
        assertEquals(listOf(Triple("a", at("10:00:00"), 120L), Triple("b", at("12:00:00"), 30L)), visits("12:00:30"))
    }

    @Test fun `repeated unlock events count once and the last display off is final`() {
        log("10:00:00", UNLOCKED); log("10:00:01", UNLOCKED); log("10:05:00", UNLOCKED)
        log("10:06:00", DISPLAY_OFF); log("10:07:00", DISPLAY_ON); log("10:07:01", RESUMED, "a")
        assertEquals(listOf(at("10:00:00"), at("10:05:00")), builder.unlocks)
        assertEquals(at("10:06:00"), builder.settledAt)
    }
}
