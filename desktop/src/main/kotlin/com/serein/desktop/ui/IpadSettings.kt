package com.serein.desktop.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.desktop.mac.IpadStatus
import com.serein.theme.SchemeColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MOMENT = DateTimeFormatter.ofPattern("d MMM, HH:mm")

/** Whether the iPad's time reaches this Mac, and what to do when it doesn't. */
@Composable
internal fun IpadSettings(c: SchemeColors, actions: Actions, @Suppress("UNUSED_PARAMETER") now: Long) {
    CardLabel(c, "iPad")
    Card(c) {
        when (val status = actions.ipad()) {
            null -> Note(c, "Looking for your iPad.")
            IpadStatus.Off -> LinkRow(c, "Bring in the iPad's time", "You removed it from All devices.", onClick = actions::bringIpad)
            IpadStatus.NoAccess -> {
                LinkRow(c, "Let Serein read the iPad's time", "Choose the Biome folder, which opens by itself.", onClick = actions::allowIpad)
                Divider(c)
                Note(c, "If this stays here after you chose it: in System Settings, open Privacy & Security, then Full Disk Access. " +
                    "Add Serein with the + button, pick Choose Folders if your Mac offers it, and choose Biome in the Library folder. Then open Serein again.")
            }
            IpadStatus.NoIpad -> Note(c, "No iPad has sent its time to this Mac yet. On both, turn on Share Across Devices under Screen Time in Settings, " +
                "with the same Apple Account. The first time can take a day.")
            IpadStatus.Unreadable -> Note(c, "macOS now keeps the iPad's time in a way that Serein can't read. What came in before is still here.")
            is IpadStatus.Found -> Note(c, "${status.name} is connected. Its time is here up to ${MOMENT.format(Instant.ofEpochMilli(status.until).atZone(ZoneId.systemDefault()))}. " +
                "Apple sends it in batches, often hours late.")
        }
    }
}

@Composable
private fun Note(c: SchemeColors, text: String) =
    Text(text, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
