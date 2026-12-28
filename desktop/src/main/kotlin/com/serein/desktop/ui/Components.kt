package com.serein.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.desktop.data.AppRecord
import java.awt.image.BufferedImage
import java.io.File
import javax.swing.filechooser.FileSystemView

// Sizes and shapes follow the Android app's ui/Components.kt.

fun fmt(minutes: Long): String = when {
    minutes < 60 -> "${maxOf(minutes, 0)} m"
    minutes % 60 == 0L -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} m"
}

/** For a single app: a short visit reads better as "< 1 m" than as nothing. */
fun fmtTime(millis: Long): String = if (millis in 1 until 60_000) "< 1 m" else fmt(millis / 60_000)

@Composable
fun TitleBar(c: Colors, title: String) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Card(c: Colors, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(27.dp)).background(c.card), content = content)
}

/** Small grey heading above a card. */
@Composable
fun CardLabel(c: Colors, text: String) {
    Text(text, color = c.text2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
fun Divider(c: Colors) = Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(c.divider))

/** A row that does something. [note] is a second line in grey, and [end] sits at the right. */
@Composable
fun LinkRow(c: Colors, label: String, note: String? = null, onClick: () -> Unit, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = c.text, fontSize = 16.sp)
            if (note != null) Text(note, color = c.text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        end()
    }
}

/** One of several things in order, with arrows to the one before and after. An arrow with nowhere to go is faded. */
@Composable
fun Stepper(c: Colors, label: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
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
fun BottomBar(c: Colors, tabs: List<Tab>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(64.dp)) {
        tabs.forEachIndexed { i, tab ->
            val color = if (i == selected) c.text else c.text2
            Column(Modifier.weight(1f).fillMaxHeight().selectable(i == selected, role = Role.Tab) { onPick(i) },
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(3.dp))
                Text(tab.label, color = color, fontSize = 12.sp, fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

/** Shares of a whole, clockwise from the top. */
@Composable
fun Ring(c: Colors, parts: List<Pair<Long, Color>>, modifier: Modifier) {
    val total = parts.sumOf { it.first }
    Canvas(modifier) {
        val width = 18.dp.toPx()
        val topLeft = Offset(width / 2, width / 2)
        val arc = Size(size.width - width, size.height - width)
        if (total <= 0) drawArc(c.pill, 0f, 360f, false, topLeft, arc, style = Stroke(width))
        var from = -90f
        parts.forEach { (value, color) ->
            val sweep = 360f * value / total.coerceAtLeast(1)
            drawArc(color, from, sweep, false, topLeft, arc, style = Stroke(width))
            from += sweep
        }
    }
}

/** The program's own icon, or its first letter. */
@Composable
fun AppIcon(app: AppRecord, c: Colors, modifier: Modifier) {
    val icon = remember(app.path) { iconAt(app.path) }
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = modifier)
    } else {
        Box(modifier.clip(CircleShape).background(c.pill), contentAlignment = Alignment.Center) {
            Text(app.label.take(1).uppercase(), color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

private fun iconAt(path: String?) = runCatching {
    val file = path?.let(::File)?.takeIf { it.exists() } ?: return@runCatching null
    val icon = FileSystemView.getFileSystemView().getSystemIcon(file, 48, 48) ?: return@runCatching null
    val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
    image.createGraphics().apply { icon.paintIcon(null, this, 0, 0); dispose() }
    image.toComposeImageBitmap()
}.getOrNull()

// ── Bar chart ─────────────────────────────────────────────────

class Bar(val label: String, val millis: Long)

/** Rounds up to a chart height whose half is also a round number of minutes or hours. */
fun niceMinutes(max: Long): Long =
    listOf(10L, 30, 60, 120, 240, 360, 480, 720, 960, 1200, 1440).firstOrNull { it >= max } ?: 1440

private fun axisMinutes(m: Long) = if (m % 60 == 0L) "${m / 60} h" else "$m m"

/** Bars over three grid lines, with the scale on the right. Clicking one picks that day. */
@Composable
fun BarChart(c: Colors, bars: List<Bar>, selected: Int, enabled: (Int) -> Boolean, onPick: (Int) -> Unit) {
    val top = niceMinutes(bars.maxOf { it.millis } / 60_000)
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp)) {
        Row(Modifier.fillMaxWidth().height(148.dp)) {
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp).pointerInput(bars, selected) {
                detectTapGestures { at -> (at.x * bars.size / size.width).toInt().coerceIn(bars.indices).takeIf(enabled)?.let(onPick) }
            }) {
                listOf(0f, 0.5f, 1f).forEach { y ->
                    drawLine(c.divider, Offset(0f, size.height * y), Offset(size.width, size.height * y), 1.dp.toPx())
                }
                val slot = size.width / bars.size
                val width = 14.dp.toPx()
                bars.forEachIndexed { i, bar ->
                    val height = size.height * (bar.millis / 60_000f / top).coerceAtMost(1f)
                    drawRoundRect(if (i == selected) c.accent else c.chartRest, Offset(slot * i + (slot - width) / 2, size.height - height),
                        Size(width, height), CornerRadius(minOf(width / 2, height / 2)))
                }
            }
            Column(Modifier.width(38.dp).fillMaxHeight().padding(start = 6.dp), Arrangement.SpaceBetween) {
                listOf(top, top / 2, 0L).forEach { Text(axisMinutes(it), color = c.text2, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, end = 38.dp)) {
            bars.forEachIndexed { i, bar ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(if (i == selected) c.accent else Color.Transparent)
                        .clickable(enabled = enabled(i)) { onPick(i) }, contentAlignment = Alignment.Center) {
                        Text(bar.label, color = if (i == selected) c.onAccent else if (enabled(i)) c.text2 else c.pill, fontSize = 12.sp,
                            fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

/** [open] adds an arrow, for a row that shows more below it when clicked. */
@Composable
fun AppRow(c: Colors, app: AppRecord, dot: Color?, value: String, note: String? = null, open: Boolean? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.padding(start = 4.dp).size(9.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(12.dp))
        }
        AppIcon(app, c, Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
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
}
