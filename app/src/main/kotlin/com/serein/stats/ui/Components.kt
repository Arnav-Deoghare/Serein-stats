package com.serein.stats.ui

import android.widget.ImageView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.serein.stats.R
import com.serein.theme.BarLabel
import com.serein.theme.CARD_MARGIN
import com.serein.theme.CARD_RADIUS
import com.serein.theme.DisplayFont
import com.serein.theme.Glass
import com.serein.theme.PAGE_MARGIN
import com.serein.theme.SchemeColors
import com.serein.theme.Split
import com.serein.theme.TAB_BAR_SPACE
import com.serein.theme.TabBar
import com.serein.theme.buttonShape
import com.serein.theme.chartLines
import com.serein.theme.domedBar

/** The home screen icon, drawn inside the app. It looks the same in every theme. */
@Composable
fun SereinLogo(size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(28)).background(colorResource(R.color.ic_launcher_background)),
        contentAlignment = Alignment.Center
    ) {
        // Launchers show the middle 72 of the drawing's 108 units, so this does too.
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null,
            modifier = Modifier.requiredSize(size * 1.5f))
    }
}

/** Title bar: a back arrow when [onBack] is set, a bold title, then any [actions]. */
@Composable
fun TitleBar(
    c: SchemeColors,
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(start = if (onBack == null) PAGE_MARGIN else 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) IconAction(c, R.drawable.ic_back, "Back", onBack)
        Text(title, color = c.text, fontFamily = DisplayFont, fontSize = 23.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun IconAction(c: SchemeColors, icon: Int, label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = label, tint = c.text)
    }
}

/** One of several things in order, with arrows to the one before and the one after. An arrow with nowhere to go is faded. */
@Composable
fun Stepper(c: SchemeColors, label: String, previous: String, next: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
    @Composable
    fun Arrow(name: String, turn: Float, onClick: (() -> Unit)?) =
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() },
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_back), contentDescription = name,
                tint = if (onClick != null) c.text else c.pill, modifier = Modifier.size(20.dp).rotate(turn))
        }
    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
        Arrow(previous, 0f, onPrevious)
        Text(label, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 96.dp))
        Arrow(next, 180f, onNext)
    }
}

@Composable
fun Card(c: SchemeColors, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = CARD_MARGIN)
            .clip(RoundedCornerShape(CARD_RADIUS)).background(c.card),
        content = content
    )
}

/** Fills the screen while something is being read. */
@Composable
fun Loading(c: SchemeColors) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.accent) }
}

/** What a screen says when it has nothing to show. */
@Composable
fun EmptyNote(c: SchemeColors, text: String) {
    Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
        Text(text, color = c.text2, fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
    }
}

/** The room a page with tabs leaves at its end: the bar, and Android's own buttons under it. */
@Composable
fun underBar() = TAB_BAR_SPACE + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

class Tab(val label: String, val icon: Int)

@Composable
fun BottomBar(c: SchemeColors, glass: Glass, tabs: List<Tab>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) =
    TabBar(c, glass, tabs.map { it.label }, selected, onPick, modifier) { i, tint ->
        Icon(painterResource(tabs[i].icon), contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }

/** The heading of a part of a screen. */
@Composable
fun CardLabel(c: SchemeColors, text: String) {
    Text(text, color = c.text, fontFamily = DisplayFont, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = PAGE_MARGIN, end = PAGE_MARGIN, top = 26.dp, bottom = 10.dp))
}

@Composable
fun Divider(c: SchemeColors) = Split(c)

/** The big number at the top of a chart card. */
@Composable
fun CardTotal(c: SchemeColors, value: String, label: String) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp)) {
        Text(value, color = c.text, fontFamily = DisplayFont, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(label, color = c.text2, fontSize = 14.sp)
    }
}

@Composable
fun DetailRow(c: SchemeColors, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Text(value, color = c.text2, fontSize = 15.sp)
    }
}

