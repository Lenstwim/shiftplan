package ua.ami.shiftplan.ui.update

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ua.ami.shiftplan.BuildConfig
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.update.UpdateErrorKind
import ua.ami.shiftplan.data.update.UpdatePlanner
import ua.ami.shiftplan.data.update.UpdateSelection
import ua.ami.shiftplan.data.update.UpdateSnoozeOptions
import ua.ami.shiftplan.data.update.UpdateUiState
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.BrandPrimaryContainer
import ua.ami.shiftplan.ui.theme.ErrorRed
import ua.ami.shiftplan.ui.theme.HeaderSlate
import kotlin.math.roundToInt

fun formatSnoozeDuration(context: Context, durationMillis: Long): String {
    val totalMinutes = (durationMillis / 60_000L).coerceAtLeast(10L)
    return when {
        totalMinutes < 60L -> context.getString(R.string.update_snooze_minutes, totalMinutes.toInt())
        totalMinutes % (24L * 60L) == 0L -> context.getString(
            R.string.update_snooze_days,
            (totalMinutes / (24L * 60L)).toInt(),
        )
        totalMinutes % 60L == 0L -> context.getString(
            R.string.update_snooze_hours,
            (totalMinutes / 60L).toInt(),
        )
        else -> context.getString(R.string.update_snooze_minutes, totalMinutes.toInt())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateHostDialog(
    state: UpdateUiState,
    onStartUpdate: (forceFullApk: Boolean) -> Unit,
    onInstall: () -> Unit,
    onOpenInstallPermission: () -> Unit,
    onSnooze: (versionCode: Int, durationMillis: Long) -> Unit,
    onSkip: (versionCode: Int) -> Unit,
    onDismiss: () -> Unit,
    onOpenSourceConfig: (() -> Unit)? = null,
) {
    when (state) {
        is UpdateUiState.Idle -> Unit
        is UpdateUiState.Checking -> {
            Dialog(onDismissRequest = {}) {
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
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 3.dp,
                        )
                        Text(
                            text = stringResource(R.string.update_checking),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        is UpdateUiState.UpToDate -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = BrandPrimary,
                    )
                },
                title = { Text(stringResource(R.string.update_up_to_date_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.update_up_to_date_body,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_ok))
                    }
                },
            )
        }
        is UpdateUiState.Available -> {
            val context = LocalContext.current
            val changelog = state.manifest.localizedChangelog()
            val isPatch = state.selection is UpdateSelection.Patch
            var showSnoozePicker by remember(state.manifest.latestVersionCode) { mutableStateOf(false) }
            var selectedSnoozeIndex by remember(state.manifest.latestVersionCode) {
                mutableIntStateOf(UpdateSnoozeOptions.defaultIndex)
            }
            val selectedSnoozeOption = UpdateSnoozeOptions.steps[selectedSnoozeIndex]
            val selectedDurationLabel = remember(selectedSnoozeOption.durationMillis, context) {
                formatSnoozeDuration(context, selectedSnoozeOption.durationMillis)
            }
            Dialog(
                onDismissRequest = { if (!state.isMandatory) onDismiss() },
                properties = DialogProperties(
                    dismissOnBackPress = !state.isMandatory,
                    dismissOnClickOutside = !state.isMandatory,
                    usePlatformDefaultWidth = false,
                ),
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 12.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .widthIn(max = 460.dp)
                        .testTag("update_available_dialog"),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Brand header matching ShiftPlan slate + emerald-teal
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(HeaderSlate)
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(BrandPrimary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (state.isMandatory) R.string.update_mandatory_title
                                            else R.string.update_available_title
                                        ),
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    if (state.isPreview || state.manifest.targetDeviceUuids.isNotEmpty()) {
                                        Surface(
                                            color = BrandPrimary.copy(alpha = 0.25f),
                                            shape = RoundedCornerShape(6.dp),
                                        ) {
                                            Text(
                                                text = stringResource(
                                                    if (state.isPreview) R.string.update_preview_badge
                                                    else R.string.update_targeted_badge
                                                ),
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${BuildConfig.VERSION_NAME} → ${state.manifest.latestVersionName}",
                                    color = Color.White.copy(alpha = 0.8f),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // Traffic savings badge
                            Surface(
                                color = BrandPrimaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = if (isPatch) {
                                        stringResource(
                                            R.string.update_patch_savings,
                                            UpdatePlanner.formatSizeMb(state.selection.sizeBytes),
                                            UpdatePlanner.formatSizeMb(state.manifest.fullApkSizeBytes),
                                        )
                                    } else {
                                        stringResource(
                                            R.string.update_full_size,
                                            UpdatePlanner.formatSizeMb(state.selection.sizeBytes),
                                        )
                                    },
                                    color = Color(0xFF053830),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                )
                            }

                            if (changelog.isNotEmpty()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.update_changelog_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    changelog.forEach { line ->
                                        Text(
                                            text = "• $line",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = { onStartUpdate(false) },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("update_now_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.update_action_now),
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            if (!state.isMandatory) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    TextButton(
                                        onClick = { onSkip(state.manifest.latestVersionCode) },
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.update_action_skip),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(
                                        onClick = { showSnoozePicker = !showSnoozePicker },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("update_snooze_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Schedule,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.update_action_later))
                                    }
                                }

                                AnimatedVisibility(
                                    visible = showSnoozePicker,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("update_snooze_picker"),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.update_snooze_title),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Text(
                                                    text = selectedDurationLabel,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = BrandPrimary,
                                                )
                                            }

                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(0.dp),
                                            ) {
                                                UpdateSnoozeOptions.quickChips.forEach { option ->
                                                    val stepIndex = UpdateSnoozeOptions.steps.indexOf(option)
                                                    val isSelected = selectedSnoozeIndex == stepIndex
                                                    FilterChip(
                                                        selected = isSelected,
                                                        onClick = { selectedSnoozeIndex = stepIndex },
                                                        label = {
                                                            Text(
                                                                text = formatSnoozeDuration(context, option.durationMillis),
                                                                style = MaterialTheme.typography.labelMedium,
                                                            )
                                                        },
                                                        colors = FilterChipDefaults.filterChipColors(
                                                            selectedContainerColor = BrandPrimaryContainer,
                                                            selectedLabelColor = Color(0xFF053830),
                                                        ),
                                                        modifier = Modifier
                                                            .minimumInteractiveComponentSize()
                                                            .testTag("snooze_chip_${option.durationMillis / 60_000L}"),
                                                    )
                                                }
                                            }

                                            Slider(
                                                value = selectedSnoozeIndex.toFloat(),
                                                onValueChange = { raw ->
                                                    selectedSnoozeIndex = raw.roundToInt()
                                                        .coerceIn(0, UpdateSnoozeOptions.steps.lastIndex)
                                                },
                                                valueRange = 0f..UpdateSnoozeOptions.steps.lastIndex.toFloat(),
                                                steps = UpdateSnoozeOptions.steps.size - 2,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = BrandPrimary,
                                                    activeTrackColor = BrandPrimary,
                                                    activeTickColor = Color.Transparent,
                                                    inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("update_snooze_slider"),
                                            )

                                            OutlinedButton(
                                                onClick = {
                                                    onSnooze(
                                                        state.manifest.latestVersionCode,
                                                        selectedSnoozeOption.durationMillis,
                                                    )
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(48.dp)
                                                    .testTag("update_snooze_confirm_button"),
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        R.string.update_snooze_confirm,
                                                        selectedDurationLabel,
                                                    ),
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = BrandPrimary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        is UpdateUiState.Downloading -> {
            val fraction = if (state.totalBytes > 0L) {
                (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else -1f
            val modeLabel = stringResource(
                if (state.selection is UpdateSelection.Patch) R.string.update_downloading_patch
                else R.string.update_downloading_full
            )
            Dialog(onDismissRequest = {}) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = modeLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (fraction >= 0f) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                color = BrandPrimary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(
                                color = BrandPrimary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${UpdatePlanner.formatSizeMb(state.downloadedBytes)} / ${
                                    UpdatePlanner.formatSizeMb(state.totalBytes)
                                }",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                    }
                }
            }
        }
        is UpdateUiState.Applying -> {
            Dialog(onDismissRequest = {}) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.update_applying),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0f, 1f) },
                            color = BrandPrimary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        is UpdateUiState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = BrandPrimary,
                    )
                },
                title = { Text(stringResource(R.string.update_ready_title)) },
                text = {
                    Text(
                        stringResource(
                            if (state.needsUnknownSourcesPermission) R.string.update_need_install_permission
                            else R.string.update_ready_body,
                            state.manifest.latestVersionName,
                        )
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (state.needsUnknownSourcesPermission) onOpenInstallPermission()
                            else onInstall()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(
                            stringResource(
                                if (state.needsUnknownSourcesPermission) R.string.update_grant_install_permission
                                else R.string.update_action_install
                            )
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
        is UpdateUiState.FallbackOffer -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = Color(0xFFD97706),
                    )
                },
                title = { Text(stringResource(R.string.update_fallback_title)) },
                text = { Text(state.message) },
                confirmButton = {
                    Button(
                        onClick = { onStartUpdate(true) },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(
                            stringResource(
                                R.string.update_download_full_apk,
                                UpdatePlanner.formatSizeMb(state.manifest.fullApkSizeBytes),
                            )
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
        is UpdateUiState.Error -> {
            val context = LocalContext.current
            val msg = when (state.kind) {
                UpdateErrorKind.NOT_CONFIGURED -> context.getString(R.string.update_error_not_configured)
                UpdateErrorKind.INSECURE_URL -> context.getString(R.string.update_error_insecure_url)
                UpdateErrorKind.INVALID_MANIFEST -> context.getString(R.string.update_error_manifest)
                UpdateErrorKind.HASH_MISMATCH -> context.getString(R.string.update_error_hash)
                UpdateErrorKind.INSTALL_FAILED -> context.getString(R.string.update_error_install)
                UpdateErrorKind.SIGNATURE_MISMATCH -> context.getString(R.string.update_error_signature)
                UpdateErrorKind.DOWNGRADE_BLOCKED -> context.getString(R.string.update_error_downgrade)
                UpdateErrorKind.UNTRUSTED_SIGNATURE -> context.getString(R.string.update_error_untrusted_sig)
                UpdateErrorKind.KEY_NOT_CONFIGURED -> context.getString(R.string.update_error_key_not_set)
                UpdateErrorKind.ROLLBACK_BLOCKED -> context.getString(R.string.update_error_rollback)
                UpdateErrorKind.HOST_BLOCKED -> context.getString(R.string.update_error_host_blocked)
                UpdateErrorKind.NOT_TARGETED -> context.getString(R.string.update_error_not_targeted)
                UpdateErrorKind.NETWORK -> context.getString(R.string.update_error_network, state.detail)
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = ErrorRed,
                    )
                },
                title = { Text(stringResource(R.string.update_error_title)) },
                text = { Text(msg) },
                confirmButton = {
                    if (state.kind == UpdateErrorKind.NOT_CONFIGURED && onOpenSourceConfig != null) {
                        Button(
                            onClick = {
                                onDismiss()
                                onOpenSourceConfig()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text(stringResource(R.string.update_configure_source))
                        }
                    } else {
                        TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                            Text(stringResource(R.string.action_ok))
                        }
                    }
                },
                dismissButton = if (state.kind == UpdateErrorKind.NOT_CONFIGURED && onOpenSourceConfig != null) {
                    {
                        TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                            Text(stringResource(R.string.action_close))
                        }
                    }
                } else null,
            )
        }
    }
}
