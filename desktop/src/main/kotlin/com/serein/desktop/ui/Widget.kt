package com.serein.desktop.ui

import androidx.compose.ui.graphics.toArgb
import com.serein.desktop.data.DayUse
import com.serein.desktop.onMac
import com.serein.desktop.windows.WidgetLayer
import com.serein.theme.SchemeColors
import com.sun.jna.Native
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.Timer

private val SIZE = Dimension(260, 222)

/**
 * Today's screen time in a small card on the desktop. It never takes the keyboard, because it would
 * then be recorded as the app in front. [read] saves and reads today, and [savedAt] is where it was dragged to.
 *
 * It's on the screen all day, so it's drawn by Java itself. Compose would keep its whole drawing
 * engine in memory for this one card. Make it and call it on the event thread.
 */
class Widget(private val colors: () -> SchemeColors, private val onTop: () -> Boolean, private val read: () -> DayUse,
    private val savedAt: () -> Point?, onMoved: (Point) -> Unit, onOpen: () -> Unit) {
    // A dialog, because those have no button in the taskbar.
    private val window = JDialog().apply {
        title = "Serein widget"
        isUndecorated = true
        isResizable = false
        focusableWindowState = false
        background = Color(0, 0, 0, 0)
    }
    private val card = WidgetCard()
    private val mouse = WidgetMouse(window, onMoved, onOpen)
    private var layer: WidgetLayer? = null
    private val refresh = Timer(15_000) { update() }
    // Windows puts it in front when it first shows it, so it has to be moved back after that.
    private val stack = Timer(300) { if (onMac) stackOnMac() else layer?.update(onTop()) }

    init {
        window.contentPane = card
        window.size = SIZE
        card.addMouseListener(mouse)
        card.addMouseMotionListener(mouse)
        update()
        window.isVisible = true
        if (onMac) window.toBack() else layer = runCatching { WidgetLayer(Native.getWindowID(window)) }.getOrNull()
        refresh.start()
        stack.start()
    }

    /** Serein isn't the app in front there, so its windows stay behind others by themselves. */
    private fun stackOnMac() {
        if (window.isAlwaysOnTop == onTop()) return
        window.isAlwaysOnTop = onTop()
        if (!onTop()) window.toBack()
    }

    /** Reads today again. Draws only when something looks different. */
    fun update() {
        card.show(colors(), read())
        // A display may have been plugged in or taken away.
        val place = placeWidget(savedAt(), SIZE, workAreas())
        if (!mouse.dragging && window.location != place) window.location = place
    }

    fun close() {
        refresh.stop()
        stack.stop()
        window.dispose()
    }
}

/** What the widget looks like, in the sizes and colors of the app's own cards. */
internal class WidgetCard : JComponent() {
    private class Row(val path: String?, val label: String, val time: String)

    private var colors: SchemeColors? = null
    private var total = ""
    private var rows = emptyList<Row>()
    private var seen: Any? = null
    /** Only for the programs that are showing now. */
    private var icons = emptyMap<String?, BufferedImage?>()

    fun show(c: SchemeColors, use: DayUse) {
        val top = use.apps.take(3).map { Row(it.app.path, it.app.label, fmtTime(it.millis)) }
        val now = listOf(c, fmt(use.millis / 60_000), top.map { listOf(it.path, it.label, it.time) })
        if (now == seen) return
        seen = now
        colors = c
        total = fmt(use.millis / 60_000)
        rows = top
        icons = top.associate { it.path to (icons[it.path] ?: programIcon(it.path)) }
        getAccessibleContext().accessibleName = "Screen time today, $total. " + top.joinToString { "${it.label} ${it.time}" }
        repaint()
    }

    override fun getAccessibleContext(): javax.accessibility.AccessibleContext {
        if (accessibleContext == null) accessibleContext = object : AccessibleJComponent() {}
        return accessibleContext
    }

    override fun paintComponent(graphics: Graphics) {
        val c = colors ?: return
        val g = graphics.create() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        fun use(color: androidx.compose.ui.graphics.Color) { g.color = Color(color.toArgb(), true) }

        use(c.card)
        g.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), 40f, 40f))
        val left = 20f
        val right = width - 20f
        fun text(text: String, font: Font, color: androidx.compose.ui.graphics.Color, x: Float, baseline: Float) {
            g.font = font
            use(color)
            g.drawString(text, x, baseline)
        }
        text("Screen time today", Fonts.semiBold(14f), c.text2, left, 32f)
        text(total, Fonts.display(34f), c.text, left, 70f)
        if (rows.isEmpty()) text("Nothing recorded yet today.", Fonts.regular(15f), c.text2, left, 108f)
        rows.forEachIndexed { i, row ->
            val middle = 107f + i * 38f
            use(c.topAppColors[i])
            g.fill(Ellipse2D.Float(left + 4, middle - 4.5f, 9f, 9f))
            val icon = icons[row.path]
            if (icon != null) g.drawImage(icon, 45, (middle - 13).toInt(), 26, 26, null)
            else {
                use(c.pill)
                g.fill(Ellipse2D.Float(45f, middle - 13, 26f, 26f))
                val letter = row.label.take(1).uppercase()
                val font = Fonts.medium(13f)
                text(letter, font, c.text, 58 - g.getFontMetrics(font).stringWidth(letter) / 2f, middle + 4.5f)
            }
            val timeFont = Fonts.semiBold(15f)
            val timeAt = right - g.getFontMetrics(timeFont).stringWidth(row.time)
            text(row.time, timeFont, c.text, timeAt, middle + 5)
            val font = Fonts.regular(15f)
            text(shorten(row.label, timeAt - 12 - 83) { g.getFontMetrics(font).stringWidth(it) }, font, c.text, 83f, middle + 5)
        }
        g.dispose()
    }

    private fun shorten(text: String, room: Float, widthOf: (String) -> Int): String {
        if (widthOf(text) <= room) return text
        return (text.length - 1 downTo 1).map { text.take(it).trimEnd() + "…" }.firstOrNull { widthOf(it) <= room } ?: "…"
    }
}

/** The app's fonts, for Java's own drawing. */
private object Fonts {
    private fun load(name: String) = runCatching {
        Fonts::class.java.getResourceAsStream("/font/$name.ttf")!!.use { Font.createFont(Font.TRUETYPE_FONT, it) }
    }.getOrDefault(Font(Font.SANS_SERIF, Font.PLAIN, 12))
    private val display = load("red_hat_display_700")
    private val regular = load("red_hat_text_400")
    private val medium = load("red_hat_text_500")
    private val semiBold = load("red_hat_text_600")
    fun display(size: Float): Font = display.deriveFont(size)
    fun regular(size: Float): Font = regular.deriveFont(size)
    fun medium(size: Float): Font = medium.deriveFont(size)
    fun semiBold(size: Float): Font = semiBold.deriveFont(size)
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
