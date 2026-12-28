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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.serein.stats.data.*
import com.serein.stats.worker.Timers
import kotlinx.coroutines.launch

fun timeLeft(timer: AppTimer) = if (timer.left <= 0) "Limit reached" else "${fmtTime(timer.left)} left"

/** Home > App timers. */
@Composable
fun TimersCard(c: SchemeColors, timers: List<AppTimer>, canNotify: Boolean, onOpen: (AppTimer) -> Unit, onAdd: () -> Unit) {
    val ctx = LocalContext.current
    Card(c) {
        timers.forEach { timer ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(timer) }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AppIcon(timer.packageName, timer.label, c, Modifier.size(38.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(timer.label, color = c.text, fontSize = 16.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        Text(timeLeft(timer), color = c.text2, fontSize = 15.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    val share = (timer.used / (timer.limitMinutes * 60_000f)).coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.pill)) {
                        Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape).background(c.accent))
                    }
                }
            }
            Divider(c)
        }
        LinkRow(c, "Add a timer", if (timers.isEmpty()) "Get a warning when an app reaches a daily limit" else null, onClick = onAdd)
        if (timers.isNotEmpty() && !canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Divider(c)
            LinkRow(c, "Turn on notifications", "Serein can't warn you without them") {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
        }
    }
}

/** Saves a limit, asking to send notifications when that is still needed. */
@Composable
fun rememberSetTimer(onSaved: () -> Unit): (packageName: String, label: String, minutes: Int) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onSaved() }
    return { packageName, label, minutes ->
        scope.launch {
            Timers.set(ctx, packageName, label, minutes)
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

/** Chooses which app to time, from the ones used in the last week. */
@Composable
fun AddTimerScreen(c: SchemeColors, timed: Set<String>, onBack: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<CountedApp>?>(null) }
    var picked by remember { mutableStateOf<CountedApp?>(null) }
    LaunchedEffect(Unit) {
        apps = UsageHelper.getCountedApps(ctx).filter { it.counts && it.packageName !in timed }
    }
    BackHandler { onBack() }
    val save = rememberSetTimer(onSaved)

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Add a timer", onBack)
        val shown = apps
        when {
            shown == null -> Loading(c)
            shown.isEmpty() -> EmptyNote(c, "Apps you use will show up here.")
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
                item {
                    Card(c) {
                        shown.forEachIndexed { i, app ->
                            if (i > 0) Divider(c)
                            Row(Modifier.fillMaxWidth().clickable { picked = app }.padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(app.packageName, app.label, c, Modifier.size(38.dp))
                                Spacer(Modifier.width(16.dp))
                                Text(app.label, color = c.text, fontSize = 16.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(12.dp))
                                Text(fmtTime(app.today), color = c.text2, fontSize = 15.sp)
                            }
                        }
                    }
                }
            }
        }
    }
    picked?.let { app ->
        TimerDialog(c, app.label, 0, onDismiss = { picked = null }) { minutes ->
            picked = null
            save(app.packageName, app.label, minutes)
            onBack()
        }
    }
}
