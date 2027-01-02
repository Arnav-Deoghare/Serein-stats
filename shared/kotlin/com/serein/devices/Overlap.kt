package com.serein.devices

import java.time.LocalDate
import kotlin.math.roundToLong

/** A stretch of use. [millis] can be a little less than from start to end, when an app was away for a moment. */
class Span(val startedAt: Long, val endedAt: Long, val millis: Long) {
    /** The part between [from] and [to], or null if there is none. */
    fun within(from: Long, to: Long): Span? {
        val start = maxOf(startedAt, from)
        val end = minOf(endedAt, to)
        return when {
            end <= start -> null
            start == startedAt && end == endedAt -> this
            else -> Span(start, end, millis * (end - start) / (endedAt - startedAt))
        }
    }
}

/** What counts on one device. [untimed] is from days saved with only a total, so it can't be compared with other devices. */
class Use(val spans: List<Span>, val untimed: Long = 0) {
    val millis = spans.sumOf { it.millis } + untimed
}

/** [extra] is what adding up the devices counts more than once, and [atOnce] is how long two or more were in use. */
class Overlap(val extra: Long, val atOnce: Long)

/**
 * Finds the time when more than one device was in use. [devices] has the spans of each one.
 * At any moment the device in use the most counts, and what the others add is [Overlap.extra].
 * So the total minus that counts every moment once. With two devices, both numbers are the same.
 */
fun overlapOf(devices: List<List<Span>>): Overlap {
    class Change(val at: Long, val device: Int, val share: Double)
    val changes = ArrayList<Change>(devices.sumOf { it.size } * 2)
    devices.forEachIndexed { i, spans ->
        spans.forEach {
            if (it.endedAt > it.startedAt && it.millis > 0) {
                val share = it.millis.toDouble() / (it.endedAt - it.startedAt)
                changes += Change(it.startedAt, i, share)
                changes += Change(it.endedAt, i, -share)
            }
        }
    }
    changes.sortBy { it.at }
    // How many spans are open on each device, and how much of each moment they fill together.
    val open = IntArray(devices.size)
    val filled = DoubleArray(devices.size)
    var extra = 0.0
    var atOnce = 0.0
    var last = 0L
    for (change in changes) {
        val length = change.at - last
        if (length > 0) {
            var sum = 0.0
            var most = 0.0
            var second = 0.0
            for (value in filled) {
                // Two apps side by side on one device still take one person's minute.
                val share = value.coerceIn(0.0, 1.0)
                sum += share
                if (share > most) { second = most; most = share } else if (share > second) second = share
            }
            extra += (sum - most) * length
            atOnce += second * length
        }
        last = change.at
        open[change.device] += if (change.share > 0) 1 else -1
        filled[change.device] = if (open[change.device] == 0) 0.0 else filled[change.device] + change.share
    }
    return Overlap(extra.roundToLong(), atOnce.roundToLong())
}

/** One device's part of the total. [asOf] is null for the device you're looking at, which is always up to date. */
class DeviceUse(val id: String?, val name: String, val kind: DeviceKind, val millis: Long, val untimed: Long, val asOf: Long?, val spans: List<Span>)

/**
 * Screen time on all devices. The one you're looking at comes first.
 * [shared] is what two devices both had in their history, such as after moving to a new phone. It's only in one of them here.
 */
class AllUse(val devices: List<DeviceUse>, val overlap: Overlap, val shared: Long = 0) {
    val here get() = devices.first()
    /** Every device added up, so an hour on two at once is two hours. */
    val added = devices.sumOf { it.millis }
    /** The same with every moment counted once. */
    val once = added - overlap.extra
}

/** Somewhere to read one device's use from: [first] up to, but not including, [end]. */
class DeviceReader(val id: String?, val name: String, val kind: DeviceKind, val asOf: Long?, val read: suspend (first: LocalDate, end: LocalDate) -> Use)

/** Adds up [readers] from [first] to [last]. Reads a month at a time, so years of history fit in memory. */
suspend fun allUse(readers: List<DeviceReader>, first: LocalDate, last: LocalDate): AllUse {
    val millis = LongArray(readers.size)
    val untimed = LongArray(readers.size)
    var extra = 0L
    var atOnce = 0L
    var shared = 0L
    var spans = readers.map { emptyList<Span>() }
    var from = first
    while (from <= last) {
        val end = minOf(from.plusDays(31), last.plusDays(1))
        val seen = if (readers.size > 1) HashSet<Pair<Long, Long>>() else null
        val uses = readers.map { reader ->
            val use = reader.read(from, end)
            if (seen == null) use else {
                // A history can be copied to a new phone. A visit with the same start and end, to the millisecond, is that one.
                val (again, new) = use.spans.partition { (it.startedAt % QUARTER != 0L || it.endedAt % QUARTER != 0L) && it.startedAt to it.endedAt in seen }
                new.forEach { seen += it.startedAt to it.endedAt }
                shared += again.sumOf { it.millis }
                if (again.isEmpty()) use else Use(new, use.untimed)
            }
        }
        uses.forEachIndexed { i, use -> millis[i] += use.millis; untimed[i] += use.untimed }
        overlapOf(uses.map { it.spans }).let { extra += it.extra; atOnce += it.atOnce }
        // Only needed to draw a single day.
        if (first == last) spans = uses.map { it.spans }
        from = end
    }
    return AllUse(readers.mapIndexed { i, it -> DeviceUse(it.id, it.name, it.kind, millis[i], untimed[i], it.asOf, spans[i]) }, Overlap(extra, atOnce), shared)
}

/** Visits are cut at midnight, so an edge right on a quarter of an hour says nothing. */
private const val QUARTER = 15 * 60_000L
