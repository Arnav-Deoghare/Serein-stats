package com.serein.stats.ui

import android.widget.ImageView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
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

// Measured from Digital Wellbeing.
val CARD_RADIUS = 27.dp
val CARD_MARGIN = 10.dp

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
        Modifier.fillMaxWidth().height(64.dp).padding(start = if (onBack == null) 24.dp else 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) IconAction(c, R.drawable.ic_back, "Back", onBack)
        Text(title, color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Bold,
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

/** A row of choices with the picked one in a grey pill. */
@Composable
fun PillTabs(c: SchemeColors, labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        labels.forEachIndexed { i, label ->
            Box(Modifier.weight(1f).height(40.dp).clip(CircleShape)
                .background(if (i == selected) c.pill else Color.Transparent)
                .selectable(i == selected, role = Role.Tab) { onPick(i) },
                contentAlignment = Alignment.Center) {
                Text(label, color = if (i == selected) c.text else c.text2, fontSize = 15.sp,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal)
            }
        }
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

class Tab(val label: String, val icon: Int)

@Composable
fun BottomBar(c: SchemeColors, tabs: List<Tab>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(64.dp)) {
        tabs.forEachIndexed { i, tab ->
            val color = if (i == selected) c.text else c.text2
            Column(Modifier.weight(1f).fillMaxHeight().selectable(i == selected, role = Role.Tab) { onPick(i) },
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(tab.icon), contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(3.dp))
                Text(tab.label, color = color, fontSize = 12.sp,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

/** Small grey heading above a card. */
@Composable
fun CardLabel(c: SchemeColors, text: String) {
    Text(text, color = c.text2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
fun Divider(c: SchemeColors) =
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(c.divider))

/** The big number at the top of a chart card. */
@Composable
fun CardTotal(c: SchemeColors, value: String, label: String) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp)) {
        Text(value, color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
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
        Text(text, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun PrimaryButton(c: SchemeColors, text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp)).background(c.accent).clickable(onClick = onClick),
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

private val AXIS_WIDTH = 34.dp

/** Rounds up to a chart height whose half is also a round number of minutes or hours. */
fun niceMinutes(max: Long): Long =
    listOf(10L, 30, 60, 120, 240, 360, 480, 720, 960, 1200, 1440).firstOrNull { it >= max }
        ?: ((max + 1199) / 1200 * 1200)

fun niceCount(max: Long): Long =
    listOf(10L, 20, 40, 60, 80, 100, 150, 200, 300, 400).firstOrNull { it >= max } ?: ((max + 199) / 200 * 200)

fun axisMinutes(m: Long): String = if (m % 60 == 0L) "${m / 60} h" else "$m m"

/**
 * Bars over three grid lines, with the scale on the right as in Digital Wellbeing.
 * With [onPick], bars can be tapped and [selected] gets a filled circle around its label.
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
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp)) {
        Box(Modifier.fillMaxWidth().height(height + 8.dp)) {
            Canvas(Modifier.fillMaxSize().padding(top = 8.dp, end = AXIS_WIDTH)) {
                listOf(0f, 0.5f, 1f).forEach { y ->
                    drawLine(c.divider, Offset(0f, size.height * y), Offset(size.width, size.height * y), 1.dp.toPx())
                }
                val slot = size.width / bars.size.coerceAtLeast(1)
                val barWidth = minOf(10.dp.toPx(), slot * 0.6f)
                bars.forEachIndexed { i, bar ->
                    if (bar.total <= 0) return@forEachIndexed
                    val barHeight = (size.height * bar.total / top).coerceIn(minOf(barWidth, size.height), size.height)
                    val left = slot * i + (slot - barWidth) / 2
                    val outline = Path().apply {
                        addRoundRect(RoundRect(
                            Rect(Offset(left, size.height - barHeight), Size(barWidth, barHeight)),
                            CornerRadius(barWidth / 2)
                        ))
                    }
                    clipPath(outline) {
                        var bottom = size.height
                        bar.parts.forEach { (value, color) ->
                            val h = barHeight * value / bar.total
                            drawRect(color, Offset(left, bottom - h), Size(barWidth, h))
                            bottom -= h
                        }
                    }
                }
            }
            Box(Modifier.align(Alignment.TopEnd).width(AXIS_WIDTH - 4.dp).fillMaxHeight()) {
                Text(axisLabel(top), color = c.text2, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1)
                Text(axisLabel(top / 2), color = c.text2, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1,
                    modifier = Modifier.padding(top = height / 2))
            }
            if (onPick != null) Row(Modifier.fillMaxSize().padding(end = AXIS_WIDTH)) {
                bars.forEachIndexed { i, bar ->
                    Box(Modifier.weight(1f).fillMaxHeight()
                        .semantics { contentDescription = bar.description }
                        .clickable { onPick(i) })
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(end = AXIS_WIDTH), verticalAlignment = Alignment.CenterVertically) {
            if (axis != null) axis.forEach { label ->
                Text(label, color = c.text2, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
            } else bars.forEachIndexed { i, bar ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(22.dp).clip(CircleShape)
                            .background(if (i == selected) c.text else Color.Transparent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(bar.label, color = if (i == selected) c.card else c.text2, fontSize = 12.sp,
                            fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal,
                            textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
            }
        }
    }
}
