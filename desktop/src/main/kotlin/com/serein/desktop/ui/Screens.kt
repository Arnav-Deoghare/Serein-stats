package com.serein.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.desktop.data.AppRecord
import com.serein.desktop.data.AppUse
import com.serein.desktop.data.DayUse
import com.serein.desktop.data.PauseRules
import com.serein.desktop.mac.IpadStatus
import com.serein.desktop.onMac
import com.serein.desktop.thisComputer
import com.serein.desktop.windows.Sites
import com.serein.desktop.sync.ComputerSync
import com.serein.devices.Added
import com.serein.devices.AllDevices
import com.serein.devices.AllUse
import com.serein.sync.SyncRows
import com.serein.sync.SyncState
import com.serein.theme.ColorScheme
import com.serein.theme.BigTotals
import com.serein.theme.HalfMark
import com.serein.theme.Horizon
import com.serein.theme.PAGE_MARGIN
import com.serein.theme.PartHeading
import com.serein.theme.SchemeColors
import com.serein.theme.SereinMaterial
import com.serein.theme.SunSpot
import com.serein.theme.Suns
import com.serein.theme.TAB_BAR_SPACE
import com.serein.theme.behindGlass
import com.serein.theme.colors
import com.serein.theme.largestOf
import com.serein.theme.rememberGlass
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** What the screens can do. Tests and previews put something else in its place. */
interface Actions {
    fun day(date: LocalDate): DayUse
    fun firstDay(): LocalDate?
    fun apps(): List<AppRecord>
    /** The time used on that day up to that moment, or null from before the history starts. */
    fun usedBy(moment: LocalDateTime): Long?
    /** The websites used in [browser] on [date], most used first. */
    fun sites(browser: AppRecord, date: LocalDate): List<AppUse>
    /** Ids of the browsers whose websites are being recorded now. */
    fun connectedBrowsers(): Set<String>
    fun setCounted(app: AppRecord, counted: Boolean)
    /** How far the iPad's time has come. Null on Windows, and until the first look. */
    fun ipad(): IpadStatus? = null
    /** Lets the person choose the folder that has the iPad's time. */
    fun allowIpad() {}
    /** Starts bringing the iPad's time in again after it was removed. */
    fun bringIpad() {}
    /** Null when Serein isn't installed, so the computer can't start it. */
    var startsWithWindows: Boolean?
    /** Whether the question about starting when you sign in was answered. */
    var startupAsked: Boolean
    var theme: ColorScheme
    var widget: Boolean
    var widgetOnTop: Boolean
    var pauseRules: PauseRules
    /** Both show a file picker and return what to tell the person, or null if they closed it. */
    fun saveBackup(): String?
    fun restoreBackup(): String?
    /** Screen time on every device whose history is here, between two days. */
    suspend fun allDevices(first: LocalDate, last: LocalDate): AllUse
    /** The first day with anything on another device. */
    fun firstDayElsewhere(): LocalDate?
    /** Shows a file picker for another device's backup, like the two above. */
    fun addDevice(): Added?
    fun removeDevice(id: String)
    /** Null in tests and previews. */
    val sync: ComputerSync? get() = null
}

private val TABS = listOf(Tab("Home", Icons.Home), Tab("Week", Icons.Week), Tab("Settings", Icons.Settings))

