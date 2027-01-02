package com.serein.stats.ui

import android.content.ComponentName
import android.content.Context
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
import com.serein.theme.ColorScheme
import com.serein.theme.DisplayFont
import com.serein.theme.HorizonTabs
import com.serein.theme.SchemeColors
import com.serein.theme.behindGlass
import com.serein.theme.colors
import com.serein.theme.rememberGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
        Crossfade(stage, Modifier.fillMaxSize().background(c.bg), tween(250), label = "stage") { st ->
            // The main screens scroll on under Android's own buttons, and make room for them themselves.
            val sides = if (st == Stage.Main) WindowInsetsSides.Top + WindowInsetsSides.Horizontal else WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.only(sides))) { when (st) {
                Stage.Update -> requiredUpdate?.let { update ->
                    RequiredUpdateScreen(c, update, updateState,
                        onInstall = { Updater.install(ctx, update) }, onSkip = Updater::skipForNow)
                }
                Stage.Intro -> IntroScreen(c) { ctx.setIntroSeen(); introSeen = true }
                Stage.Permission -> PermissionScreen(c) { UsageHelper.openPermissionSettings(ctx) }
                Stage.Main -> MainNav(c, scheme) { newScheme ->
                    scheme = newScheme; ctx.saveColorScheme(newScheme)
                }
            } }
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
                Text("Allow usage access", color = c.text, fontFamily = DisplayFont, fontSize = 28.sp, fontWeight = FontWeight.Bold)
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
    object Devices : Dest(1)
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
    var inDevices by rememberSaveable { mutableStateOf(false) }
    var todayUsage by remember { mutableStateOf(DayUsage.EMPTY) }
    var days by remember { mutableStateOf<List<DaySummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var yesterday by remember { mutableStateOf<Long?>(null) }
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
                    yesterday = UsageHelper.getYesterdayByNow(ctx)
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
            inDevices -> Dest.Devices
            else -> selectedCategory?.let { Dest.InCategory(it) } ?: Dest.Home
        }
    // Remembers scroll positions, so coming back lands where you left off.
    val saved = rememberSaveableStateHolder()

    // Back from the other tabs goes to Home instead of closing the app.
    val onTab = dest == Dest.Home || dest == Dest.Stats || dest == Dest.Settings
    BackHandler(enabled = onTab && tab != 0) { tab = 0 }

    val glass = rememberGlass()
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = dest,
            modifier = Modifier.fillMaxSize().behindGlass(glass).background(c.bg),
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
            Box(if (target.depth == 0) Modifier else Modifier.navigationBarsPadding()) { when (target) {
                is Dest.App -> {
                    LaunchedEffect(target.dayStart) { if (target.dayStart != todayStart) pastDays.load(ctx, target.dayStart) }
                    AppDetailScreen(c, target.app, target.dayStart, isToday = target.dayStart == todayStart,
                        day = usageOn(target.dayStart), change = weekChanges?.firstOrNull { it.packageName == target.app.packageName },
                        timer = timers.firstOrNull { it.target == target.app.packageName },
                        onChanged = ::reload, onBack = { selectedApp = null })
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
                    val apps = todayUsage.apps.filter { it.category == target.category }
                    AppListScreen(c, target.category.label, apps.sumOf { it.millis } / 60_000, apps,
                        onBack = { selectedCategory = null }, onOpenApp = { openApp(it, todayStart) }) {
                        CategoryTimerCard(c, target.category, timers.firstOrNull { it.category == target.category }, onSaved = ::reload)
                    }
                }
                Dest.AddTimer -> AddTimerScreen(c, timers.map { it.target }.toSet(), todayUsage,
                    onBack = { addingTimer = false }, onSaved = ::reload)
                Dest.Devices -> AllDevicesScreen(c, days.firstOrNull()?.startMillis, refresh = todayUsage, onBack = { inDevices = false })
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
                        HomeScreen(c, todayUsage, yesterday, timers, canNotify, notice,
                            onOpenStats = { tab = 1 }, onOpenDevices = { inDevices = true },
                            onOpenCategory = { selectedCategory = it },
                            onOpenTimer = { timer ->
                                val category = timer.category
                                if (category != null) selectedCategory = category
                                else openApp(DayAppUsage(timer.label, timer.target, timer.used), todayStart)
                            },
                            onAddTimer = { addingTimer = true }, onTimerSaved = ::reload)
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
            } }
        }
        if (onTab) BottomBar(c, glass, TABS, tab, { tab = it }, Modifier.align(Alignment.BottomCenter))
    }
}

private val TABS = listOf(Tab("Home", R.drawable.ic_home), Tab("Week", R.drawable.ic_week), Tab("Settings", R.drawable.ic_settings))
internal const val UNREADABLE = "Your usage couldn't be read. Trying again shortly."

internal fun dayTitle(day: DaySummary, todayStart: Long) =
    if (day.startMillis == todayStart) "Today" else "${day.label}, ${day.date}"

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
    onOpenApp: (DayAppUsage) -> Unit,
    top: (@Composable () -> Unit)? = null
) {
    Column(Modifier.fillMaxSize()) {
        TitleBar(c, title, onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            if (top != null) item { top() }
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
    onChanged: () -> Unit,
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
    val saveTimer = rememberSetTimer(onChanged)
    var category by remember(app.packageName) { mutableStateOf<AppCategory?>(null) }
    var choosingCategory by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(app.packageName) { category = UsageHelper.getCategory(ctx, app.packageName) }
    BackHandler { onBack() }

    val dayName = if (isToday) "today" else "on ${fmtDate(dayStart)}"
    val hours = remember(visits) { visits.byHour(dayStart) }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, app.label, onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                HorizonTabs(c, Period.values().map { it.label }, period.ordinal) { period = Period.values()[it] }
                Spacer(Modifier.height(4.dp))
            }

            item {
                Card(c) {
                    if (period == Period.Day) {
                        CardTotal(c, if (day == null) "" else fmtTime(onDay?.millis ?: 0L), "Screen time $dayName")
                        HourChart(c, hours.map { listOf(it to c.sun) })
                    } else {
                        CardTotal(c, daily?.let { fmt(it.sum()) } ?: "", period.caption)
                        val bars = trendBars(daily ?: List(period.days) { 0L }, c.sun)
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
                    if (timer != null && timer.streak.best > 0) {
                        Divider(c)
                        DetailRow(c, "Days in a row under the limit", streakText(timer.streak))
                    }
                    Divider(c)
                    LinkRow(c, "Category", category?.now?.label.orEmpty(), enabled = category != null) { choosingCategory = true }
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
                    }
                }
            }
        }
    }
    if (settingTimer) TimerDialog(c, app.label, timer?.limitMinutes ?: 0, onDismiss = { settingTimer = false }) { minutes ->
        settingTimer = false
        saveTimer(app.packageName, minutes)
    }
    val choice = category
    if (choosingCategory && choice != null) CategoryDialog(c, app.label, choice, onDismiss = { choosingCategory = false }) { picked ->
        choosingCategory = false
        category = choice.copy(chosen = picked)
        scope.launch { UsageHelper.setCategory(ctx, app.packageName, picked); onChanged() }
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = underBar())) {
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
                CardLabel(c, "Sync")
                SyncCard(c)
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
