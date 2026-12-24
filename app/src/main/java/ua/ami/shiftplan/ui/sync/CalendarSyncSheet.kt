package ua.ami.shiftplan.ui.sync

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.ShiftRepository
import android.text.format.DateFormat
import ua.ami.shiftplan.data.prefs.ExtrasState
import ua.ami.shiftplan.data.prefs.ExtrasStore
import ua.ami.shiftplan.platform.CalendarAutoSyncWorker
import ua.ami.shiftplan.platform.CalendarSyncManager
import ua.ami.shiftplan.platform.DeviceCalendarInfo
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarSyncSheet(
    yearMonth: YearMonth,
    repository: ShiftRepository,
    onDismiss: () -> Unit,
    extrasStore: ExtrasStore? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun hasCalendarPermissions(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    val extrasState by (extrasStore?.stateFlow)?.collectAsStateWithLifecycle(initialValue = ExtrasState())
        ?: remember { mutableStateOf(ExtrasState()) }
    val autoSyncCfg = extrasState.calendarAutoSync

    var permissionGranted by remember { mutableStateOf(hasCalendarPermissions()) }
    var calendars by remember { mutableStateOf<List<DeviceCalendarInfo>>(emptyList()) }
    var selectedCalendarId by remember { mutableStateOf<Long?>(autoSyncCfg.calendarId) }
    var isWorking by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    // Re-check permissions when returning from system Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionGranted = hasCalendarPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        permissionGranted = hasCalendarPermissions()
    }

    LaunchedEffect(permissionGranted) {
        if (permissionGranted) {
            isWorking = true
            loadError = null
            runCatching { CalendarSyncManager.getAvailableCalendars(context) }
                .onSuccess { list ->
                    calendars = list
                    if (selectedCalendarId == null || list.none { it.id == selectedCalendarId }) {
                        selectedCalendarId = autoSyncCfg.calendarId?.takeIf { id -> list.any { it.id == id } }
                            ?: list.firstOrNull()?.id
                    }
                }
                .onFailure { err ->
                    calendars = emptyList()
                    loadError = err.message ?: err.javaClass.simpleName
                }
            isWorking = false
        }
    }

    val selectedCalendar = remember(calendars, selectedCalendarId) {
        calendars.firstOrNull { it.id == selectedCalendarId }
    }

    val locale = remember { Locale.getDefault() }
    val monthLabel = remember(yearMonth, locale) {
        val nm = yearMonth.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            .replaceFirstChar { it.titlecase(locale) }
        "$nm ${yearMonth.year}"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(stringResource(R.string.sync_title), style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = monthLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!permissionGranted) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.sync_permission_needed),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Button(
                            onClick = {
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_CALENDAR,
                                        Manifest.permission.WRITE_CALENDAR,
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.sync_grant_permission))
                        }
                    }
                }
            } else {
                Text(stringResource(R.string.sync_select_calendar), style = MaterialTheme.typography.titleSmall)

                if (isWorking && calendars.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (loadError != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.sync_error, loadError.orEmpty()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else if (calendars.isEmpty()) {
                    Text(
                        text = stringResource(R.string.sync_no_calendars),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(calendars, key = { it.id }) { cal ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedCalendarId = cal.id },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = selectedCalendarId == cal.id,
                                        onClick = { selectedCalendarId = cal.id },
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(cal.color)),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = if (cal.canWrite) cal.displayName else "${cal.displayName} (RO)",
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        if (cal.accountName.isNotBlank() && cal.accountName != cal.displayName) {
                                            Text(
                                                text = cal.accountName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = {
                            val cal = selectedCalendar ?: return@Button
                            scope.launch {
                                isWorking = true
                                runCatching {
                                    val entries = repository.getEntriesInRange(
                                        yearMonth.atDay(1),
                                        yearMonth.atEndOfMonth(),
                                    )
                                    val shifts = repository.getShiftTypes()
                                    CalendarSyncManager.exportMonthToCalendar(
                                        context = context,
                                        calendarId = cal.id,
                                        yearMonth = yearMonth,
                                        entries = entries,
                                        shifts = shifts,
                                    )
                                }.onSuccess { count ->
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.sync_export_done, count),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.sync_error, err.message ?: err.javaClass.simpleName),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                                isWorking = false
                            }
                        },
                        enabled = selectedCalendar?.canWrite == true && !isWorking,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Upload, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sync_export_month))
                    }

                    OutlinedButton(
                        onClick = {
                            val cal = selectedCalendar ?: return@OutlinedButton
                            scope.launch {
                                isWorking = true
                                runCatching {
                                    val shifts = repository.getShiftTypes()
                                    val imported = CalendarSyncManager.importMonthFromCalendar(
                                        context = context,
                                        calendarId = cal.id,
                                        yearMonth = yearMonth,
                                        shifts = shifts,
                                    )
                                    repository.applyImportedEntries(imported)
                                    imported.size
                                }.onSuccess { count ->
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.sync_import_done, count),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.sync_error, err.message ?: err.javaClass.simpleName),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                                isWorking = false
                            }
                        },
                        enabled = selectedCalendar != null && !isWorking,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sync_import_month))
                    }

                    if (extrasStore != null) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = stringResource(R.string.auto_sync_toggle_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(R.string.auto_sync_toggle_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = autoSyncCfg.enabled,
                                onCheckedChange = { enabled ->
                                    val cal = selectedCalendar
                                    if (enabled && (cal == null || !cal.canWrite)) {
                                        Toast.makeText(
                                            context,
                                            R.string.auto_sync_select_writable_first,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        return@Switch
                                    }
                                    scope.launch {
                                        extrasStore.updateCalendarAutoSync { cur ->
                                            cur.copy(
                                                enabled = enabled,
                                                calendarId = if (enabled) cal?.id else cur.calendarId,
                                                calendarName = if (enabled) cal?.displayName.orEmpty() else cur.calendarName,
                                                lastError = "",
                                            )
                                        }
                                        if (enabled) {
                                            CalendarAutoSyncWorker.enqueueDebounced(context, immediate = true)
                                        } else {
                                            CalendarAutoSyncWorker.cancel(context)
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("calendar_auto_sync_switch"),
                            )
                        }

                        if (autoSyncCfg.lastSyncMillis > 0L) {
                            val formatted = remember(autoSyncCfg.lastSyncMillis) {
                                DateFormat.format("dd.MM.yyyy HH:mm", Date(autoSyncCfg.lastSyncMillis)).toString()
                            }
                            Text(
                                text = stringResource(R.string.auto_sync_last_time, formatted),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        if (autoSyncCfg.lastError.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = autoSyncCfg.lastError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
