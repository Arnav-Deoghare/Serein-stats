package com.serein.stats.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.R
import com.serein.stats.data.*
import com.serein.theme.BigTotals
import com.serein.theme.HalfMark
import com.serein.theme.HorizonTabs
import com.serein.theme.PAGE_MARGIN
import com.serein.theme.PartHeading
import com.serein.theme.SchemeColors
import com.serein.theme.SunSpot
import com.serein.theme.Suns
import com.serein.theme.largestOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

/** Midnight on the Monday of the week that [millis] falls in. */
private fun mondayOf(millis: Long) = Calendar.getInstance().apply {
    timeInMillis = millis
    set(Calendar.HOUR_OF_DAY,0); set(Calendar.MINUTE,0); set(Calendar.SECOND,0); set(Calendar.MILLISECOND,0)
    add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7)) // Mon=0 ... Sun=6
}.timeInMillis

/** One place in a Monday to Sunday week. [day] is null in the future or before the history starts. */
private class DaySlot(val start: Long, val day: DaySummary?) {
    val coverage get() = day?.coverage ?: Coverage.FULL
    val letter: String = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(start)).take(1)
    val shortName: String = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(start))
    val name: String = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(Date(start))
}

private fun weeksOf(days: List<DaySummary>): List<List<DaySlot>> =
    days.groupBy { mondayOf(it.startMillis) }.toSortedMap().map { (monday, inWeek) ->
        val byStart = inWeek.associateBy { it.startMillis }
        (0..6).map { i ->
            val start = Calendar.getInstance().apply { timeInMillis = monday; add(Calendar.DAY_OF_YEAR, i) }.timeInMillis
            DaySlot(start, byStart[start])
        }
    }

/** Fits over a sun: "3h 12m". */
internal fun fmtShort(minutes: Long): String = when {
    minutes < 60 -> "${maxOf(minutes, 0)}m"
    minutes % 60 == 0L -> "${minutes / 60}h"
    else -> "${minutes / 60}h ${minutes % 60}m"
}

/** The Week tab, with the year behind its second choice. */
@Composable
fun StatsScreen(
    c: SchemeColors,
    todayUsage: DayUsage,
    days: List<DaySummary>,
    pastDays: PastDays,
    weekChanges: List<AppChange>?,
    onOpenApp: (DayAppUsage, Long) -> Unit,
    onOpenDay: (DaySummary) -> Unit,
    onOpenTimeline: (DaySummary) -> Unit,
    onOpenPeriod: (String, PeriodUsage) -> Unit
) {
    val today = days.lastOrNull()
    // Start of the picked day, or null for today, so today stays picked as its minutes go up.
    var pickedStart by rememberSaveable { mutableStateOf<Long?>(null) }
    val picked = days.firstOrNull { it.startMillis == pickedStart } ?: today
    var yearly by rememberSaveable { mutableStateOf(false) }
    var choosingDate by remember { mutableStateOf(false) }
    // Set after picking a date, until the week has moved there.
    var jumping by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Screen time") {
            if (picked != null) IconAction(c, R.drawable.ic_calendar, "Go to a date") { choosingDate = true }
        }
        // Keep this as if/else: this Compose version crashes on an early return out of a Column.
        if (picked == null || today == null) {
            EmptyNote(c, UNREADABLE)
        } else {
            HorizonTabs(c, listOf("Week", "Year"), if (yearly) 1 else 0) { yearly = it == 1 }
            if (yearly) {
                YearView(c, todayUsage.minutes, days, onOpenApp = { onOpenApp(it, today.startMillis) }, onOpenPeriod)
            } else {
                WeekView(c, todayUsage, days, today, picked, pastDays, weekChanges, jumping, onJumped = { jumping = false },
                    onPick = { day -> pickedStart = day.startMillis.takeIf { it != today.startMillis } },
                    onOpenApp, onOpenDay, onOpenTimeline)
            }
            if (choosingDate) JumpToDate(c, days, picked, onDismiss = { choosingDate = false }) { day ->
                choosingDate = false
                pickedStart = day.startMillis.takeIf { it != today.startMillis }
                yearly = false
                jumping = true
            }
        }
    }
}

