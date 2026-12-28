package com.serein.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.desktop.data.AppRecord
import com.serein.desktop.data.AppUse
import com.serein.desktop.data.DayUse
import com.serein.desktop.windows.Sites
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** What the screens can do. Tests and previews put something else in its place. */
interface Actions {
    fun day(date: LocalDate): DayUse
    fun firstDay(): LocalDate?
    fun apps(): List<AppRecord>
    /** The websites used in [browser] on [date], most used first. */
    fun sites(browser: AppRecord, date: LocalDate): List<AppUse>
    /** Ids of the browsers whose websites are being recorded now. */
    fun connectedBrowsers(): Set<String>
    fun setCounted(app: AppRecord, counted: Boolean)
    /** Null when Serein isn't installed, so Windows can't start it. */
    var startsWithWindows: Boolean?
    /** Whether the question about starting with Windows was answered. */
    var startupAsked: Boolean
    var theme: Theme
    var widget: Boolean
    var widgetOnTop: Boolean
    /** Both show a file picker and return what to tell the person, or null if they closed it. */
    fun saveBackup(): String?
    fun restoreBackup(): String?
}

private val TABS = listOf(Tab("Home", Icons.Home), Tab("Week", Icons.Week), Tab("Settings", Icons.Settings))

/** [now] changes every few seconds, which reads the numbers again. */
@Composable
fun SereinApp(actions: Actions, today: LocalDate, now: Long, startTab: Int = 0) {
    var theme by remember { mutableStateOf(actions.theme) }
    val c = theme.colors()
    var tab by remember { mutableStateOf(startTab) }
    SereinTheme(c) {
        Column(Modifier.fillMaxSize().background(c.bg)) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomeScreen(c, actions, today, now)
                    1 -> WeekScreen(c, actions, today, now)
                    else -> SettingsScreen(c, actions, now, theme) { theme = it; actions.theme = it }
                }
            }
            BottomBar(c, TABS, tab) { tab = it }
        }
    }
}

@Composable
private fun Screen(c: Colors, title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    TitleBar(c, title)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp), content = content)
}

@Composable
private fun HomeScreen(c: Colors, actions: Actions, today: LocalDate, now: Long) = Screen(c, "Serein") {
    val use = remember(today, now) { actions.day(today) }
    var asked by remember { mutableStateOf(actions.startupAsked) }
    if (!asked && actions.startsWithWindows == false) {
        fun answer(start: Boolean) {
            if (start) actions.startsWithWindows = true
            actions.startupAsked = true
            asked = true
        }
        Card(c) {
            Text("Start Serein when you sign in?", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp))
            Text("It only records while it's running. It sits by the clock and doesn't open a window.",
                color = c.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                TextAction(c, "Start it") { answer(true) }
                TextAction(c, "Not now") { answer(false) }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
    val top = use.apps.take(3)
    Card(c) {
        Column(Modifier.padding(20.dp)) {
            Row {
                Column(Modifier.weight(1f)) {
                    Text("Screen time today", color = c.text2, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Text(fmt(use.millis / 60_000), color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(if (use.unlocks == 1) "1 unlock" else "${use.unlocks} unlocks", color = c.text2, fontSize = 14.sp)
                }
                Ring(c, top.mapIndexed { i, it -> it.millis to c.topAppColors[i] } + (use.millis - top.sumOf { it.millis } to c.chartRest), Modifier.size(100.dp))
            }
            Spacer(Modifier.height(16.dp))
            if (top.isEmpty()) Text("Nothing recorded yet today.", color = c.text2, fontSize = 15.sp)
            top.forEachIndexed { i, it -> UseRow(c, actions, it, today, now, c.topAppColors[i]) }
        }
    }
    if (use.apps.size > 3) {
        CardLabel(c, "Other apps")
        Card(c) { Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { use.apps.drop(3).forEach { UseRow(c, actions, it, today, now, null) } } }
    }
}

/** An app's time on [date]. A browser's row opens a list of its websites. */
@Composable
private fun UseRow(c: Colors, actions: Actions, use: AppUse, date: LocalDate, now: Long, dot: Color?, note: String? = null) = key(use.app.id, date) {
    if (use.app.id !in Sites.BROWSERS) {
        AppRow(c, use.app, dot, fmtTime(use.millis), note)
    } else {
        var open by remember { mutableStateOf(false) }
        Box(Modifier.clickable(onClickLabel = if (open) "Hide websites" else "Show websites", role = Role.Button) { open = !open }) {
            AppRow(c, use.app, dot, fmtTime(use.millis), note, open)
        }
        if (open) Column(Modifier.padding(start = if (dot == null) 38.dp else 63.dp, bottom = 8.dp)) {
            val sites = remember(now) { actions.sites(use.app, date) }
            Text("Websites", color = c.text2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 4.dp))
            sites.forEach { SiteRow(c, it.app.label, it.millis, c.text) }
            // New tabs, private windows, and the time before Driftlog was connected.
            val rest = use.millis - sites.sumOf { it.millis }
            if (rest >= 1_000 || sites.isEmpty()) SiteRow(c, "No website known", rest, c.text2)
        }
    }
}

@Composable
private fun SiteRow(c: Colors, name: String, millis: Long, color: Color) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Text(name, color = color, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    Spacer(Modifier.width(12.dp))
    Text(fmtTime(millis), color = color, fontSize = 14.sp)
}

@Composable
private fun TextAction(c: Colors, text: String, onClick: () -> Unit) {
    Text(text, color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp))
}

private val SHORT_DATE = DateTimeFormatter.ofPattern("d MMM")

@Composable
private fun WeekScreen(c: Colors, actions: Actions, today: LocalDate, now: Long) = Screen(c, "Screen time") {
    var picked by remember { mutableStateOf(today) }
    val monday = picked.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val first = remember(today) { actions.firstDay() ?: today }
    val week = remember(monday, now) { (0L..6L).map { monday.plusDays(it) }.map { if (it in first..today) actions.day(it) else DayUse(it, emptyList(), 0) } }
    val day = week[picked.dayOfWeek.ordinal]

    Stepper(c, "${SHORT_DATE.format(monday)} – ${SHORT_DATE.format(monday.plusDays(6))}",
        onPrevious = if (monday > first) ({ picked = maxOf(monday.minusDays(1), first) }) else null,
        onNext = if (monday.plusDays(7) <= today) ({ picked = minOf(monday.plusDays(13), today) }) else null)
    Spacer(Modifier.height(8.dp))
    Card(c) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp)) {
            Text(fmt(day.millis / 60_000), color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            val name = when (picked) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> picked.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + ", " + SHORT_DATE.format(picked)
            }
            Text("$name · " + if (day.unlocks == 1) "1 unlock" else "${day.unlocks} unlocks", color = c.text2, fontSize = 14.sp)
        }
        BarChart(c, week.map { Bar(it.date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), it.millis) },
            selected = picked.dayOfWeek.ordinal, enabled = { week[it].date in first..today }) { picked = week[it].date }
        Spacer(Modifier.height(16.dp))
    }
    if (day.apps.isEmpty()) {
        Text("Nothing recorded on this day.", color = c.text2, fontSize = 15.sp, modifier = Modifier.padding(24.dp))
    } else {
        CardLabel(c, "Apps")
        Card(c) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                day.apps.forEach { UseRow(c, actions, it, picked, now, null, if (it.opens == 1) "Opened once" else "Opened ${it.opens} times") }
            }
        }
    }
}