/** A row that does something. [note] is a second line in grey. */
@Composable
fun LinkRow(c: SchemeColors, label: String, note: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(label, color = if (enabled) c.text else c.text2, fontSize = 16.sp)
        if (note != null) Text(note, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** The full-width link at the bottom of a card. */
@Composable
fun CardLink(c: SchemeColors, text: String, onClick: () -> Unit) {
    Divider(c)
    Box(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 16.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun PrimaryButton(c: SchemeColors, text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Box(
        modifier.fillMaxWidth().padding(horizontal = PAGE_MARGIN).heightIn(min = 52.dp)
            .clip(buttonShape(touches)).background(c.accent).clickable(touches, LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = c.onAccent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun AppIcon(packageName: String, label: String, c: SchemeColors, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val icon = remember(packageName) {
        runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
    }
    if (icon == null) {
        Box(modifier.clip(CircleShape).background(c.pill), contentAlignment = Alignment.Center) {
            Text(label.take(1).uppercase(), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    } else {
        // Set in update, not factory, so a row that is reused for another app gets the right icon.
        AndroidView(factory = { ImageView(it) }, update = { it.setImageDrawable(icon) }, modifier = modifier)
    }
}

// ── Bar chart ─────────────────────────────────────────────────

/** One bar. [parts] stack from the bottom up. */
class Bar(val label: String, val description: String, val parts: List<Pair<Long, Color>>) {
    val total = parts.sumOf { it.first }
}

private val AXIS_WIDTH = 36.dp

/** Rounds up to a chart height whose half is also a round number of minutes or hours. */
fun niceMinutes(max: Long): Long =
    listOf(10L, 30, 60, 120, 240, 360, 480, 720, 960, 1200, 1440).firstOrNull { it >= max }
        ?: ((max + 1199) / 1200 * 1200)

fun niceCount(max: Long): Long =
    listOf(10L, 20, 40, 60, 80, 100, 150, 200, 300, 400).firstOrNull { it >= max } ?: ((max + 199) / 200 * 200)

fun axisMinutes(m: Long): String = if (m % 60 == 0L) "${m / 60} h" else "$m m"

/**
 * Bars that stand on a horizon, with the scale on the left.
 * With [onPick], bars can be tapped and [selected] gets a small reflection under its label.
 * [axis] replaces the label under each bar when there are too many bars to label.
 */
@Composable
fun BarChart(
    c: SchemeColors,
    bars: List<Bar>,
    top: Long,
    axisLabel: (Long) -> String,
    height: Dp = 140.dp,
    selected: Int = -1,
    axis: List<String>? = null,
    onPick: ((Int) -> Unit)? = null
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Box(Modifier.fillMaxWidth().height(height + 8.dp)) {
            Canvas(Modifier.fillMaxSize().padding(top = 8.dp, start = AXIS_WIDTH)) {
                chartLines(c)
                val slot = size.width / bars.size.coerceAtLeast(1)
                val barWidth = minOf(22.dp.toPx(), slot * 0.62f)
                bars.forEachIndexed { i, bar ->
                    if (bar.total <= 0) return@forEachIndexed
                    // Tall enough to see, however short the time was.
                    val barHeight = (size.height * bar.total / top).coerceIn(2.dp.toPx(), size.height)
                    domedBar(slot * i + (slot - barWidth) / 2, barWidth, barHeight, bar.parts)
                }
            }
            Box(Modifier.width(AXIS_WIDTH - 4.dp).fillMaxHeight()) {
                Text(axisLabel(top), color = c.text2, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1)
                Text(axisLabel(top / 2), color = c.text2, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1,
                    modifier = Modifier.padding(top = height / 2))
            }
            if (onPick != null) Row(Modifier.fillMaxSize().padding(start = AXIS_WIDTH)) {
                bars.forEachIndexed { i, bar ->
                    Box(Modifier.weight(1f).fillMaxHeight()
                        .semantics { contentDescription = bar.description }
                        .clickable { onPick(i) })
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(start = AXIS_WIDTH), verticalAlignment = Alignment.CenterVertically) {
            if (axis != null) axis.forEach { label ->
                Text(label, color = c.text2, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
            } else bars.forEachIndexed { i, bar ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { BarLabel(c, bar.label, i == selected) }
            }
        }
    }
}