/** A week as seven suns over the week before, then the picked day, then what stands out in the week. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WeekView(
    c: SchemeColors,
    todayUsage: DayUsage,
    days: List<DaySummary>,
    today: DaySummary,
    picked: DaySummary,
    pastDays: PastDays,
    weekChanges: List<AppChange>?,
    jumping: Boolean,
    onJumped: () -> Unit,
    onPick: (DaySummary) -> Unit,
    onOpenApp: (DayAppUsage, Long) -> Unit,
    onOpenDay: (DaySummary) -> Unit,
    onOpenTimeline: (DaySummary) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val weeks = remember(days) { weeksOf(days) }
    val viewingToday = picked == today

    fun usageOn(day: DaySummary) = if (day == today) todayUsage else pastDays.loaded[day.startMillis] ?: DayUsage.EMPTY
    fun millisOn(day: DaySummary) = if (day == today) todayUsage.millis else day.millis

    val pager = rememberPagerState(
        initialPage = weeks.indexOfFirst { week -> week.any { it.start == picked.startMillis } }.coerceAtLeast(0)
    ) { weeks.size }
    LaunchedEffect(weeks.size) { if (viewingToday) pager.scrollToPage(weeks.lastIndex) }
    LaunchedEffect(jumping) {
        if (jumping) {
            weeks.indexOfFirst { week -> week.any { it.start == picked.startMillis } }.takeIf { it >= 0 }?.let { pager.scrollToPage(it) }
            onJumped()
        }
    }
    // The day below always belongs to the week above it: the same weekday, or the closest one with a history.
    LaunchedEffect(pager.settledPage) {
        val shown = weeks.getOrNull(pager.settledPage) ?: return@LaunchedEffect
        if (!jumping && shown.none { it.start == picked.startMillis }) {
            val weekday = weeks.flatMap { it.withIndex() }.firstOrNull { it.value.start == picked.startMillis }?.index ?: 0
            shown.withIndex().filter { it.value.day != null }.minByOrNull { kotlin.math.abs(it.index - weekday) }?.value?.day?.let(onPick)
        }
    }
    val page = pager.currentPage.coerceIn(weeks.indices)
    val week = weeks[page]
    val isThisWeek = page == weeks.lastIndex

    LaunchedEffect(picked.startMillis, week.first().start) {
        if (!viewingToday) pastDays.load(ctx, picked.startMillis)
        week.mapNotNull { it.day }.filter { it.startMillis != today.startMillis }
            .forEach { pastDays.load(ctx, it.startMillis) }
    }

    var usual by remember(picked.startMillis) { mutableStateOf<Long?>(null) }
    LaunchedEffect(picked.startMillis, days) {
        usual = try {
            UsageHelper.getUsual(ctx, picked.startMillis)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
    var habits by remember(week.first().start) { mutableStateOf<WeekHabits?>(null) }
    // A week that is over only changes along with the history itself.
    LaunchedEffect(week.first().start, if (isThisWeek) days else days.size) {
        habits = try {
            UsageHelper.getWeekHabits(ctx, week.first().start)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = underBar())) {
        item("totals") {
            val short = SimpleDateFormat("d MMM", Locale.getDefault())
            fun goTo(to: Int): (() -> Unit)? = if (to in weeks.indices) ({ scope.launch { pager.animateScrollToPage(to) } }) else null
            Stepper(c, "${short.format(Date(week.first().start))} – ${short.format(Date(week.last().start))}",
                "Previous week", "Next week", goTo(page - 1), goTo(page + 1))
            val recorded = week.mapNotNull { it.day }.filter { it.coverage != Coverage.NONE }
            val before = weeks.getOrNull(page - 1)?.mapNotNull { it.day }?.filter { it.coverage != Coverage.NONE }.orEmpty()
            val total = recorded.sumOf(::millisOn) / 60_000
            BigTotals(c, fmt(total), if (recorded.size > 1) "${fmt(total / recorded.size)} a day" else if (isThisWeek) "This week" else "That week",
                if (before.isEmpty()) null else fmt(before.sumOf { it.millis } / 60_000), "Week before") { HalfMark(c.waterRings[1], up = false) }
        }

        // Swipe sideways for earlier weeks; tap a day to see it.
        item("suns") {
            HorizontalPager(pager, Modifier.fillMaxWidth()) { at ->
                val spots = weeks[at].mapIndexed { i, slot ->
                    val millis = slot.day?.let(::millisOn) ?: 0L
                    val before = weeks.getOrNull(at - 1)?.get(i)?.day?.takeIf { it.coverage != Coverage.NONE }?.millis
                    SunSpot(slot.shortName, if (millis > 0) fmtShort(millis / 60_000) else "",
                        listOfNotNull(slot.name, fmt(millis / 60_000), coverageNote(slot.coverage)?.lowercase(),
                            before?.let { "${fmt(it / 60_000)} the week before" }).joinToString(", "),
                        millis, before, enabled = slot.day != null)
                }
                Suns(c, spots, largestOf(spots), weeks[at].indexOfFirst { it.start == picked.startMillis },
                    Modifier.padding(horizontal = PAGE_MARGIN), mark = { CoverageMark(c, weeks[at][it].coverage, Modifier) }) { i -> weeks[at][i].day?.let(onPick) }
            }
            val marks = week.map { it.coverage }.distinct().filter { it != Coverage.FULL }.sorted()
            if (marks.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.Center, Alignment.CenterVertically) {
                marks.forEach { mark ->
                    CoverageMark(c, mark, Modifier.padding(start = 12.dp, end = 6.dp))
                    Text(coverageNote(mark).orEmpty(), color = c.text2, fontSize = 13.sp)
                }
            }
        }

        // ── The picked day ──
        val usage = usageOn(picked)
        item("day") {
            val average = usual?.div(60_000) ?: 0L
            val difference = millisOn(picked) / 60_000 - average
            // A day with lost usage would always look like less.
            val compared = if (average <= 0 || picked.coverage != Coverage.FULL) null else {
                val than = if (viewingToday) "than usual by now" else "than the 7 days before"
                when {
                    difference > 0 -> "${fmt(difference)} more $than"
                    difference < 0 -> "${fmt(-difference)} less $than"
                    else -> if (viewingToday) "The same as usual by now" else "The same as the 7 days before"
                }
            }
            PartHeading(c, if (viewingToday) "Today" else SimpleDateFormat("EEEE, d MMM", Locale.getDefault()).format(Date(picked.startMillis)),
                fmt(millisOn(picked) / 60_000), compared ?: coverageNote(picked.coverage))
            if (usage.apps.isEmpty()) Text(if (viewingToday) "No app usage yet today." else "No app usage was recorded.",
                color = c.text2, fontSize = 15.sp, modifier = Modifier.padding(horizontal = PAGE_MARGIN))
            MostUsed(c, usage.apps.take(3)) { onOpenApp(it, picked.startMillis) }
            if (usage.apps.size > 3) MoreLink(c, "All ${usage.apps.size} apps") { onOpenDay(picked) }
            Spacer(Modifier.height(14.dp))
        }
        if (usage.visits.isNotEmpty()) item("timeline") {
            TimelineCard(c, usage.visits, usage.apps.take(3), picked.startMillis, onOpen = { onOpenTimeline(picked) })
            Spacer(Modifier.height(14.dp))
        }
        val topCategory = usage.apps.groupBy { it.category }.maxByOrNull { e -> e.value.sumOf { it.millis } }?.key
        if (usage.unlocks > 0 || usage.checks != null || topCategory != null) item("day-details") {
            Card(c) {
                DetailRow(c, "Unlocks", "${usage.unlocks}")
                usage.checks?.let {
                    Divider(c)
                    DetailRow(c, "Screen checks without unlocking", "$it")
                }
                if (topCategory != null) {
                    Divider(c)
                    DetailRow(c, "Most used category", topCategory.label)
                }
            }
        }

        // ── The whole week ──
        item("week") {
            CardLabel(c, if (isThisWeek) "This week" else "That week")
            UnlocksCard(c, week, habits?.firstApps.orEmpty(), week.indexOfFirst { it.start == picked.startMillis }, { slot -> slot.day?.let(::usageOn) },
                onPick = { slot -> slot.day?.let(onPick) }, onOpenApp = { onOpenApp(it, picked.startMillis) })
            Spacer(Modifier.height(14.dp))
        }
        habits?.let { found ->
            item("nights") {
                NightsCard(c, week, found, week.indexOfFirst { it.start == picked.startMillis }, isThisWeek) { slot -> slot.day?.let(onPick) }
            }
        }

        val changes = weekChanges.orEmpty().filter { it.thisWeek >= 60_000 || it.lastWeek >= 60_000 }.take(5)
        if (changes.isNotEmpty() && isThisWeek) item("changes") {
            CardLabel(c, "Compared with this time last week")
            Card(c) {
                changes.forEachIndexed { i, change ->
                    if (i > 0) Divider(c)
                    ValueRow(c, change.packageName, change.label, "${fmtTime(change.thisWeek)} this week", changeText(change)) {
                        onOpenApp(DayAppUsage(change.label, change.packageName, 0), today.startMillis)
                    }
                }
            }
        }
    }
}

/** How often the phone was picked up on each day, and what for. */
@Composable
private fun UnlocksCard(c: SchemeColors, week: List<DaySlot>, firstApps: List<FirstApp>, selected: Int, usageOn: (DaySlot) -> DayUsage?,
    onPick: (DaySlot) -> Unit, onOpenApp: (DayAppUsage) -> Unit) = Card(c) {
    val unlocks = week.sumOf { usageOn(it)?.unlocks ?: 0 }
    val checks = week.mapNotNull { usageOn(it)?.checks }
    CardTotal(c, "$unlocks", if (unlocks == 1) "Unlock" else "Unlocks")
    val bars = week.map { slot ->
        val day = usageOn(slot)
        Bar(slot.letter, "${slot.name}, ${day?.unlocks ?: 0} unlocks" + (day?.checks?.let { ", $it checks without unlocking" } ?: ""),
            listOf((day?.unlocks ?: 0).toLong() to c.chart2, (day?.checks ?: 0).toLong() to c.chartRest))
    }
    BarChart(c, bars, niceCount(bars.maxOf { it.total }), { "$it" }, height = 100.dp, selected = selected, onPick = { onPick(week[it]) })
    if (checks.isNotEmpty()) Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).background(c.chartRest, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text("${checks.sum()} screen checks without unlocking. A notification that lights up the screen counts too.",
            color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
    }
    Spacer(Modifier.height(16.dp))
    if (firstApps.isNotEmpty()) {
        Divider(c)
        Text("Opened first after unlocking", color = c.text2, fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp))
        val all = firstApps.sumOf { it.times }
        firstApps.take(3).forEach { first ->
            ValueRow(c, first.app.packageName, first.app.label, null, "${first.times} of $all") { onOpenApp(first.app) }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** The time between midnight and early morning, night by night. */
@Composable
private fun NightsCard(c: SchemeColors, week: List<DaySlot>, habits: WeekHabits, selected: Int, isThisWeek: Boolean, onPick: (DaySlot) -> Unit) = Card(c) {
    val ctx = LocalContext.current
    val total = habits.nights.sum()
    CardTotal(c, fmtTime(total), "Late at night, ${hourName(ctx, 0)} to ${hourName(ctx, UsageHelper.NIGHT_ENDS)}")
    if (total > 0) {
        val bars = week.mapIndexed { i, slot -> Bar(slot.letter, "${slot.name}, ${fmtTime(habits.nights[i])}", listOf(habits.nights[i] / 1000 to c.sun)) }
        val top = maxOf(niceMinutes((bars.maxOf { it.total } + 59) / 60), 10)
        BarChart(c, bars, top * 60, { axisMinutes(it / 60) }, height = 80.dp, selected = selected, onPick = { onPick(week[it]) })
        Spacer(Modifier.height(16.dp))
    }
    val before = habits.nightsBefore
    if (before != null) {
        if (total > 0) Divider(c)
        DetailRow(c, if (isThisWeek) "Same days last week" else "Week before", fmtTime(before))
    }
}

/** An app with something to say about it at the right. */
@Composable
private fun ValueRow(c: SchemeColors, packageName: String, label: String, note: String?, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AppIcon(packageName, label, c, Modifier.size(38.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = c.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, color = c.text2, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Text(value, color = c.text2, fontSize = 15.sp)
    }
}

// ── Parts that Week and Year share ────────────────────────────

/** Opens the rest of a list that isn't in a card. */
@Composable
internal fun MoreLink(c: SchemeColors, text: String, onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = PAGE_MARGIN - 12.dp).heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** What is said about a day that Serein couldn't record completely. */
private fun coverageNote(coverage: Coverage) = when (coverage) {
    Coverage.FULL -> null
    Coverage.PARTLY -> "Partly recorded"
    Coverage.NONE -> "Not recorded"
}

/** A dot for a day that was partly recorded, or an open one for a day that wasn't. */
@Composable
private fun CoverageMark(c: SchemeColors, coverage: Coverage, modifier: Modifier) {
    val dot = modifier.size(5.dp)
    when (coverage) {
        Coverage.FULL -> {}
        Coverage.PARTLY -> Box(dot.background(c.text2, CircleShape))
        Coverage.NONE -> Box(dot.border(1.dp, c.text2, CircleShape))
    }
}

internal fun changeText(change: AppChange): String {
    val difference = change.thisWeek / 60_000 - change.lastWeek / 60_000
    return when {
        difference > 0 -> "${fmt(difference)} more"
        difference < 0 -> "${fmt(-difference)} less"
        else -> "Same"
    }
}
