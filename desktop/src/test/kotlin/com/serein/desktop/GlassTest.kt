package com.serein.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.serein.theme.ColorScheme
import com.serein.theme.behindGlass
import com.serein.theme.colors
import com.serein.theme.glass
import com.serein.theme.rememberGlass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import javax.swing.SwingUtilities

class GlassTest {
    private var page by mutableStateOf(Color.Red)

    @Composable
    private fun Page() {
        val glass = rememberGlass()
        Box(Modifier.fillMaxSize().behindGlass(glass)) { Box(Modifier.fillMaxSize().background(page)) }
        Box(Modifier.size(100.dp, 60.dp).glass(glass, ColorScheme.LIGHT.colors(false)))
    }

    /** Otherwise an open window is drawn 60 times a second with nothing moving. On the event thread, like a real window. */
    @OptIn(InternalComposeUiApi::class)
    @Test fun `glass over a still page isn't drawn again and again`() = SwingUtilities.invokeAndWait {
        var asked = 0
        val scene = CanvasLayersComposeScene(density = Density(1f), size = IntSize(200, 200), invalidate = { asked++ })
        try {
            scene.setContent { Page() }
            val canvas = Canvas(ImageBitmap(200, 200))
            fun frame(i: Int) { scene.render(canvas, i * 16_000_000L); Snapshot.sendApplyNotifications() }
            repeat(5, ::frame)
            asked = 0
            repeat(5) { frame(5 + it) }
            assertEquals("Frames that asked for another one", 0, asked)
        } finally { scene.close() }
    }

    @Test fun `the glass shows a page that changed`() {
        val scene = ImageComposeScene(200, 200) { Page() }
        try {
            fun middle(time: Long) = scene.render(time).toComposeImageBitmap().toPixelMap()[50, 30]
            repeat(3) { middle(it * 16_000_000L) }
            val before = middle(64_000_000)
            page = Color.Blue
            Snapshot.sendApplyNotifications()
            repeat(3) { middle(80_000_000 + it * 16_000_000L) }
            assertNotEquals(before, middle(160_000_000))
        } finally { scene.close() }
    }
}
