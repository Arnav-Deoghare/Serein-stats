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
data class DayAppUsage(val label: String, val packageName: String, val millis: Long, val opens: Int = 0) {
    val minutes get() = millis / 60_000
}

/** Everything about one day. [visits] is in time order, and empty when only totals were saved. */
class DayUsage(val apps: List<DayAppUsage>, val visits: List<AppVisit>, val unlocks: Int) {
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
            .map { (pkg, parts) -> DayAppUsage(parts.first().label, pkg, parts.sumOf { it.millis }) }
            .sortedByDescending { it.millis },
        months.sumOf { it.daysUsed }
    )
}
class YearHistory(val years: List<YearUsage>, val firstDay: Long?)

/** How long an app was used this week, and by the same moment last week. */
data class AppChange(val label: String, val packageName: String, val thisWeek: Long, val lastWeek: Long)

/** A daily limit and how much of it is used. [openNow] is whether the app was on screen when this was read. */
data class AppTimer(val packageName: String, val label: String, val limitMinutes: Int, val used: Long, val openNow: Boolean) {
    /** Milliseconds left today, or 0 once the limit is reached. */
    val left get() = (limitMinutes * 60_000L - used).coerceAtLeast(0)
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
            val builder = VisitBuilder(zone(), logsDisplay = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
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
            val lostFrom = state?.readAt?.takeIf { from > state.readFrom && from - it > SHORTEST_GAP }

            db.withTransaction {
                val ids = appIds(ctx, dao, visits.map { it.packageName }.distinct())
                dao.deleteVisitsFrom(from)
                dao.deleteUnlocksFrom(from)
                dao.addVisits(visits.map { Visit(ids.getValue(it.packageName), it.startedAt, it.endedAt, it.millis) })
                dao.addUnlocks(builder.unlocks.map { Unlock(it) })
                if (state == null) {
                    // Older versions saved their own totals for these days, which were less accurate.
                    visits.map { dateOf(it.startedAt) }.distinct().filter { startOf(it) >= from }
                        .forEach { dao.deleteOldDay(it.toString()) }
                }
                rebuildTotals(ctx, dateOf(from), today())
                if (lostFrom != null) dao.addGaps(listOf(Gap(lostFrom, from)))
                dao.setSyncState(SyncState(readFrom = builder.settledAt ?: state?.readFrom ?: from, readAt = now))
            }
        }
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

    suspend fun getDay(ctx: Context, start: Long): DayUsage = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = loadApps(ctx)
        val date = dateOf(start)
        val end = startOf(date.plusDays(1))
        DayUsage(
            dao.totalsOn(date.toEpochDay(), apps.hiddenIds).mapNotNull { total ->
                apps.byId[total.appId]?.let { DayAppUsage(it.label, it.packageName, total.millis, total.opens) }
            },
            dao.visitsBetween(start, end).filter { it.appId !in apps.hidden }.mapNotNull { visit ->
                apps.byId[visit.appId]?.let { AppVisit(it.packageName, visit.startedAt, visit.endedAt, visit.millis) }
            },
            dao.countUnlocks(start, end)
        )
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

    /** Every app with a daily limit, least time left first. */
    suspend fun getTimers(ctx: Context): List<AppTimer> = withContext(Dispatchers.IO) {
        val dao = AppDatabase.get(ctx).usageDao()
        val apps = dao.apps().associateBy { it.packageName }
        val used = dao.totalsOn(today().toEpochDay(), emptyList()).associate { it.appId to it.millis }
        dao.limits().map { limit ->
            val app = apps[limit.packageName]
            val lastUse = app?.let { dao.lastUse(it.id, startOf(today())) } ?: 0L
            AppTimer(limit.packageName, app?.label ?: limit.appLabel, limit.dailyLimitMinutes,
                app?.let { used[it.id] } ?: 0L, openNow = System.currentTimeMillis() - lastUse < 5_000)
        }.sortedBy { it.left }
    }

    /** Sets the daily limit of an app, or removes it when [minutes] is 0. */
    suspend fun setTimer(ctx: Context, packageName: String, label: String, minutes: Int) {
        val dao = AppDatabase.get(ctx).usageDao()
        if (minutes > 0) dao.setLimit(AppLimit(packageName, label, minutes)) else dao.deleteLimit(packageName)
    }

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
                        apps.byId[sum.appId]?.let { DayAppUsage(it.label, it.packageName, sum.millis) }
                    }.sortedByDescending { it.millis },
                    daysUsed[key] ?: 0
                )
            })
        }
        YearHistory(years, dao.dayTotals(apps.hiddenIds).firstOrNull()?.let { startOf(it.day) })
    }

    private const val DAY = 86_400_000L

    /** Less lost time than this isn't worth marking a day for. */
    private const val SHORTEST_GAP = 3_600_000L

    /** Shorter than this is an app passing through, such as one that hands a link to another app. */
    const val SHORTEST_OPEN = 1_000L
}
