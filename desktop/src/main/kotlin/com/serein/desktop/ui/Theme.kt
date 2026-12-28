package com.serein.desktop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The colors are the Android app's (ui/Theme.kt there), so Serein looks the same everywhere.

/** The themes in Settings. The first three look like One UI; the rest are Serein's own palettes. */
enum class Theme(val label: String) {
    SYSTEM("Same as Windows"),
    LIGHT("Light"),
    DARK("Dark"),
    TAN("Dark Tan"),
    PAPER("Ink on Paper"),
    SLATE("Slate Blue"),
    FOREST("Forest"),
}

data class Colors(
    val dark: Boolean,
    val bg: Color, val card: Color,
    /** Selected day, selected tab and other quiet highlights. */
    val pill: Color,
    val divider: Color,
    val text: Color, val text2: Color,
    val accent: Color, val onAccent: Color,
    /** Chart colors for the second and third most used app. The most used app gets [accent]. */
    val chart2: Color, val chart3: Color,
    /** Every other app in a chart. */
    val chartRest: Color,
) {
    /** Most used first. */
    val topAppColors get() = listOf(accent, chart2, chart3)
}

private val LightColors = Colors(
    dark = false,
    bg = Color(0xFFF1F1F3), card = Color(0xFFFCFCFE), pill = Color(0xFFDCDCDF), divider = Color(0xFFE6E6EA),
    text = Color(0xFF1B1B1D), text2 = Color(0xFF6C6C72),
    accent = Color(0xFF2F6BF2), onAccent = Color.White,
    chart2 = Color(0xFF39BCD4), chart3 = Color(0xFF56D484), chartRest = Color(0xFFA2A9B5),
)

private val DarkColors = Colors(
    dark = true,
    bg = Color(0xFF010102), card = Color(0xFF17171A), pill = Color(0xFF3A3A3F), divider = Color(0xFF2B2B2F),
    text = Color(0xFFFAFAFC), text2 = Color(0xFF9A9AA1),
    accent = Color(0xFF377AFF), onAccent = Color.White,
    chart2 = Color(0xFF3DBDD6), chart3 = Color(0xFF59D786), chartRest = Color(0xFFA1A7B3),
)

@Composable
fun Theme.colors(): Colors = when (this) {
    Theme.SYSTEM -> if (isSystemInDarkTheme()) DarkColors else LightColors
    Theme.LIGHT -> LightColors
    Theme.DARK -> DarkColors
    Theme.TAN -> Colors(
        dark = true,
        bg = Color(0xFF16130F), card = Color(0xFF211C16), pill = Color(0xFF3D3020), divider = Color(0xFF322B22),
        text = Color(0xFFEFE6D8), text2 = Color(0xFFA89883),
        accent = Color(0xFFBE9E72), onAccent = Color(0xFF16130F),
        chart2 = Color(0xFF7FA882), chart3 = Color(0xFFB07868), chartRest = Color(0xFF5A5040),
    )
    Theme.PAPER -> Colors(
        dark = false,
        bg = Color(0xFFEFEBE3), card = Color(0xFFFAF8F3), pill = Color(0xFFDDD5C5), divider = Color(0xFFE3DDD1),
        text = Color(0xFF2A2520), text2 = Color(0xFF6B5F50),
        accent = Color(0xFF8B6914), onAccent = Color.White,
        chart2 = Color(0xFF3D6B42), chart3 = Color(0xFFB4614F), chartRest = Color(0xFFB5AA98),
    )
    Theme.SLATE -> Colors(
        dark = true,
        bg = Color(0xFF0F1117), card = Color(0xFF181D27), pill = Color(0xFF2B3750), divider = Color(0xFF262F40),
        text = Color(0xFFE8ECF4), text2 = Color(0xFF8E9DB4),
        accent = Color(0xFF7E9ECC), onAccent = Color(0xFF0F1117),
        chart2 = Color(0xFF6A9E82), chart3 = Color(0xFFB07878), chartRest = Color(0xFF485868),
    )
    Theme.FOREST -> Colors(
        dark = true,
        bg = Color(0xFF0D1610), card = Color(0xFF142117), pill = Color(0xFF234530), divider = Color(0xFF213223),
        text = Color(0xFFD8EDD8), text2 = Color(0xFF86AA86),
        accent = Color(0xFF6BAA7A), onAccent = Color(0xFF0D1610),
        chart2 = Color(0xFFC2A766), chart3 = Color(0xFFB07870), chartRest = Color(0xFF486048),
    )
}

@Composable
fun SereinTheme(c: Colors, content: @Composable () -> Unit) {
    val base = if (c.dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = c.accent, onPrimary = c.onAccent,
            background = c.bg, onBackground = c.text,
            surface = c.card, onSurface = c.text, onSurfaceVariant = c.text2,
            surfaceTint = Color.Transparent,
        ),
        content = content
    )
}
