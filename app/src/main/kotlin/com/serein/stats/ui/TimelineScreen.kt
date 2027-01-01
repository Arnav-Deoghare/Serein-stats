package com.serein.stats.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.data.*
import com.serein.theme.CARD_MARGIN
import com.serein.theme.CARD_RADIUS
import com.serein.theme.SchemeColors
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.*

/** Follows the phone's 12 or 24 hour setting. */
private fun clock(ctx: Context, millis: Long): String =
    android.text.format.DateFormat.getTimeFormat(ctx).format(Date(millis))

/** "7 am", or "07:00" on a 24 hour phone. */
fun hourName(ctx: Context, hour: Int): String {
    val pattern = if (android.text.format.DateFormat.is24HourFormat(ctx)) "HH:mm" else "h a"
    return SimpleDateFormat(pattern, Locale.getDefault())
        .format(GregorianCalendar(2000, 0, 1, hour % 24, 0).time)
}

private const val MINUTE = 60_000L

/** A bar for each hour of a day, each up to 60 minutes. [hours] holds milliseconds per color. */
@Composable
fun HourChart(
    c: SchemeColors,
    hours: List<List<Pair<Long, Color>>>,
    selected: Int = -1,
    onPick: ((Int) -> Unit)? = null
) {
    val ctx = LocalContext.current
    val bars = hours.mapIndexed { h, parts ->
        val shown = if (selected < 0 || selected == h) parts else parts.map { (ms, color) -> ms to color.copy(alpha = 0.3f) }
        Bar("", "${hourName(ctx, h)}, ${fmtTime(parts.sumOf { it.first })}", shown)
    }
    // Two apps side by side in split screen can add up to more than an hour.
    val top = maxOf(niceMinutes((bars.maxOf { it.total } + MINUTE - 1) / MINUTE).coerceAtMost(120), 10)
    BarChart(c, bars, top * MINUTE, { axisMinutes(it / MINUTE) },
        axis = listOf(0, 6, 12, 18).map { hourName(ctx, it) }, onPick = onPick)
}

/** Each hour's time, with [topApps] in their chart colors and everything else in grey. */
private fun coloredHours(c: SchemeColors, visits: List<AppVisit>, topApps: List<DayAppUsage>, dayStart: Long): List<List<Pair<Long, Color>>> {
    val names = topApps.take(3).map { it.packageName }
    val top = names.map { name -> visits.filter { it.packageName == name }.byHour(dayStart) }
    val rest = visits.filter { it.packageName !in names }.byHour(dayStart)
    return (0..23).map { h -> top.mapIndexed { i, hours -> hours[h] to c.topAppColors[i] } + (rest[h] to c.chartRest) }
}

/** The day at a glance: when the phone was in use, from the first app to the last. */
@Composable
fun TimelineCard(c: SchemeColors, visits: List<AppVisit>, topApps: List<DayAppUsage>, dayStart: Long, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    Card(c) {
        CardTotal(c, "${clock(ctx, visits.first().startedAt)} to ${clock(ctx, visits.maxOf { it.endedAt })}", "First and last use")
        HourChart(c, remember(visits, topApps, c) { coloredHours(c, visits, topApps, dayStart) })
        Spacer(Modifier.height(16.dp))
        CardLink(c, "View timeline", onOpen)
    }
}

/** Back-to-back visits to the same app as one line, without apps that only passed through. */
private fun lines(visits: List<AppVisit>): List<AppVisit> {
    val lines = mutableListOf<AppVisit>()
    visits.filter { it.millis >= UsageHelper.SHORTEST_OPEN }.forEach { visit ->
        val last = lines.lastOrNull()
        if (last != null && last.packageName == visit.packageName && visit.startedAt - last.endedAt < MINUTE) {
            lines[lines.lastIndex] = last.copy(endedAt = visit.endedAt, millis = last.millis + visit.millis)
        } else lines += visit
    }
    return lines
}

/** Every visit of a day in order. [day] is null while it loads. Tap an hour to see only that hour; tap it again for the whole day. */
@Composable
fun TimelineScreen(c: SchemeColors, title: String, dayStart: Long, day: DayUsage?, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TitleBar(c, title, onBack)
        when {
            day == null -> Loading(c)
            day.visits.isEmpty() -> EmptyNote(c, "No visits were recorded on this day.")
            else -> Visits(c, dayStart, day)
        }
    }
}

@Composable
private fun Visits(c: SchemeColors, dayStart: Long, day: DayUsage) {
    val ctx = LocalContext.current
    var pickedHour by rememberSaveable { mutableStateOf(-1) }
    val hours = remember(day, c) { coloredHours(c, day.visits, day.apps, dayStart) }
    val names = remember(day) { day.apps.associate { it.packageName to it.label } }
    val shown = remember(day, pickedHour) {
        val zone = ZoneId.systemDefault()
        fun hourOf(at: Long) = Instant.ofEpochMilli(at).atZone(zone).hour
        lines(day.visits).filter { pickedHour < 0 || pickedHour in hourOf(it.startedAt)..hourOf(it.endedAt - 1) }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        item {
            Card(c) {
                val total = if (pickedHour < 0) day.millis else hours[pickedHour].sumOf { it.first }
                CardTotal(c, fmtTime(total),
                    if (pickedHour < 0) "Total screen time"
                    else "${hourName(ctx, pickedHour)} to ${hourName(ctx, pickedHour + 1)}")
                HourChart(c, hours, selected = pickedHour, onPick = { pickedHour = if (it == pickedHour) -1 else it })
                Spacer(Modifier.height(16.dp))
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            Card(c) {
                DetailRow(c, "First use", clock(ctx, day.visits.first().startedAt))
                Divider(c)
                DetailRow(c, "Last use", clock(ctx, day.visits.maxOf { it.endedAt }))
                Divider(c)
                DetailRow(c, "${hourName(ctx, 0)} to ${hourName(ctx, 5)}", fmtTime(hours.take(5).sumOf { h -> h.sumOf { it.first } }))
            }
            Spacer(Modifier.height(14.dp))
        }
        // Separate items that look like one card, because a day can have hundreds of visits.
        itemsIndexed(shown) { i, visit ->
            val top = if (i == 0) CARD_RADIUS else 0.dp
            val bottom = if (i == shown.lastIndex) CARD_RADIUS else 0.dp
            Column(Modifier.fillMaxWidth().padding(horizontal = CARD_MARGIN)
                .clip(RoundedCornerShape(top, top, bottom, bottom)).background(c.card)) {
                if (i > 0) Divider(c)
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val label = names[visit.packageName] ?: visit.packageName
                    AppIcon(visit.packageName, label, c, Modifier.size(32.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label, color = c.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(clock(ctx, visit.startedAt), color = c.text2, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(fmtTime(visit.millis), color = c.text2, fontSize = 15.sp)
                }
            }
        }
    }
}
