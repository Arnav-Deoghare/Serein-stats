package com.serein.stats.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.theme.DisplayFont
import com.serein.theme.SchemeColors
import kotlinx.coroutines.launch

private val introPages = listOf(
    "Your screen time" to "See how long you use your phone each day, how often you unlock it, and which apps take the most time.",
    "Look back" to "Tap a day in the chart to see it, or swipe the dates for earlier weeks. Tap an app for more about it.",
    "Stays on this phone" to "There are no accounts and no tracking. Your usage history is kept on this phone.",
)

/** A short welcome, shown once on first launch before the permission screen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IntroScreen(c: SchemeColors, onDone: () -> Unit) {
    val pager = rememberPagerState { introPages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == introPages.lastIndex

    Column(Modifier.fillMaxSize().padding(top = 12.dp, bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp), Arrangement.End) {
            if (!last) {
                Text("Skip", color = c.text2, fontSize = 15.sp,
                    modifier = Modifier.clickable { onDone() }.padding(12.dp))
            }
        }
        HorizontalPager(pager, Modifier.weight(1f)) { index ->
            val (title, body) = introPages[index]
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.Center) {
                if (index == 0) {
                    SereinLogo(72.dp)
                    Spacer(Modifier.height(28.dp))
                }
                Text(title, color = c.text, fontFamily = DisplayFont, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text(body, color = c.text2, fontSize = 16.sp, lineHeight = 23.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            repeat(introPages.size) { i ->
                Box(Modifier.size(7.dp).clip(CircleShape)
                    .background(if (pager.currentPage == i) c.accent else c.pill))
            }
        }
        Spacer(Modifier.height(24.dp))
        PrimaryButton(c, if (last) "Start" else "Next") {
            if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
        }
    }
}
