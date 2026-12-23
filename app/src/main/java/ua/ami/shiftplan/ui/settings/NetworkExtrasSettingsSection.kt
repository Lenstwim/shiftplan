package ua.ami.shiftplan.ui.settings

import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ua.ami.shiftplan.AppContainer
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.backup.CloudBackupEntry
import ua.ami.shiftplan.domain.WeatherCity
import ua.ami.shiftplan.domain.WeatherRepository
import ua.ami.shiftplan.platform.HourlySyncScheduler
import ua.ami.shiftplan.widget.ShiftPlanWidgetProvider
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HourlyRatesSyncCard(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extras by container.extrasStore.stateFlow.collectAsStateWithLifecycle(initialValue = null)
    val state = extras ?: return
    val thresholds = listOf(0.0, 1.0, 2.0, 3.0, 5.0)
    var syncing by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_hourly_rates_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CurrencyExchange,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.hourly_rates_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = state.hourlyRatesSyncEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            container.extrasStore.update { it.copy(hourlyRatesSyncEnabled = enabled) }
                            if (enabled) HourlySyncScheduler.scheduleHourly(context)
                        }
                    },
                    modifier = Modifier.testTag("hourly_rates_switch"),
                )
            }
            Text(
                text = stringResource(R.string.hourly_rates_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.lastRatesSyncMillis > 0L) {
                val formatted = remember(state.lastRatesSyncMillis) {
                    DateFormat.format("dd.MM HH:mm", Date(state.lastRatesSyncMillis)).toString()
                }
                Text(
                    text = stringResource(R.string.network_last_updated, formatted),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = stringResource(R.string.hourly_rates_alert_label),
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                thresholds.forEach { pct ->
                    FilterChip(
                        selected = kotlin.math.abs(state.rateAlertPercent - pct) < 0.01,
                        onClick = {
                            scope.launch {
                                container.extrasStore.update { it.copy(rateAlertPercent = pct) }
                            }
                        },
                        label = {
                            Text(
                                if (pct == 0.0) stringResource(R.string.hourly_rates_alert_off)
                                else "${pct.toInt()}%"
                            )
                        },
                    )
                }
            }
            OutlinedButton(
                onClick = {
                    if (syncing) return@OutlinedButton
                    syncing = true
                    scope.launch {
                        HourlySyncScheduler.runIfDue(context, container, forceRates = true)
                        syncing = false
                        val updatedAt = DateFormat.format("dd.MM HH:mm", Date()).toString()
                        Toast.makeText(
                            context,
                            context.getString(R.string.network_last_updated, updatedAt),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                enabled = !syncing,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("hourly_rates_sync_now"),
            ) {
                if (syncing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Text("  " + stringResource(R.string.settings_rates_refresh))
                }
            }
        }
    }
}

@Composable
fun CloudBackupCard(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extras by container.extrasStore.stateFlow.collectAsStateWithLifecycle(initialValue = null)
    val state = extras ?: return
    val cfg = state.cloudBackup

    var isBusy by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var backupsList by remember { mutableStateOf<List<CloudBackupEntry>>(emptyList()) }
    var pendingEncryptedRestore by remember { mutableStateOf<CloudBackupEntry?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                container.cloudBackupManager.configureFolder(uri, "")
                Toast.makeText(context, R.string.cloud_backup_folder_saved, Toast.LENGTH_SHORT).show()
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_cloud_backup_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (cfg.enabled) Icons.Rounded.CloudDone else Icons.Rounded.CloudUpload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.cloud_backup_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (cfg.folderUri.isNotBlank()) {
                    Switch(
                        checked = cfg.enabled,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                container.extrasStore.update {
                                    it.copy(cloudBackup = it.cloudBackup.copy(enabled = enabled))
                                }
                            }
                        },
                        modifier = Modifier.testTag("cloud_backup_switch"),
                    )
                }
            }
            Text(
                text = stringResource(R.string.cloud_backup_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (cfg.folderUri.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = cfg.folderLabel.ifBlank { cfg.folderUri },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        if (cfg.lastBackupMillis > 0L) {
                            val formatted = DateFormat.format("dd.MM HH:mm", Date(cfg.lastBackupMillis)).toString()
                            Text(
                                text = stringResource(R.string.cloud_backup_last, formatted),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (cfg.encryptEnabled) {
                            Text(
                                text = stringResource(R.string.cloud_backup_encrypted_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { folderPicker.launch(null) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("cloud_backup_pick_folder"),
                ) {
                    Text(
                        text = if (cfg.folderUri.isBlank()) {
                            stringResource(R.string.cloud_backup_pick_folder)
                        } else {
                            stringResource(R.string.cloud_backup_change_folder)
                        },
                        maxLines = 1,
                    )
                }
                OutlinedButton(
                    onClick = { showPasswordDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("cloud_backup_password_btn"),
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = stringResource(R.string.cloud_backup_encryption))
                }
            }

            if (cfg.folderUri.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            if (isBusy) return@Button
                            isBusy = true
                            scope.launch {
                                container.cloudBackupManager.backupNow(force = true)
                                    .onSuccess { name ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.cloud_backup_done, name),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                    .onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.backup_error, err.message ?: ""),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("cloud_backup_now_btn"),
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.cloud_backup_now), maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            if (isBusy) return@OutlinedButton
                            isBusy = true
                            scope.launch {
                                container.cloudBackupManager.listBackups()
                                    .onSuccess { list ->
                                        backupsList = list
                                        showRestoreDialog = true
                                    }
                                    .onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.backup_error, err.message ?: ""),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("cloud_backup_restore_btn"),
                    ) {
                        Icon(Icons.Rounded.Restore, contentDescription = stringResource(R.string.settings_backup_import))
                    }
                }
            }
        }
    }

    if (showPasswordDialog) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text(stringResource(R.string.cloud_backup_encryption)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.cloud_backup_encryption_desc),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text(stringResource(R.string.cloud_backup_password_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            container.cloudBackupManager.setPassphrase(pass.trim())
                            showPasswordDialog = false
                            Toast.makeText(
                                context,
                                if (pass.isBlank()) R.string.cloud_backup_encryption_off
                                else R.string.cloud_backup_encryption_on,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text(stringResource(R.string.cloud_backup_restore_title)) },
            text = {
                if (backupsList.isEmpty()) {
                    Text(stringResource(R.string.cloud_backup_none_found))
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        backupsList.take(6).forEach { entry ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showRestoreDialog = false
                                        scope.launch {
                                            container.cloudBackupManager.restoreBackup(entry)
                                                .onSuccess { res ->
                                                    ShiftPlanWidgetProvider.requestUpdate(context)
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(R.string.backup_import_success, res.shiftsCount, res.daysCount),
                                                        Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                                .onFailure { err ->
                                                    if (entry.isEncrypted || err.message?.contains("PASSWORD") == true) {
                                                        pendingEncryptedRestore = entry
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(R.string.backup_error, err.message ?: ""),
                                                            Toast.LENGTH_LONG,
                                                        ).show()
                                                    }
                                                }
                                        }
                                    },
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = if (entry.isEncrypted) "🔒 ${entry.name}" else entry.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    val dateText = DateFormat.format("dd.MM.yyyy HH:mm", Date(entry.lastModifiedMillis)).toString()
                                    Text(
                                        text = "$dateText · ${(entry.sizeBytes / 1024L).coerceAtLeast(1)} KB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRestoreDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }

    pendingEncryptedRestore?.let { entry ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingEncryptedRestore = null },
            title = { Text(stringResource(R.string.cloud_backup_enter_password)) },
            text = {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text(stringResource(R.string.cloud_backup_password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingEncryptedRestore = null
                        scope.launch {
                            container.cloudBackupManager.restoreBackup(entry, pass)
                                .onSuccess { res ->
                                    ShiftPlanWidgetProvider.requestUpdate(context)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.backup_import_success, res.shiftsCount, res.daysCount),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                                .onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.backup_error, err.message ?: ""),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                        }
                    }
                ) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingEncryptedRestore = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeatherSettingsCard(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extras by container.extrasStore.stateFlow.collectAsStateWithLifecycle(initialValue = null)
    val state = extras ?: return
    val w = state.weather
    var showSearchDialog by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_weather_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WbSunny,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.weather_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = w.enabled,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            container.extrasStore.update { it.copy(weather = it.weather.copy(enabled = enabled)) }
                            ShiftPlanWidgetProvider.requestUpdate(context)
                        }
                    },
                    modifier = Modifier.testTag("weather_enable_switch"),
                )
            }
            Text(
                text = stringResource(R.string.weather_section_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (w.cityName.isNotBlank()) {
                val updated = if (w.lastUpdatedMillis > 0L) {
                    DateFormat.format("dd.MM HH:mm", Date(w.lastUpdatedMillis)).toString()
                } else "—"
                Text(
                    text = "${w.cityName} · ${stringResource(R.string.network_last_updated, updated)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WeatherRepository.PRESET_CITIES.forEach { city ->
                    FilterChip(
                        selected = w.cityName == city.displayLabel,
                        onClick = {
                            scope.launch {
                                refreshing = true
                                container.weatherRepository.selectCityAndRefresh(city)
                                ShiftPlanWidgetProvider.requestUpdate(context)
                                refreshing = false
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.weather_city_set, city.displayLabel),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        label = { Text(city.name) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { showSearchDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("weather_search_city_btn"),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null)
                    Text("  " + stringResource(R.string.weather_search_city), maxLines = 1)
                }
                if (w.cityName.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            if (refreshing) return@OutlinedButton
                            refreshing = true
                            scope.launch {
                                container.weatherRepository.refreshForecast(force = true)
                                ShiftPlanWidgetProvider.requestUpdate(context)
                                refreshing = false
                            }
                        },
                        enabled = !refreshing,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp),
                    ) {
                        if (refreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.settings_rates_refresh))
                        }
                    }
                }
            }
        }
    }

    if (showSearchDialog) {
        CitySearchDialog(
            weatherRepository = container.weatherRepository,
            onDismiss = { showSearchDialog = false },
            onSelect = { city ->
                showSearchDialog = false
                scope.launch {
                    refreshing = true
                    container.weatherRepository.selectCityAndRefresh(city)
                    ShiftPlanWidgetProvider.requestUpdate(context)
                    refreshing = false
                    Toast.makeText(
                        context,
                        context.getString(R.string.weather_city_set, city.displayLabel),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
    }
}

@Composable
private fun CitySearchDialog(
    weatherRepository: WeatherRepository,
    onDismiss: () -> Unit,
    onSelect: (WeatherCity) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<WeatherCity>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.weather_search_city)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.weather_city_hint)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            if (query.trim().length < 2) return@Button
                            searching = true
                            errorMsg = null
                            scope.launch {
                                weatherRepository.searchCities(query)
                                    .onSuccess { results = it }
                                    .onFailure { errorMsg = it.message }
                                searching = false
                            }
                        },
                        enabled = !searching,
                        modifier = Modifier.height(48.dp),
                    ) {
                        if (searching) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Search, contentDescription = null)
                        }
                    }
                }
                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                results.forEach { city ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(city) },
                    ) {
                        Text(
                            text = city.displayLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                if (!searching && results.isNotEmpty()) {
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}
