package com.serein.stats.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.room.withTransaction
import com.serein.devices.DeviceApp
import com.serein.devices.DeviceDay
import com.serein.devices.DeviceVisit
import com.serein.devices.Span
import com.serein.devices.Use
import com.serein.sync.Month
import com.serein.sync.SentHistory
import com.serein.sync.monthOf
import com.serein.sync.monthRange
import com.serein.sync.monthStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

// ═══════════════════════════════════════════════════════════════
// MODELS
// ═══════════════════════════════════════════════════════════════

/** How much of a day Serein could record. */
enum class Coverage { FULL, PARTLY, NONE }

data class DaySummary(
    val label: String, val date: String, val millis: Long, val startMillis: Long,
    val coverage: Coverage = Coverage.FULL
) {
    val minutes get() = millis / 60_000
}

/** [opens] is 0 for days saved by versions that didn't record visits. */
data class DayAppUsage(
    val label: String, val packageName: String, val millis: Long, val opens: Int = 0,
    val category: Category = Category.OTHER
) {
    val minutes get() = millis / 60_000
}

/**
 * Everything about one day. [visits] is in time order, and empty when only totals were saved.
 * [checks] is how often the display was looked at without unlocking, or null when that isn't known.
 */
class DayUsage(val apps: List<DayAppUsage>, val visits: List<AppVisit>, val unlocks: Int, val checks: Int? = null) {
    val millis = apps.sumOf { it.millis }
    val minutes get() = millis / 60_000

    companion object { val EMPTY = DayUsage(emptyList(), emptyList(), 0) }
}

class AppTotals(val week: Long, val month: Long, val allTime: Long, val firstDay: Long?)

/** What was used over a month or a year. [daysUsed] counts only days that have usage. */
class PeriodUsage(val apps: List<DayAppUsage>, val daysUsed: Int) {
    val millis = apps.sumOf { it.millis }
    val minutes get() = millis / 60_000
    val dailyAverage = if (daysUsed > 0) minutes / daysUsed else 0L
}

/** A calendar year. [months] always has twelve, January first. */
class YearUsage(val year: Int, val months: List<PeriodUsage>) {
    val all = PeriodUsage(
        months.flatMap { it.apps }.groupBy { it.packageName }
            .map { (pkg, parts) -> DayAppUsage(parts.first().label, pkg, parts.sumOf { it.millis }, category = parts.first().category) }
            .sortedByDescending { it.millis },
        months.sumOf { it.daysUsed }
    )
}
class YearHistory(val years: List<YearUsage>, val firstDay: Long?)

/** How long an app was used this week, and by the same moment last week. */
data class AppChange(val label: String, val packageName: String, val thisWeek: Long, val lastWeek: Long)

/** Days in a row that a limit was kept, up to yesterday, and the most there ever were. */
data class Streak(val days: Int, val best: Int)

/**
 * A daily limit for an app, a category or everything, and how much of it is used. [target] is as in [Limit].
 * [openNow] is whether something it's about was on screen when this was read.
 */
data class AppTimer(
    val target: String, val label: String, val limitMinutes: Int, val used: Long, val openNow: Boolean,
    val streak: Streak = Streak(0, 0)
) {
    /** Milliseconds left today, or 0 once the limit is reached. */
    val left get() = (limitMinutes * 60_000L - used).coerceAtLeast(0)
    val isTotal get() = target == LimitTarget.TOTAL
    val category get() = LimitTarget.categoryOf(target)
}

/** The category an app has by itself, and the one that was chosen for it, if any. */
data class AppCategory(val usual: Category, val chosen: Category?) {
    val now get() = chosen ?: usual
}

/** How often an app was the first one opened after unlocking. */
data class FirstApp(val app: DayAppUsage, val times: Int)

/**
 * Habits of one week. [firstApps] is sorted, most often first. [nights] has the time between midnight and
 * [UsageHelper.NIGHT_ENDS] for each day from Monday on, and [nightsBefore] the same days of the week before
 * added up, or null when they weren't all recorded.
 */
class WeekHabits(val firstApps: List<FirstApp>, val nights: List<Long>, val nightsBefore: Long?)