/** [now] changes every few seconds, which reads the numbers again. */
@Composable
fun SereinApp(actions: Actions, today: LocalDate, now: Long, startTab: Int = 0) {
    var theme by remember { mutableStateOf(actions.theme) }
    val c = theme.colors()
    var tab by remember { mutableStateOf(startTab) }
    var inDevices by remember { mutableStateOf(false) }
    SereinMaterial(c) {
        val glass = rememberGlass()
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().behindGlass(glass).background(c.bg)) {
                when (tab) {
                    0 -> if (inDevices) DevicesScreen(c, actions, today, now) { inDevices = false } else HomeScreen(c, actions, today, now) { inDevices = true }
                    1 -> WeekScreen(c, actions, today, now)
                    else -> SettingsScreen(c, actions, now, theme) { theme = it; actions.theme = it }
                }
            }
            BottomBar(c, glass, TABS, tab, { if (it == tab) inDevices = false; tab = it }, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Screen(c: SchemeColors, title: String, onBack: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    TitleBar(c, title, onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = TAB_BAR_SPACE), content = content)
}

@Composable
private fun HomeScreen(c: SchemeColors, actions: Actions, today: LocalDate, now: Long, onDevices: () -> Unit) = Screen(c, "Serein") {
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
    val yesterday = remember(today, now) { actions.usedBy(today.minusDays(1).atTime(LocalTime.now())) }
    Horizon(c, use.millis, yesterday, format = { fmt(it / 60_000) }, note = if (use.unlocks == 1) "1 unlock" else "${use.unlocks} unlocks")
    Spacer(Modifier.height(14.dp))
    Card(c) { LinkRow(c, "All devices", "Your total on every device, with overlap counted once", onClick = onDevices) }
    val top = use.apps.take(3)
    if (top.isEmpty()) {
        Text("Nothing recorded yet today.", color = c.text2, fontSize = 15.sp, modifier = Modifier.padding(horizontal = PAGE_MARGIN, vertical = 16.dp))
    } else {
        CardLabel(c, "Most used")
        Column(Modifier.padding(horizontal = PAGE_MARGIN)) {
            top.forEach { UseRow(c, actions, it, today, now, share = it.millis.toFloat() / top.first().millis) }
        }
    }
    if (use.apps.size > 3) {
        CardLabel(c, "Other apps")
        Card(c) { Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { use.apps.drop(3).forEach { UseRow(c, actions, it, today, now) } } }
    }
}

@Composable
private fun DevicesScreen(c: SchemeColors, actions: Actions, today: LocalDate, now: Long, onBack: () -> Unit) = Screen(c, "All devices", onBack) {
    var message by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableStateOf(0) }
    var question by remember { mutableStateOf<Added?>(null) }
    fun tell(added: Added) { message = added.message; question = added.takeIf { it.answer != null }; version++ }
    val sync = actions.sync?.control?.state?.collectAsState()?.value
    LaunchedEffect(Unit) { actions.sync?.syncNow(onlyIfOld = true) }
    val first = remember(today, version) { listOfNotNull(actions.firstDay(), actions.firstDayElsewhere()).minOrNull() ?: today }
    AllDevices(c, today, first, here = thisComputer.replaceFirstChar { it.lowercase() }, ::fmtTime, refresh = Triple(now, version, sync?.updated), message, working = false, syncing = sync?.mode == SyncState.Mode.ON,
        onAnswer = question?.answer?.let { answer -> { same -> tell(Added(answer(same))) } },
        load = actions::allDevices,
        onAdd = { actions.addDevice()?.let(::tell) },
        onRemove = { actions.removeDevice(it.id!!); tell(Added("Removed ${it.name}.")) })
}

