package com.serein.stats.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.data.AppTimer
import com.serein.stats.data.Category
import com.serein.stats.data.DayAppUsage
import com.serein.stats.data.DayUsage
import com.serein.theme.Horizon
import com.serein.theme.PAGE_MARGIN
import com.serein.theme.SchemeColors
import com.serein.theme.ShareBar

/** Something that needs attention, shown above everything else until it's solved. */
class Notice(val title: String, val text: String, val onOpen: () -> Unit)

/** The first screen: today at a glance. [yesterday] is what was used yesterday by this time, or null when that isn't known. */
@Composable
fun HomeScreen(
    c: SchemeColors,
    today: DayUsage,
    yesterday: Long?,
    timers: List<AppTimer>,
    canNotify: Boolean,
    notice: Notice?,
    onOpenStats: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenCategory: (Category) -> Unit,
    onOpenTimer: (AppTimer) -> Unit,
    onAddTimer: () -> Unit,
    onTimerSaved: () -> Unit
) {
    val categories = remember(today) {
        today.apps.groupBy { it.category }
            .map { (category, apps) -> category to apps.sumOf { it.millis } }
            // "Other" says little, so it only shows when there is nothing better.
            .sortedWith(compareBy<Pair<Category, Long>> { it.first == Category.OTHER }.thenByDescending { it.second })
            .take(3)
    }

    Column(Modifier.fillMaxSize()) {
        TitleBar(c, "Serein")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = underBar())) {
            if (notice != null) {
                Card(c) { LinkRow(c, notice.title, notice.text, onClick = notice.onOpen) }
                Spacer(Modifier.height(14.dp))
            }
            Today(c, today, yesterday, onOpenStats)
            Spacer(Modifier.height(14.dp))
            Card(c) { LinkRow(c, "All devices", "Your total on every device, with overlap counted once", onClick = onOpenDevices) }
            if (categories.isNotEmpty()) {
                CardLabel(c, "Categories")
                Card(c) {
                    categories.forEachIndexed { i, (category, millis) ->
                        if (i > 0) Divider(c)
                        CategoryRow(c, category, millis) { onOpenCategory(category) }
                    }
                }
            }
            CardLabel(c, "Timers")
            TimersCard(c, timers, canNotify, onOpenTimer, onAddTimer, onTimerSaved)
        }
    }
}

/** The sun over its reflection, then the three most used apps. */
@Composable
private fun Today(c: SchemeColors, today: DayUsage, yesterday: Long?, onClick: () -> Unit) {
    val top = today.apps.take(3)
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open the week", onClick = onClick)) {
        Horizon(c, today.millis, yesterday, format = { fmt(it / 60_000) })
        if (top.isEmpty()) Text("No app usage yet today.", color = c.text2, fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = PAGE_MARGIN, vertical = 16.dp))
        else CardLabel(c, "Most used")
        MostUsed(c, top)
    }
}

/** Apps with bars that compare them with the first one. */
@Composable
fun MostUsed(c: SchemeColors, apps: List<DayAppUsage>, onOpenApp: ((DayAppUsage) -> Unit)? = null) {
    Column(Modifier.fillMaxWidth()) {
        apps.forEach { app ->
            Row(Modifier.fillMaxWidth().then(if (onOpenApp == null) Modifier else Modifier.clickable { onOpenApp(app) }).padding(horizontal = PAGE_MARGIN, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.packageName, app.label, c, Modifier.size(36.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(app.label, color = c.text, fontSize = 16.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        Text(fmtTime(app.millis), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(6.dp))
                    ShareBar(c, app.millis.toFloat() / apps.first().millis.coerceAtLeast(1))
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(c: SchemeColors, category: Category, millis: Long, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(category.icon), contentDescription = null, tint = c.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(category.label, color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(fmtTime(millis), color = c.text2, fontSize = 15.sp)
    }
}
