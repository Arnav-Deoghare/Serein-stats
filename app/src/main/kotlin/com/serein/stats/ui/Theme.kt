package com.serein.stats.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.serein.theme.ColorScheme
import com.serein.theme.SchemeColors
import com.serein.theme.SereinMaterial

// The colors, sizes and shapes are in shared/, which the Windows app uses too.

fun Context.getColorScheme(): ColorScheme {
    val saved = getPrefs().getString("theme", null)
    return ColorScheme.values().firstOrNull { it.name == saved } ?: ColorScheme.SYSTEM
}
fun Context.saveColorScheme(s: ColorScheme) = getPrefs().edit().putString("theme", s.name).apply()

@Composable
fun SereinTheme(c: SchemeColors, content: @Composable () -> Unit) {
    val activity = LocalContext.current as? ComponentActivity
    LaunchedEffect(c) {
        val clear = Color.Transparent.toArgb()
        val bars = if (c.dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, c.bg.toArgb())
        activity?.enableEdgeToEdge(bars, bars)
    }
    SereinMaterial(c, content)
}
