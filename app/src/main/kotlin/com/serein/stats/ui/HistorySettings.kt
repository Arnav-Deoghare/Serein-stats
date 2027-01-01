package com.serein.stats.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.data.*
import com.serein.theme.CARD_RADIUS
import com.serein.theme.SchemeColors
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Settings > Backup. Android's own file picker chooses where the file goes and where it comes from. */
@Composable
fun BackupCard(c: SchemeColors, onRestored: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var weekly by remember { mutableStateOf(AutoBackup.state(ctx)) }
    var choosing by remember { mutableStateOf(false) }

    // Leaving Settings must not stop a backup halfway, so the work itself can't be cancelled.
    fun run(started: String, work: suspend () -> String) {
        working = true
        message = started
        scope.launch {
            withContext(NonCancellable) {
                message = try { work() } catch (e: BackupException) { e.message } catch (e: Exception) { "That didn't work. Try again, or pick another place for the file." }
                working = false
            }
        }
    }

    fun save(uri: Uri) = run("Saving…") {
        try { UsageHelper.sync(ctx) } catch (e: Exception) { /* back up what is saved */ }
        val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: throw BackupException("That file couldn't be opened.")
        val saved = out.use { Backup.write(ctx, it) }
        "Saved ${"%,d".format(saved.visits)} visits" + (saved.firstDay?.let { ", back to ${dateName(it)}." } ?: ".")
    }

    fun restore(uri: Uri) = run("Restoring…") {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw BackupException("That file couldn't be opened.")
        val restored = input.use { Backup.restore(ctx, it) }
        onRestored()
        "Restored ${"%,d".format(restored.visits)} visits." + (restored.firstDay?.let { " Your history now starts on ${dateName(it)}." } ?: "")
    }

    fun backUpWeekly() = run("Saving…") {
        val worked = AutoBackup.run(ctx)
        weekly = AutoBackup.state(ctx)
        if (worked) "Saved a backup in ${weekly?.folderName}." else weekly?.error ?: "That didn't work. Try again."
    }

    fun startWeekly(tree: Uri) = run("Saving…") {
        AutoBackup.turnOn(ctx, tree)
        val worked = AutoBackup.run(ctx)
        weekly = AutoBackup.state(ctx)
        if (worked) "Serein now saves a backup in ${weekly?.folderName} every week." else weekly?.error ?: "That didn't work. Try again."
    }

    val pickFolder = rememberLauncherForActivityResult(object : ActivityResultContracts.OpenDocumentTree() {
        // Without this, Serein would lose the folder when the phone restarts.
        override fun createIntent(context: android.content.Context, input: Uri?) = super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }) { it?.let(::startWeekly) }
    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(::save) }
    val restoreFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::restore) }

    Card(c) {
        val state = weekly
        LinkRow(c, "Weekly backup", when {
            state == null -> "Off. Tap to pick a folder"
            state.error != null -> "Failed. ${state.error}" + (state.last?.let { " Last backup: ${fmtDate(it)}" } ?: "")
            else -> "In ${state.folderName}. Last backup: ${state.last?.let(::fmtDate) ?: "not yet"}"
        }, enabled = !working) { if (state == null) pickFolder.launch(null) else choosing = true }
        Divider(c)
        LinkRow(c, "Save a backup", "Your whole history in one file", enabled = !working) {
            saveTo.launch("serein-${LocalDate.now()}.zip")
        }
        Divider(c)
        LinkRow(c, "Restore a backup", "Adds to the history on this phone", enabled = !working) {
            restoreFrom.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
    }
    Text(
        message ?: ("Uninstalling Serein can delete your history. Keep a backup somewhere other than this phone." +
            if (weekly != null) " The weekly one keeps the four newest files." else ""),
        color = c.text2, fontSize = 13.sp, lineHeight = 19.sp,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
    )
    weekly?.takeIf { choosing }?.let { state ->
        WeeklyBackupDialog(c, state, onDismiss = { choosing = false },
            onNow = { choosing = false; backUpWeekly() },
            onFolder = { choosing = false; pickFolder.launch(null) },
            onOff = { choosing = false; AutoBackup.turnOff(ctx); weekly = null; message = null })
    }
}

/** What to do with weekly backups that are already on. */
@Composable
private fun WeeklyBackupDialog(c: SchemeColors, state: AutoBackup.State, onDismiss: () -> Unit, onNow: () -> Unit, onFolder: () -> Unit, onOff: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(CARD_RADIUS),
        title = { Text("Weekly backup", color = c.text, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                LinkRow(c, "Back up now", onClick = onNow)
                LinkRow(c, "Change the folder", "Now ${state.folderName}", onClick = onFolder)
                LinkRow(c, "Turn off", "Keeps the backups you already have", onClick = onOff)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", fontSize = 16.sp) } }
    )
}

private fun dateName(day: LocalDate) =
    fmtDate(day.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())

/** Settings > Apps that count: everything the phone recorded this week, including what is left out. */
@Composable
fun CountedAppsScreen(c: SchemeColors, onBack: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var apps by remember { mutableStateOf<List<CountedApp>?>(null) }
    LaunchedEffect(version) { apps = UsageHelper.getCountedApps(ctx) }
    BackHandler { onBack() }

    CountedAppsContent(c, apps, onBack) { app, counts ->
        scope.launch {
            UsageHelper.setCounted(ctx, app, counts)
            version++
            onChanged()
        }
    }
}

@Composable
fun CountedAppsContent(c: SchemeColors, apps: List<CountedApp>?, onBack: () -> Unit, onSet: (CountedApp, Boolean) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Apps that count", onBack)
        if (apps == null) Loading(c)
        else if (apps.isEmpty()) EmptyNote(c, "Apps you use will show up here.")
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text("Apps used in the last week, with today's time. Turning one off leaves it out of every total, including past days.",
                    color = c.text2, fontSize = 14.sp, lineHeight = 20.sp,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 14.dp))
            }
            item {
                Card(c) {
                    apps.forEachIndexed { i, app ->
                        if (i > 0) Divider(c)
                        Row(Modifier.fillMaxWidth()
                            .toggleable(app.counts, role = Role.Switch) { onSet(app, it) }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(app.packageName, app.label, c, Modifier.size(38.dp))
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.label, color = c.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (app.today > 0) fmtTime(app.today) else "Not used today", color = c.text2, fontSize = 13.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(app.counts, onCheckedChange = null, colors = SwitchDefaults.colors(
                                checkedThumbColor = c.onAccent, checkedTrackColor = c.accent, checkedBorderColor = c.accent,
                                uncheckedThumbColor = c.text2, uncheckedTrackColor = c.card, uncheckedBorderColor = c.text2))
                        }
                    }
                }
            }
        }
    }
}
