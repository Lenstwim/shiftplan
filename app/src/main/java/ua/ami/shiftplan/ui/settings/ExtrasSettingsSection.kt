package ua.ami.shiftplan.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ua.ami.shiftplan.AppContainer
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.prefs.AutoAlarmRule
import ua.ami.shiftplan.data.prefs.DeductionRule
import ua.ami.shiftplan.platform.AutoAlarmScheduler
import ua.ami.shiftplan.ui.components.formatTimeMinutes
import ua.ami.shiftplan.ui.components.shiftDisplayName
import ua.ami.shiftplan.widget.ShiftPlanWidgetProvider
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoAlarmSettingsCard(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extras by container.extrasStore.stateFlow.collectAsStateWithLifecycle(initialValue = null)
    val shifts by container.repository.shiftTypesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val state = extras ?: return
    val paidShifts = remember(shifts) { shifts.filter { it.isPaid } }
    val leadOptions = listOf(30, 45, 60, 90, 120)

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_auto_alarm_card"),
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
                    imageVector = Icons.Rounded.Alarm,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.auto_alarm_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = state.autoAlarmEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            container.extrasStore.setAutoAlarmEnabled(enabled)
                            val count = AutoAlarmScheduler.rescheduleAll(context, container)
                            Toast.makeText(
                                context,
                                if (enabled) {
                                    context.getString(R.string.auto_alarm_scheduled_count, count)
                                } else {
                                    context.getString(R.string.auto_alarm_disabled_toast)
                                },
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.testTag("auto_alarm_master_switch"),
                )
            }

            Text(
                text = stringResource(R.string.auto_alarm_section_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (state.autoAlarmEnabled) {
                paidShifts.forEach { shift ->
                    val rule = state.autoAlarmRules[shift.id] ?: AutoAlarmRule(
                        shiftTypeId = shift.id,
                        enabled = false,
                        leadMinutes = 60,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = shift.shiftDisplayName(context),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "${formatTimeMinutes(shift.startMinutes)}–${formatTimeMinutes(shift.endMinutes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { checked ->
                                scope.launch {
                                    container.extrasStore.saveAutoAlarmRule(rule.copy(enabled = checked))
                                    AutoAlarmScheduler.rescheduleAll(context, container)
                                }
                            },
                        )
                    }
                    if (rule.enabled) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            leadOptions.forEach { mins ->
                                FilterChip(
                                    selected = rule.leadMinutes == mins,
                                    onClick = {
                                        scope.launch {
                                            container.extrasStore.saveAutoAlarmRule(rule.copy(leadMinutes = mins))
                                            AutoAlarmScheduler.rescheduleAll(context, container)
                                        }
                                    },
                                    label = { Text(stringResource(R.string.auto_alarm_lead_min, mins)) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DeductionsAndNormsCard(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extras by container.extrasStore.stateFlow.collectAsStateWithLifecycle(initialValue = null)
    val state = extras ?: return

    var normText by remember { mutableStateOf("") }
    var vacationDaysText by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.vacationConfig.monthlyNormHours, state.vacationConfig.annualAllowanceDays) {
        val norm = state.vacationConfig.monthlyNormHours
        normText = if (norm % 1.0 == 0.0) norm.toInt().toString() else norm.toString()
        vacationDaysText = state.vacationConfig.annualAllowanceDays.toString()
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_deductions_norms_card"),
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
                    imageVector = Icons.AutoMirrored.Rounded.ReceiptLong,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.extras_settings_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = normText,
                    onValueChange = { normText = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    label = { Text(stringResource(R.string.extras_monthly_norm_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = vacationDaysText,
                    onValueChange = { vacationDaysText = it.filter { ch -> ch.isDigit() } },
                    label = { Text(stringResource(R.string.extras_vacation_allowance_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Button(
                onClick = {
                    val norm = normText.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 168.0
                    val vac = vacationDaysText.toIntOrNull()?.coerceIn(0, 365) ?: 20
                    scope.launch {
                        container.extrasStore.updateVacationConfig {
                            it.copy(monthlyNormHours = norm, annualAllowanceDays = vac)
                        }
                        ShiftPlanWidgetProvider.requestUpdate(context)
                        Toast.makeText(context, R.string.extras_saved_toast, Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier
                    .align(Alignment.End)
                    .height(48.dp),
            ) {
                Text(stringResource(R.string.action_save))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Text(
                text = stringResource(R.string.extras_deductions_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )

            if (state.deductions.isEmpty()) {
                Text(
                    text = stringResource(R.string.extras_deductions_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.deductions.forEach { rule ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rule.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            val valText = if (rule.isPercent) "${rule.value}%" else "${rule.value} CZK"
                            Text(
                                text = valText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { checked ->
                                scope.launch {
                                    container.extrasStore.toggleDeduction(rule.id, checked)
                                    ShiftPlanWidgetProvider.requestUpdate(context)
                                }
                            },
                        )
                        IconButton(
                            onClick = {
                                scope.launch {
                                    container.extrasStore.deleteDeduction(rule.id)
                                    ShiftPlanWidgetProvider.requestUpdate(context)
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { showAddDialog = true },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("add_deduction_button"),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Text(
                    text = stringResource(R.string.extras_deduction_add),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }

    if (showAddDialog) {
        AddDeductionDialog(
            onDismiss = { showAddDialog = false },
            onSave = { rule ->
                scope.launch {
                    container.extrasStore.saveDeduction(rule)
                    ShiftPlanWidgetProvider.requestUpdate(context)
                    showAddDialog = false
                }
            },
        )
    }
}

@Composable
private fun AddDeductionDialog(
    onDismiss: () -> Unit,
    onSave: (DeductionRule) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var valueText by remember { mutableStateOf("") }
    var isPercent by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.extras_deduction_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.extras_deduction_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isPercent,
                        onClick = { isPercent = false },
                        label = { Text("CZK") },
                    )
                    FilterChip(
                        selected = isPercent,
                        onClick = { isPercent = true },
                        label = { Text("%") },
                    )
                }
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    label = { Text(stringResource(R.string.extras_deduction_value_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val v = valueText.replace(',', '.').toDoubleOrNull() ?: 0.0
                    if (name.isNotBlank() && v > 0.0) {
                        onSave(
                            DeductionRule(
                                id = UUID.randomUUID().toString(),
                                name = name.trim(),
                                isPercent = isPercent,
                                value = v,
                                enabled = true,
                            )
                        )
                    }
                },
                modifier = Modifier.height(48.dp),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
