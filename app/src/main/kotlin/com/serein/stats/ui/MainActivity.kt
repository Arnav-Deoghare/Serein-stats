package com.serein.stats.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import com.serein.stats.R
import com.serein.stats.data.*
import com.serein.stats.update.Channel
import com.serein.stats.update.Updater
import com.serein.stats.worker.BackupWorker
import com.serein.stats.worker.DailySnapshotWorker
import com.serein.stats.worker.Timers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

fun fmt(m: Long): String = when {
    m < 60 -> "${maxOf(m, 0)} m"
    m % 60 == 0L -> "${m / 60} h"
    else -> "${m / 60} h ${m % 60} m"
}
/** [millis] on screen, for a single app: a short visit reads better as "< 1 m" than as nothing. */
fun fmtTime(millis: Long): String = if (millis in 1 until 60_000) "< 1 m" else fmt(millis / 60_000)
/** [part] of [whole] as a percentage with one decimal. */
fun fmtShare(part: Long, whole: Long): String {
    val percent = if (whole > 0) part * 100.0 / whole else 0.0
    return if (part > 0 && percent < 0.1) "< 0.1%" else String.format(Locale.getDefault(), "%.1f%%", percent)
}
fun fmtDate(ts: Long): String = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(ts))

// ═══════════════════════════════════════════════════════════════
// PREFERENCES
// ═══════════════════════════════════════════════════════════════

fun Context.getPrefs() = getSharedPreferences("serein_prefs", Context.MODE_PRIVATE)
fun Context.isIntroSeen() = getPrefs().getBoolean("intro_seen", false)
fun Context.setIntroSeen() = getPrefs().edit().putBoolean("intro_seen", true).apply()

private val schemeAliasSuffix = mapOf(
    ColorScheme.TAN to "Tan",
    ColorScheme.PAPER to "Paper",
    ColorScheme.SLATE to "Slate",
    ColorScheme.FOREST to "Forest",
)

