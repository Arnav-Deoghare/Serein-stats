package com.serein.desktop.mac

import com.serein.desktop.mac.ObjC.call
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO

/** The icon of an app, such as /Applications/Safari.app. */
internal fun macIcon(app: File): BufferedImage? {
    val name = ObjC.pool {
        ObjC.text(ObjC.type("NSBundle").call("bundleWithPath:", ObjC.string(app.path))
            ?.call("objectForInfoDictionaryKey:", ObjC.string("CFBundleIconFile")))
    } ?: "AppIcon"
    val file = File(app, "Contents/Resources/" + if (name.endsWith(".icns")) name else "$name.icns")
    return if (file.exists()) iconIn(file.readBytes(), 48) else null
}

/** An .icns file holds one picture for each size. This takes the smallest that is at least [size] wide, or else the largest. */
internal fun iconIn(icns: ByteArray, size: Int): BufferedImage? {
    val file = ByteBuffer.wrap(icns)
    if (icns.size < 8 || String(icns, 0, 4, Charsets.ISO_8859_1) != "icns") return null
    val pictures = mutableMapOf<Int, ByteArray>()
    var at = 8
    while (at + 8 <= icns.size) {
        val length = file.getInt(at + 4)
        if (length < 8 || length > icns.size - at) break
        // Older kinds than PNG are only used for the smallest sizes.
        if (length > 32 && file.getLong(at + 8) == PNG) pictures[file.getInt(at + 24)] = icns.copyOfRange(at + 8, at + length)
        at += length
    }
    val best = pictures.keys.filter { it >= size }.minOrNull() ?: pictures.keys.maxOrNull() ?: return null
    return ImageIO.read(ByteArrayInputStream(pictures.getValue(best)))
}

/** The first eight bytes of every PNG. */
private const val PNG = -0x76afb1b8f2f5e5f6L
