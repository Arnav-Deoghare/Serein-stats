package com.serein.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** What the glass shows: everything drawn by the page that has [behindGlass]. */
class Glass(internal val page: GraphicsLayer, internal val pane: GraphicsLayer) {
    internal var pageAt by mutableStateOf(Offset.Zero)
    internal var paneAt by mutableStateOf(Offset.Zero)

    /** What the pane's effect was made for. */
    private var madeFor: Any? = null

    /** Giving the pane an effect asks for another frame, even if it's the same one, so only a different look sets it. */
    internal fun look(size: Size, density: Float, c: SchemeColors, effect: () -> RenderEffect) {
        val look = listOf(size, density, c)
        if (look == madeFor) return
        pane.renderEffect = effect()
        madeFor = look
    }
}

@Composable
fun rememberGlass(): Glass {
    val page = rememberGraphicsLayer()
    val pane = rememberGraphicsLayer()
    return remember { Glass(page, pane) }
}

/** Draws the page as usual, and keeps it for the glass to show. */
fun Modifier.behindGlass(glass: Glass) = onGloballyPositioned { glass.pageAt = it.positionInRoot() }.drawWithContent {
    glass.page.record { this@drawWithContent.drawContent() }
    drawLayer(glass.page)
}

private val effect by lazy { RuntimeEffect.makeForShader(GLASS_SHADER) }

fun Modifier.glass(glass: Glass, c: SchemeColors) = onGloballyPositioned { glass.paneAt = it.positionInRoot() }.drawWithContent {
    glass.look(size, density, c) {
        val shader = RuntimeShaderBuilder(effect).apply {
            uniform("size", size.width, size.height)
            uniform("edge", 16.dp.toPx())
            uniform("light", c.glassLight)
            c.glassTint.let { uniform("tint", it.red, it.green, it.blue, it.alpha) }
        }
        val blur = GLASS_BLUR.toPx() * 0.5f
        ImageFilter.makeRuntimeShader(shader, "content", ImageFilter.makeBlur(blur, blur, FilterTileMode.CLAMP)).asComposeRenderEffect()
    }
    val from = glass.pageAt - glass.paneAt
    glass.pane.record { translate(from.x, from.y) { drawLayer(glass.page) } }
    drawLayer(glass.pane)
    drawContent()
}