/** Enables the launcher-icon activity-alias matching [scheme] and disables the other three. */
fun Context.applyLauncherIconFor(scheme: ColorScheme) {
    val pm = packageManager

    val selectedSuffix = schemeAliasSuffix[scheme] ?: return
    val selectedAlias = ComponentName(
        packageName,
        "com.serein.stats.Launcher$selectedSuffix"
    )

    // 1. Enable the new icon FIRST.
    try {
        pm.setComponentEnabledSetting(
            selectedAlias,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
    } catch (e: Exception) {
        e.printStackTrace()
        return
    }

    // 2. Only then disable the other icons.
    schemeAliasSuffix
        .filterKeys { it != scheme }
        .forEach { (_, suffix) ->
            try {
                val alias = ComponentName(
                    packageName,
                    "com.serein.stats.Launcher$suffix"
                )

                pm.setComponentEnabledSetting(
                    alias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
}

// ═══════════════════════════════════════════════════════════════
// ACTIVITY
// ═══════════════════════════════════════════════════════════════

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DailySnapshotWorker.schedule(applicationContext)
        BackupWorker.startIfDue(applicationContext)
        setContent { SereinApp() }
    }
}

// ═══════════════════════════════════════════════════════════════
// ROOT
// ═══════════════════════════════════════════════════════════════

private enum class Stage { Update, Intro, Permission, Main }

@Composable
fun SereinApp() {
    val ctx = LocalContext.current
    var scheme     by remember { mutableStateOf(ctx.getColorScheme()) }
    var hasPerm    by remember { mutableStateOf(UsageHelper.hasPermission(ctx)) }
    // Someone who already granted access knows the app, so they never see the welcome.
    var introSeen  by remember { mutableStateOf(hasPerm || ctx.isIntroSeen()) }
    val c = scheme.colors()

    // Safety net: keep the launcher icon in sync with the saved scheme even if
    // the component-enabled state ever drifts (e.g. after an app update).
    //LaunchedEffect(Unit) { ctx.applyLauncherIconFor(scheme) }

    // Look again every time you come back, so granting access in Settings moves straight on.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) Updater.checkOnOpen(ctx)
            if (event == Lifecycle.Event.ON_RESUME) hasPerm = UsageHelper.hasPermission(ctx)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val requiredUpdate by Updater.required.collectAsState()
    val updateState by Updater.state.collectAsState()

    val stage = when {
        requiredUpdate != null -> Stage.Update
        hasPerm -> Stage.Main
        introSeen -> Stage.Permission
        else -> Stage.Intro
    }
    SereinTheme(c) {
        Crossfade(stage, Modifier.fillMaxSize().background(c.bg).systemBarsPadding(), tween(250), label = "stage") { st ->
            when (st) {
                Stage.Update -> requiredUpdate?.let { update ->
                    RequiredUpdateScreen(c, update, updateState,
                        onInstall = { Updater.install(ctx, update) }, onSkip = Updater::skipForNow)
                }
                Stage.Intro -> IntroScreen(c) { ctx.setIntroSeen(); introSeen = true }
                Stage.Permission -> PermissionScreen(c) { UsageHelper.openPermissionSettings(ctx) }
                Stage.Main -> MainNav(c, scheme) { newScheme ->
                    scheme = newScheme; ctx.saveColorScheme(newScheme)
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════
// PERMISSION SCREEN
// ═══════════════════════════════════════════════════════════════

@Composable
fun PermissionScreen(c: SchemeColors, onGrant: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(72.dp))
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("Allow usage access", color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text("Serein needs this to see which apps you use and for how long. Your usage data stays on this phone.",
                    color = c.text2, fontSize = 16.sp, lineHeight = 23.sp)
            }
            Spacer(Modifier.height(28.dp))
            Card(c) {
                DetailRow(c, "1. Find Serein in the list", "")
                Divider(c)
                DetailRow(c, "2. Turn on usage access", "")
                Divider(c)
                DetailRow(c, "3. Come back here", "")
            }
        }
        PrimaryButton(c, "Open settings", onClick = onGrant)
    }
}

// ═══════════════════════════════════════════════════════════════
// MAIN NAV
// ═══════════════════════════════════════════════════════════════

/** What MainNav is showing. [depth] picks the slide direction: deeper screens come in from the right. */
private sealed class Dest(val depth: Int) {
    object Home : Dest(0)
    /** The Week and Year charts. */
    object Stats : Dest(0)
    object Settings : Dest(0)
    object AddTimer : Dest(1)
    object Update : Dest(2)
    object Counted : Dest(2)
    object Recording : Dest(2)
    data class Day(val day: DaySummary) : Dest(2)
    data class InCategory(val category: Category) : Dest(1)
    data class Period(val title: String, val usage: PeriodUsage) : Dest(2)
    data class Timeline(val day: DaySummary) : Dest(2)
    data class App(val app: DayAppUsage, val dayStart: Long) : Dest(3)
}

/** Past days by day start, so the week chart loads each day once. */
class PastDays {
    val loaded = mutableStateMapOf<Long, DayUsage>()
    suspend fun load(ctx: Context, start: Long) {
        if (start !in loaded) loaded[start] = try {
            UsageHelper.getDay(ctx, start)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { DayUsage.EMPTY }
    }
}

@Composable
fun MainNav(c: SchemeColors, scheme: ColorScheme, onSchemeChange: (ColorScheme) -> Unit) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(0) }   // Home, Week, Settings
    var inUpdate by rememberSaveable { mutableStateOf(false) }
    var inCounted by rememberSaveable { mutableStateOf(false) }
    var inRecording by rememberSaveable { mutableStateOf(false) }
    var addingTimer by rememberSaveable { mutableStateOf(false) }
    var todayUsage by remember { mutableStateOf(DayUsage.EMPTY) }
    var days by remember { mutableStateOf<List<DaySummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var timers by remember { mutableStateOf<List<AppTimer>>(emptyList()) }
    var weekChanges by remember { mutableStateOf<List<AppChange>?>(null) }
    var canNotify by remember { mutableStateOf(true) }
    var recording by remember { mutableStateOf<Recording.Status?>(null) }
    var backupError by remember { mutableStateOf<String?>(null) }
    val pastDays = remember { PastDays() }

    var selectedApp by remember { mutableStateOf<Dest.App?>(null) }
    var selectedDay by remember { mutableStateOf<DaySummary?>(null) }
    var selectedTimeline by remember { mutableStateOf<DaySummary?>(null) }
    var selectedCategory by remember { mutableStateOf<Category?>(null) }
    var selectedPeriod by remember { mutableStateOf<Dest.Period?>(null) }

    var refreshKey by remember { mutableStateOf(0) }

    // Reads again every time Serein comes to the front, then every 15 seconds while it stays there.
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(refreshKey) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    Timers.check(ctx)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Show what is saved, and try again on the next cycle.
                }
                try {
                    val loaded = UsageHelper.getDays(ctx)
                    todayUsage = UsageHelper.getDay(ctx, loaded.last().startMillis)
                    timers = UsageHelper.getTimers(ctx)
                    weekChanges = UsageHelper.getWeekChanges(ctx)
                    canNotify = Timers.canNotify(ctx)
                    recording = Recording.status(ctx)
                    backupError = AutoBackup.state(ctx)?.error
                    days = loaded
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep whatever was last loaded rather than crashing the whole app.
                }

                // The first load shows a spinner; later ones update the screen in place.
                loading = false

                delay(15000)
            }
        }
    }

    val todayStart = days.lastOrNull()?.startMillis ?: 0L
    fun usageOn(start: Long) = if (start == todayStart) todayUsage else pastDays.loaded[start]
    fun openApp(app: DayAppUsage, dayStart: Long) { selectedApp = Dest.App(app, dayStart) }
    // After a change to what counts or what is saved, no loaded day can be trusted any more.
    fun reload() { pastDays.loaded.clear(); refreshKey++ }

    val dest = selectedApp
        ?: selectedTimeline?.let { Dest.Timeline(it) }
        ?: selectedDay?.let { Dest.Day(it) }
        ?: selectedPeriod
        ?: when {
            tab == 2 && inUpdate -> Dest.Update
            tab == 2 && inCounted -> Dest.Counted
            tab == 2 && inRecording -> Dest.Recording
            tab == 2 -> Dest.Settings
            tab == 1 -> Dest.Stats
            addingTimer -> Dest.AddTimer
            else -> selectedCategory?.let { Dest.InCategory(it) } ?: Dest.Home
        }
    // Remembers scroll positions, so coming back lands where you left off.
    val saved = rememberSaveableStateHolder()

    // Back from the other tabs goes to Home instead of closing the app.
    val onTab = dest == Dest.Home || dest == Dest.Stats || dest == Dest.Settings
    BackHandler(enabled = onTab && tab != 0) { tab = 0 }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        AnimatedContent(
            targetState = dest,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = {
                if (targetState.depth == initialState.depth) return@AnimatedContent fadeIn(tween(180)).togetherWith(fadeOut(tween(120)))
                val dir = if (targetState.depth > initialState.depth) 1 else -1
                (slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { w -> dir * w / 3 } + fadeIn(tween(260)))
                    .togetherWith(
                        slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { w -> -dir * w / 6 } + fadeOut(tween(200))
                    )
            },
            label = "screen"
        ) { target ->
            when (target) {
                is Dest.App -> {
                    LaunchedEffect(target.dayStart) { if (target.dayStart != todayStart) pastDays.load(ctx, target.dayStart) }
                    AppDetailScreen(c, target.app, target.dayStart, isToday = target.dayStart == todayStart,
                        day = usageOn(target.dayStart), change = weekChanges?.firstOrNull { it.packageName == target.app.packageName },
                        timer = timers.firstOrNull { it.packageName == target.app.packageName },
                        onTimerSaved = ::reload, onBack = { selectedApp = null })
                }
                // The day stays selected while an app is open, so back from the app returns to it.
                is Dest.Day -> {
                    BackHandler { selectedDay = null }
                    val usage = usageOn(target.day.startMillis)
                    LaunchedEffect(target.day.startMillis) { if (usage == null) pastDays.load(ctx, target.day.startMillis) }
                    AppListScreen(c, dayTitle(target.day, todayStart), usage?.minutes ?: target.day.minutes, usage?.apps,
                        onBack = { selectedDay = null }, onOpenApp = { openApp(it, target.day.startMillis) })
                }
                is Dest.Timeline -> {
                    BackHandler { selectedTimeline = null }
                    val usage = usageOn(target.day.startMillis)
                    LaunchedEffect(target.day.startMillis) { if (usage == null) pastDays.load(ctx, target.day.startMillis) }
                    TimelineScreen(c, dayTitle(target.day, todayStart), target.day.startMillis, usage,
                        onBack = { selectedTimeline = null })
                }
                is Dest.Period -> {
                    BackHandler { selectedPeriod = null }
                    AppListScreen(c, target.title, target.usage.minutes, target.usage.apps,
                        onBack = { selectedPeriod = null },
                        onOpenApp = { openApp(it, todayStart) })
                }
                Dest.Settings -> saved.SaveableStateProvider("settings") {
                    SettingsScreen(c, scheme, onSchemeChange, 
                        onOpenUpdate = { inUpdate = true }, onOpenCounted = { inCounted = true },
                        onOpenRecording = { inRecording = true }, onRestored = ::reload, recording = recording)
                }
                Dest.Update -> UpdateScreen(c, onBack = { inUpdate = false })
                Dest.Counted -> CountedAppsScreen(c, onBack = { inCounted = false }, onChanged = ::reload)
                Dest.Recording -> RecordingScreen(c, recording, days, onBack = { inRecording = false })
                is Dest.InCategory -> {
                    BackHandler { selectedCategory = null }
                    val apps = todayUsage.apps.filter { categoryOf(ctx, it.packageName) == target.category }
                    AppListScreen(c, target.category.label, apps.sumOf { it.millis } / 60_000, apps,
                        onBack = { selectedCategory = null }, onOpenApp = { openApp(it, todayStart) })
                }
                Dest.AddTimer -> AddTimerScreen(c, timers.map { it.packageName }.toSet(),
                    onBack = { addingTimer = false }, onSaved = ::reload)
                Dest.Home -> when {
                    loading -> Loading(c)
                    days.isEmpty() -> EmptyNote(c, UNREADABLE)
                    else -> saved.SaveableStateProvider("home") {
                        val notice = when {
                            recording?.stalled == true -> Notice("Recording has stopped in the background",
                                "Tap to fix it, so no days are lost") { inUpdate = false; inCounted = false; inRecording = true; tab = 2 }
                            backupError != null -> Notice("The weekly backup didn't work", backupError.orEmpty()) { tab = 2 }
                            else -> null
                        }
                        HomeScreen(c, todayUsage, timers, canNotify, notice,
                            onOpenStats = { tab = 1 },
                            onOpenCategory = { selectedCategory = it },
                            onOpenTimer = { openApp(DayAppUsage(it.label, it.packageName, it.used), todayStart) },
                            onAddTimer = { addingTimer = true })
                    }
                }
                Dest.Stats -> if (loading) Loading(c) else saved.SaveableStateProvider("stats") {
                    StatsScreen(
                        c, todayUsage, days, pastDays, weekChanges,
                        onOpenApp = ::openApp,
                        onOpenDay = { selectedDay = it },
                        onOpenTimeline = { selectedTimeline = it },
                        onOpenPeriod = { title, usage -> selectedPeriod = Dest.Period(title, usage) }
                    )
                }
            }
        }
        if (onTab) BottomBar(c, TABS, tab) { tab = it }
    }
}

