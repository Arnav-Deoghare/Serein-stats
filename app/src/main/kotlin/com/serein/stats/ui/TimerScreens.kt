package com.serein.stats.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.NumberPicker
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.serein.stats.R
import com.serein.stats.data.*
import com.serein.stats.worker.Timers
import com.serein.theme.CARD_RADIUS
import com.serein.theme.SchemeColors
import com.serein.theme.WaveBar
import kotlinx.coroutines.launch

fun streakText(streak: Streak) = when {
    streak.days == streak.best -> "${streak.days}"
    else -> "${streak.days}, best ${streak.best}"
}

/** What a timer is for: the app's icon, or a drawing for a category and for everything. */
@Composable
private fun TimerIcon(c: SchemeColors, target: String, label: String) {
    val category = LimitTarget.categoryOf(target)
    if (category == null && target != LimitTarget.TOTAL) AppIcon(target, label, c, Modifier.size(38.dp))
    else Box(Modifier.size(38.dp).clip(CircleShape).background(c.pill), Alignment.Center) {
        Icon(painterResource(category?.icon ?: R.drawable.ic_timer), contentDescription = null, tint = c.accent, modifier = Modifier.size(22.dp))
    }
}

fun timeLeft(timer: AppTimer) = if (timer.left <= 0) "Limit reached" else "${fmtTime(timer.left)} left"

