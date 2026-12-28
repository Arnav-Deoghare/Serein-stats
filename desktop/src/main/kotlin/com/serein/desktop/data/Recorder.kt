package com.serein.desktop.data

import java.time.Instant
import java.time.ZoneId

/** A program. [id] is the name of its file, such as "chrome.exe", so it stays the same when the program updates. */
data class App(val id: String, val label: String, val path: String?)

/** What the computer is doing at one moment. */
data class Sample(
    /** The program whose window is in front, if there is one. */
    val app: App?,
    val locked: Boolean = false,
    val displayOn: Boolean = true,
    /** Time since the last key press, click or mouse move. */
    val idleMillis: Long = 0,
    /** A program is asking Windows to keep the display on, as video players, calls and games do. */
    val watching: Boolean = false,
)

/** An app being in use from [startedAt] to [endedAt]. It never crosses midnight. */
data class Visit(val appId: String, val startedAt: Long, val endedAt: Long, val millis: Long)

interface VisitSink {
    fun save(app: App, visit: Visit)
    fun unlocked(at: Long)
}

/**
 * Turns a look at the computer every second into visits.
 *
 * An app counts while its window is in front, the computer is unlocked and the display is on. Unlike
 * a phone, a computer often stays on with nobody there, so it also stops counting after
 * [IDLE_LIMIT] without any input, unless a video, a call or a game is keeping the display on.
 */
class Recorder(private val sink: VisitSink, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private class Open(val app: App, val startedAt: Long, var endedAt: Long, var millis: Long)

    private var open: Open? = null
    /** The visit that ended last, while it may still turn out not to be over. */
    private var joinable: Open? = null
    private var lastTick: Long? = null
    private var wasLocked = false
    private var savedAt = 0L

    @Synchronized
    fun tick(now: Long, sample: Sample) {
        val last = lastTick
        // The computer slept, or its clock was changed. Nothing is known about the time in between.
        if (last != null && (now < last || now - last > MAX_GAP)) {
            close()
            joinable = null
        }
        lastTick = now

        if (wasLocked && !sample.locked) sink.unlocked(now)
        wasLocked = sample.locked

        open?.let { extend(it, now) }

        val present = !sample.locked && sample.displayOn && (sample.idleMillis < IDLE_LIMIT || sample.watching)
        val app = sample.app.takeIf { present }
        if (open != null && open?.app?.id != app?.id) close()
        if (!present) joinable = null
        if (app != null && open == null) open = resume(app, now) ?: Open(app, now, now, 0)

        if (now - savedAt >= SAVE_EVERY || now < savedAt) save(now)
    }

    /** Writes down the visit that is still going on, so that it shows up and survives a crash. */
    @Synchronized
    fun save(now: Long = lastTick ?: 0) {
        savedAt = now
        open?.let(::store)
    }

    /** Call when Serein closes. */
    @Synchronized
    fun stop() {
        close()
        lastTick = null
    }

    private fun extend(visit: Open, now: Long) {
        var current = visit
        while (true) {
            val midnight = nextMidnight(current.startedAt)
            val until = minOf(now, midnight)
            current.millis += until - current.endedAt
            current.endedAt = until
            if (now < midnight) break
            store(current)
            current = Open(current.app, midnight, midnight, 0)
        }
        open = current
    }

    /** Windows often has no window in front for a moment while it switches. That doesn't end a visit. */
    private fun resume(app: App, now: Long): Open? = joinable?.takeIf {
        it.app.id == app.id && now - it.endedAt in 0..JOIN_GAP && now < nextMidnight(it.startedAt)
    }?.also { it.endedAt = now }

    private fun close() {
        open?.let { store(it); joinable = it }
        open = null
    }

    private fun store(visit: Open) {
        if (visit.millis > 0) sink.save(visit.app, Visit(visit.app.id, visit.startedAt, visit.endedAt, visit.millis))
    }

    private fun nextMidnight(at: Long): Long {
        val zone = zone()
        return Instant.ofEpochMilli(at).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    companion object {
        const val IDLE_LIMIT = 5 * 60_000L
        private const val MAX_GAP = 10_000L
        private const val JOIN_GAP = 5_000L
        private const val SAVE_EVERY = 30_000L
    }
}
