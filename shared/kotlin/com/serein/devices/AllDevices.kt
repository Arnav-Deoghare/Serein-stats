package com.serein.devices

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.theme.BigTotals
import com.serein.theme.CARD_MARGIN
import com.serein.theme.CARD_RADIUS
import com.serein.theme.DisplayFont
import com.serein.theme.HorizonTabs
import com.serein.theme.PAGE_MARGIN
import com.serein.theme.SchemeColors
import com.serein.theme.ShareBar
import com.serein.theme.Split
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private enum class Period(val label: String) { DAY("Day"), WEEK("Week"), ALL("All time") }

private val SHORT = DateTimeFormatter.ofPattern("d MMM")
private val WITH_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy")
private val MOMENT = DateTimeFormatter.ofPattern("d MMM, HH:mm")

/**
 * The page with screen time on every device, for the phone and the computer. Goes in a column that scrolls.
 * [here] is what to call this device in a sentence, [load] reads the days from one to another, and a new
 * [refresh] reads them again. [message] is what came of adding or removing a device.
 * With [onAnswer] it asks whether two devices are the same. While [syncing], other devices come by themselves.
 */
@Composable
fun AllDevices(
    c: SchemeColors, today: LocalDate, firstDay: LocalDate, here: String, format: (Long) -> String, refresh: Any?,
    message: String?, working: Boolean, syncing: Boolean, onAnswer: ((Boolean) -> Unit)?, load: suspend (LocalDate, LocalDate) -> AllUse, onAdd: () -> Unit, onRemove: (DeviceUse) -> Unit,
) {
    var period by rememberSaveable { mutableStateOf(Period.DAY) }
    var back by rememberSaveable { mutableStateOf(0) }   // days or weeks before the current one
    var all by rememberSaveable { mutableStateOf(true) }
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(back.toLong())
    val (first, last) = when (period) {
        Period.DAY -> today.minusDays(back.toLong()).let { it to it }
        Period.WEEK -> monday to minOf(monday.plusDays(6), today)
        Period.ALL -> minOf(firstDay, today) to today
    }
    // Stays null only until the first read. Later ones replace it in place, but never show one period under another's name.
    var shown by remember { mutableStateOf<Triple<LocalDate, LocalDate, AllUse>?>(null) }
    LaunchedEffect(first, last, refresh) { shown = Triple(first, last, load(first, last)) }
    val use = shown?.takeIf { it.first == first && it.second == last }?.third

    HorizonTabs(c, Period.values().map { it.label }, period.ordinal) { period = Period.values()[it]; back = 0 }
    if (period != Period.ALL) Steps(c, when {
        period == Period.WEEK -> "${SHORT.format(monday)} – ${SHORT.format(monday.plusDays(6))}"
        back == 0 -> "Today"
        back == 1 -> "Yesterday"
        else -> (if (first.year == today.year) SHORT else WITH_YEAR).format(first)
    }, if (period == Period.DAY) "day" else "week", onPrevious = if (first > firstDay) ({ back++ }) else null, onNext = if (back > 0) ({ back-- }) else null)

    val several = use != null && use.devices.size > 1
    BigTotals(c, use?.let { format(if (all) it.added else it.here.millis) } ?: "", when {
        use == null -> ""
        !all || !several -> "On $here"
        else -> "On ${use.devices.size} devices, added up"
    }, null, "")
    // With only this device there is nothing to turn off. Looks at the last read, so it stays put while another one loads.
    if ((shown?.third?.devices?.size ?: 1) > 1) {
        Spacer(Modifier.height(10.dp))
        Group(c) {
            Row(Modifier.fillMaxWidth().toggleable(all, role = Role.Switch) { all = it }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Include all devices", color = c.text, fontSize = 16.sp)
                    Text(if (all) "Turn off to see only $here" else "Turn on to add your other devices", color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
                }
                Spacer(Modifier.width(12.dp))
                Switch(all, onCheckedChange = null, colors = SwitchDefaults.colors(
                    checkedThumbColor = c.onAccent, checkedTrackColor = c.accent, checkedBorderColor = c.accent,
                    uncheckedThumbColor = c.text2, uncheckedTrackColor = c.card, uncheckedBorderColor = c.text2))
            }
        }
    }

    if (several && use != null) {
        Heading(c, "Overlap counted once")
        Group(c) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp)) {
                Text(format(use.once), color = c.text, fontFamily = DisplayFont, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("When devices were on at the same time, only one of them counts.", color = c.text2, fontSize = 14.sp, lineHeight = 19.sp)
                if (period == Period.DAY) Lanes(c, use.devices, first)
            }
            Split(c)
            Stat(c, "All devices added up", format(use.added))
            Split(c)
            Stat(c, "Overlap left out", format(use.overlap.extra),
                // Three at once leave out two, so then the two numbers differ.
                if (use.overlap.extra - use.overlap.atOnce >= 60_000) "Two or more devices were on for ${format(use.overlap.atOnce)}" else null)
            if (use.devices.any { it.untimed >= 60_000 }) Note(c, "Some older days have a total but no times, so any overlap on them isn't known.")
        }
    }

    Heading(c, "Devices")
    Group(c) {
        val most = use?.devices?.maxOfOrNull { it.millis }?.coerceAtLeast(1) ?: 1
        use?.devices?.forEachIndexed { i, device ->
            if (i > 0) Split(c)
            DeviceRow(c, device, format, most, last, syncing, onRemove)
        }
        if (use != null) Split(c)
        Column(Modifier.fillMaxWidth().clickable(enabled = !working, role = Role.Button, onClick = onAdd).padding(horizontal = 20.dp, vertical = 14.dp)) {
            Text(if (several) "Add or update a device" else "Add a device", color = if (working) c.text2 else c.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text((if (syncing) "Devices that sync show up by themselves. For one that doesn't, save a backup there and pick that file here."
                else "Turn on Settings > Sync on both devices. Or use Settings > Save a backup on the other one, and pick that file here."), color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (use != null && use.shared >= 60_000) Note(c, "${format(use.shared)} was in the history of two devices, such as after moving to a new phone. It counts once.")
        if (message != null) Note(c, message)
        if (onAnswer != null) Row(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp)) {
            listOf("The same" to true, "Another one" to false).forEach { (label, same) ->
                Text(label, color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(role = Role.Button) { onAnswer(same) }.padding(horizontal = 12.dp, vertical = 12.dp))
            }
        }
    }
}

/** A device and its time. Another device's row opens to remove it. [last] is the last day on the page. */
@Composable
private fun DeviceRow(c: SchemeColors, device: DeviceUse, format: (Long) -> String, most: Long, last: LocalDate, syncing: Boolean, onRemove: (DeviceUse) -> Unit) = key(device.id) {
    var open by remember { mutableStateOf(false) }
    val asOf = device.asOf
    Column(Modifier.fillMaxWidth()
        .then(if (asOf == null) Modifier else Modifier.clickable(onClickLabel = if (open) "Close" else "Show options") { open = !open })
        .padding(horizontal = 20.dp, vertical = 14.dp)) {
        Row {
            Text(device.name, color = c.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(format(device.millis), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        if (asOf != null) {
            val until = Instant.ofEpochMilli(asOf).atZone(ZoneId.systemDefault())
            val update = if (device.id == IPAD_FROM_MAC) "The rest comes by itself, often hours later." else if (syncing) "The rest comes the next time it syncs." else "Add a newer backup to update it."
            Text(if (until.toLocalDate() > last) "History up to ${MOMENT.format(until)}" else "Only up to ${MOMENT.format(until)}. $update",
                color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.height(6.dp))
        ShareBar(c, device.millis.toFloat() / most)
    }
    if (open) Text(if (syncing) "Remove ${device.name} from all devices" else "Remove ${device.name} from here", color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onRemove(device) }.padding(horizontal = 20.dp, vertical = 14.dp))
}

/** A day from midnight to midnight, with a line for each device. Where the lines are both filled, they overlap. */
@Composable
private fun Lanes(c: SchemeColors, devices: List<DeviceUse>, day: LocalDate) {
    val zone = ZoneId.systemDefault()
    val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val length = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - from
    Column(Modifier.fillMaxWidth().padding(top = 14.dp).semantics(mergeDescendants = true) { contentDescription = "When each device was used, from midnight to midnight" }) {
        devices.forEach { device ->
            Text(device.name, color = c.text2, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Canvas(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(c.pill)) {
                device.spans.forEach {
                    val left = size.width * (it.startedAt - from) / length
                    drawRect(c.sun, Offset(left, 0f), Size(maxOf(1.dp.toPx(), size.width * (it.endedAt - it.startedAt) / length), size.height))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("00", "06", "12", "18").forEach { Text(it, color = c.text2, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Group(c: SchemeColors, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = CARD_MARGIN).clip(RoundedCornerShape(CARD_RADIUS)).background(c.card), content = content)

@Composable
private fun Heading(c: SchemeColors, text: String) = Text(text, color = c.text, fontFamily = DisplayFont, fontSize = 17.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.padding(start = PAGE_MARGIN, end = PAGE_MARGIN, top = 26.dp, bottom = 10.dp))

@Composable
private fun Stat(c: SchemeColors, label: String, value: String, note: String? = null) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = c.text, fontSize = 16.sp)
            if (note != null) Text(note, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(16.dp))
        Text(value, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }

@Composable
private fun Note(c: SchemeColors, text: String) {
    Split(c)
    Text(text, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
}

/** A day or week, with arrows to the one before and after. An arrow with nowhere to go is faded. */
@Composable
private fun Steps(c: SchemeColors, label: String, unit: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
    @Composable
    fun Arrow(name: String, left: Boolean, onClick: (() -> Unit)?) =
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() }.semantics { contentDescription = name },
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(8.dp, 14.dp)) {
                val tip = if (left) 0f else size.width
                val line = Path().apply { moveTo(size.width - tip, 0f); lineTo(tip, size.height / 2); lineTo(size.width - tip, size.height) }
                drawPath(line, if (onClick != null) c.text else c.pill, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
        Arrow("Previous $unit", true, onPrevious)
        Text(label, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 150.dp))
        Arrow("Next $unit", false, onNext)
    }
}
