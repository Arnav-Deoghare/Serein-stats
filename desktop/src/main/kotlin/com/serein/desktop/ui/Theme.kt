package com.serein.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

// The rest of the look is in shared/, which the Android app uses too.

/** For big numbers and titles. */
val DisplayFont = FontFamily(Font("font/red_hat_display_700.ttf", FontWeight.Bold))

/** For everything else. */
val TextFont = FontFamily(
    Font("font/red_hat_text_400.ttf", FontWeight.Normal), Font("font/red_hat_text_500.ttf", FontWeight.Medium),
    Font("font/red_hat_text_600.ttf", FontWeight.SemiBold), Font("font/red_hat_text_700.ttf", FontWeight.Bold))