/** The app that each unlock was for, leaving out unlocks that weren't followed by one. All lists are in time order. */
fun firstVisits(unlocks: List<Long>, visits: List<Visit>): List<Visit> = unlocks.mapIndexedNotNull { i, unlock ->
    val next = unlocks.getOrNull(i + 1) ?: Long.MAX_VALUE
    // The app that was already open can be back a moment before Android says the phone is unlocked.
    visits.firstOrNull { it.startedAt >= unlock - VisitBuilder.UNLOCK_SLACK && it.millis >= UsageHelper.SHORTEST_OPEN }
        ?.takeIf { it.startedAt < next - VisitBuilder.UNLOCK_SLACK }
}

/**
 * Whether a limit was kept on each past day. [limits] are for one target, [used] has the time on each day,
 * and days that aren't in [recorded] neither count nor end a streak. [overToday] ends the one going on now.
 */
fun streakOf(limits: List<Limit>, used: Map<Long, Long>, recorded: Set<Long>, today: Long, overToday: Boolean): Streak {
    val sorted = limits.sortedBy { it.fromDay }
    var run = 0
    var best = 0
    for (day in (sorted.firstOrNull()?.fromDay ?: today) until today) {
        val minutes = sorted.last { it.fromDay <= day }.minutes
        when {
            minutes == 0 -> run = 0
            day !in recorded -> {}
            (used[day] ?: 0L) < minutes * 60_000L -> run++
            else -> run = 0
        }
        best = maxOf(best, run)
    }
    return Streak(if (overToday) 0 else run, best)
}

/** An app Serein has recorded, for choosing whether it counts. */
class CountedApp(val id: Long, val packageName: String, val label: String, val today: Long, val counts: Boolean)

/** Milliseconds on screen up to [moment]. A visit still going on then counts for the part before it. */
fun List<Visit>.millisUntil(moment: Long): Long = sumOf {
    when {
        it.endedAt <= moment -> it.millis
        it.startedAt >= moment -> 0L
        else -> it.millis * (moment - it.startedAt) / (it.endedAt - it.startedAt)
    }
}

/** Milliseconds on screen in each hour of the day that starts at [dayStart]. */
fun List<AppVisit>.byHour(dayStart: Long, zone: ZoneId = ZoneId.systemDefault()): LongArray {
    val hours = LongArray(24)
    forEach { visit ->
        val span = visit.endedAt - visit.startedAt
        var at = visit.startedAt
        while (at < visit.endedAt) {
            val time = Instant.ofEpochMilli(at).atZone(zone)
            val next = time.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant().toEpochMilli()
            val end = minOf(next, visit.endedAt)
            if (at >= dayStart) hours[time.hour] += visit.millis * (end - at) / span
            at = end
        }
    }
    return hours
}

// ═══════════════════════════════════════════════════════════════
// READING AND RECORDING
// ═══════════════════════════════════════════════════════════════

