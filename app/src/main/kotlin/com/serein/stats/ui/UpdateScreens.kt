package com.serein.stats.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.BuildConfig
import com.serein.stats.update.Updater
import com.serein.theme.SchemeColors

/** Settings > Software update, on test builds. Opening it checks for a newer build. */
@Composable
fun UpdateScreen(c: SchemeColors, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val state by Updater.state.collectAsState()
    BackHandler { onBack() }
    LaunchedEffect(Unit) { if (state !is Updater.State.Available) Updater.check(ctx) }
    UpdateContent(c, state, onBack, onCheck = { Updater.check(ctx) }, onInstall = { Updater.install(ctx, it) })
}

@Composable
fun UpdateContent(
    c: SchemeColors,
    state: Updater.State,
    onBack: () -> Unit,
    onCheck: () -> Unit,
    onInstall: (Updater.State.Available) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        TitleBar(c, "Software update", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Card(c) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text(
                        when (state) {
                            Updater.State.Idle, Updater.State.Checking -> "Checking for updates…"
                            Updater.State.UpToDate -> "Serein is up to date"
                            is Updater.State.Available -> "An update is available"
                            is Updater.State.Downloading -> "Downloading…"
                            is Updater.State.Failed -> "Couldn't update"
                        },
                        color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    when (state) {
                        is Updater.State.Available -> Text("Version ${state.version}", color = c.text2, fontSize = 14.sp)
                        is Updater.State.Failed -> Text(state.reason, color = c.text2, fontSize = 14.sp)
                        is Updater.State.Downloading -> DownloadProgress(c, state)
                        else -> Unit
                    }
                }
                Divider(c)
                DetailRow(c, "Installed", BuildConfig.VERSION_NAME)
            }
        }
        when (state) {
            is Updater.State.Available -> PrimaryButton(c, "Download and install") { onInstall(state) }
            Updater.State.UpToDate, is Updater.State.Failed -> PrimaryButton(c, "Check again", onClick = onCheck)
            else -> Unit
        }
    }
}

/** Covers the whole app on stable builds until [update] is installed. */
@Composable
fun RequiredUpdateScreen(
    c: SchemeColors,
    update: Updater.State.Available,
    state: Updater.State,
    onInstall: () -> Unit,
    onSkip: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Spacer(Modifier.height(72.dp))
            Text("Update Serein", color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text("Install version ${update.version} to keep using Serein. Your history is kept.",
                color = c.text2, fontSize = 16.sp, lineHeight = 23.sp)
            Spacer(Modifier.height(24.dp))
            if (state is Updater.State.Downloading) DownloadProgress(c, state)
            if (state is Updater.State.Failed) Text(state.reason, color = c.text, fontSize = 15.sp)
        }
        if (state !is Updater.State.Downloading) {
            PrimaryButton(c, if (state is Updater.State.Failed) "Try again" else "Download and install", onClick = onInstall)
            // Without this, a missing connection or a deleted release would lock you out of your own data.
            if (state is Updater.State.Failed) TextButton(onSkip, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)) {
                Text("Continue without updating", color = c.text2, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun DownloadProgress(c: SchemeColors, state: Updater.State.Downloading) {
    Text("Version ${state.version}, ${state.percent}%", color = c.text2, fontSize = 14.sp)
    Spacer(Modifier.height(12.dp))
    LinearProgressIndicator(
        progress = { state.percent / 100f },
        modifier = Modifier.fillMaxWidth().height(8.dp),
        color = c.accent, trackColor = c.divider, strokeCap = StrokeCap.Round
    )
}
