package ua.ami.shiftplan.ui.day

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AlarmAdd
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.domain.DayRateKind
import ua.ami.shiftplan.domain.HolidayCalculator
import ua.ami.shiftplan.domain.SalaryCalculator
import ua.ami.shiftplan.platform.PhotoStorage
import ua.ami.shiftplan.platform.ReminderScheduleResult
import ua.ami.shiftplan.platform.ReminderScheduler
import ua.ami.shiftplan.ui.components.CurrencyBadgesRow
import ua.ami.shiftplan.ui.components.TimePickerModal
import ua.ami.shiftplan.ui.components.contrastTextColor
import ua.ami.shiftplan.ui.components.formatHours
import ua.ami.shiftplan.ui.components.formatHoursCompact
import ua.ami.shiftplan.ui.components.formatMoney
import ua.ami.shiftplan.ui.components.formatTimeMinutes
import ua.ami.shiftplan.ui.components.localizedName
import ua.ami.shiftplan.ui.components.shiftDisplayName
import ua.ami.shiftplan.ui.components.shiftIconVector
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.HolidayAccent
import ua.ami.shiftplan.ui.theme.MonthOutlineBlack
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDetailsSheet(
    date: LocalDate,
    initialEntry: DayEntryEntity?,
    shifts: List<ShiftTypeEntity>,
    settings: AppSettings,
    weatherForecast: ua.ami.shiftplan.data.prefs.DailyWeather? = null,
    onDismiss: () -> Unit,
    onSave: (DayEntryEntity, Double?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val (autoRateKind, autoHourlyRate) = remember(date, settings) {
        SalaryCalculator.resolveDayRate(date, settings)
    }

    var selectedShiftId by remember(date) { mutableStateOf(initialEntry?.shiftTypeId) }
    var workedHoursText by remember(date) {
        mutableStateOf(
            initialEntry?.workedHours?.takeIf { it > 0.0 }?.let { fmtClean(it) } ?: ""
        )
    }
    var rateText by remember(date, autoHourlyRate) {
        mutableStateOf(fmtClean(initialEntry?.overrideHourlyRateCzk ?: autoHourlyRate))
    }
    var bonusText by remember(date) {
        mutableStateOf(
            if ((initialEntry?.bonusCzk ?: 0.0) > 0.0) fmtClean(initialEntry!!.bonusCzk) else ""
        )
    }
    var note by remember(date) { mutableStateOf(initialEntry?.note.orEmpty()) }
    var reminderEnabled by remember(date) { mutableStateOf(initialEntry?.reminderTimeMinutes != null) }
    var reminderMinutes by remember(date) { mutableIntStateOf(initialEntry?.reminderTimeMinutes ?: (7 * 60)) }
    var reminderText by remember(date) { mutableStateOf(initialEntry?.reminderText.orEmpty()) }
    var reminderAsAlarm by remember(date) {
        mutableStateOf(
            if (initialEntry?.reminderTimeMinutes != null) initialEntry.reminderAsAlarm else true
        )
    }
    var photoFileName by remember(date) { mutableStateOf(initialEntry?.photoFileName) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    var showReminderTimePicker by remember { mutableStateOf(false) }
    var showPhotoViewer by remember { mutableStateOf(false) }

    val selectedShift = shifts.firstOrNull { it.id == selectedShiftId }
    val parsedWorkedHours = workedHoursText.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 }
    val parsedRate = rateText.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0.0 }
    val rateChangedFromAuto = parsedRate != null && kotlin.math.abs(parsedRate - autoHourlyRate) > 0.001
    val effectiveOverrideRate = when {
        parsedRate == null -> null
        rateChangedFromAuto -> parsedRate
        else -> null
    }
    val bonusValue = bonusText.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val previewEntry = DayEntryEntity(
        dateEpochDay = date.toEpochDay(),
        shiftTypeId = selectedShiftId,
        bonusCzk = bonusValue,
        note = note,
        reminderTimeMinutes = if (reminderEnabled) reminderMinutes else null,
        reminderText = reminderText,
        reminderAsAlarm = reminderEnabled && reminderAsAlarm,
        photoFileName = photoFileName,
        overrideHourlyRateCzk = effectiveOverrideRate,
        workedHours = parsedWorkedHours,
    )
    val dayCalc = SalaryCalculator.calculateDay(date, previewEntry, selectedShift, settings)
    val holidays = remember(date, settings) { HolidayCalculator.getEnabledHolidaysForDate(date, settings) }
    val hoursUnit = stringResource(R.string.day_hours_short_unit)

    val dateHeader = remember(date) {
        val fmt = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())
        date.format(fmt).replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        reminderEnabled = granted
        if (!granted) {
            Toast.makeText(context, R.string.day_reminder_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val saved = PhotoStorage.savePhotoFromUri(context, uri, date.toEpochDay())
                if (saved != null) {
                    if (photoFileName != null && photoFileName != initialEntry?.photoFileName) {
                        PhotoStorage.deletePhoto(context, photoFileName)
                    }
                    photoFileName = saved
                } else {
                    Toast.makeText(context, R.string.day_photo_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val tempFile = pendingCameraFile
        if (success && tempFile != null && tempFile.exists()) {
            scope.launch {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    tempFile,
                )
                val saved = PhotoStorage.savePhotoFromUri(context, uri, date.toEpochDay())
                tempFile.delete()
                if (saved != null) {
                    if (photoFileName != null && photoFileName != initialEntry?.photoFileName) {
                        PhotoStorage.deletePhoto(context, photoFileName)
                    }
                    photoFileName = saved
                } else {
                    Toast.makeText(context, R.string.day_photo_error, Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            tempFile?.delete()
        }
        pendingCameraFile = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Simple Date Title
            Text(
                text = dateHeader,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF111827),
            )

            // Holiday chip (only when a holiday falls on this day)
            if (holidays.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            tint = HolidayAccent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = holidays.joinToString(" · ") { it.resolveName(context) },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }

            // Weather forecast chip (when Open-Meteo data is available for this date)
            if (weatherForecast != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = ua.ami.shiftplan.domain.WeatherRepository.iconForCode(weatherForecast.weatherCode),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(
                                ua.ami.shiftplan.domain.WeatherRepository.labelResForCode(weatherForecast.weatherCode)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        val minT = kotlin.math.round(weatherForecast.tempMinC).toInt()
                        val maxT = kotlin.math.round(weatherForecast.tempMaxC).toInt()
                        val precip = if (weatherForecast.precipProbPercent >= 10) " · 💧${weatherForecast.precipProbPercent}%" else ""
                        Text(
                            text = "${minT}°…${maxT}°C$precip",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            // Worked hours input (primary action) + quick hour presets
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = workedHoursText,
                    onValueChange = { raw ->
                        val filtered = raw.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }
                        workedHoursText = filtered
                        val numeric = filtered.replace(',', '.').toDoubleOrNull()
                        if (numeric != null && numeric > 0.0 && selectedShift?.nameKey == "day_off") {
                            selectedShiftId = null
                        }
                    },
                    label = { Text(stringResource(R.string.day_worked_hours)) },
                    placeholder = { Text(stringResource(R.string.day_worked_hours_hint)) },
                    suffix = { Text(hoursUnit, fontWeight = FontWeight.SemiBold) },
                    trailingIcon = {
                        if (workedHoursText.isNotEmpty()) {
                            IconButton(onClick = { workedHoursText = "" }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.action_clear),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("day_worked_hours_input"),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(4.0, 8.0, 10.0, 12.0).forEach { preset ->
                        val isActive = parsedWorkedHours != null && kotlin.math.abs(parsedWorkedHours - preset) < 0.01
                        Surface(
                            color = if (isActive) BrandPrimary else Color(0xFFF3F4F6),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .border(
                                    width = if (isActive) 0.dp else 1.dp,
                                    color = if (isActive) Color.Transparent else Color(0xFFE5E7EB),
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable {
                                    workedHoursText = fmtClean(preset)
                                    if (selectedShift?.nameKey == "day_off") {
                                        selectedShiftId = null
                                    }
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "${formatHoursCompact(preset)} $hoursUnit",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isActive) Color.White else Color(0xFF1F2937),
                                )
                            }
                        }
                    }
                }
            }

            // Status selector row (Day off, Sick leave, Vacation, Other — icons + readable names, no letter codes)
            Text(
                text = stringResource(R.string.day_status_label),
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFF4B5563),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val noneSelected = selectedShiftId == null
                Surface(
                    color = if (noneSelected) Color(0xFF262B30) else Color(0xFFF3F4F6),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .clickable { selectedShiftId = null },
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.shift_none),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (noneSelected) Color.White else Color(0xFF374151),
                        )
                    }
                }

                shifts.forEach { shift ->
                    val isSelected = selectedShiftId == shift.id
                    val bg = Color(shift.colorHex)
                    val onBg = contrastTextColor(bg)
                    Surface(
                        color = if (isSelected) bg else bg.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .border(
                                width = if (isSelected) 2.2.dp else 1.dp,
                                color = if (isSelected) MonthOutlineBlack else Color(0x18000000),
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                selectedShiftId = shift.id
                                if (shift.nameKey == "day_off") {
                                    workedHoursText = ""
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = shiftIconVector(shift.iconName),
                                contentDescription = null,
                                tint = if (isSelected) onBg else Color(0xFF1F2937),
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = shift.localizedName(),
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) onBg else Color(0xFF1F2937),
                            )
                        }
                    }
                }
            }

            // Simple Earnings Summary Strip
            Surface(
                color = BrandPrimary.copy(alpha = 0.1f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${formatMoney(dayCalc.grossCzk)} CZK",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = BrandPrimary,
                        )
                        val kindLabel = when (autoRateKind) {
                            DayRateKind.REGULAR -> stringResource(R.string.day_rate_regular)
                            DayRateKind.WEEKEND -> stringResource(R.string.day_rate_weekend)
                            DayRateKind.HOLIDAY -> stringResource(R.string.day_rate_holiday)
                        }
                        Text(
                            text = "${formatHours(dayCalc.hours)} $hoursUnit × ${formatMoney(dayCalc.hourlyRateCzk)} CZK\n$kindLabel",
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = Color(0xFF374151),
                            textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        )
                    }
                    if (dayCalc.grossCzk > 0.0) {
                        CurrencyBadgesRow(amountCzk = dayCalc.grossCzk, settings = settings)
                    }
                }
            }

            // Compact 2-column editable row: Hourly Rate for this day | Daily Bonus
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = rateText,
                    onValueChange = { rateText = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    label = { Text(stringResource(R.string.day_rate_czk), maxLines = 1) },
                    placeholder = { Text(fmtClean(autoHourlyRate)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("day_rate_input"),
                )
                OutlinedTextField(
                    value = bonusText,
                    onValueChange = { bonusText = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    label = { Text(stringResource(R.string.day_bonus_short), maxLines = 1) },
                    placeholder = { Text("0") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("day_bonus_input"),
                )
            }

            // Simple single note field
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.day_note)) },
                placeholder = { Text(stringResource(R.string.day_note_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("day_note_input"),
            )

            // Reminder toggle + inline picker only when ON
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = BrandPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(stringResource(R.string.day_reminder), style = MaterialTheme.typography.bodyLarge)
                }
                Switch(
                    checked = reminderEnabled,
                    onCheckedChange = { enable ->
                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) reminderEnabled = true
                            else notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            reminderEnabled = enable
                        }
                    },
                    modifier = Modifier.testTag("day_reminder_switch"),
                )
            }

            if (reminderEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { showReminderTimePicker = true },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(48.dp),
                        ) {
                            Icon(Icons.Rounded.Schedule, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(formatTimeMinutes(reminderMinutes))
                        }
                        OutlinedTextField(
                            value = reminderText,
                            onValueChange = { reminderText = it },
                            label = { Text(stringResource(R.string.day_reminder_text)) },
                            placeholder = { Text(stringResource(R.string.day_reminder_text_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("day_reminder_text_input"),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Alarm,
                                contentDescription = null,
                                tint = BrandPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.day_reminder_as_alarm),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFF1F2937),
                            )
                        }
                        Switch(
                            checked = reminderAsAlarm,
                            onCheckedChange = { reminderAsAlarm = it },
                            modifier = Modifier.testTag("day_reminder_alarm_switch"),
                        )
                    }

                    val isFutureBeyondTomorrow = date.isAfter(LocalDate.now().plusDays(1))
                    OutlinedButton(
                        onClick = {
                            val label = reminderText.trim().ifBlank {
                                val fallback = selectedShift?.shiftDisplayName(context) ?: date.toString()
                                context.getString(R.string.day_reminder_default_text, fallback)
                            }
                            val opened = ReminderScheduler.openSystemAlarmClock(
                                context = context,
                                timeMinutes = reminderMinutes,
                                message = label,
                            )
                            Toast.makeText(
                                context,
                                if (opened) R.string.day_reminder_system_alarm_opened
                                else R.string.day_reminder_system_alarm_missing,
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("day_add_system_alarm_button"),
                    ) {
                        Icon(Icons.Rounded.AlarmAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.day_reminder_add_system_alarm))
                    }

                    if (isFutureBeyondTomorrow) {
                        Text(
                            text = stringResource(R.string.day_reminder_future_alarm_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF6B7280),
                        )
                    }
                }
            }

            // Photo row (Camera + Gallery)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        val (file, uri) = PhotoStorage.createTempCameraUri(context)
                        pendingCameraFile = file
                        cameraLauncher.launch(uri)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("photo_camera_button"),
                ) {
                    Icon(Icons.Rounded.CameraAlt, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.day_photo_camera))
                }
                OutlinedButton(
                    onClick = {
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("photo_gallery_button"),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.day_photo_gallery))
                }
            }

            val photoFile = PhotoStorage.getPhotoFile(context, photoFileName)
            if (photoFile != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showPhotoViewer = true },
                ) {
                    AsyncImage(
                        model = photoFile,
                        contentDescription = stringResource(R.string.day_photo_desc),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Save button
            Button(
                onClick = {
                    val effectiveReminderText = if (reminderEnabled) {
                        reminderText.trim().ifBlank {
                            val label = selectedShift?.shiftDisplayName(context) ?: date.toString()
                            context.getString(R.string.day_reminder_default_text, label)
                        }
                    } else ""

                    // Carry over edited rate automatically as the new base rate on regular weekdays
                    val newBaseRateToCarryOver = if (autoRateKind == DayRateKind.REGULAR && rateChangedFromAuto) {
                        parsedRate
                    } else {
                        null
                    }
                    val finalOverrideForDay = if (newBaseRateToCarryOver != null) null else effectiveOverrideRate

                    val finalEntry = DayEntryEntity(
                        dateEpochDay = date.toEpochDay(),
                        shiftTypeId = selectedShiftId,
                        bonusCzk = bonusValue,
                        note = note.trim(),
                        reminderTimeMinutes = if (reminderEnabled) reminderMinutes else null,
                        reminderText = effectiveReminderText,
                        reminderAsAlarm = reminderEnabled && reminderAsAlarm,
                        photoFileName = photoFileName,
                        overrideHourlyRateCzk = finalOverrideForDay,
                        workedHours = parsedWorkedHours,
                    )

                    val oldPhoto = initialEntry?.photoFileName
                    if (oldPhoto != null && oldPhoto != photoFileName) {
                        PhotoStorage.deletePhoto(context, oldPhoto)
                    }

                    if (reminderEnabled) {
                        val res = ReminderScheduler.scheduleReminder(
                            context = context,
                            dateEpochDay = date.toEpochDay(),
                            timeMinutes = reminderMinutes,
                            text = effectiveReminderText,
                            asAlarm = reminderAsAlarm,
                        )
                        when {
                            res == ReminderScheduleResult.INEXACT_FALLBACK -> {
                                Toast.makeText(context, R.string.day_reminder_exact_fallback, Toast.LENGTH_SHORT).show()
                            }
                            res == ReminderScheduleResult.EXACT && reminderAsAlarm -> {
                                Toast.makeText(context, R.string.day_reminder_alarm_scheduled, Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        ReminderScheduler.cancelReminder(context, date.toEpochDay())
                    }

                    onSave(finalEntry, newBaseRateToCarryOver)
                    Toast.makeText(context, R.string.day_saved, Toast.LENGTH_SHORT).show()
                },
                colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_day_button"),
            ) {
                Text(stringResource(R.string.action_save), fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showReminderTimePicker) {
        TimePickerModal(
            initialMinutes = reminderMinutes,
            onDismiss = { showReminderTimePicker = false },
            onConfirm = {
                reminderMinutes = it
                showReminderTimePicker = false
            },
        )
    }

    if (showPhotoViewer) {
        val photoFile = PhotoStorage.getPhotoFile(context, photoFileName)
        if (photoFile != null) {
            Dialog(
                onDismissRequest = { showPhotoViewer = false },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                ) {
                    AsyncImage(
                        model = photoFile,
                        contentDescription = stringResource(R.string.day_photo_fullscreen),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(onClick = { showPhotoViewer = false }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = Color.White,
                            )
                        }
                        IconButton(
                            onClick = {
                                if (photoFileName != null && photoFileName != initialEntry?.photoFileName) {
                                    PhotoStorage.deletePhoto(context, photoFileName)
                                }
                                photoFileName = null
                                showPhotoViewer = false
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.day_photo_delete),
                                tint = Color(0xFFFCA5A5),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun fmtClean(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else String.format(Locale.US, "%.2f", value)
