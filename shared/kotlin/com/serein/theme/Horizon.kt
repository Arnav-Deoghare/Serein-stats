package com.serein.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

// The shapes that make a screen look like Serein. All of them come from the logo: half circles that
// stand on a horizon, with their reflection below it.

/** Half a circle: standing on [center], or hanging from it when [up] is false. */
private fun DrawScope.half(color: Color, center: Offset, radius: Float, up: Boolean) =
    drawArc(color, if (up) 180f else 0f, 180f, true, center - Offset(radius, radius), Size(radius * 2, radius * 2))

/** Three nested halves that drift to one side, in the logo's proportions. */
private fun DrawScope.rings(colors: List<Color>, center: Offset, radius: Float, up: Boolean) {
    val side = if (up) 1 else -1
    half(colors[0], center, radius, up)
    half(colors[1], center + Offset(radius * 0.165f * side, 0f), radius * 0.7f, up)
    half(colors[2], center + Offset(radius * 0.33f * side, 0f), radius * 0.4f, up)
}

/** The largest a sun gets, unless the screen is narrow. */
private val LARGEST = 92.dp
/** Less than this never fills the largest sun, so it still rises in the morning. */
private const val FULL_SUN = 60 * 60_000L

/**
 * Today over yesterday, drawn as the logo. The area of the sun is the time used today, and the area of
 * its reflection is the time used yesterday by this time of day, or nothing when that isn't known.
 */