/** Home > Timers. The one for everything has no page of its own, so tapping it changes the limit. */
@Composable
fun TimersCard(c: SchemeColors, timers: List<AppTimer>, canNotify: Boolean, onOpen: (AppTimer) -> Unit, onAdd: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    var changingTotal by remember { mutableStateOf(false) }
    val save = rememberSetTimer(onSaved)
    Card(c) {
        timers.forEach { timer ->
            Row(Modifier.fillMaxWidth().clickable { if (timer.isTotal) changingTotal = true else onOpen(timer) }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TimerIcon(c, timer.target, timer.label)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(timer.label, color = c.text, fontSize = 16.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        Text(timeLeft(timer), color = c.text2, fontSize = 15.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    WaveBar(c, timer.used / (timer.limitMinutes * 60_000f))
                    if (timer.streak.days > 1) Text("${timer.streak.days} days in a row under ${fmt(timer.limitMinutes.toLong())}",
                        color = c.text2, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            Divider(c)
        }
        LinkRow(c, "Add a timer", if (timers.isEmpty()) "Get a warning when an app, a category or your whole day reaches a limit" else null, onClick = onAdd)
        if (timers.isNotEmpty() && !canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Divider(c)
            LinkRow(c, "Turn on notifications", "Serein can't warn you without them") {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
        }
    }
    if (changingTotal) TimerDialog(c, TOTAL_NAME, timers.firstOrNull { it.isTotal }?.limitMinutes ?: 0, onDismiss = { changingTotal = false }) { minutes ->
        changingTotal = false
        save(LimitTarget.TOTAL, minutes)
    }
}

private const val TOTAL_NAME = "all screen time"

/** The timer of a category, on the category's own page. */
@Composable
fun CategoryTimerCard(c: SchemeColors, category: Category, timer: AppTimer?, onSaved: () -> Unit) {
    var changing by remember { mutableStateOf(false) }
    val save = rememberSetTimer(onSaved)
    Card(c) {
        LinkRow(c, "Timer for this category", if (timer == null) "Off" else "${fmt(timer.limitMinutes.toLong())} a day, " +
            timeLeft(timer).replaceFirstChar { it.lowercase() }) { changing = true }
        if (timer != null && timer.streak.best > 0) {
            Divider(c)
            DetailRow(c, "Days in a row under the limit", streakText(timer.streak))
        }
    }
    Spacer(Modifier.height(14.dp))
    if (changing) TimerDialog(c, category.label, timer?.limitMinutes ?: 0, onDismiss = { changing = false }) { minutes ->
        changing = false
        save(LimitTarget.of(category), minutes)
    }
}

/** Saves a limit, asking to send notifications when that is still needed. */
@Composable
fun rememberSetTimer(onSaved: () -> Unit): (target: String, minutes: Int) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onSaved() }
    return { target, minutes ->
        scope.launch {
            Timers.set(ctx, target, minutes)
            if (minutes > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Timers.canNotify(ctx)) {
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            onSaved()
        }
    }
}

/** Picks a daily limit in hours and minutes. [current] is 0 when there is none yet. */
@Composable
fun TimerDialog(c: SchemeColors, label: String, current: Int, onDismiss: () -> Unit, onSet: (Int) -> Unit) {
    val start = if (current > 0) current else 60
    var hours by remember { mutableStateOf(start / 60) }
    var fives by remember { mutableStateOf(start % 60 / 5) }
    val minutes = hours * 60 + fives * 5
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(CARD_RADIUS),
        title = { Text("Timer for $label", color = c.text, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = {
            Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                Wheel(c, hours, (0..23).map { "$it" }) { hours = it }
                Text("h", color = c.text2, fontSize = 16.sp, modifier = Modifier.padding(start = 8.dp, end = 24.dp))
                Wheel(c, fives, (0..11).map { "${it * 5}" }) { fives = it }
                Text("m", color = c.text2, fontSize = 16.sp, modifier = Modifier.padding(start = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { onSet(minutes) }, enabled = minutes > 0) { Text("Set", fontSize = 16.sp) }
        },
        dismissButton = {
            Row {
                if (current > 0) TextButton(onClick = { onSet(0) }) { Text("Remove", fontSize = 16.sp) }
                TextButton(onClick = onDismiss) { Text("Cancel", fontSize = 16.sp) }
            }
        }
    )
}

@Composable
private fun Wheel(c: SchemeColors, value: Int, labels: List<String>, onChange: (Int) -> Unit) {
    AndroidView(
        factory = { ctx ->
            NumberPicker(ctx).apply {
                minValue = 0
                maxValue = labels.lastIndex
                displayedValues = labels.toTypedArray()
                descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
                setOnValueChangedListener { _, _, new -> onChange(new) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) textColor = c.text.toArgb()
            }
        },
        update = { it.value = value },
        modifier = Modifier.width(64.dp).height(150.dp)
    )
}

/** Chooses what to time: everything, a category, or an app used in the last week. */
@Composable
fun AddTimerScreen(c: SchemeColors, timed: Set<String>, today: DayUsage, onBack: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<CountedApp>?>(null) }
    // The target, and what the dialog calls it.
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(Unit) {
        apps = UsageHelper.getCountedApps(ctx).filter { it.counts && it.packageName !in timed }
    }
    BackHandler { onBack() }
    // Leaves only once it's saved, because leaving stops what this screen is doing.
    val save = rememberSetTimer { onSaved(); onBack() }

    @Composable
    fun Choice(target: String, label: String, name: String, used: Long) =
        Row(Modifier.fillMaxWidth().clickable { picked = target to name }.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TimerIcon(c, target, label)
            Spacer(Modifier.width(16.dp))
            Text(label, color = c.text, fontSize = 16.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(fmtTime(used), color = c.text2, fontSize = 15.sp)
        }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Add a timer", onBack)
        val shown = apps
        if (shown == null) Loading(c)
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            if (LimitTarget.TOTAL !in timed) item {
                Card(c) { Choice(LimitTarget.TOTAL, "All screen time", TOTAL_NAME, today.millis) }
            }
            val categories = Category.values().filter { it != Category.OTHER && LimitTarget.of(it) !in timed }
                .sortedByDescending { category -> today.apps.filter { it.category == category }.sumOf { it.millis } }
            if (categories.isNotEmpty()) item {
                CardLabel(c, "Categories")
                Card(c) {
                    categories.forEachIndexed { i, category ->
                        if (i > 0) Divider(c)
                        Choice(LimitTarget.of(category), category.label, category.label, today.apps.filter { it.category == category }.sumOf { it.millis })
                    }
                }
            }
            if (shown.isNotEmpty()) item {
                CardLabel(c, "Apps")
                Card(c) {
                    shown.forEachIndexed { i, app ->
                        if (i > 0) Divider(c)
                        Choice(app.packageName, app.label, app.label, app.today)
                    }
                }
            }
        }
    }
    picked?.let { (target, name) ->
        TimerDialog(c, name, 0, onDismiss = { picked = null }) { minutes ->
            picked = null
            save(target, minutes)
        }
    }
}
