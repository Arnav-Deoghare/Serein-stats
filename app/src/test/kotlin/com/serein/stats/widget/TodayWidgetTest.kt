package com.serein.stats.widget

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.serein.stats.R
import com.serein.stats.data.DayAppUsage
import com.serein.stats.data.DayUsage
import com.serein.stats.data.HistoryTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayWidgetTest : HistoryTest() {
    private val usage = DayUsage(listOf(
        DayAppUsage("Mail", "a.mail", 75 * MINUTE), DayAppUsage("Maps", "b.maps", 30 * MINUTE), DayAppUsage("Chat", "c.chat", 20_000)
    ), emptyList(), 0)

    /** Builds the widget the way a launcher does. */
    private fun draw(today: DayUsage?, count: Int): View = TodayWidget.views(ctx, today, count).apply(ctx, FrameLayout(ctx))
    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun View.apps() = findViewById<ViewGroup>(R.id.widget_apps).let { list -> (0 until list.childCount).map { list.getChildAt(it) } }

    @Test fun `shows the total and the top apps`() {
        val widget = draw(usage, 2)
        assertEquals("1 h 45 m", widget.text(R.id.widget_total))
        assertEquals(listOf("Mail" to "1 h 15 m", "Maps" to "30 m"),
            widget.apps().map { it.text(R.id.widget_app_name) to it.text(R.id.widget_app_time) })
    }

    @Test fun `works without usage and without access`() {
        assertEquals("0 m", draw(DayUsage.EMPTY, 3).text(R.id.widget_total))
        assertTrue(draw(null, 3).apps().isEmpty())
    }

    @Test fun `shows as many apps as fit`() {
        assertEquals(3, TodayWidget.appsThatFit(0))
        assertEquals(0, TodayWidget.appsThatFit(70))
        assertEquals(1, TodayWidget.appsThatFit(120))
        assertEquals(5, TodayWidget.appsThatFit(600))
    }
}
