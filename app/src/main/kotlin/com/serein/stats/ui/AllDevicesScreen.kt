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
import com.serein.devices.AllDevices
import com.serein.devices.DeviceKind
import com.serein.stats.data.OtherDevices
import com.serein.stats.data.thisDeviceKind
import com.serein.theme.SchemeColors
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
    var version by remember { mutableStateOf(0) }
    var firstElsewhere by remember { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(version) { firstElsewhere = OtherDevices.firstDay(ctx) }
    BackHandler { onBack() }

    // Leaving the page must not stop a file halfway.
    fun run(work: suspend () -> String) {
        working = true
        scope.launch {
            withContext(NonCancellable) {
                message = try { work() } catch (e: Exception) { "That didn't work. Try again." }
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
                ::fmtTime, refresh = refresh to version, message, working,
                load = { from, to -> OtherDevices.load(ctx, from, to) },
                onAdd = { pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                onRemove = { device -> run { OtherDevices.remove(ctx, device.id!!); "Removed ${device.name}." } })
        }
    }
}
