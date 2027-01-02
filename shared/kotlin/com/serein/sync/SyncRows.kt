package com.serein.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.theme.DisplayFont
import com.serein.theme.SchemeColors
import com.serein.theme.Split
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the rows can do. None of it may wait, so each app does the work in the background. */
interface SyncActions {
    /** Why sync can't be used here, or null when it can. */
    val unavailable: String?
    /** Signs in to Google first when that's needed. */
    fun turnOn()
    fun startOver()
    fun invite()
    fun stopInviting()
    fun enterCode(code: String)
    fun syncNow()
    fun turnOff()
    fun deleteEverything()
}

private val MOMENT = DateTimeFormatter.ofPattern("d MMM, HH:mm")

/** Settings > Sync, for the phone and the computer. Goes in a card. */
@Composable
fun SyncRows(c: SchemeColors, state: SyncState, actions: SyncActions) {
    // Anything that deletes is asked twice.
    var sure by remember(state.mode) { mutableStateOf<String?>(null) }
    @Composable
    fun Careful(label: String, note: String, confirm: String, onClick: () -> Unit) {
        if (sure != label) SyncRow(c, label, note, !state.working) { sure = label }
        else {
            SyncRow(c, confirm, "This can't be undone.", !state.working, accent = true) { sure = null; onClick() }
            Split(c)
            SyncRow(c, "Cancel", null, true) { sure = null }
        }
    }

    val unavailable = actions.unavailable
    when {
        unavailable != null -> SyncNote(c, unavailable)
        state.mode == SyncState.Mode.OFF -> SyncRow(c, if (state.working) "Connecting…" else "Turn on sync",
            "Adds up your screen time on all your devices by itself, through your own Google Drive. It's encrypted first, so Google can't read it.", !state.working, onClick = actions::turnOn)
        state.mode == SyncState.Mode.NEEDS_CODE -> {
            var code by remember { mutableStateOf("") }
            SyncNote(c, "Another device already syncs with this Google account. On that one, open Settings > Sync > Add a device, and type its code here.")
            OutlinedTextField(code, { code = it.take(20) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp), enabled = !state.working, singleLine = true,
                placeholder = { Text("ABCD-EFGH-JKMN", color = c.text2) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = c.text, unfocusedTextColor = c.text, disabledTextColor = c.text2,
                    cursorColor = c.accent, focusedBorderColor = c.accent, unfocusedBorderColor = c.text2))
            SyncRow(c, if (state.working) "Waiting for the other device…" else "Pair", null, !state.working && Invite.normalize(code) != null, accent = true) { actions.enterCode(code) }
            Split(c)
            Careful("I can't get a code", "For when you no longer have any of the other devices.", "Delete what is in Drive and start over", actions::startOver)
            Split(c)
            SyncRow(c, "Turn off sync", null, !state.working, onClick = actions::turnOff)
        }
        else -> {
            SyncRow(c, if (state.working) "Syncing…" else "Sync now", state.lastSync?.let { "Last synced ${MOMENT.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))}" } ?: "Not synced yet",
                !state.working, onClick = actions::syncNow)
            Split(c)
            val invite = state.invite
            if (invite == null) SyncRow(c, "Add a device", "Shows a code to type on the other device.", true, onClick = actions::invite)
            else {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Text(invite, color = c.text, fontFamily = DisplayFont, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("On the other device, open Settings > Sync, sign in to the same Google account and type this code. It works for 10 minutes, while Serein stays open here.",
                        color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
                }
                SyncRow(c, "Cancel", null, true, onClick = actions::stopInviting)
            }
            Split(c)
            SyncRow(c, "Turn off sync", "On this device only. What it sent stays in Drive.", !state.working, onClick = actions::turnOff)
            Split(c)
            Careful("Delete everything from Drive", "Turns sync off on every device. They all keep the history they have.", "Delete it all", actions::deleteEverything)
        }
    }
    if (unavailable == null && state.problem != null) {
        Split(c)
        SyncNote(c, state.problem)
        if (state.signIn) SyncRow(c, "Sign in again", null, !state.working, accent = true, onClick = actions::turnOn)
    }
}

@Composable
private fun SyncRow(c: SchemeColors, label: String, note: String?, enabled: Boolean, accent: Boolean = false, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(label, color = if (!enabled) c.text2 else if (accent) c.accent else c.text, fontSize = 16.sp, fontWeight = if (accent) FontWeight.SemiBold else null)
        if (note != null) Text(note, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
    }

@Composable
private fun SyncNote(c: SchemeColors, text: String) =
    Text(text, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
