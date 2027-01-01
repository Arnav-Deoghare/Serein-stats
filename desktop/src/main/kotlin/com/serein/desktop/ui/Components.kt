package com.serein.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.desktop.data.AppRecord
import com.serein.theme.CARD_MARGIN
import com.serein.theme.CARD_RADIUS
import com.serein.theme.DisplayFont
import com.serein.theme.Glass
import com.serein.theme.PAGE_MARGIN
import com.serein.theme.SchemeColors
import com.serein.theme.ShareBar
import com.serein.theme.Split
import com.serein.theme.TabBar

@Composable
fun TitleBar(c: SchemeColors, title: String, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(start = if (onBack == null) PAGE_MARGIN else 4.dp, end = PAGE_MARGIN), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Icons.Back, contentDescription = "Back", tint = c.text, modifier = Modifier.size(20.dp))
        }
        Text(title, color = c.text, fontFamily = DisplayFont, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Card(c: SchemeColors, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = CARD_MARGIN).clip(RoundedCornerShape(CARD_RADIUS)).background(c.card), content = content)
}

/** The heading of a part of a screen. */
@Composable
fun CardLabel(c: SchemeColors, text: String) {
    Text(text, color = c.text, fontFamily = DisplayFont, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = PAGE_MARGIN, end = PAGE_MARGIN, top = 26.dp, bottom = 10.dp))
}

@Composable
fun Divider(c: SchemeColors) = Split(c)

/** A row that does something. [note] is a second line in grey, and [end] sits at the right. */
@Composable
fun LinkRow(c: SchemeColors, label: String, note: String? = null, onClick: () -> Unit, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = c.text, fontSize = 16.sp)
            if (note != null) Text(note, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        end()
    }
}

/** One of several things in order, with arrows to the one before and after. An arrow with nowhere to go is faded. */
@Composable
fun Stepper(c: SchemeColors, label: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
    @Composable
    fun Arrow(name: String, turn: Float, onClick: (() -> Unit)?) =
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() },
            contentAlignment = Alignment.Center) {
            Icon(Icons.Back, contentDescription = name, tint = if (onClick != null) c.text else c.pill, modifier = Modifier.size(20.dp).rotate(turn))
        }
    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
        Arrow("Previous week", 0f, onPrevious)
        Text(label, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 150.dp))
        Arrow("Next week", 180f, onNext)
    }
}

class Tab(val label: String, val icon: ImageVector)

@Composable
fun BottomBar(c: SchemeColors, glass: Glass, tabs: List<Tab>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) =
    TabBar(c, glass, tabs.map { it.label }, selected, onPick, modifier) { i, tint ->
        Icon(tabs[i].icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }

/** The program's own icon, or its first letter. */
@Composable
fun AppIcon(app: AppRecord, c: SchemeColors, modifier: Modifier) {
    val icon = remember(app.path) { programIcon(app.path)?.toComposeImageBitmap() }
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = modifier)
    } else {
        Box(modifier.clip(CircleShape).background(c.pill), contentAlignment = Alignment.Center) {
            Text(app.label.take(1).uppercase(), color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** [share] draws how much it was used, from 0 to 1. */
@Composable
fun AppRow(c: SchemeColors, app: AppRecord, value: String, note: String? = null, open: Boolean? = null, share: Float? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app, c, Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(app.label, color = c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (note != null) Text(note, color = c.text2, fontSize = 12.sp, lineHeight = 16.sp)
                }
                Spacer(Modifier.width(12.dp))
                if (open != null) {
                    Icon(Icons.Back, contentDescription = null, tint = c.text2, modifier = Modifier.size(12.dp).rotate(if (open) 90f else -90f))
                    Spacer(Modifier.width(8.dp))
                }
                Text(value, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            if (share != null) {
                Spacer(Modifier.height(5.dp))
                ShareBar(c, share)
            }
        }
    }
}
