package com.serein.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.serein.stats.R

/** For big numbers and titles. */
val DisplayFont = FontFamily(Font(R.font.red_hat_display_700, FontWeight.Bold))

/** For everything else. */
val TextFont = FontFamily(
    Font(R.font.red_hat_text_400, FontWeight.Normal), Font(R.font.red_hat_text_500, FontWeight.Medium),
    Font(R.font.red_hat_text_600, FontWeight.SemiBold), Font(R.font.red_hat_text_700, FontWeight.Bold))
