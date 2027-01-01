package com.serein.stats.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.data.DaySummary
import com.serein.theme.CARD_RADIUS
import com.serein.theme.SchemeColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private fun dateOf(day: DaySummary): LocalDate = Instant.ofEpochMilli(day.startMillis).atZone(ZoneId.systemDefault()).toLocalDate()

// The calendar works with midnight UTC, whatever the time zone of the phone.
private const val DAY = 86_400_000L

/** A calendar that opens on [current] and only offers [days], which run without a break from the first one to today. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JumpToDate(c: SchemeColors, days: List<DaySummary>, current: DaySummary, onDismiss: () -> Unit, onPick: (DaySummary) -> Unit) {
    val first = dateOf(days.first())
    val last = dateOf(days.last())
    val state = rememberDatePickerState(
        initialSelectedDateMillis = dateOf(current).toEpochDay() * DAY,
        yearRange = first.year..last.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / DAY in first.toEpochDay()..last.toEpochDay()
            override fun isSelectableYear(year: Int) = year in first.year..last.year
        }
    )
    val colors = DatePickerDefaults.colors(
        containerColor = c.card, titleContentColor = c.text2, headlineContentColor = c.text,
        weekdayContentColor = c.text2, subheadContentColor = c.text2, navigationContentColor = c.text,
        yearContentColor = c.text, currentYearContentColor = c.accent,
        selectedYearContentColor = c.onAccent, selectedYearContainerColor = c.accent,
        dayContentColor = c.text, disabledDayContentColor = c.text2.copy(alpha = 0.4f),
        selectedDayContentColor = c.onAccent, selectedDayContainerColor = c.accent,
        todayContentColor = c.accent, todayDateBorderColor = c.accent, dividerColor = c.divider)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(CARD_RADIUS),
        tonalElevation = 0.dp,
        colors = colors,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { days.getOrNull((it / DAY - first.toEpochDay()).toInt()) }?.let(onPick)
            }) { Text("Go", fontSize = 16.sp) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(days.last()) }) { Text("Today", fontSize = 16.sp) }
                TextButton(onClick = onDismiss) { Text("Cancel", fontSize = 16.sp) }
            }
        }
    ) {
        DatePicker(state, title = null, headline = null, showModeToggle = false, colors = colors)
    }
}
