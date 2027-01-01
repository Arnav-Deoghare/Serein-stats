package com.serein.stats.data

import java.time.Instant
import java.time.ZoneId

/** One entry of Android's usage log. [type] is a UsageEvents.Event constant. */
data class LogEvent(val at: Long, val type: Int, val packageName: String, val className: String)

/** An app being on screen from [startedAt] to [endedAt]. */
data class AppVisit(val packageName: String, val startedAt: Long, val endedAt: Long, val millis: Long)

/**
 * Turns Android's usage log into visits, using the rule Android's own usage service uses: an app is
 * in use while at least one of its screens is resumed. On top of that, the display turning off closes
 * every app, so one whose closing event is late or missing can't keep counting. Android resumes the
 * app again when the display comes back on.
 *
 * Feed events in time order with [add], then call [finish].
 */
class VisitBuilder(
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** Android logs the display turning on and off from version 9. */
    private val logsDisplay: Boolean = true
) {
    private class App {
        val resumed = mutableSetOf<String>()
        /** Screens that paused and will still log a stop, which must not close a newer copy of that screen. */
        val stopsToCome = mutableMapOf<String, Int>()
        var since: Long? = null
    }

    private val apps = mutableMapOf<String, App>()
    private val done = mutableListOf<AppVisit>()
    private var displayOn = true
    private var canJoin = false

    val unlocks = mutableListOf<Long>()
    /** When the display came on and went off again without an unlock or an app. Notifications can light it up too. */
    val checks = mutableListOf<Long>()
    private var litAt: Long? = null

    /** Everything before this moment is final, so a later read of the log can start here. */
    var settledAt: Long? = null
        private set

    fun add(event: LogEvent) {
        when (event.type) {
            RESUMED -> {
                val app = apps.getOrPut(event.packageName) { App() }
                app.resumed += event.className
                update(event.packageName, app, event.at)
            }
            PAUSED -> {
                val app = apps.getOrPut(event.packageName) { App() }
                app.resumed -= event.className
                app.stopsToCome.merge(event.className, 1, Int::plus)
                update(event.packageName, app, event.at)
            }
            STOPPED -> {
                val app = apps[event.packageName] ?: return
                val expected = app.stopsToCome[event.className] ?: 0
                if (expected > 0) {
                    app.stopsToCome[event.className] = expected - 1
                } else {
                    app.resumed -= event.className
                    update(event.packageName, app, event.at)
                }
            }
            DISPLAY_ON -> {
                displayOn = true
                // A fingerprint can unlock the phone just before the display is on.
                litAt = event.at.takeIf { it - (unlocks.lastOrNull() ?: 0L) > UNLOCK_SLACK }
                updateAll(event.at)
            }
            DISPLAY_OFF -> {
                litAt?.let { checks += it }
                litAt = null
                closeAll(event.at)
                displayOn = false
                settledAt = event.at
            }
            SHUTDOWN, STARTUP -> {
                closeAll(event.at)
                displayOn = true
                litAt = null
            }
            UNLOCKED -> {
                litAt = null
                if (event.at - (unlocks.lastOrNull() ?: 0L) > UNLOCK_SLACK) unlocks += event.at
            }
        }
        if (!logsDisplay && apps.values.all { it.resumed.isEmpty() }) settledAt = event.at
    }

    /** All visits so far. An app that is still on screen gets a visit that ends at [now]. */
    fun finish(now: Long): List<AppVisit> {
        apps.forEach { (name, app) -> app.since?.let { close(name, it, now) }; app.since = null }
        return done
    }

    private fun closeAll(at: Long) {
        apps.values.forEach { it.resumed.clear() }
        updateAll(at)
        canJoin = false
    }

    private fun updateAll(at: Long) = apps.forEach { (name, app) -> update(name, app, at) }

    private fun update(name: String, app: App, at: Long) {
        val inUse = displayOn && app.resumed.isNotEmpty()
        val since = app.since
        if (inUse && since == null) {
            app.since = at
            litAt = null
        } else if (!inUse && since != null) {
            app.since = null
            close(name, since, at)
        }
    }

    private fun close(name: String, from: Long, to: Long) {
        var start = from
        while (start < to) {
            val midnight = Instant.ofEpochMilli(start).atZone(zone).toLocalDate().plusDays(1)
                .atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(to, midnight)
            val last = done.lastOrNull()
            // Moving between an app's own screens leaves a short gap. That is still one visit.
            if (canJoin && last != null && last.packageName == name && start - last.endedAt in 0..JOIN_GAP
                && dayOf(last.startedAt) == dayOf(start)) {
                done[done.lastIndex] = last.copy(endedAt = end, millis = last.millis + end - start)
            } else {
                done += AppVisit(name, start, end, end - start)
            }
            canJoin = true
            start = end
        }
    }

    private fun dayOf(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    companion object {
        // Values of UsageEvents.Event. Some are newer than the oldest Android version Serein runs on.
        const val RESUMED = 1
        const val PAUSED = 2
        const val DISPLAY_ON = 15
        const val DISPLAY_OFF = 16
        const val UNLOCKED = 18
        const val STOPPED = 23
        const val SHUTDOWN = 26
        const val STARTUP = 27

        private const val JOIN_GAP = 5_000L
        /** The phone's log can have an unlock twice, or a little out of order. */
        const val UNLOCK_SLACK = 3_000L
    }
}
