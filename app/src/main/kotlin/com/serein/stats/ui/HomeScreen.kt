package com.serein.stats.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.data.AppTimer
import com.serein.stats.data.DayUsage

/** Something that needs attention, shown above everything else until it's solved. */
class Notice(val title: String, val text: String, val onOpen: () -> Unit)

/** The first screen: today at a glance, laid out like the one in Digital Wellbeing. */
@Composable
fun HomeScreen(
    c: SchemeColors,
    today: DayUsage,
    timers: List<AppTimer>,
    canNotify: Boolean,
    notice: Notice?,
    onOpenStats: () -> Unit,
    onOpenCategory: (Category) -> Unit,
    onOpenTimer: (AppTimer) -> Unit,
    onAddTimer: () -> Unit
) {
    val ctx = LocalContext.current
    val categories = remember(today) {
        today.apps.groupBy { categoryOf(ctx, it.packageName) }
            .map { (category, apps) -> category to apps.sumOf { it.millis } }
            // "Other" says little, so it only shows when there is nothing better.
            .sortedWith(compareBy<Pair<Category, Long>> { it.first == Category.OTHER }.thenByDescending { it.second })
            .take(3)
    }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Serein")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp)) {
            if (notice != null) {
                Card(c) { LinkRow(c, notice.title, notice.text, onClick = notice.onOpen) }
                Spacer(Modifier.height(14.dp))
            }
            TodayCard(c, today, onOpenStats)
            if (categories.isNotEmpty()) {
                CardLabel(c, "Most used app categories")
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = CARD_MARGIN),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    categories.forEachIndexed { i, (category, millis) ->
                        CategoryTile(c, category, millis, c.topAppColors[i], Modifier.weight(1f).fillMaxHeight()) {
                            onOpenCategory(category)
                        }
                    }
                    // Keeps the tiles a third wide when there are fewer than three.
                    repeat(3 - categories.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            CardLabel(c, "App timers")
            TimersCard(c, timers, canNotify, onOpenTimer, onAddTimer)
        }
    }
}

@Composable
private fun TodayCard(c: SchemeColors, today: DayUsage, onClick: () -> Unit) {
    val top = today.apps.take(3)
    Card(c) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(20.dp)) {
            Row {
                Column(Modifier.weight(1f)) {
                    Text("Screen time today", color = c.text2, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Text(fmt(today.minutes), color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                }
                val parts = top.mapIndexed { i, app -> app.millis to c.topAppColors[i] }
                Ring(c, parts + (today.millis - top.sumOf { it.millis } to c.chartRest), Modifier.size(100.dp))
            }
            Spacer(Modifier.height(16.dp))
            if (top.isEmpty()) Text("No app usage yet today.", color = c.text2, fontSize = 15.sp)
            top.forEachIndexed { i, app ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(start = 4.dp).size(9.dp).clip(CircleShape).background(c.topAppColors[i]))
                    Spacer(Modifier.width(12.dp))
                    AppIcon(app.packageName, app.label, c, Modifier.size(26.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(app.label, color = c.text, fontSize = 15.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Text(fmtTime(app.millis), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Shares of a whole, clockwise from the top. */
@Composable
private fun Ring(c: SchemeColors, parts: List<Pair<Long, Color>>, modifier: Modifier) {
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

@Composable
private fun CategoryTile(c: SchemeColors, category: Category, millis: Long, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(CARD_RADIUS)).background(c.card).clickable(onClick = onClick)
        .padding(horizontal = 15.dp, vertical = 14.dp)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Icon(painterResource(category.icon), contentDescription = null, tint = c.card, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(category.label, color = c.text, fontSize = 14.sp, lineHeight = 19.sp)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(10.dp))
        Text(fmtTime(millis), color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