/** An app's time on [date]. A browser's row opens a list of its websites. */
@Composable
private fun UseRow(c: SchemeColors, actions: Actions, use: AppUse, date: LocalDate, now: Long, note: String? = null, share: Float? = null) = key(use.app.id, date) {
    if (use.app.id !in Sites.BROWSERS) {
        AppRow(c, use.app, fmtTime(use.millis), note, share = share)
    } else {
        var open by remember { mutableStateOf(false) }
        Box(Modifier.clickable(onClickLabel = if (open) "Hide websites" else "Show websites", role = Role.Button) { open = !open }) {
            AppRow(c, use.app, fmtTime(use.millis), note, open, share)
        }
        if (open) Column(Modifier.padding(start = 38.dp, bottom = 8.dp)) {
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
private fun SiteRow(c: SchemeColors, name: String, millis: Long, color: Color) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Text(name, color = color, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    Spacer(Modifier.width(12.dp))
    Text(fmtTime(millis), color = color, fontSize = 14.sp)
}

@Composable
private fun TextAction(c: SchemeColors, text: String, onClick: () -> Unit) {
    Text(text, color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp))
}

private val SHORT_DATE = DateTimeFormatter.ofPattern("d MMM")

/** Fits over a sun: "3h 12m". */
private fun fmtShort(minutes: Long): String = when {
    minutes < 60 -> "${minutes}m"
    minutes % 60 == 0L -> "${minutes / 60}h"
    else -> "${minutes / 60}h ${minutes % 60}m"
}

/** A week as seven suns over the week before, then the picked day. */
@Composable
private fun WeekScreen(c: SchemeColors, actions: Actions, today: LocalDate, now: Long) = Screen(c, "Screen time") {
    var picked by remember { mutableStateOf(today) }
    val monday = picked.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val first = remember(today, now) { actions.firstDay() ?: today }
    fun daysFrom(start: LocalDate) = (0L..6L).map { start.plusDays(it) }.map { if (it in first..today) actions.day(it) else DayUse(it, emptyList(), 0) }
    val week = remember(monday, now, first) { daysFrom(monday) }
    val before = remember(monday, first, today) { if (monday > first) daysFrom(monday.minusDays(7)) else null }
    val day = week[picked.dayOfWeek.ordinal]

    Stepper(c, "${SHORT_DATE.format(monday)} – ${SHORT_DATE.format(monday.plusDays(6))}",
        onPrevious = if (monday > first) ({ picked = maxOf(picked.minusDays(7), first) }) else null,
        onNext = if (monday.plusDays(7) <= today) ({ picked = minOf(picked.plusDays(7), today) }) else null)
    val total = week.sumOf { it.millis } / 60_000
    // The computer isn't on every day, so a day without use isn't part of the average.
    val used = week.count { it.millis > 0 }
    BigTotals(c, fmt(total), if (used > 1) "${fmt(total / used)} a day" else if (today < monday.plusDays(7)) "This week" else "That week",
        before?.let { days -> fmt(days.sumOf { it.millis } / 60_000) }, "Week before") { HalfMark(c.waterRings[1], up = false) }
    val spots = week.mapIndexed { i, use ->
        val then = before?.get(i)?.takeIf { it.date >= first }?.millis
        SunSpot(use.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), if (use.millis > 0) fmtShort(use.millis / 60_000) else "",
            listOfNotNull(dayName(use.date, today), fmt(use.millis / 60_000), then?.let { "${fmt(it / 60_000)} the week before" }).joinToString(", "),
            use.millis, then, enabled = use.date in first..today)
    }
    Suns(c, spots, largestOf(spots), picked.dayOfWeek.ordinal, Modifier.padding(horizontal = PAGE_MARGIN)) { picked = week[it].date }

    PartHeading(c, dayName(picked, today), fmt(day.millis / 60_000), if (day.unlocks == 1) "1 unlock" else "${day.unlocks} unlocks")
    val top = day.apps.take(3)
    if (top.isEmpty()) {
        Text("Nothing recorded on this day.", color = c.text2, fontSize = 15.sp, modifier = Modifier.padding(horizontal = PAGE_MARGIN))
    } else Column(Modifier.padding(horizontal = PAGE_MARGIN)) {
        top.forEach { UseRow(c, actions, it, picked, now, note = opened(it), share = it.millis.toFloat() / top.first().millis) }
    }
    if (day.apps.size > 3) {
        CardLabel(c, "Other apps")
        Card(c) { Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { day.apps.drop(3).forEach { UseRow(c, actions, it, picked, now, note = opened(it)) } } }
    }
}

private fun opened(use: AppUse) = if (use.opens == 1) "Opened once" else "Opened ${use.opens} times"

private fun dayName(date: LocalDate, today: LocalDate) = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + ", " + SHORT_DATE.format(date)
}