/** Shows the state of its row, which is what gets clicked. */
@Composable
private fun OnOff(c: Colors, on: Boolean) = Switch(on, onCheckedChange = null, colors = SwitchDefaults.colors(
    checkedThumbColor = c.onAccent, checkedTrackColor = c.accent,
    uncheckedThumbColor = c.text2, uncheckedTrackColor = c.card, uncheckedBorderColor = c.text2))

@Composable
private fun SettingsScreen(c: Colors, actions: Actions, now: Long, theme: Theme, onTheme: (Theme) -> Unit) = Screen(c, "Settings") {
    var starts by remember { mutableStateOf(actions.startsWithWindows) }
    CardLabel(c, "Recording")
    Card(c) {
        if (starts == null) {
            LinkRow(c, "Start with Windows", "Only works for the installed Serein, not when run from the code.", onClick = {})
        } else {
            fun flip() { actions.startsWithWindows = !starts!!; actions.startupAsked = true; starts = actions.startsWithWindows }
            LinkRow(c, "Start with Windows", "Serein only records while it's running.", onClick = ::flip) { OnOff(c, starts!!) }
        }
        Divider(c)
        Text("Time counts while an app's window is in front. It stops when the computer is locked, the display is off, or nothing was touched for five minutes. A video, call or game that keeps the display on still counts.",
            color = c.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
    }

    var message by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf(actions.apps()) }
    CardLabel(c, "Backup")
    Card(c) {
        LinkRow(c, "Save a backup", "Your whole history on this computer, in one file.", onClick = { actions.saveBackup()?.let { message = it } })
        Divider(c)
        LinkRow(c, "Restore a backup", "Adds to the history here and never replaces it.",
            onClick = { actions.restoreBackup()?.let { message = it; apps = actions.apps() } })
        message?.let { Text(it, color = c.accent, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
    }

    CardLabel(c, "Widget")
    Card(c) {
        LinkRow(c, "Show on the desktop", "Today's screen time and top apps. Drag it anywhere, or click it to open Serein.",
            onClick = { actions.widget = !actions.widget }) { OnOff(c, actions.widget) }
        if (actions.widget) {
            Divider(c)
            LinkRow(c, "Keep above other windows", onClick = { actions.widgetOnTop = !actions.widgetOnTop }) { OnOff(c, actions.widgetOnTop) }
        }
    }

    val connected = remember(now) { actions.connectedBrowsers() }
    CardLabel(c, "Websites")
    Card(c) {
        Sites.BROWSERS.forEach { (id, name) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(name, color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text(if (id in connected) "Connected" else "Not connected", color = if (id in connected) c.accent else c.text2, fontSize = 14.sp)
            }
        }
        Divider(c)
        Text("To see the time per website, load or reload the Driftlog extension on the browser's extensions page. Private windows are never included.",
            color = c.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
    }

    CardLabel(c, "Theme")
    Card(c) {
        Theme.values().forEach {
            LinkRow(c, it.label, onClick = { onTheme(it) }) { RadioButton(it == theme, onClick = null) }
        }
    }

    CardLabel(c, "Apps that count")
    Card(c) {
        if (apps.isEmpty()) Text("Apps show up here once you've used them.", color = c.text2, fontSize = 15.sp, modifier = Modifier.padding(20.dp))
        apps.sortedBy { it.label.lowercase() }.forEach { app ->
            fun flip() { actions.setCounted(app, !app.counts); apps = actions.apps() }
            LinkRow(c, app.label, onClick = ::flip) { OnOff(c, app.counts) }
        }
    }
}
