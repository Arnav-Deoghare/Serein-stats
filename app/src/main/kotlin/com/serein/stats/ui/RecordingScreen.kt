package com.serein.stats.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import com.serein.stats.data.Coverage
import com.serein.stats.data.DaySummary
import com.serein.stats.data.Recording
import com.serein.theme.SchemeColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** A moment in the past, such as "Today, 14:05". */
fun fmtMoment(ctx: Context, at: Long): String {
    val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    val name = when (day) {
        LocalDate.now() -> "Today"
        LocalDate.now().minusDays(1) -> "Yesterday"
        else -> fmtDate(at)
    }
    return "$name, ${DateFormat.getTimeFormat(ctx).format(Date(at))}"
}

/** Settings > Recording: whether the history is being kept, and how to stop the phone from interrupting it. */
@Composable
fun RecordingScreen(
    c: SchemeColors,
    status: Recording.Status?,
    days: List<DaySummary>,
    onBack: () -> Unit,
    onSamsung: Boolean = Recording.onSamsung
) {
    val ctx = LocalContext.current
    // Android wants this page opened for a result, though it never gives one.
    val appSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Recording", onBack)
        if (status == null) Loading(c)
        else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Note(c, "Android deletes its usage log after about ten days. Serein copies it every few hours, even when you don't open it. " +
                "If your phone stops that for too long, those days are lost.")
            Card(c) {
                DetailRow(c, "Last recorded", status.lastRecorded?.let { fmtMoment(ctx, it) } ?: "Not yet")
                Divider(c)
                DetailRow(c, "Last time in the background", status.lastRun?.let { fmtMoment(ctx, it) } ?: "Not yet")
                val missing = days.count { it.coverage == Coverage.NONE }
                val partly = days.count { it.coverage == Coverage.PARTLY }
                Divider(c)
                DetailRow(c, "Days not recorded", "$missing")
                if (partly > 0) {
                    Divider(c)
                    DetailRow(c, "Days partly recorded", "$partly")
                }
            }
            if (status.stalled) Note(c, "Serein hasn't recorded in the background for more than two days. The settings below can fix that.")
            CardLabel(c, "Keep Serein recording")
            Card(c) {
                LinkRow(c, "Allow in the background",
                    if (status.unrestricted) "Allowed" else "Not allowed yet. Tap, then choose Allow",
                    enabled = !status.unrestricted) { Recording.askUnrestricted(ctx) }
                if (status.pausedWhenUnused != null) {
                    Divider(c)
                    LinkRow(c, "Keep working when unused",
                        if (status.pausedWhenUnused) "Android pauses apps you haven't opened for a few months. Tap, then turn that off for Serein"
                        else "Android won't pause Serein",
                        enabled = status.pausedWhenUnused) {
                        runCatching { appSettings.launch(IntentCompat.createManageUnusedAppRestrictionsIntent(ctx, ctx.packageName)) }
                    }
                }
                if (onSamsung) {
                    Divider(c)
                    LinkRow(c, "Samsung sleeping apps", "Tap, open Background usage limits, and add Serein to the apps that never sleep. Serein can't check this one") {
                        Recording.openBattery(ctx)
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(c: SchemeColors, text: String) {
    Text(text, color = c.text2, fontSize = 14.sp, lineHeight = 20.sp,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 14.dp))
}
