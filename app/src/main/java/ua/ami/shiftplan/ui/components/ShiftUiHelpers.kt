package ua.ami.shiftplan.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EventNote
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material.icons.rounded.Weekend
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.ui.theme.ShiftPaletteColors
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

fun ShiftTypeEntity.shiftDisplayName(context: Context): String {
    if (customName.isNotBlank()) return customName
    val resId = when (nameKey) {
        "morning" -> R.string.shift_morning
        "afternoon" -> R.string.shift_afternoon
        "night" -> R.string.shift_night
        "day_off" -> R.string.shift_day_off
        "sick" -> R.string.shift_sick
        "vacation" -> R.string.shift_vacation
        "birthday" -> R.string.shift_birthday
        "holiday" -> R.string.shift_holiday
        "other" -> R.string.shift_other
        else -> null
    }
    return if (resId != null) context.getString(resId) else customName.ifBlank { context.getString(R.string.shift_other) }
}

fun ShiftTypeEntity.shortDisplayLabel(context: Context): String {
    if (customName.isNotBlank()) {
        return if (customName.length > 7) customName.take(6) + "." else customName
    }
    val resId = when (nameKey) {
        "day_off" -> R.string.shift_short_day_off
        "sick" -> R.string.shift_short_sick
        "vacation" -> R.string.shift_short_vacation
        "other" -> R.string.shift_short_other
        else -> null
    }
    return if (resId != null) context.getString(resId) else shiftDisplayName(context).take(6)
}

@Composable
fun ShiftTypeEntity.localizedName(): String {
    if (customName.isNotBlank()) return customName
    val resId = when (nameKey) {
        "morning" -> R.string.shift_morning
        "afternoon" -> R.string.shift_afternoon
        "night" -> R.string.shift_night
        "day_off" -> R.string.shift_day_off
        "sick" -> R.string.shift_sick
        "vacation" -> R.string.shift_vacation
        "birthday" -> R.string.shift_birthday
        "holiday" -> R.string.shift_holiday
        "other" -> R.string.shift_other
        else -> null
    }
    return if (resId != null) stringResource(resId) else stringResource(R.string.shift_other)
}

@Composable
fun ShiftTypeEntity.compactLabel(): String {
    if (customName.isNotBlank()) {
        return if (customName.length > 7) customName.take(6) + "." else customName
    }
    val resId = when (nameKey) {
        "day_off" -> R.string.shift_short_day_off
        "sick" -> R.string.shift_short_sick
        "vacation" -> R.string.shift_short_vacation
        "other" -> R.string.shift_short_other
        else -> null
    }
    return if (resId != null) stringResource(resId) else localizedName().take(6)
}

val AvailableShiftIcons: List<String> = listOf(
    "weekend",
    "medical_services",
    "flight",
    "event_note",
    "work",
    "sun",
    "wb_twilight",
    "nights_stay",
    "celebration",
)

fun shiftIconVector(iconName: String): ImageVector = when (iconName) {
    "sun" -> Icons.Rounded.WbSunny
    "wb_twilight" -> Icons.Rounded.WbTwilight
    "nights_stay" -> Icons.Rounded.NightsStay
    "weekend" -> Icons.Rounded.Weekend
    "medical_services" -> Icons.Rounded.MedicalServices
    "flight" -> Icons.Rounded.Flight
    "cake" -> Icons.Rounded.Cake
    "celebration" -> Icons.Rounded.Celebration
    "event_note" -> Icons.Rounded.EventNote
    else -> Icons.Rounded.Work
}

fun contrastTextColor(bgColor: Color): Color {
    return if (bgColor.luminance() < 0.42f) Color.White else Color(0xFF111827)
}

fun formatMoney(amount: Double, decimals: Int = 0): String {
    val symbols = DecimalFormatSymbols(Locale.US).apply {
        groupingSeparator = ' '
        decimalSeparator = '.'
    }
    val pattern = if (decimals > 0) "#,##0.${"0".repeat(decimals)}" else "#,##0"
    return DecimalFormat(pattern, symbols).format(amount)
}

fun formatHours(hours: Double): String = String.format(Locale.US, "%.1f", hours)

fun formatHoursCompact(hours: Double): String =
    if (hours % 1.0 == 0.0) hours.toInt().toString()
    else String.format(Locale.US, "%.1f", hours)

fun formatTimeMinutes(minutes: Int): String {
    val safe = minutes.coerceIn(0, 1439)
    val h = safe / 60
    val m = safe % 60
    return String.format(Locale.US, "%02d:%02d", h, m)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CurrencyBadgesRow(
    amountCzk: Double,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val currencies = settings.visibleSecondaryCurrencies()
    if (currencies.isEmpty()) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        currencies.forEach { code ->
            val converted = amountCzk * settings.rateFor(code)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatMoney(converted, decimals = if (code == "USD" || code == "EUR") 2 else 0),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = code,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPickerGrid(
    selectedColorHex: Long,
    onSelect: (Long) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ShiftPaletteColors.forEach { hex ->
            val color = Color(hex)
            val isSelected = hex == selectedColorHex
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(color)
                    .then(
                        if (isSelected) {
                            Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        } else {
                            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        }
                    )
                    .clickable { onSelect(hex) },
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = contrastTextColor(color),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconPickerGrid(
    selectedIcon: String,
    accentColor: Color,
    onSelect: (String) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AvailableShiftIcons.forEach { iconName ->
            val isSelected = iconName == selectedIcon
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSelected) accentColor.copy(alpha = 0.2f)
                        else MaterialTheme.colorScheme.surfaceContainerLow
                    )
                    .then(
                        if (isSelected) Modifier.border(2.dp, accentColor, RoundedCornerShape(10.dp))
                        else Modifier
                    )
                    .clickable { onSelect(iconName) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = shiftIconVector(iconName),
                    contentDescription = iconName,
                    tint = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerModal(
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = (initialMinutes / 60).coerceIn(0, 23),
        initialMinute = (initialMinutes % 60).coerceIn(0, 59),
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        text = {
            TimePicker(state = state)
        },
    )
}
