package com.serein.stats.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.serein.stats.R
import com.serein.stats.data.AppCategory
import com.serein.stats.data.Category
import com.serein.theme.CARD_RADIUS
import com.serein.theme.SchemeColors

val Category.icon get() = when (this) {
    Category.SOCIAL -> R.drawable.ic_category_social
    Category.WORK -> R.drawable.ic_category_work
    Category.SHOPPING -> R.drawable.ic_category_shopping
    Category.ENTERTAINMENT -> R.drawable.ic_category_entertainment
    Category.GAMES -> R.drawable.ic_category_games
    Category.HEALTH -> R.drawable.ic_category_health
    Category.TRAVEL -> R.drawable.ic_category_travel
    Category.READING -> R.drawable.ic_category_reading
    Category.OTHER -> R.drawable.ic_category_other
}

/** Picks an app's category. Picking the one it would have anyway goes back to following the app. */
@Composable
fun CategoryDialog(c: SchemeColors, label: String, current: AppCategory, onDismiss: () -> Unit, onPick: (Category?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(CARD_RADIUS),
        title = { Text("Category for $label", color = c.text, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Category.values().forEach { category ->
                    val picked = category == current.now
                    Row(Modifier.fillMaxWidth()
                        .selectable(picked, role = Role.RadioButton) { onPick(category.takeIf { it != current.usual }) }
                        .padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(category.icon), contentDescription = null, tint = if (picked) c.accent else c.text2,
                            modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(category.label, color = if (picked) c.accent else c.text, fontSize = 16.sp,
                                fontWeight = if (picked) FontWeight.Bold else FontWeight.Normal)
                            if (category == current.usual && current.chosen != null) Text("Usual category", color = c.text2, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel", fontSize = 16.sp) } }
    )
}
