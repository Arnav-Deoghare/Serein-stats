package com.serein.desktop

import com.serein.desktop.ui.placeWidget
import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle

class WidgetTest {
    private val size = Dimension(260, 222)
    private val main = Rectangle(0, 0, 1536, 816)
    private val left = Rectangle(-1920, 0, 1920, 1040)
    private val topRight = Point(1536 - 260 - 24, 24)

    @Test fun `the widget stays where it was left, on any display`() {
        assertEquals(Point(100, 200), placeWidget(Point(100, 200), size, listOf(main, left)))
        assertEquals(Point(-1500, 300), placeWidget(Point(-1500, 300), size, listOf(main, left)))
    }

    @Test fun `a spot on a display that is gone becomes the top right of the main one`() {
        assertEquals(topRight, placeWidget(Point(-1500, 300), size, listOf(main)))
        assertEquals(topRight, placeWidget(Point(1500, 100), size, listOf(main)))
    }

    @Test fun `it starts at the top right, next to a taskbar at the side or top`() {
        assertEquals(topRight, placeWidget(null, size, listOf(main, left)))
        assertEquals(Point(60 + 1476 - 284, 72), placeWidget(null, size, listOf(Rectangle(60, 48, 1476, 816))))
    }
}
