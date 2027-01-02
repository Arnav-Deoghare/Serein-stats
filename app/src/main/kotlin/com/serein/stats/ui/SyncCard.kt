package com.serein.stats.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.serein.stats.data.PhoneSync
import com.serein.sync.SyncActions
import com.serein.sync.SyncRows
import com.serein.theme.SchemeColors
import kotlinx.coroutines.launch

/** Settings > Sync. */
@Composable
fun SyncCard(c: SchemeColors) {
    val ctx = LocalContext.current
    val control = remember { PhoneSync.control(ctx) }
    val state by control.state.collectAsState()
    LaunchedEffect(state.mode) { PhoneSync.schedule(ctx) }

    // Google's own window, which asks for the account and the permission.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { answer ->
        PhoneSync.scope.launch {
            control.signIn {
                try { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(answer.data) } catch (e: ApiException) { throw PhoneSync.explained(ctx, e) }
            }
        }
    }
    val actions = remember {
        object : SyncActions {
            override val unavailable = PhoneSync.unavailable(ctx)
            private fun run(work: suspend () -> Unit) { PhoneSync.scope.launch { work() } }
            override fun turnOn() = run {
                var window: IntentSenderRequest? = null
                control.signIn(then = { window == null }) {
                    val result = PhoneSync.authorize(ctx)
                    if (result.hasResolution()) window = IntentSenderRequest.Builder(result.pendingIntent!!.intentSender).build()
                }
                window?.let { request -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { ask.launch(request) } }
            }
            override fun startOver() = run { control.startOver() }
            override fun invite() = run { control.invite() }
            override fun stopInviting() = control.stopInviting()
            override fun enterCode(code: String) = run { control.enterCode(code) }
            override fun syncNow() = run { control.sync(full = true) }
            override fun turnOff() = run { control.turnOff() }
            override fun deleteEverything() = run { control.deleteEverything() }
        }
    }
    Card(c) { SyncRows(c, state, actions) }
}
