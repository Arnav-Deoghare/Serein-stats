package com.serein.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Serein's look on every device. The phone app and the Windows app both compile this folder, and each
// adds the two fonts (theme/Fonts.kt on Android, ui/Theme.kt on Windows)
// and the glass (Glass.kt in the same folders), because Android and Windows do those differently.
//
// Two rules hold the colors together: orange, the sun, is time; teal, the water, is anything you press.

val CARD_RADIUS = 20.dp
/** From the edge of the screen to a card. */
val CARD_MARGIN = 16.dp
/** From the edge of the screen to text that isn't in a card. */
val PAGE_MARGIN = 20.dp

/** The themes in Settings. The names are saved on people's devices, so they can't change. */
enum class ColorScheme(val label: String) {
    SYSTEM("Same as device"),
    LIGHT("Light"),
    DARK("Dark"),
    TAN("Dark Tan"),
    PAPER("Ink on Paper"),
    SLATE("Slate Blue"),
    FOREST("Forest"),
}

data class SchemeColors(
    val dark: Boolean,
    val bg: Color, val card: Color,
    /** Selected day, empty tracks and other quiet shapes. */
    val pill: Color,
    val divider: Color,
    val text: Color, val text2: Color,
    /** Buttons, switches and links. */
    val accent: Color, val onAccent: Color,
    /** Measured time: single-color bars, and the most used app in a chart. */
    val sun: Color,
    /** The second and third most used app in a chart. */
    val chart2: Color, val chart3: Color,
    /** Every other app in a chart. */
    val chartRest: Color,
    /** The three half circles of the sun and of the water, from the outside in. */
    val sunRings: List<Color> = listOf(lerp(sun, bg, 0.6f), lerp(sun, bg, 0.3f), sun),
    val waterRings: List<Color> = listOf(lerp(chart2, bg, 0.3f), lerp(chart2, bg, 0.55f), lerp(chart2, bg, 0.75f)),
) {
    /** Most used first. */
    val topAppColors get() = listOf(sun, chart2, chart3)
}

// The logo's own colors, as in the phone app's ic_launcher_foreground.xml.
private val LogoSun = listOf(Color(0xFFFDCEA0), Color(0xFFFBAB5A), Color(0xFFFA932C))
private val LogoWater = listOf(Color(0xFF73AFAF), Color(0xFF157A7A), Color(0xFF0B4352))

// The phone app repeats the background, card and text colors of these two in res/values/colors.xml
// and res/values-night/colors.xml, for its widget and for the moment before the app has opened.
private val LightColors = SchemeColors(
    dark = false,
    bg = Color(0xFFE6EEF0), card = Color(0xFFF9FCFC), pill = Color(0xFFCBDADF), divider = Color(0xFFD9E4E7),
    text = Color(0xFF0F1C38), text2 = Color(0xFF4C6276),
    accent = Color(0xFF12706F), onAccent = Color.White,
    sun = Color(0xFFE8760F), chart2 = Color(0xFF2A9490), chart3 = Color(0xFF17335C), chartRest = Color(0xFFA9BDC6),
    sunRings = LogoSun, waterRings = LogoWater,
)

private val DarkColors = SchemeColors(
    dark = true,
    bg = Color(0xFF0F1C38), card = Color(0xFF182849), pill = Color(0xFF2C3F68), divider = Color(0xFF2A3B60),
    text = Color(0xFFEDF3F6), text2 = Color(0xFF9FB3C6),
    accent = Color(0xFF7CC7C1), onAccent = Color(0xFF0F1C38),
    sun = Color(0xFFFA932C), chart2 = Color(0xFF2FA39F), chart3 = Color(0xFFB9E0DC), chartRest = Color(0xFF4A5F80),
    sunRings = LogoSun, waterRings = LogoWater,
)

@Composable
fun ColorScheme.colors(): SchemeColors = colors(this == ColorScheme.SYSTEM && isSystemInDarkTheme())

/** For what isn't drawn by Compose. [deviceIsDark] only matters for SYSTEM. */
fun ColorScheme.colors(deviceIsDark: Boolean): SchemeColors = when (this) {
    ColorScheme.SYSTEM -> if (deviceIsDark) DarkColors else LightColors
    ColorScheme.LIGHT -> LightColors
    ColorScheme.DARK -> DarkColors
    ColorScheme.TAN -> SchemeColors(
        dark = true,
        bg = Color(0xFF16130F), card = Color(0xFF211C16), pill = Color(0xFF3D3020), divider = Color(0xFF322B22),
        text = Color(0xFFEFE6D8), text2 = Color(0xFFA89883),
        accent = Color(0xFFBE9E72), onAccent = Color(0xFF16130F),
        sun = Color(0xFFBE9E72), chart2 = Color(0xFF7FA882), chart3 = Color(0xFFB07868), chartRest = Color(0xFF5A5040),
    )
    ColorScheme.PAPER -> SchemeColors(
        dark = false,
        bg = Color(0xFFEFEBE3), card = Color(0xFFFAF8F3), pill = Color(0xFFDDD5C5), divider = Color(0xFFE3DDD1),
        text = Color(0xFF2A2520), text2 = Color(0xFF6B5F50),
        accent = Color(0xFF8B6914), onAccent = Color.White,
        sun = Color(0xFF8B6914), chart2 = Color(0xFF3D6B42), chart3 = Color(0xFFB4614F), chartRest = Color(0xFFB5AA98),
    )
    ColorScheme.SLATE -> SchemeColors(
        dark = true,
        bg = Color(0xFF0F1117), card = Color(0xFF181D27), pill = Color(0xFF2B3750), divider = Color(0xFF262F40),
        text = Color(0xFFE8ECF4), text2 = Color(0xFF8E9DB4),
        accent = Color(0xFF7E9ECC), onAccent = Color(0xFF0F1117),
        sun = Color(0xFF7E9ECC), chart2 = Color(0xFF6A9E82), chart3 = Color(0xFFB07878), chartRest = Color(0xFF485868),
    )
    ColorScheme.FOREST -> SchemeColors(
        dark = true,
        bg = Color(0xFF0D1610), card = Color(0xFF142117), pill = Color(0xFF234530), divider = Color(0xFF213223),
        text = Color(0xFFD8EDD8), text2 = Color(0xFF86AA86),
        accent = Color(0xFF6BAA7A), onAccent = Color(0xFF0D1610),
        sun = Color(0xFF6BAA7A), chart2 = Color(0xFFC2A766), chart3 = Color(0xFFB07870), chartRest = Color(0xFF486048),
    )
}

/** Gives Material's own parts, such as dialogs and switches, Serein's colors and fonts. */
@Composable
fun SereinMaterial(c: SchemeColors, content: @Composable () -> Unit) {
    val base = if (c.dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = c.accent, onPrimary = c.onAccent,
            background = c.bg, onBackground = c.text,
            surface = c.card, onSurface = c.text, onSurfaceVariant = c.text2,
            surfaceTint = Color.Transparent,
        ),
        shapes = Shapes(extraSmall = RoundedCornerShape(12.dp)),
        typography = Typography(
            bodyLarge = TextStyle(fontFamily = TextFont, fontSize = 16.sp),
            labelLarge = TextStyle(fontFamily = TextFont, fontSize = 16.sp),
            // The title and the text of a dialog.
            headlineSmall = TextStyle(fontFamily = DisplayFont, fontSize = 20.sp, fontWeight = FontWeight.Bold),
            bodyMedium = TextStyle(fontFamily = TextFont, fontSize = 15.sp),
        ),
        content = content
    )
}
