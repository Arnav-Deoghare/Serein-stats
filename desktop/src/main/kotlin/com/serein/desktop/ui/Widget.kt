package com.serein.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import com.serein.desktop.data.DayUse
import com.serein.desktop.windows.WidgetLayer
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

private val SIZE = Dimension(260, 222)

/**
 * Today's screen time in a small card on the desktop. It never takes the keyboard, because it would
 * then be recorded as the app in front. [read] saves and reads today, and [savedAt] is where it was dragged to.
 */
@Composable
fun Widget(theme: Theme, onTop: Boolean, read: () -> DayUse, savedAt: () -> Point?, onMoved: (Point) -> Unit, onOpen: () -> Unit) {
    val start = remember { placeWidget(savedAt(), SIZE, workAreas()) }
    val state = rememberDialogState(WindowPosition(start.x.dp, start.y.dp), DpSize(SIZE.width.dp, SIZE.height.dp))
    // A dialog, because those have no button in the taskbar.
    DialogWindow(onCloseRequest = {}, state = state, title = "Serein widget", undecorated = true, transparent = true,
        resizable = false, focusable = false) {
        var use by remember { mutableStateOf(read()) }
        val mouse = remember { WidgetMouse(window, onMoved, onOpen) }
        DisposableEffect(Unit) {
            window.addMouseListener(mouse)
            window.addMouseMotionListener(mouse)
            onDispose {
                window.removeMouseListener(mouse)
                window.removeMouseMotionListener(mouse)
            }
        }
        LaunchedEffect(Unit) {
            while (true) {
                delay(15_000)
                use = read()
                // A display may have been plugged in or taken away.
                val place = placeWidget(savedAt(), SIZE, workAreas())
                if (!mouse.dragging && window.location != place) window.location = place
            }
        }
        val layer = remember { WidgetLayer(window.windowHandle) }
        LaunchedEffect(onTop) {
            while (true) {
                // Windows puts it in front when it first shows it, so moving it any earlier does nothing.
                if (window.isShowing) layer.update(onTop)
                delay(300)
            }
        }
        val c = theme.colors()
        SereinTheme(c) { WidgetCard(c, use, onOpen) }
    }
}

@Composable
private fun WidgetCard(c: Colors, use: DayUse, onOpen: () -> Unit) {
    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(27.dp)).background(c.card)
        .semantics { onClick("Open Serein") { onOpen(); true } }.padding(horizontal = 20.dp, vertical = 18.dp)) {
        Text("Screen time today", color = c.text2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(fmt(use.millis / 60_000), color = c.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        if (use.apps.isEmpty()) Text("Nothing recorded yet today.", color = c.text2, fontSize = 15.sp)
        use.apps.take(3).forEachIndexed { i, it -> AppRow(c, it.app, c.topAppColors[i], fmtTime(it.millis)) }
    }
}

/** Dragging moves the widget, and a click opens Serein. */
private class WidgetMouse(private val window: Window, private val onMoved: (Point) -> Unit, private val onOpen: () -> Unit) : MouseAdapter() {
    private var pressedAt: Point? = null
    private var from = Point()
    var dragging = false
        private set

    override fun mousePressed(e: MouseEvent) {
        if (e.button != MouseEvent.BUTTON1) return
        pressedAt = e.locationOnScreen
        from = window.location
    }

    override fun mouseDragged(e: MouseEvent) {
        val start = pressedAt ?: return
        val at = e.locationOnScreen
        // A hand shakes a little during a click.
        if (at.distance(start) > 4) dragging = true
        if (dragging) window.setLocation(from.x + at.x - start.x, from.y + at.y - start.y)
    }

    override fun mouseReleased(e: MouseEvent) {
        if (e.button != MouseEvent.BUTTON1 || pressedAt == null) return
        if (dragging) onMoved(window.location) else onOpen()
        pressedAt = null
        dragging = false
    }
}

/** Every display without its taskbar, the main one first. Java has already divided these by the display's scaling. */
private fun workAreas(): List<Rectangle> {
    val screens = GraphicsEnvironment.getLocalGraphicsEnvironment()
    return screens.screenDevices.sortedByDescending { it == screens.defaultScreenDevice }.map {
        val area = it.defaultConfiguration.bounds
        val taken = Toolkit.getDefaultToolkit().getScreenInsets(it.defaultConfiguration)
        Rectangle(area.x + taken.left, area.y + taken.top, area.width - taken.left - taken.right, area.height - taken.top - taken.bottom)
    }
}

/** Where it was left, as long as its middle is on one of the [areas]. Otherwise the top right of the first. */
internal fun placeWidget(saved: Point?, size: Dimension, areas: List<Rectangle>): Point {
    if (saved != null && areas.any { it.contains(saved.x + size.width / 2, saved.y + size.height / 2) }) return saved
    val main = areas.first()
    return Point(main.x + main.width - size.width - 24, main.y + 24)
}