@Composable
fun Horizon(c: SchemeColors, today: Long, yesterday: Long?, format: (Long) -> String, note: String? = null) {
    // The sun rises once, when Serein opens.
    var risen by rememberSaveable { mutableStateOf(false) }
    val rise = remember { Animatable(if (risen) 1f else 0.6f) }
    LaunchedEffect(Unit) { risen = true; rise.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 200f)) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PAGE_MARGIN)) {
        val largest = minOf(LARGEST, maxWidth * 0.25f)
        val half = largest + 6.dp
        val narrow = maxWidth < 320.dp
        val most = maxOf(today, yesterday ?: 0, FULL_SUN)
        fun radius(millis: Long): Dp = largest * sqrt(millis.toFloat() / most)
        Column(Modifier.fillMaxWidth().drawBehind {
            val y = half.toPx()
            val gap = 4.dp.toPx()
            drawLine(c.divider, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            if (today > 0) (radius(today).toPx() * rise.value).let { rings(c.sunRings, Offset(size.width - it, y - gap), it, up = true) }
            if (yesterday != null && yesterday > 0)
                (radius(yesterday).toPx() * rise.value).let { rings(c.waterRings, Offset(it, y + gap), it, up = false) }
        }) {
            Column(Modifier.height(half).padding(bottom = 14.dp), Arrangement.Bottom) {
                Text(format(today), color = c.text, fontFamily = DisplayFont, fontSize = if (narrow) 28.sp else 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
                Text("Today", color = c.text2, fontSize = 15.sp)
                if (note != null) Text(note, color = c.text2, fontSize = 15.sp)
            }
            if (yesterday != null) Column(Modifier.height(half).padding(start = largest * 2 + 16.dp, top = 14.dp)) {
                Text(format(yesterday), color = c.text, fontFamily = DisplayFont, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                Text("Yesterday by now", color = c.text2, fontSize = 15.sp)
            }
        }
    }
}

/**
 * One sun in a row of [Suns]. [before] is what to compare it with, and hangs under the horizon as its reflection.
 * [value] is written over the sun, and [description] is what a screen reader says.
 */
class SunSpot(val label: String, val value: String, val description: String, val millis: Long, val before: Long? = null, val enabled: Boolean = true)

/** The least that the largest sun in a row stands for, so a few minutes stay a small sun. */
private const val FULL_SPOT = 60 * 60_000L

/** What the largest sun stands for in rows that show the same scale. */
fun largestOf(spots: List<SunSpot>) = spots.maxOfOrNull { maxOf(it.millis, it.before ?: 0) }.let { maxOf(it ?: 0, FULL_SPOT) }

/**
 * Suns on one horizon, one for each day or month. The area of a sun is the time, and [most] fills the largest.
 * With one [selected] the others fade; -1 is none. [mark] can add something under a label.
 */
@Composable
fun Suns(c: SchemeColors, spots: List<SunSpot>, most: Long, selected: Int, modifier: Modifier = Modifier,
    mark: @Composable (Int) -> Unit = {}, onPick: (Int) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val largest = minOf(maxWidth / spots.size / 2 - 1.5.dp, 44.dp)
        val water = spots.any { it.before != null }
        val y = largest + 24.dp
        Row(Modifier.fillMaxWidth()) {
            spots.forEachIndexed { i, spot ->
                val strength by animateFloatAsState(if (selected < 0 || selected == i) 1f else 0.4f, label = "strength")
                val radius = largest * sqrt(spot.millis.toFloat() / most)
                Column(Modifier.weight(1f)
                    .selectable(selected == i, enabled = spot.enabled, role = Role.Tab) { onPick(i) }
                    .clearAndSetSemantics {
                        contentDescription = spot.description
                        this.selected = selected == i
                        if (spot.enabled) onClick { onPick(i); true }
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(y + if (water) largest + 4.dp else 4.dp).drawBehind {
                        val at = Offset(size.width / 2, y.toPx())
                        val gap = 2.dp.toPx()
                        fun faded(colors: List<Color>) = colors.map { lerp(c.bg, it, strength) }
                        drawLine(c.divider, Offset(0f, at.y), Offset(size.width, at.y), 1.dp.toPx())
                        if (spot.millis > 0) rings(faded(c.sunRings), at - Offset(0f, gap), maxOf(radius.toPx(), 2.dp.toPx()), up = true)
                        val before = spot.before ?: 0
                        if (before > 0) rings(faded(c.waterRings), at + Offset(0f, gap), largest.toPx() * sqrt(before.toFloat() / most), up = false)
                    }) {
                        if (spot.value.isNotEmpty()) Text(spot.value, color = if (selected == i) c.text else c.text2, fontSize = 11.sp, lineHeight = 14.sp,
                            maxLines = 1, softWrap = false, fontWeight = if (selected == i) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = (if (water) largest else 0.dp) + 4.dp + radius + 5.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.clip(CircleShape).background(if (selected == i) c.pill else Color.Transparent).padding(horizontal = 9.dp, vertical = 3.dp)) {
                        Text(spot.label, color = if (selected == i) c.text else c.text2.copy(alpha = if (spot.enabled) 1f else 0.45f),
                            fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, softWrap = false,
                            fontWeight = if (selected == i) FontWeight.Bold else FontWeight.Normal)
                    }
                    Box(Modifier.height(9.dp), Alignment.Center) { mark(i) }
                }
            }
        }
    }
}

/** The total of a week or a year, and at the right something to hold it against. */
@Composable
fun BigTotals(c: SchemeColors, total: String, caption: String, other: String?, otherCaption: String, mark: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = PAGE_MARGIN, end = PAGE_MARGIN, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(total, color = c.text, fontFamily = DisplayFont, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
            Text(caption, color = c.text2, fontSize = 15.sp)
        }
        if (other != null) Column(horizontalAlignment = Alignment.End) {
            Text(other, color = c.text, fontFamily = DisplayFont, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                mark()
                Text(otherCaption, color = c.text2, fontSize = 15.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** Where the part about one day or month starts. */
@Composable
fun PartHeading(c: SchemeColors, title: String, total: String, note: String?) {
    Column(Modifier.fillMaxWidth().padding(start = PAGE_MARGIN, end = PAGE_MARGIN, top = 24.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(title, color = c.text, fontFamily = DisplayFont, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(total, color = c.text, fontFamily = DisplayFont, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        if (note != null) Text(note, color = c.text2, fontSize = 14.sp)
    }
}

/** A small half circle that explains a color: a sun, or with [up] false its reflection. */
@Composable
fun HalfMark(color: Color, up: Boolean) {
    Canvas(Modifier.size(12.dp, 6.dp)) { half(color, Offset(size.width / 2, if (up) size.height else 0f), size.height, up) }
}

/** A horizon at [y] with a small sun on it, over the picked one of [count] equal parts. */
@Composable
fun Modifier.sunOver(c: SchemeColors, count: Int, selected: Int, y: Dp): Modifier {
    val at by animateFloatAsState((selected + 0.5f) / count, spring(dampingRatio = 0.68f, stiffness = 420f), label = "sun")
    return drawBehind {
        drawLine(c.divider, Offset(0f, y.toPx()), Offset(size.width, y.toPx()), 1.dp.toPx())
        half(c.sun, Offset(size.width * at, y.toPx()), 7.dp.toPx(), up = true)
    }
}

/** A small sun that stands on the top edge, at [at] from 0 to 1. */
fun Modifier.standingSun(c: SchemeColors, at: Float) =
    drawBehind { half(c.sun, Offset(size.width * at, 0.5.dp.toPx()), 7.dp.toPx(), up = true) }

/** A row of choices on a horizon, with the sun under the picked one. */
@Composable
fun HorizonTabs(c: SchemeColors, labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = PAGE_MARGIN).padding(bottom = 12.dp).height(48.dp).sunOver(c, labels.size, selected, 47.dp)) {
        labels.forEachIndexed { i, label ->
            Box(Modifier.weight(1f).fillMaxHeight().selectable(i == selected, role = Role.Tab) { onPick(i) }.padding(bottom = 9.dp),
                contentAlignment = Alignment.Center) {
                Text(label, color = if (i == selected) c.text else c.text2, fontSize = 15.sp,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

/** A bar with a round top that stands on the bottom of the chart. [parts] stack from the bottom up. */
fun DrawScope.domedBar(left: Float, width: Float, height: Float, parts: List<Pair<Long, Color>>) {
    val total = parts.sumOf { it.first }
    if (total <= 0 || height <= 0) return
    val dome = CornerRadius(width / 2, minOf(width / 2, height))
    val outline = Path().apply {
        addRoundRect(RoundRect(Rect(Offset(left, size.height - height), Size(width, height)), topLeft = dome, topRight = dome))
    }
    val gap = 1.5.dp.toPx()
    clipPath(outline) {
        var bottom = size.height
        parts.filter { it.first > 0 }.forEachIndexed { i, (value, color) ->
            val part = height * value / total
            // A thin line of the card between two apps.
            val from = if (i > 0 && part > gap * 2) bottom - gap else bottom
            drawRect(color, Offset(left, bottom - part), Size(width, part - (bottom - from)))
            bottom -= part
        }
    }
}

/** The baseline that the bars stand on, and two fainter lines for the scale. */
fun DrawScope.chartLines(c: SchemeColors) = listOf(0f, 0.5f, 1f).forEach { y ->
    drawLine(if (y == 1f) c.pill else c.divider, Offset(0f, size.height * y), Offset(size.width, size.height * y), 1.dp.toPx())
}

/** What a bar is called. The picked one has a small reflection under it. */
@Composable
fun BarLabel(c: SchemeColors, text: String, selected: Boolean, enabled: Boolean = true) {
    Box(Modifier.size(28.dp).drawBehind {
        if (selected) half(c.sun, Offset(size.width / 2, 22.dp.toPx()), 5.dp.toPx(), up = false)
    }, contentAlignment = Alignment.TopCenter) {
        Text(text, color = if (selected) c.text else c.text2.copy(alpha = if (enabled) 1f else 0.45f), fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

/** How much of something was used, from 0 to 1. */
@Composable
fun ShareBar(c: SchemeColors, share: Float) {
    Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(6.dp).clip(CircleShape).background(c.sun))
}

/** How much of a limit is used, from 0 to 1: water up to there, and a calm line for what is left. */
@Composable
fun WaveBar(c: SchemeColors, share: Float) {
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        val thick = 4.dp.toPx()
        val y = size.height / 2
        val from = thick / 2
        val to = size.width - thick / 2
        val end = from + (to - from) * share.coerceIn(0f, 1f)
        val rest = if (share > 0) end + thick + 4.dp.toPx() else from
        if (rest < to) drawLine(c.pill, Offset(rest, y), Offset(to, y), thick, StrokeCap.Round)
        if (share <= 0) return@Canvas
        val wave = Path().apply {
            moveTo(from, y)
            var x = from
            while (x < end) {
                x = minOf(x + 1.dp.toPx(), end)
                // Flat at both ends, so it meets the line.
                val height = 2.5.dp.toPx() * minOf(1f, (x - from) / 8.dp.toPx(), (end - x) / 8.dp.toPx())
                lineTo(x, y - height * sin((x - from) / 20.dp.toPx() * 2 * PI.toFloat()))
            }
        }
        drawPath(wave, c.sun, style = Stroke(thick, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Splits a card into two pieces that sit close together, each with slightly round corners. */
@Composable
fun Split(c: SchemeColors) {
    Box(Modifier.fillMaxWidth().height(2.dp).drawBehind {
        val r = 5.dp.toPx()
        val gap = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, -r, size.width, size.height + r))
            val round = CornerRadius(r)
            addRoundRect(RoundRect(Rect(0f, -r * 3, size.width, 0f), bottomLeft = round, bottomRight = round))
            addRoundRect(RoundRect(Rect(0f, size.height, size.width, size.height + r * 3), topLeft = round, topRight = round))
        }
        clipRect(0f, -r, size.width, size.height + r) { drawPath(gap, c.bg) }
    })
}

/** A button's corners: fully round, and squarer while it's pressed. */
@Composable
fun buttonShape(touches: InteractionSource): Shape {
    val pressed by touches.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) 14.dp else 28.dp, spring(dampingRatio = 0.6f, stiffness = 800f), label = "corner")
    return RoundedCornerShape(corner.coerceAtLeast(0.dp))
}
