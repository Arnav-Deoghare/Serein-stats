package com.serein.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

// The bar of tabs, a piece of glass that floats over the page. Only this is glass: on anything that is
// part of the page itself, it would make the page harder to read.

/** How much room a page leaves at its end, so its last row can scroll clear of the bar. */
val TAB_BAR_SPACE = 104.dp

/** How strongly the glass is colored. Enough that the labels can be read over any page. */
val SchemeColors.glassTint: Color get() = (if (dark) pill else card).copy(alpha = if (dark) 0.56f else 0.62f)

/** The same color for devices that can't draw glass. */
val SchemeColors.solidGlass: Color get() = lerp(bg, glassTint.copy(alpha = 1f), glassTint.alpha)

/** How bright the light on the edge of the glass is. */
val SchemeColors.glassLight: Float get() = if (dark) 0.28f else 0.5f

val GLASS_BLUR = 9.dp

/**
 * Glass, drawn over a blurred copy of what is behind it. The edge bends the page like a lens and catches
 * light from above. Android (AGSL) and Windows (SkSL) both read this same text.
 */
const val GLASS_SHADER = """
uniform shader content;
uniform float2 size;
uniform float edge;
uniform float light;
uniform float4 tint;

half4 main(float2 p) {
    float r = min(size.x, size.y) * 0.5;
    float2 fromCenter = p - size * 0.5;
    float2 q = float2(max(abs(fromCenter.x) - (size.x * 0.5 - r), 0.0) * sign(fromCenter.x), fromCenter.y);
    float reach = max(length(q), 0.001);
    float2 outward = q / reach;
    float inside = r - reach;
    float bend = 1.0 - clamp(inside / edge, 0.0, 1.0);
    float3 seen = float3(content.eval(p - outward * bend * bend * edge * 1.6).rgb);
    float3 color = mix(seen, tint.rgb, tint.a);
    float rim = 1.0 - clamp(inside / (edge * 0.12), 0.0, 1.0);
    color += rim * light * (0.35 + 0.65 * abs(outward.y - 0.35 * outward.x));
    return half4(half3(clamp(color, 0.0, 1.0)), 1.0);
}
"""

/** [icon] draws the picture of a tab in the color it is given. */
@Composable
fun TabBar(c: SchemeColors, glass: Glass, labels: List<String>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier,
    icon: @Composable (index: Int, tint: Color) -> Unit) {
    // The page fades out below the bar, so nothing half hidden shows under it.
    Box(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(c.bg.copy(alpha = 0f), c.bg.copy(alpha = 0.9f))))
        .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center) {
        // The drop under the picked tab moves like water: it stretches on the way and settles.
        val at by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.68f, stiffness = 420f), label = "drop")
        Row(Modifier.widthIn(max = 380.dp).fillMaxWidth().height(64.dp)
            // Outside the shadow, which cuts off whatever sticks out of the glass.
            .standingSun(c, (at + 0.5f) / labels.size)
            .shadow(10.dp, CircleShape, ambientColor = Color(0xFF0F1C38), spotColor = Color(0xFF0F1C38))
            .glass(glass, c)
            .drawBehind {
                val slot = size.width / labels.size
                val inset = 5.dp.toPx()
                val stretch = 1f + 0.35f * minOf(abs(at - selected), 1f)
                val width = (slot - inset * 2) * stretch
                val height = (size.height - inset * 2) / (1f + (stretch - 1f) * 0.4f)
                val left = (slot * (at + 0.5f) - width / 2).coerceIn(inset, size.width - inset - width)
                drawRoundRect(c.text.copy(alpha = if (c.dark) 0.13f else 0.09f), Offset(left, (size.height - height) / 2), Size(width, height), CornerRadius(height / 2))
            }.selectableGroup()) {
            labels.forEachIndexed { i, label ->
                // Darker than grey text on a page, because anything can be behind the glass.
                val color = if (i == selected) c.text else lerp(c.text2, c.text, 0.45f)
                Column(Modifier.weight(1f).fillMaxHeight()
                    .selectable(i == selected, remember { MutableInteractionSource() }, null, role = Role.Tab) { onPick(i) },
                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    icon(i, color)
                    Spacer(Modifier.height(2.dp))
                    Text(label, color = color, fontSize = 12.sp, lineHeight = 15.sp,
                        fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}