object UsageHelper {
    fun hasPermission(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun openPermissionSettings(ctx: Context) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (e: Exception) {
            // Some OEMs/ROMs don't resolve this screen; fall back to the app's
            // own settings page rather than crashing on someone's first launch.
            try {
                ctx.startActivity(Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${ctx.packageName}")
                ))
            } catch (e2: Exception) { /* nothing more we can do */ }
        }
    }

    private fun zone() = ZoneId.systemDefault()
    private fun today() = LocalDate.now(zone())
    private fun startOf(day: LocalDate) = day.atStartOfDay(zone()).toInstant().toEpochMilli()
    private fun startOf(day: Long) = startOf(LocalDate.ofEpochDay(day))
    private fun dateOf(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate()

    fun startOfToday(): Long = startOf(today())

    // ── Recording ─────────────────────────────────────────────

    private val syncing = Mutex()

    /**
     * Copies what is new in Android's usage log into Serein's database. Android keeps that log for
     * about ten days, so this has to run at least that often for the history to have no gaps.
     *
     * Each read starts at the last moment the display went off, when no app was open, and replaces
     * what was recorded since. That makes it safe to run at any time and as often as needed.
     */
    suspend fun sync(ctx: Context) = withContext(Dispatchers.IO) {
        syncing.withLock {
            val db = AppDatabase.get(ctx)
            val dao = db.usageDao()
            val now = System.currentTimeMillis()
            val state = dao.syncState()

            val log = (ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager)
                .queryEvents(state?.readFrom ?: 0L, now) ?: return@withLock
            val logsDisplay = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            val builder = VisitBuilder(zone(), logsDisplay)
            val event = UsageEvents.Event()
            var first: Long? = null
            while (log.hasNextEvent()) {
                log.getNextEvent(event)
                if (first == null) first = event.timeStamp
                builder.add(LogEvent(event.timeStamp, event.eventType, event.packageName.orEmpty(), event.className.orEmpty()))
            }
            // Nothing before the first event is touched, so what Android has dropped stays saved here.
            val from = first ?: return@withLock
            val visits = builder.finish(now)
            // The entry that reading starts at is still in the log unless Android has deleted it, and then
            // everything between the last read and the oldest entry that is left is gone too.
            // Versions before checks were recorded left them in the log, as far back as that still goes.
            val older = if (logsDisplay && state != null && state.checksFrom == null) olderChecks(ctx, from) else null

            val lostFrom = state?.readAt?.takeIf { from > state.readFrom && from - it > SHORTEST_GAP }

            db.withTransaction {
                val ids = appIds(ctx, dao, visits.map { it.packageName }.distinct())
                dao.deleteVisitsFrom(from)
                dao.deleteUnlocksFrom(from)
                dao.addVisits(visits.map { Visit(ids.getValue(it.packageName), it.startedAt, it.endedAt, it.millis) })
                dao.addUnlocks(builder.unlocks.map { Unlock(it) })
                dao.deleteChecksFrom(from)
                dao.addChecks((older?.second.orEmpty() + builder.checks).map { ScreenCheck(it) })
                if (state == null) {
                    // Older versions saved their own totals for these days, which were less accurate.
                    visits.map { dateOf(it.startedAt) }.distinct().filter { startOf(it) >= from }
                        .forEach { dao.deleteOldDay(it.toString()) }
                }
                rebuildTotals(ctx, dateOf(from), today())
                if (lostFrom != null) dao.addGaps(listOf(Gap(lostFrom, from)))
                dao.setSyncState(SyncState(readFrom = builder.settledAt ?: state?.readFrom ?: from, readAt = now,
                    checksFrom = state?.checksFrom ?: older?.first ?: from.takeIf { logsDisplay }))
            }
        }
    }

    /** The start of Android's log, and the checks in it before [to], where the last one can end. */
    private fun olderChecks(ctx: Context, to: Long): Pair<Long, List<Long>>? {
        val log = (ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(0L, to + 1) ?: return null
        val builder = VisitBuilder(zone())
        val event = UsageEvents.Event()
        var first: Long? = null
        while (log.hasNextEvent()) {
            log.getNextEvent(event)
            if (first == null) first = event.timeStamp
            builder.add(LogEvent(event.timeStamp, event.eventType, event.packageName.orEmpty(), event.className.orEmpty()))
        }
        return first?.let { it to builder.checks.filter { at -> at < to } }
    }

    /** Ids for [packageNames], adding apps that are new and picking up changed names. */
    private suspend fun appIds(ctx: Context, dao: UsageDao, packageNames: List<String>): Map<String, Long> {
        val known = dao.apps().associateBy { it.packageName }
        return packageNames.associateWith { name ->
            val app = known[name]
            val label = installedLabel(ctx, name)
            if (app == null) {
                dao.addApp(AppRecord(packageName = name, label = label ?: name.substringAfterLast(".")))
            } else {
                if (label != null && label != app.label) dao.setLabel(app.id, label)
                app.id
            }
        }
    }

    private fun installedLabel(ctx: Context, packageName: String): String? = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) { null }

    /** Adds up the visits of each day again. Works a month at a time, so years of history fit in memory. */
    internal suspend fun rebuildTotals(ctx: Context, first: LocalDate, last: LocalDate) {
        val dao = AppDatabase.get(ctx).usageDao()
        val ids = dao.apps().associate { it.packageName to it.id }
        var from = first
        while (from <= last) {
            val to = minOf(from.plusDays(30), last)
            val totals = mutableMapOf<Pair<Long, Long>, DayTotal>()
            dao.visitsBetween(startOf(from), startOf(to.plusDays(1))).forEach { visit ->
                val key = dateOf(visit.startedAt).toEpochDay() to visit.appId
                val old = totals[key]
                totals[key] = DayTotal(key.first, key.second, (old?.millis ?: 0) + visit.millis,
                    (old?.opens ?: 0) + if (visit.millis >= SHORTEST_OPEN) 1 else 0)
            }
            // A day that is only partly covered by visits keeps the older total where that is higher.
            dao.oldDays(from.toString(), to.toString()).forEach { saved ->
                val key = LocalDate.parse(saved.date).toEpochDay() to (ids[saved.packageName] ?: return@forEach)
                val old = totals[key]
                totals[key] = DayTotal(key.first, key.second,
                    maxOf(old?.millis ?: 0, saved.durationMinutes * 60_000), old?.opens ?: 0)
            }
            dao.deleteTotals(from.toEpochDay(), to.toEpochDay())
            dao.putTotals(totals.values.toList())
            from = to.plusDays(1)
        }
    }

    /** When Android's log was last copied, or null if it never was. */
    suspend fun lastRecorded(ctx: Context): Long? = AppDatabase.get(ctx).usageDao().syncState()?.readAt

    // ── Which apps count ──────────────────────────────────────

    // The home screens are listed too, for history restored on a phone that doesn't have them.
    private val NOT_APPS = setOf("android", "com.android.systemui", "com.sec.android.app.launcher", "com.zen.launcher")

    private class Apps(val all: List<AppRecord>, val hidden: Set<Long>) {
        val byId = all.associateBy { it.id }
        val hiddenIds = hidden.toList()
    }

    /**
     * By default everything counts except home screens and parts of Android that aren't apps, which
     * have no icon to open them with. A choice made under Settings > Apps that count wins.
     */
    private suspend fun loadApps(ctx: Context): Apps {
        val pm = ctx.packageManager
        fun packagesWith(category: String) =
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
        // Settings also answers for the home screen, at a very low priority, while the phone starts.
        val homes = packagesWith(Intent.CATEGORY_HOME).filter { it.priority >= 0 }.map { it.activityInfo.packageName }.toSet()
        val withIcon = packagesWith(Intent.CATEGORY_LAUNCHER).map { it.activityInfo.packageName }.toSet()

        fun countsByDefault(name: String): Boolean {
            if (name in homes || name in NOT_APPS) return false
            if (name in withIcon) return true
            val info = try { pm.getApplicationInfo(name, 0) } catch (_: Exception) { return true }
            return info.flags and ApplicationInfo.FLAG_SYSTEM == 0
        }

        val all = AppDatabase.get(ctx).usageDao().apps()
        return Apps(all, all.filterNot { it.counted ?: countsByDefault(it.packageName) }.map { it.id }.toSet())
    }

    /** Every app used in the last week, most used today first. */
    suspend fun getCountedApps(ctx: Context): List<CountedApp> = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val today = today().toEpochDay()
        val week = (0L..6L).flatMap { dao.totalsOn(today - it, emptyList()) }
        val usedToday = week.filter { it.day == today }.associate { it.appId to it.millis }
        val inWeek = week.groupBy { it.appId }.mapValues { (_, days) -> days.sumOf { it.millis } }
        apps.all.filter { it.id in inWeek }
            .map { CountedApp(it.id, it.packageName, it.label, usedToday[it.id] ?: 0L, it.id !in apps.hidden) }
            .sortedWith(compareByDescending<CountedApp> { it.today }.thenByDescending { inWeek[it.id] })
    }

    suspend fun setCounted(ctx: Context, app: CountedApp, counts: Boolean) =
        AppDatabase.get(ctx).usageDao().setCounted(app.id, counts)

    /** Every app in the history by package name, and whether it counts. */
    suspend fun whatCounts(ctx: Context): List<Pair<String, Boolean>> =
        loadApps(ctx).let { apps -> apps.all.map { it.packageName to (it.id !in apps.hidden) } }

    // ── All devices ───────────────────────────────────────────

    /** What counts on this phone from [first] up to, but not including, [end]. */
    suspend fun getUse(ctx: Context, first: LocalDate, end: LocalDate): Use = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val total = dao.dayTotals(apps.hiddenIds).filter { it.day >= first.toEpochDay() && it.day < end.toEpochDay() }.sumOf { it.millis }
        val spans = dao.visitsBetween(startOf(first), startOf(end)).filter { it.appId !in apps.hidden }.map { Span(it.startedAt, it.endedAt, it.millis) }
        Use(spans, maxOf(0, total - spans.sumOf { it.millis }))
    }

    /** This phone's history as other devices get it, or null if there is none yet. */
    suspend fun getHistory(ctx: Context, id: String): SentHistory? = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val old = listOfNotNull(dao.firstOldDay(), dao.lastOldDay()).map(LocalDate::parse)
        val visits = listOfNotNull(dao.firstVisit(), dao.lastVisit())
        val months = visits.map(::monthOf) + old.map { monthOf(it.toEpochDay() * 86_400_000L) }
        if (months.isEmpty()) return@withContext null
        val apps = loadApps(ctx)
        val names = apps.all.associate { it.id to it.packageName }
        // Android's log was read up to here, so nothing is missing before it, also when the phone wasn't used.
        val asOf = dao.syncState()?.readAt ?: visits.maxOrNull() ?: startOf(old.max())
        SentHistory(id, thisDeviceName(ctx), thisDeviceKind(ctx), asOf,
            apps.all.sortedBy { it.packageName }.map { DeviceApp(it.packageName, it.label, it.id !in apps.hidden) }, months.min()..months.max()) { month ->
            val at = monthRange(month)
            Month(dao.visitsBetween(at.first, at.last + 1).map { DeviceVisit(names.getValue(it.appId), it.startedAt, it.endedAt, it.millis) },
                dao.oldDays(monthStart(month).toString(), monthStart(month + 1).minusDays(1).toString())
                    .map { DeviceDay(it.packageName, LocalDate.parse(it.date).toEpochDay(), it.durationMinutes * 60_000) })
        }
    }

    /** When each visit between two times started. */
    suspend fun getStarts(ctx: Context, from: Long, to: Long): List<Long> = withContext(Dispatchers.IO) {
        AppDatabase.get(ctx).usageDao().startsBetween(from, to)
    }

    // ── Categories ────────────────────────────────────────────

    private fun categoryOf(ctx: Context, app: AppRecord): Category =
        Category.named(app.category) ?: usualCategory(ctx, app.packageName)

    suspend fun getCategory(ctx: Context, packageName: String): AppCategory = withContext(Dispatchers.IO) {
        val app = AppDatabase.get(ctx).usageDao().apps().firstOrNull { it.packageName == packageName }
        AppCategory(usualCategory(ctx, packageName), Category.named(app?.category))
    }

    /** Puts an app in [category] on every day, or back in its usual one when that is null. */
    suspend fun setCategory(ctx: Context, packageName: String, category: Category?) {
        appId(ctx, packageName)?.let { AppDatabase.get(ctx).usageDao().setCategory(it, category?.name) }
    }

    // ── Reading ───────────────────────────────────────────────

    /** Every day from the first one saved up to today. */
    suspend fun getDays(ctx: Context): List<DaySummary> = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val sums = dao.dayTotals(loadApps(ctx).hiddenIds).associate { it.day to it.millis }
        // Apps that don't count still show that the day was recorded.
        val recorded = dao.dayTotals(emptyList()).filter { it.millis > 0 }.map { it.day }.toSet()
        val today = today().toEpochDay()
        val partly = partlyRecorded(dao)
        val name = SimpleDateFormat("EEE", Locale.getDefault())
        val date = SimpleDateFormat("d MMM", Locale.getDefault())
        val dateWithYear = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
        val thisYear = today().year
        (minOf(sums.keys.minOrNull() ?: today, today)..today).map { day ->
            val start = startOf(day)
            val inYear = LocalDate.ofEpochDay(day).year == thisYear
            DaySummary(name.format(Date(start)), (if (inYear) date else dateWithYear).format(Date(start)), sums[day] ?: 0L, start, when (day) {
                today -> if (day in partly) Coverage.PARTLY else Coverage.FULL
                !in recorded -> Coverage.NONE
                in partly -> Coverage.PARTLY
                else -> Coverage.FULL
            })
        }
    }

    /** Days touched by a gap that no restored backup has filled since. */
    private suspend fun partlyRecorded(dao: UsageDao): Set<Long> = dao.gaps().flatMap { gap ->
        (dateOf(gap.startedAt).toEpochDay()..dateOf(gap.endedAt - 1).toEpochDay()).filter { day ->
            !dao.hasVisits(maxOf(gap.startedAt, startOf(day)), minOf(gap.endedAt, startOf(day + 1)))
        }
    }.toSet()

    /**
     * What is usual for the day that starts at [start]: the average of the seven days before it, leaving
     * out days that weren't fully recorded. Today is compared with those days up to the same time, so only
     * days with recorded visits can be used for it. Null with fewer than three days to go on.
     */
    suspend fun getUsual(ctx: Context, start: Long, now: Long = System.currentTimeMillis()): Long? = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val date = dateOf(start)
        val partly = partlyRecorded(dao)
        val sums = dao.dayTotals(apps.hiddenIds).filter { it.millis > 0 }.associate { it.day to it.millis }
        val firstDay = sums.keys.minOrNull()
        val firstVisit = dao.firstVisit()
        val isToday = date == dateOf(now)
        val time = Instant.ofEpochMilli(now).atZone(zone()).toLocalTime()

        val before = (1L..7L).map { date.minusDays(it) }.filter { day ->
            // The history can start in the middle of its first day.
            day.toEpochDay() in sums && day.toEpochDay() != firstDay && day.toEpochDay() !in partly
        }.mapNotNull { day ->
            if (!isToday) sums.getValue(day.toEpochDay())
            else if (firstVisit == null || startOf(day) < firstVisit) null
            else dao.visitsBetween(startOf(day), startOf(day.plusDays(1))).filter { it.appId !in apps.hidden }
                .millisUntil(day.atTime(time).atZone(zone()).toInstant().toEpochMilli())
        }
        if (before.size < 3) null else before.sum() / before.size
    }

    /** What was used yesterday up to this time of day. Null when yesterday wasn't fully recorded. */
    suspend fun getYesterdayByNow(ctx: Context, now: Long = System.currentTimeMillis()): Long? = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val at = Instant.ofEpochMilli(now).atZone(zone())
        val day = at.toLocalDate().minusDays(1)
        val firstVisit = dao.firstVisit()
        if (firstVisit == null || startOf(day) <= firstVisit || day.toEpochDay() in partlyRecorded(dao)) return@withContext null
        val hidden = loadApps(ctx).hidden
        dao.visitsBetween(startOf(day), startOf(day.plusDays(1))).filter { it.appId !in hidden }
            .millisUntil(day.atTime(at.toLocalTime()).atZone(zone()).toInstant().toEpochMilli())
    }

    suspend fun getDay(ctx: Context, start: Long): DayUsage = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val date = dateOf(start)
        val end = startOf(date.plusDays(1))
        DayUsage(
            dao.totalsOn(date.toEpochDay(), apps.hiddenIds).mapNotNull { total ->
                apps.byId[total.appId]?.let { DayAppUsage(it.label, it.packageName, total.millis, total.opens, categoryOf(ctx, it)) }
            },
            dao.visitsBetween(start, end).filter { it.appId !in apps.hidden }.mapNotNull { visit ->
                apps.byId[visit.appId]?.let { AppVisit(it.packageName, visit.startedAt, visit.endedAt, visit.millis) }
            },
            dao.countUnlocks(start, end),
            // A restored backup can have checks from before this phone's own.
            listOfNotNull(dao.syncState()?.checksFrom, dao.firstCheck()).minOrNull()
                ?.takeIf { it < end }?.let { dao.countChecks(start, end) }
        )
    }

    /** What stands out in the week that starts on the Monday at [start]. */
    suspend fun getWeekHabits(ctx: Context, start: Long): WeekHabits = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val monday = dateOf(start)
        val before = monday.minusDays(7)
        val byDay = dao.visitsBetween(startOf(before), startOf(monday.plusDays(7)))
            .filter { it.appId !in apps.hidden }.groupBy { dateOf(it.startedAt) }
        // Visits never cross midnight, so what a day has until 5 am is that night's.
        fun night(day: LocalDate) = byDay[day].orEmpty().millisUntil(day.atTime(NIGHT_ENDS, 0).atZone(zone()).toInstant().toEpochMilli())
        // A week that isn't over is compared with as many days of the one before.
        val days = (0L..6L).filter { monday.plusDays(it) <= today() }
        val first = dao.firstVisit()
        val partly = partlyRecorded(dao)
        val known = first != null && first < startOf(before.plusDays(1)) && days.none { before.plusDays(it).toEpochDay() in partly }

        val visits = byDay.filterKeys { it >= monday }.toSortedMap().values.flatten()
        val firstApps = firstVisits(dao.unlocksBetween(startOf(monday), startOf(monday.plusDays(7))), visits)
            .groupingBy { it.appId }.eachCount().mapNotNull { (id, times) ->
                apps.byId[id]?.let { FirstApp(DayAppUsage(it.label, it.packageName, 0, category = categoryOf(ctx, it)), times) }
            }.sortedWith(compareByDescending<FirstApp> { it.times }.thenBy { it.app.label })
        WeekHabits(firstApps, (0L..6L).map { night(monday.plusDays(it)) },
            if (known) days.sumOf { night(before.plusDays(it)) } else null)
    }

    private suspend fun appId(ctx: Context, packageName: String) =
        AppDatabase.get(ctx).usageDao().apps().firstOrNull { it.packageName == packageName }?.id

    /** Milliseconds for each of the last [count] days, oldest first. */
    suspend fun getAppDays(ctx: Context, packageName: String, count: Int): List<Long> = withContext(Dispatchers.IO) {
        val today = today().toEpochDay()
        val id = appId(ctx, packageName)
        val byDay = if (id == null) emptyMap() else
            AppDatabase.get(ctx).usageDao().appTotalsFrom(id, today - count + 1).associate { it.day to it.millis }
        (today - count + 1..today).map { byDay[it] ?: 0L }
    }

    suspend fun getAppTotals(ctx: Context, packageName: String): AppTotals = withContext(Dispatchers.IO) {
        val id = appId(ctx, packageName)
        val days = if (id == null) emptyList() else AppDatabase.get(ctx).usageDao().appTotalsFrom(id, 0)
        val today = today()
        val monday = today.minusDays(today.dayOfWeek.value - 1L).toEpochDay()
        val firstOfMonth = today.withDayOfMonth(1).toEpochDay()
        AppTotals(
            week = days.filter { it.day >= monday }.sumOf { it.millis },
            month = days.filter { it.day >= firstOfMonth }.sumOf { it.millis },
            allTime = days.sumOf { it.millis },
            firstDay = days.firstOrNull()?.let { startOf(it.day) }
        )
    }

    /**
     * This week against last week up to the same weekday and time, most used this week first.
     * Null until the whole of last week was recorded visit by visit, because older days have no times.
     */
    suspend fun getWeekChanges(ctx: Context, now: Long = System.currentTimeMillis()): List<AppChange>? = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val monday = dateOf(now).let { it.minusDays(it.dayOfWeek.value - 1L) }
        val lastMonday = startOf(monday.minusDays(7))
        val first = dao.firstVisit()
        if (first == null || first >= lastMonday + DAY) return@withContext null

        suspend fun usedBetween(from: Long, to: Long): Map<Long, Long> = dao.visitsBetween(from, to)
            .groupBy { it.appId }.mapValues { (_, visits) -> visits.millisUntil(to) }
        val sameTimeLastWeek = Instant.ofEpochMilli(now).atZone(zone()).minusDays(7).toInstant().toEpochMilli()
        val thisWeek = usedBetween(startOf(monday), now)
        val lastWeek = usedBetween(lastMonday, sameTimeLastWeek)
        (thisWeek.keys + lastWeek.keys).filter { it !in apps.hidden }.mapNotNull { id ->
            apps.byId[id]?.let { AppChange(it.label, it.packageName, thisWeek[id] ?: 0L, lastWeek[id] ?: 0L) }
        }.sortedByDescending { it.thisWeek }
    }

    // ── Timers ────────────────────────────────────────────────

    /** Every daily limit that applies today, least time left first. */
    suspend fun getTimers(ctx: Context): List<AppTimer> = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val limits = dao.limits().groupBy { it.target }.filter { (target, history) ->
            // A backup from a newer version can have groups that this one doesn't know.
            (target == LimitTarget.TOTAL || !target.startsWith("@") || LimitTarget.categoryOf(target) != null) &&
                history.maxByOrNull { it.fromDay }!!.minutes > 0
        }
        if (limits.isEmpty()) return@withContext emptyList()
        val apps = loadApps(ctx)
        val now = System.currentTimeMillis()
        val today = today().toEpochDay()
        val firstDay = limits.values.flatten().minOf { it.fromDay }
        val totals = dao.totalsFrom(minOf(firstDay, today)).groupBy { it.appId }
        // A day that was only partly recorded says too little to count.
        val partly = partlyRecorded(dao)
        val recorded = totals.values.flatten().filter { it.millis > 0 }.map { it.day }.toSet() - partly

        limits.map { (target, history) ->
            // Categories and the total are about the apps that count, like everywhere else. An app's own timer always works.
            val category = LimitTarget.categoryOf(target)
            val about = apps.all.filter {
                when {
                    target == LimitTarget.TOTAL -> it.id !in apps.hidden
                    category != null -> it.id !in apps.hidden && categoryOf(ctx, it) == category
                    else -> it.packageName == target
                }
            }
            val used = about.flatMap { totals[it.id].orEmpty() }.groupBy { it.day }.mapValues { (_, day) -> day.sumOf { it.millis } }
            val minutes = history.maxByOrNull { it.fromDay }!!.minutes
            val usedToday = used[today] ?: 0L
            val lastUse = about.filter { app -> totals[app.id].orEmpty().any { it.day == today } }
                .maxOfOrNull { dao.lastUse(it.id, startOf(today())) ?: 0L } ?: 0L
            AppTimer(target, when {
                target == LimitTarget.TOTAL -> "Screen time"
                category != null -> category.label
                else -> about.firstOrNull()?.label ?: target.substringAfterLast(".")
            }, minutes, usedToday, openNow = now - lastUse < 5_000,
                streakOf(history, used, recorded, today, overToday = usedToday >= minutes * 60_000L))
        }.sortedBy { it.left }
    }

    /** Sets the daily limit of a [target], from today on, or removes it when [minutes] is 0. */
    suspend fun setTimer(ctx: Context, target: String, minutes: Int) =
        AppDatabase.get(ctx).usageDao().setLimit(Limit(target, today().toEpochDay(), minutes))

    /** Every calendar year with usage in it, oldest first. */
    suspend fun getYears(ctx: Context): YearHistory = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val byMonth = dao.monthTotals(apps.hiddenIds).groupBy { it.month }
        val daysUsed = dao.monthDays(apps.hiddenIds).associate { it.month to it.days }
        val years = (byMonth.keys.map { it.take(4).toInt() } + today().year).distinct().sorted().map { year ->
            YearUsage(year, (1..12).map { month ->
                val key = String.format(Locale.US, "%04d-%02d", year, month)
                PeriodUsage(
                    byMonth[key].orEmpty().mapNotNull { sum ->
                        apps.byId[sum.appId]?.let { DayAppUsage(it.label, it.packageName, sum.millis, category = categoryOf(ctx, it)) }
                    }.sortedByDescending { it.millis },
                    daysUsed[key] ?: 0
                )
            })
        }
        YearHistory(years, dao.dayTotals(apps.hiddenIds).firstOrNull()?.let { startOf(it.day) })
    }

    /** Until this hour, using the phone counts as late at night. */
    const val NIGHT_ENDS = 5

    private const val DAY = 86_400_000L

    /** Less lost time than this isn't worth marking a day for. */
    private const val SHORTEST_GAP = 3_600_000L

    /** Shorter than this is an app passing through, such as one that hands a link to another app. */
    const val SHORTEST_OPEN = 1_000L
}
