package com.serein.stats.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.BuildConfig
import com.serein.stats.update.Channel
import com.serein.theme.DisplayFont
import com.serein.theme.SchemeColors

/** Settings > About. Test builds from develop also get the way in to [UpdateScreen]. */
@Composable
fun AboutCard(c: SchemeColors, channel: Channel, onOpenUpdate: () -> Unit) {
    Card(c) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            SereinLogo(44.dp)
            Spacer(Modifier.width(14.dp))
            Text("Serein", color = c.text, fontFamily = DisplayFont, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Divider(c)
        DetailRow(c, "Version", BuildConfig.VERSION_NAME)
        if (channel == Channel.TEST) {
            Divider(c)
            LinkRow(c, "Software update", onClick = onOpenUpdate)
        }
    }
    Text(
        when (channel) {
            Channel.STABLE -> "Updates are checked for when you open Serein."
            Channel.TEST -> "This is a test build."
            Channel.LAPTOP -> "Installed from your laptop. Use run.bat to update it."
        } + " Your usage data stays on this phone, and nothing about it is sent when checking for updates.",
        color = c.text2, fontSize = 13.sp, lineHeight = 19.sp,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
    )
}
