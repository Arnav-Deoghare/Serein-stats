package com.serein.desktop.ui

import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** Serein's icon by the clock, which on a Mac is in the menu bar. Like the widget, it's there all day and does without Compose. */
class TrayMenu(onOpen: () -> Unit, onWidget: () -> Unit, onQuit: () -> Unit) {
    private val widgetItem = MenuItem().apply { addActionListener { onWidget() } }

    init {
        if (SystemTray.isSupported()) {
            val icon = ImageIO.read(TrayMenu::class.java.getResource("/serein.png"))
            // One for each scaling of the display, because Windows itself shrinks a picture badly.
            val sizes = listOf(16, 20, 24, 28, 32, 40, 48).map { shrink(icon, it) }
            val menu = PopupMenu().apply {
                add(MenuItem("Open Serein").apply { addActionListener { onOpen() } })
                add(widgetItem)
                add(MenuItem("Quit and stop recording").apply { addActionListener { onQuit() } })
            }
            SystemTray.getSystemTray().add(TrayIcon(BaseMultiResolutionImage(*sizes.toTypedArray<Image>()), "Serein", menu).apply {
                isImageAutoSize = true
                addActionListener { onOpen() }
            })
        }
    }

    fun showWidgetState(showing: Boolean) { widgetItem.label = if (showing) "Hide widget" else "Show widget" }

    /** Halves it until it's close, which keeps thin lines. */
    private fun shrink(image: BufferedImage, size: Int): BufferedImage {
        var now = image
        while (now.width > size) {
            val next = maxOf(size, now.width / 2)
            val smaller = BufferedImage(next, next, BufferedImage.TYPE_INT_ARGB)
            smaller.createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                drawImage(now, 0, 0, next, next, null)
                dispose()
            }
            now = smaller
        }
        return now
    }
}
