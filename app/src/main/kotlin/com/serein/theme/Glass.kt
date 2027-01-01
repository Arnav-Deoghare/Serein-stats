package com.serein.theme

import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

// Glass needs Android 13, the first version that can run its shader. Older phones get a plain bar.

/** What the glass shows: everything drawn by the page that has [behindGlass]. */
class Glass {
    internal val page = if (Build.VERSION.SDK_INT >= 33) RenderNode("page") else null
    internal val pane = if (Build.VERSION.SDK_INT >= 33) RenderNode("glass") else null
    /** Null if this phone can't run it, and then the bar is plain. */
    internal val shader = if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(GLASS_SHADER) }.getOrNull() else null
    internal var pageAt by mutableStateOf(Offset.Zero)
    internal var paneAt by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberGlass() = remember { Glass() }

/** Draws the page as usual, and keeps it for the glass to show. */
fun Modifier.behindGlass(glass: Glass): Modifier = if (Build.VERSION.SDK_INT < 33) this else
    onGloballyPositioned { glass.pageAt = it.positionInRoot() }.drawWithContent { keep(glass.page!!) }

fun Modifier.glass(glass: Glass, c: SchemeColors): Modifier = if (Build.VERSION.SDK_INT < 33) background(c.solidGlass, CircleShape) else
    onGloballyPositioned { glass.paneAt = it.positionInRoot() }.drawWithContent {
        // Without the graphics chip, as in some screenshots, nothing can be blurred.
        if (drawContext.canvas.nativeCanvas.isHardwareAccelerated && glass.shader != null) pane(glass, glass.shader, c)
        else drawRoundRect(c.solidGlass, cornerRadius = CornerRadius(size.height / 2))
        drawContent()
    }

@RequiresApi(33)
private fun ContentDrawScope.keep(page: RenderNode) {
    val screen = drawContext.canvas.nativeCanvas
    if (!screen.isHardwareAccelerated) return drawContent()
    page.setPosition(0, 0, size.width.toInt(), size.height.toInt())
    draw(this, layoutDirection, Canvas(page.beginRecording()), size) { this@keep.drawContent() }
    page.endRecording()
    screen.drawRenderNode(page)
}

@RequiresApi(33)
private fun DrawScope.pane(glass: Glass, shader: RuntimeShader, c: SchemeColors) {
    val pane = glass.pane!!
    shader.apply {
        setFloatUniform("size", size.width, size.height)
        setFloatUniform("edge", 16.dp.toPx())
        setFloatUniform("light", c.glassLight)
        c.glassTint.let { setFloatUniform("tint", it.red, it.green, it.blue, it.alpha) }
    }
    val blur = GLASS_BLUR.toPx()
    pane.setPosition(0, 0, size.width.toInt(), size.height.toInt())
    pane.setRenderEffect(RenderEffect.createChainEffect(
        RenderEffect.createRuntimeShaderEffect(shader, "content"), RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)))
    val from = glass.pageAt - glass.paneAt
    pane.beginRecording().apply { translate(from.x, from.y); drawRenderNode(glass.page!!) }
    pane.endRecording()
    drawContext.canvas.nativeCanvas.drawRenderNode(pane)
}