private val TABS = listOf(Tab("Home", R.drawable.ic_home), Tab("Week", R.drawable.ic_week), Tab("Settings", R.drawable.ic_settings))
private const val UNREADABLE = "Your usage couldn't be read. Trying again shortly."

// ═══════════════════════════════════════════════════════════════
// WEEK AND YEAR
// ═══════════════════════════════════════════════════════════════

private fun dayTitle(day: DaySummary, todayStart: Long) =
    if (day.startMillis == todayStart) "Today" else "${day.label}, ${day.date}"

/** Midnight on the Monday of the week that [millis] falls in. */
private fun mondayOf(millis: Long) = Calendar.getInstance().apply {
    timeInMillis = millis
    set(Calendar.HOUR_OF_DAY,0); set(Calendar.MINUTE,0); set(Calendar.SECOND,0); set(Calendar.MILLISECOND,0)
    add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7)) // Mon=0 ... Sun=6
}.timeInMillis

/** One place in a Monday to Sunday week. [day] is null in the future or before the history starts. */
private class DaySlot(val start: Long, val day: DaySummary?) {
    val coverage get() = day?.coverage ?: Coverage.FULL
    val number: String = SimpleDateFormat("d", Locale.getDefault()).format(Date(start))
    val letter: String = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(start)).take(1)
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
    // Set after picking a date, until the week chart has moved there.
    var jumping by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Screen time") {
            if (picked != null) IconAction(c, R.drawable.ic_calendar, "Go to a date") { choosingDate = true }
        }
        // Keep this as if/else: this Compose version crashes on an early return out of a Column.
        if (picked == null || today == null) {
            EmptyNote(c, UNREADABLE)
        } else {
            PillTabs(c, listOf("Week", "Year"), if (yearly) 1 else 0) { yearly = it == 1 }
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
    val weeks = remember(days) { weeksOf(days) }
    val viewingToday = picked == today

    fun usageOn(day: DaySummary) = if (day == today) todayUsage else pastDays.loaded[day.startMillis] ?: DayUsage.EMPTY
    fun minutesOn(day: DaySummary) = if (day == today) todayUsage.minutes else day.minutes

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
    val week = weeks[pager.currentPage.coerceIn(weeks.indices)]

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

    val pickedApps = usageOn(picked).apps
    val topApps = pickedApps.take(3)
    val appColors = c.topAppColors

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
                Arrangement.SpaceBetween) {
                Text(
                    when {
                        viewingToday -> "Today"
                        else -> "${picked.label}, ${picked.date}"
                    },
                    color = c.text2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                )
                Text("Week total ${fmt(week.sumOf { slot -> slot.day?.let(::minutesOn) ?: 0L })}",
                    color = c.text2, fontSize = 14.sp)
            }
        }

        // Swipe sideways for earlier weeks; tap a day to see it.
        item {
            HorizontalPager(pager, Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = CARD_MARGIN)) { page ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    weeks[page].forEach { slot ->
                        val selected = slot.start == picked.startMillis
                        Box(
                            Modifier.weight(1f).height(48.dp)
                                .semantics { contentDescription = slot.name + coverageNote(slot.coverage)?.let { ", ${it.lowercase()}" }.orEmpty() }
                                .clip(CircleShape)
                                .clickable(enabled = slot.day != null) { slot.day?.let(onPick) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(Modifier.size(38.dp).clip(CircleShape)
                                .background(if (selected) c.pill else Color.Transparent),
                                contentAlignment = Alignment.Center) {
                                Text(slot.number, fontSize = 15.sp,
                                    color = when {
                                        selected -> c.text
                                        slot.day == null -> c.text2.copy(alpha = 0.45f)
                                        else -> c.text2
                                    },
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                CoverageMark(c, slot.coverage, Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp))
                            }
                        }
                    }
                }
            }
            val marks = week.map { it.coverage }.distinct().filter { it != Coverage.FULL }.sorted()
            if (marks.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.Center, Alignment.CenterVertically) {
                marks.forEach { mark ->
                    CoverageMark(c, mark, Modifier.padding(start = 12.dp, end = 6.dp))
                    Text(coverageNote(mark).orEmpty(), color = c.text2, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        item {
            Card(c) {
                CardTotal(c, fmt(minutesOn(picked)), "Total screen time")
                val bars = week.map { slot ->
                    val total = slot.day?.let(::minutesOn) ?: 0L
                    val onDay = slot.day?.let { usageOn(it).apps }.orEmpty()
                    val top = topApps.mapIndexed { i, app ->
                        (onDay.firstOrNull { it.packageName == app.packageName }?.minutes ?: 0L) to appColors[i]
                    }
                    val rest = (total - top.sumOf { it.first }).coerceAtLeast(0)
                    Bar(slot.letter, "${slot.name}, ${fmt(total)}", top + (rest to c.chartRest))
                }
                BarChart(c, bars, niceMinutes(bars.maxOf { it.total }), ::axisMinutes,
                    selected = week.indexOfFirst { it.start == picked.startMillis },
                    onPick = { i -> week[i].day?.let(onPick) })
                Spacer(Modifier.height(10.dp))
                TopApps(c, topApps, appColors, onOpenApp = { onOpenApp(it, picked.startMillis) },
                    onViewAll = { onOpenDay(picked) })
            }
            Spacer(Modifier.height(14.dp))
        }

        val visits = usageOn(picked).visits
        if (visits.isNotEmpty()) item {
            TimelineCard(c, visits, topApps, picked.startMillis, onOpen = { onOpenTimeline(picked) })
            Spacer(Modifier.height(14.dp))
        }

        item {
            Card(c) {
                val unlocks = usageOn(picked).unlocks
                CardTotal(c, "$unlocks", if (unlocks == 1) "Unlock" else "Unlocks")
                val bars = week.map { slot ->
                    val count = slot.day?.let { usageOn(it).unlocks } ?: 0
                    Bar(slot.letter, "${slot.name}, $count unlocks",
                        listOf(count.toLong() to if (slot.start == picked.startMillis) c.accent else c.chartRest))
                }
                BarChart(c, bars, niceCount(bars.maxOf { it.total }), { "$it" }, height = 100.dp,
                    selected = week.indexOfFirst { it.start == picked.startMillis },
                    onPick = { i -> week[i].day?.let(onPick) })
                Spacer(Modifier.height(16.dp))
            }
            Spacer(Modifier.height(14.dp))
        }

        val average = usual?.div(60_000) ?: 0L
        val difference = minutesOn(picked) - average
        val topCategory = pickedApps.groupBy { categoryOf(ctx, it.packageName) }
            .maxByOrNull { e -> e.value.sumOf { it.millis } }?.key
        val rows = buildList {
            // A day with lost usage would always look like less.
            if (average > 0 && picked.coverage == Coverage.FULL) add((if (viewingToday) "Compared with usual by now" else "Compared with the week before") to when {
                difference > 0 -> "${fmt(difference)} more"
                difference < 0 -> "${fmt(-difference)} less"
                else -> "Same"
            })
            if (topCategory != null) add("Most used category" to topCategory.label)
        }
        if (rows.isNotEmpty()) item {
            Card(c) {
                rows.forEachIndexed { i, (label, value) ->
                    if (i > 0) Divider(c)
                    DetailRow(c, label, value)
                }
            }
        }

        val changes = weekChanges.orEmpty().filter { it.thisWeek >= 60_000 || it.lastWeek >= 60_000 }.take(5)
        if (changes.isNotEmpty() && week.last().start >= today.startMillis) item {
            CardLabel(c, "Compared with this time last week")
            Card(c) {
                changes.forEachIndexed { i, change ->
                    if (i > 0) Divider(c)
                    Row(Modifier.fillMaxWidth()
                        .clickable { onOpenApp(DayAppUsage(change.label, change.packageName, 0), today.startMillis) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(change.packageName, change.label, c, Modifier.size(38.dp))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(change.label, color = c.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${fmtTime(change.thisWeek)} this week", color = c.text2, fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(changeText(change), color = c.text2, fontSize = 15.sp)
                    }
                }
            }
        }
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

private fun changeText(change: AppChange): String {
    val difference = change.thisWeek / 60_000 - change.lastWeek / 60_000
    return when {
        difference > 0 -> "${fmt(difference)} more"
        difference < 0 -> "${fmt(-difference)} less"
        else -> "Same"
    }
}

/** The three most used apps in their chart colors, then the way to the full list. */
@Composable
private fun TopApps(
    c: SchemeColors,
    apps: List<DayAppUsage>,
    colors: List<Color>,
    onOpenApp: (DayAppUsage) -> Unit,
    onViewAll: () -> Unit
) {
    apps.forEachIndexed { i, app ->
        Row(Modifier.fillMaxWidth().clickable { onOpenApp(app) }.padding(horizontal = 20.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors[i]))
            Spacer(Modifier.width(12.dp))
            AppIcon(app.packageName, app.label, c, Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Text(app.label, color = c.text, fontSize = 15.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(fmtTime(app.millis), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
    Spacer(Modifier.height(8.dp))
    CardLink(c, "View all", onViewAll)
}

// ═══════════════════════════════════════════════════════════════
// YEAR
// ═══════════════════════════════════════════════════════════════

@Composable
private fun YearView(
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

/** One year at a time. Tap a month to see only that month; tap it again for the whole year. */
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
    val topApps = usage.apps.take(3)

    // The year or month on screen, cut off at this moment if it isn't over yet.
    val from = GregorianCalendar(year.year, month ?: 0, 1).timeInMillis
    val end = (if (month == null) GregorianCalendar(year.year + 1, 0, 1) else GregorianCalendar(year.year, month + 1, 1)).timeInMillis
    val now = System.currentTimeMillis()
    val until = minOf(end, now)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)) {
        if (history.years.size > 1) item {
            val at = history.years.indexOf(year)
            fun goTo(index: Int): (() -> Unit)? = history.years.getOrNull(index)?.let { other ->
                { pickedYear = other.year; pickedMonth = null }
            }
            Stepper(c, "${year.year}", "Previous year", "Next year", goTo(at - 1), goTo(at + 1))
        }
        item {
            Card(c) {
                CardTotal(c, fmt(usage.minutes), "Total screen time in $title")
                val bars = year.months.mapIndexed { i, inMonth ->
                    val top = topApps.mapIndexed { rank, app ->
                        (inMonth.apps.firstOrNull { it.packageName == app.packageName }?.minutes ?: 0L) to c.topAppColors[rank]
                    }
                    Bar(monthName(i, "LLL").take(1), "${monthName(i, "LLLL")}, ${fmt(inMonth.minutes)}",
                        top + (inMonth.minutes - top.sumOf { it.first } to c.chartRest))
                }
                BarChart(c, bars, niceMinutes(bars.maxOf { it.total }), ::axisMinutes, selected = month ?: -1,
                    onPick = { i -> if (bars[i].total > 0) pickedMonth = i.takeIf { it != month } })
                Spacer(Modifier.height(10.dp))
                TopApps(c, topApps, c.topAppColors, onOpenApp, onViewAll = { onOpenPeriod(title, usage) })
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            Card(c) {
                DetailRow(c, "Share of $title on your phone",
                    fmtShare(usage.millis, until - from) + if (end > now) " so far" else "")
                // Days before the history starts count as phone-free above, so show the share without them too.
                val start = history.firstDay
                if (start != null && start > from && start < until) {
                    Divider(c)
                    DetailRow(c, "Counting from ${fmtDate(start)}", fmtShare(usage.millis, until - start))
                }
                val missing = days.count { it.coverage == Coverage.NONE && it.startMillis in from until end }
                if (missing > 0) {
                    Divider(c)
                    DetailRow(c, "Not recorded", if (missing == 1) "1 day" else "$missing days")
                }
                Divider(c)
                DetailRow(c, "Daily average", fmt(usage.dailyAverage))
                if (month == null) {
                    val busiest = year.months.indices.maxByOrNull { year.months[it].dailyAverage } ?: 0
                    if (year.months[busiest].minutes > 0) {
                        Divider(c)
                        DetailRow(c, "Highest daily average",
                            "${monthName(busiest, "LLLL")}, ${fmt(year.months[busiest].dailyAverage)}")
                    }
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

// ═══════════════════════════════════════════════════════════════
// APP LIST
// ═══════════════════════════════════════════════════════════════

/** A total and the apps behind it, for a day, a month or a year. [apps] is null while loading. */
@Composable
fun AppListScreen(
    c: SchemeColors,
    title: String,
    total: Long,
    apps: List<DayAppUsage>?,
    onBack: () -> Unit,
    onOpenApp: (DayAppUsage) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        TitleBar(c, title, onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            item {
                Card(c) {
                    CardTotal(c, fmt(total), "Total screen time")
                    when {
                        apps == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = c.accent)
                        }
                        apps.isEmpty() -> Text("No app usage was recorded.", color = c.text2, fontSize = 15.sp,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp))
                        else -> apps.forEachIndexed { i, app ->
                            if (i > 0) Divider(c)
                            AppRow(c, app) { onOpenApp(app) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun AppRow(c: SchemeColors, app: DayAppUsage, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app.packageName, app.label, c, Modifier.size(38.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, color = c.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (app.opens > 0) Text(if (app.opens == 1) "Opened once" else "Opened ${app.opens} times",
                color = c.text2, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Text(fmtTime(app.millis), color = c.text2, fontSize = 15.sp)
    }
}

// ═══════════════════════════════════════════════════════════════
// ONE APP
// ═══════════════════════════════════════════════════════════════

private enum class Period(val label: String, val caption: String, val days: Int) {
    Day("Day", "", 1),
    Week("Week", "Screen time in the last 7 days", 7),
    Month("Month", "Screen time in the last 30 days", 30),
    Year("Year", "Screen time in the last 365 days", 365),
}

/** Bars for the last [daily].size days, oldest first. A year is added up by month to stay readable. */
private fun trendBars(daily: List<Long>, color: Color): List<Bar> {
    fun dayAt(i: Int) = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, i - daily.lastIndex) }.time
    if (daily.size > 31) {
        val key = SimpleDateFormat("yyyy-MM", Locale.US)
        val letter = SimpleDateFormat("MMM", Locale.getDefault())
        val name = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        return daily.indices.groupBy { key.format(dayAt(it)) }.values.map { inMonth ->
            val date = dayAt(inMonth.first())
            val total = inMonth.sumOf { daily[it] }
            Bar(letter.format(date).take(1), "${name.format(date)}, ${fmt(total)}", listOf(total to color))
        }
    }
    val letter = SimpleDateFormat("EEE", Locale.getDefault())
    val name = SimpleDateFormat("EEEE d MMMM", Locale.getDefault())
    return daily.mapIndexed { i, m ->
        Bar(letter.format(dayAt(i)).take(1), "${name.format(dayAt(i))}, ${fmt(m)}", listOf(m to color))
    }
}

/** One app. The Day tab and its details are about the day that starts at [dayStart]; [day] is null while it loads. */
@Composable
fun AppDetailScreen(
    c: SchemeColors,
    app: DayAppUsage,
    dayStart: Long,
    isToday: Boolean,
    day: DayUsage?,
    change: AppChange?,
    timer: AppTimer?,
    onTimerSaved: () -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val onDay = day?.apps?.firstOrNull { it.packageName == app.packageName }
    val visits = remember(day) {
        day?.visits.orEmpty().filter { it.packageName == app.packageName && it.millis >= UsageHelper.SHORTEST_OPEN }
    }
    var period by rememberSaveable { mutableStateOf(if (onDay != null) Period.Day else Period.Week) }
    var daily by remember(period, app.packageName) { mutableStateOf<List<Long>?>(null) }
    var totals by remember(app.packageName) { mutableStateOf<AppTotals?>(null) }
    LaunchedEffect(period, app.packageName) {
        if (period != Period.Day) daily = try {
            UsageHelper.getAppDays(ctx, app.packageName, period.days).map { it / 60_000 }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    LaunchedEffect(app.packageName) {
        totals = try { UsageHelper.getAppTotals(ctx, app.packageName) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
    var settingTimer by remember { mutableStateOf(false) }
    val saveTimer = rememberSetTimer(onTimerSaved)
    BackHandler { onBack() }

    val dayName = if (isToday) "today" else "on ${fmtDate(dayStart)}"
    val hours = remember(visits) { visits.byHour(dayStart) }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, app.label, onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                PillTabs(c, Period.values().map { it.label }, period.ordinal) { period = Period.values()[it] }
                Spacer(Modifier.height(4.dp))
            }

            item {
                Card(c) {
                    if (period == Period.Day) {
                        CardTotal(c, if (day == null) "" else fmtTime(onDay?.millis ?: 0L), "Screen time $dayName")
                        HourChart(c, hours.map { listOf(it to c.accent) })
                    } else {
                        CardTotal(c, daily?.let { fmt(it.sum()) } ?: "", period.caption)
                        val bars = trendBars(daily ?: List(period.days) { 0L }, c.accent)
                        BarChart(c, bars, niceMinutes(bars.maxOfOrNull { it.total } ?: 0L), ::axisMinutes,
                            axis = if (period != Period.Month) null else listOf(29, 22, 15, 7).map { ago ->
                                SimpleDateFormat("d MMM", Locale.getDefault())
                                    .format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -ago) }.time)
                            })
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }

            item {
                Spacer(Modifier.height(14.dp))
                Card(c) {
                    LinkRow(c, "App timer", if (timer == null) "Off" else "${fmt(timer.limitMinutes.toLong())} a day, " +
                        timeLeft(timer).replaceFirstChar { it.lowercase() }) { settingTimer = true }
                    if (change != null) {
                        Divider(c)
                        DetailRow(c, "Compared with last week", changeText(change))
                    }
                }
            }

            if (visits.isNotEmpty()) item {
                val busiest = hours.indices.maxByOrNull { hours[it] } ?: 0
                CardLabel(c, if (isToday) "Today" else fmtDate(dayStart))
                Card(c) {
                    DetailRow(c, "Opened", if (visits.size == 1) "Once" else "${visits.size} times")
                    Divider(c)
                    DetailRow(c, "Average visit", fmtTime(visits.sumOf { it.millis } / visits.size))
                    Divider(c)
                    DetailRow(c, "Longest visit", fmtTime(visits.maxOf { it.millis }))
                    Divider(c)
                    DetailRow(c, "Busiest hour", "${hourName(ctx, busiest)}, ${fmtTime(hours[busiest])}")
                }
            }
            totals?.let { all ->
                item {
                    CardLabel(c, "All time")
                    Card(c) {
                        DetailRow(c, "This week", fmtTime(all.week))
                        Divider(c)
                        DetailRow(c, "This month", fmtTime(all.month))
                        Divider(c)
                        DetailRow(c, "Total", fmtTime(all.allTime))
                        all.firstDay?.let {
                            Divider(c)
                            DetailRow(c, "First recorded", fmtDate(it))
                        }
                        Divider(c)
                        DetailRow(c, "Category", categoryOf(ctx, app.packageName).label)
                    }
                }
            }
        }
    }
    if (settingTimer) TimerDialog(c, app.label, timer?.limitMinutes ?: 0, onDismiss = { settingTimer = false }) { minutes ->
        settingTimer = false
        saveTimer(app.packageName, app.label, minutes)
    }
}

// ═══════════════════════════════════════════════════════════════
// SETTINGS
// ═══════════════════════════════════════════════════════════════

@Composable
fun SettingsScreen(
    c: SchemeColors,
    current: ColorScheme,
    onPick: (ColorScheme) -> Unit,
    onOpenUpdate: () -> Unit,
    onOpenCounted: () -> Unit,
    onOpenRecording: () -> Unit,
    onRestored: () -> Unit,
    recording: Recording.Status?,
    channel: Channel = Updater.channel
) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Settings")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CardLabel(c, "Theme")
                Card(c) {
                    ColorScheme.values().forEachIndexed { i, scheme ->
                        if (i > 0) Divider(c)
                        ThemeRow(c, scheme, scheme == current) { onPick(scheme) }
                    }
                }
            }
            item {
                CardLabel(c, "Screen time")
                Card(c) {
                    LinkRow(c, "Apps that count", onClick = onOpenCounted)
                    Divider(c)
                    LinkRow(c, "Recording", when {
                        recording == null -> null
                        recording.stalled -> "Stopped in the background"
                        else -> recording.lastRecorded?.let { "Last recorded ${fmtMoment(ctx, it).replaceFirstChar { ch -> ch.lowercase() }}" }
                    }, onClick = onOpenRecording)
                }
            }
            item {
                CardLabel(c, "Backup")
                BackupCard(c, onRestored)
            }
            item {
                CardLabel(c, "About")
                AboutCard(c, channel, onOpenUpdate)
            }
        }
    }
}

@Composable
private fun ThemeRow(c: SchemeColors, scheme: ColorScheme, selected: Boolean, onClick: () -> Unit) {
    val preview = scheme.colors()
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.text2))
        Spacer(Modifier.width(16.dp))
        Text(scheme.label, color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Row(Modifier.clip(CircleShape).border(1.dp, c.divider, CircleShape)) {
            listOf(preview.bg, preview.accent).forEach { Box(Modifier.size(20.dp, 24.dp).background(it)) }
        }
    }
}