/** Shows the state of its row, which is what gets clicked. */
@Composable
private fun OnOff(c: SchemeColors, on: Boolean) = Switch(on, onCheckedChange = null, colors = SwitchDefaults.colors(
    checkedThumbColor = c.onAccent, checkedTrackColor = c.accent,
    uncheckedThumbColor = c.text2, uncheckedTrackColor = c.card, uncheckedBorderColor = c.text2))

private fun idleLabel(minutes: Int?) = when (minutes) {
    null -> "Never"
    1 -> "After 1 minute"
    60 -> "After 1 hour"
    else -> "After $minutes minutes"
}

/** When the time stops counting. */
@Composable
private fun PauseSettings(c: SchemeColors, actions: Actions) {
    var rules by remember { mutableStateOf(actions.pauseRules) }
    var choosing by remember { mutableStateOf(false) }
    fun change(new: PauseRules) { actions.pauseRules = new; rules = new }
    CardLabel(c, "Pause counting")
    Card(c) {
        LinkRow(c, "Pause when nothing is touched", idleLabel(rules.idleMinutes), onClick = { choosing = !choosing }) {
            Icon(Icons.Back, contentDescription = if (choosing) "Hide choices" else "Show choices", tint = c.text2,
                modifier = Modifier.size(12.dp).rotate(if (choosing) 90f else -90f))
        }
        if (choosing) PauseRules.IDLE_CHOICES.forEach { minutes ->
            LinkRow(c, idleLabel(minutes), onClick = { change(rules.copy(idleMinutes = minutes)); choosing = false }) {
                RadioButton(minutes == rules.idleMinutes, onClick = null)
            }
        }
        // Without a time limit there is nothing for a video to hold off.
        if (rules.idleMinutes != null) {
            Divider(c)
            LinkRow(c, "Keep counting during videos, calls and games", "Any app that keeps the display on, even one behind other windows.",
                onClick = { change(rules.copy(watchingCounts = !rules.watchingCounts)) }) { OnOff(c, rules.watchingCounts) }
        }
        Divider(c)
        LinkRow(c, "Pause when the computer is locked", if (rules.whenLocked) null else "The app you had open before locking keeps counting.",
            onClick = { change(rules.copy(whenLocked = !rules.whenLocked)) }) { OnOff(c, rules.whenLocked) }
        Divider(c)
        LinkRow(c, "Pause when the display is off", onClick = { change(rules.copy(whenDisplayOff = !rules.whenDisplayOff)) }) { OnOff(c, rules.whenDisplayOff) }
        Divider(c)
        Text("Changes count from now on. Time asleep never counts, because Serein can't run then.",
            color = c.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
    }
}

@Composable
private fun SettingsScreen(c: SchemeColors, actions: Actions, now: Long, theme: ColorScheme, onTheme: (ColorScheme) -> Unit) = Screen(c, "Settings") {
    var starts by remember { mutableStateOf(actions.startsWithWindows) }
    CardLabel(c, "Recording")
    val startLabel = if (onMac) "Start when you sign in" else "Start with Windows"
    Card(c) {
        if (starts == null) {
            LinkRow(c, startLabel, "Only works for the installed Serein, not when run from the code.", onClick = {})
        } else {
            fun flip() { actions.startsWithWindows = !starts!!; actions.startupAsked = true; starts = actions.startsWithWindows }
            LinkRow(c, startLabel, "Serein only records while it's running.", onClick = ::flip) { OnOff(c, starts!!) }
        }
    }
    PauseSettings(c, actions)

    actions.sync?.let { sync ->
        CardLabel(c, "Sync")
        Card(c) { SyncRows(c, sync.control.state.collectAsState().value, sync) }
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

    if (onMac) IpadSettings(c, actions, now) else WebsiteSettings(c, actions, now)

    CardLabel(c, "Theme")
    Card(c) {
        ColorScheme.values().forEach {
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

/** Which browsers tell Serein the site in front. Driftlog can't do that on a Mac yet. */
@Composable
private fun WebsiteSettings(c: SchemeColors, actions: Actions, now: Long) {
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
}
