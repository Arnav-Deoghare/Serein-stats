package com.serein.stats.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.data.*
import com.serein.theme.BigTotals
import com.serein.theme.PAGE_MARGIN
import com.serein.theme.PartHeading
import com.serein.theme.SchemeColors
import com.serein.theme.SunSpot
import com.serein.theme.Suns
import com.serein.theme.largestOf
import kotlinx.coroutines.CancellationException
import java.text.SimpleDateFormat
import java.util.*

@Composable
internal fun YearView(
    c: SchemeColors,
    todayMinutes: Long,
    days: List<DaySummary>,
    onOpenApp: (DayAppUsage) -> Unit,
    onOpenPeriod: (String, PeriodUsage) -> Unit
) {
    val ctx = LocalContext.current
    var history by remember { mutableStateOf<YearHistory?>(null) }
    // Read again when today's total changes, not on every refresh.
    LaunchedEffect(todayMinutes, days.size) {
        history = try {
            UsageHelper.getYears(ctx)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { history ?: YearHistory(emptyList(), null) }
    }
    val loaded = history
    if (loaded == null) {
        Loading(c)
    } else {
        YearContent(c, loaded, days, onOpenApp, onOpenPeriod)
    }
}

/** A month's time over its sun, where only hours fit. */
private fun fmtHours(minutes: Long) = when {
    minutes <= 0 -> ""
    minutes < 60 -> "${minutes}m"
    else -> "${(minutes + 30) / 60}h"
}

/** One year at a time, as twelve suns. Tap a month to see only that month; tap it again for the whole year. */
@Composable
fun YearContent(
    c: SchemeColors,
    history: YearHistory,
    days: List<DaySummary>,
    onOpenApp: (DayAppUsage) -> Unit,
    onOpenPeriod: (String, PeriodUsage) -> Unit
) {
    var pickedYear by rememberSaveable { mutableStateOf<Int?>(null) }
    var pickedMonth by rememberSaveable { mutableStateOf<Int?>(null) }
    val year = history.years.firstOrNull { it.year == pickedYear } ?: history.years.lastOrNull()
    if (year == null) {
        Text("Your history couldn't be read.", color = c.text2, fontSize = 16.sp, modifier = Modifier.padding(24.dp))
        return
    }
    fun monthName(month: Int, pattern: String) =
        SimpleDateFormat(pattern, Locale.getDefault()).format(GregorianCalendar(year.year, month, 1).time)

    val month = pickedMonth
    val title = if (month == null) "${year.year}" else monthName(month, "LLLL yyyy")
    val usage = if (month == null) year.all else year.months[month]

    // A year or a month, cut off at this moment if it isn't over yet.
    val now = System.currentTimeMillis()
    fun span(month: Int?): LongRange = GregorianCalendar(year.year, month ?: 0, 1).timeInMillis until
        (if (month == null) GregorianCalendar(year.year + 1, 0, 1) else GregorianCalendar(year.year, month + 1, 1)).timeInMillis
    fun share(of: PeriodUsage, span: LongRange) = fmtShare(of.millis, minOf(span.last + 1, now) - span.first)
    val shown = span(month)
    val soFar = shown.last >= now

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = underBar())) {
        if (history.years.size > 1) item {
            val at = history.years.indexOf(year)
            fun goTo(index: Int): (() -> Unit)? = history.years.getOrNull(index)?.let { other ->
                { pickedYear = other.year; pickedMonth = null }
            }
            Stepper(c, "${year.year}", "Previous year", "Next year", goTo(at - 1), goTo(at + 1))
        }
        item {
            val whole = span(null)
            BigTotals(c, fmt(year.all.minutes), if (history.years.size > 1) "${fmt(year.all.dailyAverage)} a day" else "In ${year.year}",
                share(year.all, whole), if (whole.last >= now) "Of the year so far" else "Of the year")
            val spots = year.months.mapIndexed { i, inMonth ->
                SunSpot(monthName(i, "LLL"), fmtHours(inMonth.minutes), "${monthName(i, "LLLL")}, ${fmt(inMonth.minutes)}",
                    inMonth.millis, enabled = inMonth.millis > 0)
            }
            val most = largestOf(spots)
            // Two rows of six, at the same scale.
            listOf(0, 6).forEach { first ->
                Suns(c, spots.subList(first, first + 6), most, if (month == null) -1 else if (month in first..first + 5) month - first else NOT_HERE,
                    Modifier.padding(horizontal = PAGE_MARGIN)) { i -> pickedMonth = (first + i).takeIf { it != month } }
            }
        }
        item {
            PartHeading(c, if (month == null) "All of ${year.year}" else title, fmt(usage.minutes),
                if (month == null) null else "Tap ${monthName(month, "LLLL")} again for the whole year")
            MostUsed(c, usage.apps.take(3), onOpenApp)
            if (usage.apps.size > 3) MoreLink(c, "All ${usage.apps.size} apps") { onOpenPeriod(title, usage) }
            Spacer(Modifier.height(14.dp))
        }
        item {
            Card(c) {
                DetailRow(c, "Daily average", fmt(usage.dailyAverage))
                if (month != null) {
                    Divider(c)
                    DetailRow(c, "Share of ${monthName(month, "LLLL")}", share(usage, shown) + if (soFar) " so far" else "")
                }
                // Days before the history starts count as phone-free above, so show the share without them too.
                val start = history.firstDay
                if (start != null && start > shown.first && start < minOf(shown.last, now)) {
                    Divider(c)
                    DetailRow(c, "Share since ${fmtDate(start)}", share(usage, start..shown.last))
                }
                val missing = days.count { it.coverage == Coverage.NONE && it.startMillis in shown }
                if (missing > 0) {
                    Divider(c)
                    DetailRow(c, "Not recorded", if (missing == 1) "1 day" else "$missing days")
                }
                if (month == null) {
                    val busiest = year.months.indices.maxByOrNull { year.months[it].dailyAverage } ?: 0
                    if (year.months[busiest].minutes > 0) {
                        Divider(c)
                        DetailRow(c, "Highest daily average",
                            "${monthName(busiest, "LLLL")}, ${fmt(year.months[busiest].dailyAverage)}")
                    }
                }
                val topCategory = usage.apps.groupBy { it.category }.maxByOrNull { e -> e.value.sumOf { it.millis } }?.key
                if (topCategory != null) {
                    Divider(c)
                    DetailRow(c, "Most used category", topCategory.label)
                }
            }
            val firstDay = history.firstDay
            if (firstDay != null && year == history.years.first()) {
                Text("Your history starts on ${fmtDate(firstDay)}. Averages only count days with usage.",
                    color = c.text2, fontSize = 13.sp, lineHeight = 19.sp,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
            }
        }
    }
}

/** The picked month is in the other row, so every sun in this one fades. */
private const val NOT_HERE = 99
