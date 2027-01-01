package com.serein.desktop.ui

import com.serein.desktop.mac.macIcon
import com.serein.desktop.onMac
import java.awt.image.BufferedImage
import java.io.File
import javax.swing.filechooser.FileSystemView

// What the window and the widget share. Nothing here may use Compose's drawing, which the widget does without.

fun fmt(minutes: Long): String = when {
    minutes < 60 -> "${maxOf(minutes, 0)} m"
    minutes % 60 == 0L -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} m"
}

/** For a single app: a short visit reads better as "< 1 m" than as nothing. */
fun fmtTime(millis: Long): String = if (millis in 1 until 60_000) "< 1 m" else fmt(millis / 60_000)

/** The icon in the program's own file. */
fun programIcon(path: String?): BufferedImage? = runCatching {
    val file = path?.let(::File)?.takeIf { it.exists() } ?: return@runCatching null
    if (onMac) return@runCatching macIcon(file)   // Java only has a picture of a folder there
    val icon = FileSystemView.getFileSystemView().getSystemIcon(file, 48, 48) ?: return@runCatching null
    val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
    image.createGraphics().apply { icon.paintIcon(null, this, 0, 0); dispose() }
    image
}.getOrNull()
