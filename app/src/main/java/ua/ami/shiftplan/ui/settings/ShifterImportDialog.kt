package ua.ami.shiftplan.ui.settings

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.backup.ConflictResolution
import ua.ami.shiftplan.data.backup.ShifterImportError
import ua.ami.shiftplan.data.backup.ShifterImportPlan
import ua.ami.shiftplan.data.backup.ShifterParseException
import ua.ami.shiftplan.data.backup.ShifterPreviewItem
import ua.ami.shiftplan.data.backup.ShifterPreviewStatus
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.BrandPrimaryContainer
import ua.ami.shiftplan.ui.theme.HeaderSlate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val NewChipBg = Color(0xFFD1FAE5)
private val NewChipText = Color(0xFF065F46)
private val ConflictChipBg = Color(0xFFFEF3C7)
private val ConflictChipText = Color(0xFF92400E)
private val ConflictBorder = Color(0xFFF59E0B)
private val NoteChipBg = Color(0xFFE0F2FE)
private val NoteChipText = Color(0xFF075985)
private val NeutralChipBg = Color(0xFFE5E7EB)
private val NeutralChipText = Color(0xFF374151)

fun shifterErrorMessage(context: Context, error: Throwable): String {
    return when ((error as? ShifterParseException)?.error) {
        ShifterImportError.CANNOT_OPEN_FILE -> context.getString(R.string.shifter_import_error_open)
        ShifterImportError.FILE_TOO_LARGE -> context.getString(R.string.shifter_import_error_too_large)
        ShifterImportError.NOT_SQLITE_FILE -> context.getString(R.string.shifter_import_error_not_sqlite)
        ShifterImportError.MISSING_TABLES -> context.getString(R.string.shifter_import_error_missing_tables)
        ShifterImportError.CORRUPT_DATABASE -> context.getString(R.string.shifter_import_error_corrupt)
        ShifterImportError.NO_VALID_ENTRIES -> context.getString(R.string.shifter_import_error_empty)
        null -> context.getString(R.string.shifter_import_error_backup, error.message ?: "")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShifterImportDialog(
    plan: ShifterImportPlan,
    isApplying: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Map<Long, ConflictResolution>) -> Unit,
) {
    val locale = remember { Locale.getDefault() }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy") }
    val hoursUnit = stringResource(R.string.day_hours_short_unit)

    // Default each conflict to keeping user's existing data so accidental taps never overwrite.
    val resolutions = remember(plan) {
        mutableStateMapOf<Long, ConflictResolution>().apply {
            plan.conflicts.forEach { put(it.dateEpochDay, ConflictResolution.KEEP_EXISTING) }
        }
    }

    val allKeepMine = plan.conflicts.isNotEmpty() &&
        plan.conflicts.all { resolutions[it.dateEpochDay] == ConflictResolution.KEEP_EXISTING }
    val allUseFile = plan.conflicts.isNotEmpty() &&
        plan.conflicts.all { resolutions[it.dateEpochDay] == ConflictResolution.USE_IMPORTED }

    val selectedConflictUpdates = plan.conflicts.count {
        resolutions[it.dateEpochDay] == ConflictResolution.USE_IMPORTED
    }
    val toWriteCount = plan.newCount + plan.noteUpdateCount + selectedConflictUpdates

    Dialog(
        onDismissRequest = { if (!isApplying) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 560.dp)
                .fillMaxHeight(0.88f)
                .testTag("shifter_import_dialog"),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HeaderSlate)
                        .padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.shifter_import_title),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onDismiss,
                        enabled = !isApplying,
                        modifier = Modifier.testTag("shifter_import_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = Color.White,
                        )
                    }
                }

                // Summary chips + backup notice
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SummaryBadge(
                            text = stringResource(R.string.shifter_import_summary_days, plan.totalDays),
                            bg = BrandPrimaryContainer,
                            fg = Color(0xFF053830),
                        )
                        SummaryBadge(
                            text = stringResource(
                                R.string.shifter_import_summary_hours,
                                formatImportedHours(plan.totalHours),
                            ),
                            bg = BrandPrimaryContainer,
                            fg = Color(0xFF053830),
                        )
                        if (plan.newCount > 0) {
                            SummaryBadge(
                                text = stringResource(R.string.shifter_import_summary_new, plan.newCount),
                                bg = NewChipBg,
                                fg = NewChipText,
                            )
                        }
                        if (plan.conflictCount > 0) {
                            SummaryBadge(
                                text = stringResource(
                                    R.string.shifter_import_summary_conflicts,
                                    plan.conflictCount,
                                ),
                                bg = ConflictChipBg,
                                fg = ConflictChipText,
                            )
                        }
                        if (plan.unchangedCount > 0) {
                            SummaryBadge(
                                text = stringResource(
                                    R.string.shifter_import_summary_unchanged,
                                    plan.unchangedCount,
                                ),
                                bg = NeutralChipBg,
                                fg = NeutralChipText,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFF3F4F6), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = null,
                            tint = BrandPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.shifter_import_backup_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Bulk conflict resolution bar
                    if (plan.conflictCount > 0) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ConflictChipBg.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.shifter_import_apply_all_label),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = ConflictChipText,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        plan.conflicts.forEach {
                                            resolutions[it.dateEpochDay] = ConflictResolution.KEEP_EXISTING
                                        }
                                    },
                                    enabled = !isApplying,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        width = if (allKeepMine) 2.dp else 1.dp,
                                        color = if (allKeepMine) ConflictChipText else Color(0xFFD1D5DB),
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (allKeepMine) Color.White else Color.Transparent,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("shifter_keep_all_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.shifter_import_keep_all_mine),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = ConflictChipText,
                                        fontWeight = if (allKeepMine) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 12.sp,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        plan.conflicts.forEach {
                                            resolutions[it.dateEpochDay] = ConflictResolution.USE_IMPORTED
                                        }
                                    },
                                    enabled = !isApplying,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        width = if (allUseFile) 2.dp else 1.dp,
                                        color = if (allUseFile) BrandPrimary else Color(0xFFD1D5DB),
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (allUseFile) BrandPrimaryContainer else Color.Transparent,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("shifter_use_all_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.shifter_import_use_all_file),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = Color(0xFF065F46),
                                        fontWeight = if (allUseFile) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                // Preview list of days
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("shifter_preview_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(plan.items, key = { it.dateEpochDay }) { item ->
                        ShifterPreviewRow(
                            item = item,
                            dateText = item.date.format(dateFormatter),
                            weekdayText = item.date.dayOfWeek
                                .getDisplayName(TextStyle.SHORT, locale)
                                .replaceFirstChar { it.titlecase(locale) },
                            hoursUnit = hoursUnit,
                            resolution = resolutions[item.dateEpochDay] ?: ConflictResolution.KEEP_EXISTING,
                            enabled = !isApplying,
                            onSelectResolution = { choice ->
                                resolutions[item.dateEpochDay] = choice
                            },
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                // Footer actions
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (toWriteCount == 0 && plan.conflictCount == 0) {
                        Text(
                            text = stringResource(R.string.shifter_import_nothing_to_apply),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            enabled = !isApplying,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { onConfirm(resolutions.toMap()) },
                            enabled = !isApplying && toWriteCount > 0,
                            colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("shifter_confirm_import_button"),
                        ) {
                            if (isApplying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.shifter_import_applying))
                            } else {
                                Text(
                                    text = stringResource(
                                        R.string.shifter_import_confirm_button,
                                        toWriteCount,
                                    ),
                                    fontWeight = FontWeight.SemiBold,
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
private fun ShifterPreviewRow(
    item: ShifterPreviewItem,
    dateText: String,
    weekdayText: String,
    hoursUnit: String,
    resolution: ConflictResolution,
    enabled: Boolean,
    onSelectResolution: (ConflictResolution) -> Unit,
) {
    val isConflict = item.status == ShifterPreviewStatus.CONFLICT
    val (badgeText, badgeBg, badgeFg) = when (item.status) {
        ShifterPreviewStatus.NEW -> Triple(
            stringResource(R.string.shifter_import_status_new),
            NewChipBg,
            NewChipText,
        )
        ShifterPreviewStatus.CONFLICT -> Triple(
            stringResource(R.string.shifter_import_status_conflict),
            ConflictChipBg,
            ConflictChipText,
        )
        ShifterPreviewStatus.NOTE_UPDATE -> Triple(
            stringResource(R.string.shifter_import_status_note_update),
            NoteChipBg,
            NoteChipText,
        )
        ShifterPreviewStatus.UNCHANGED -> Triple(
            stringResource(R.string.shifter_import_status_unchanged),
            NeutralChipBg,
            NeutralChipText,
        )
    }

    val fileHoursLabel = item.parsed.workedHours?.let {
        "${formatImportedHours(it)} $hoursUnit"
    } ?: stringResource(R.string.shifter_import_note_only)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isConflict) ConflictChipBg.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (isConflict) BorderStroke(1.dp, ConflictBorder.copy(alpha = 0.7f)) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = dateText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = weekdayText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (item.parsed.note.isNotBlank()) {
                        Text(
                            text = item.parsed.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Text(
                    text = fileHoursLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (item.parsed.workedHours != null) NewChipText else MaterialTheme.colorScheme.onSurfaceVariant,
                )

                SummaryBadge(text = badgeText, bg = badgeBg, fg = badgeFg)
            }

            if (isConflict) {
                val currentValue = when {
                    item.existingEntry?.workedHours != null ->
                        "${formatImportedHours(item.existingEntry.workedHours)} $hoursUnit"
                    !item.existingStatusName.isNullOrBlank() -> item.existingStatusName
                    else -> "—"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.shifter_import_current_label, currentValue),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = ConflictChipText,
                    )
                    Text(
                        text = stringResource(R.string.shifter_import_file_label, fileHoursLabel),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = NewChipText,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    FilterChip(
                        selected = resolution == ConflictResolution.KEEP_EXISTING,
                        onClick = { onSelectResolution(ConflictResolution.KEEP_EXISTING) },
                        enabled = enabled,
                        label = {
                            Text(
                                text = stringResource(R.string.shifter_import_keep_mine),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color.White,
                            selectedLabelColor = ConflictChipText,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                    )
                    FilterChip(
                        selected = resolution == ConflictResolution.USE_IMPORTED,
                        onClick = { onSelectResolution(ConflictResolution.USE_IMPORTED) },
                        enabled = enabled,
                        label = {
                            Text(
                                text = stringResource(R.string.shifter_import_use_file),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BrandPrimaryContainer,
                            selectedLabelColor = NewChipText,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryBadge(
    text: String,
    bg: Color,
    fg: Color,
) {
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun ShifterProgressDialog(message: String) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(
                    color = BrandPrimary,
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 3.dp,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
fun ShifterErrorDialog(
    message: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.shifter_import_error_title)) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_ok))
            }
        },
    )
}

private fun formatImportedHours(hours: Double): String {
    return if (hours % 1.0 == 0.0) {
        hours.toInt().toString()
    } else {
        val twoDec = String.format(Locale.US, "%.2f", hours)
        twoDec.trimEnd('0').trimEnd('.')
    }
}
