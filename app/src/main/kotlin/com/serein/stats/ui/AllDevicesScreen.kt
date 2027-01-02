package com.serein.stats.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.serein.devices.Added
import com.serein.devices.AllDevices
import com.serein.devices.DeviceKind
import com.serein.stats.data.OtherDevices
import com.serein.stats.data.PhoneSync
import com.serein.stats.data.thisDeviceKind
import com.serein.sync.SyncState
import com.serein.theme.SchemeColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Home > All devices. [firstHere] is when this phone's first day starts, and a new [refresh] reads everything again. */
@Composable
fun AllDevicesScreen(c: SchemeColors, firstHere: Long?, refresh: Any?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<Added?>(null) }
    var version by remember { mutableStateOf(0) }
    var firstElsewhere by remember { mutableStateOf<LocalDate?>(null) }
    val sync by remember { PhoneSync.control(ctx) }.state.collectAsState()
    LaunchedEffect(Unit) { PhoneSync.syncIfOld(ctx) }
    LaunchedEffect(version, sync.updated) { firstElsewhere = OtherDevices.firstDay(ctx) }
    BackHandler { onBack() }

    // Leaving the page must not stop a file halfway.
    fun run(work: suspend () -> Added) {
        working = true
        scope.launch {
            withContext(NonCancellable) {
                val added = try { work() } catch (e: Exception) { Added("That didn't work. Try again.") }
                message = added.message
                question = added.takeIf { it.answer != null }
                working = false
                version++
            }
        }
    }
    fun add(uri: Uri) { message = "Reading the file…"; run { OtherDevices.add(ctx, uri) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::add) }

    val today = LocalDate.now()
    val first = firstHere?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "All devices", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            AllDevices(c, today, listOfNotNull(first, firstElsewhere).minOrNull() ?: today,
                here = if (thisDeviceKind(ctx) == DeviceKind.TABLET) "this tablet" else "this phone",
                ::fmtTime, refresh = Triple(refresh, version, sync.updated), message, working, syncing = sync.mode == SyncState.Mode.ON,
                onAnswer = question?.answer?.takeIf { !working }?.let { answer -> { same -> run { withContext(Dispatchers.IO) { Added(answer(same)) } } } },
                load = { from, to -> OtherDevices.load(ctx, from, to) },
                onAdd = { pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                onRemove = { device -> run { OtherDevices.remove(ctx, device.id!!); Added("Removed ${device.name}.") } })
        }
    }
}
