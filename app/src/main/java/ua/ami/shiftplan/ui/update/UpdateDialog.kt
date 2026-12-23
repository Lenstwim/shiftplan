package ua.ami.shiftplan.ui.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import ua.ami.shiftplan.data.update.UpdateUiState
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.BrandPrimaryContainer
import ua.ami.shiftplan.ui.theme.ErrorRed
import ua.ami.shiftplan.ui.theme.HeaderSlate

@Composable
fun UpdateHostDialog(
    state: UpdateUiState,
    onStartUpdate: (forceFullApk: Boolean) -> Unit,
    onInstall: () -> Unit,
    onOpenInstallPermission: () -> Unit,
    onSnooze: (versionCode: Int) -> Unit,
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
            val changelog = state.manifest.localizedChangelog()
            val isPatch = state.selection is UpdateSelection.Patch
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
                                Text(
                                    text = stringResource(
                                        if (state.isMandatory) R.string.update_mandatory_title
                                        else R.string.update_available_title
                                    ),
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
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
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState()),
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
                                        onClick = { onSnooze(state.manifest.latestVersionCode) },
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Text(stringResource(R.string.update_action_later))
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

@Composable
fun UpdateSourceConfigDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var urlText by remember(initialUrl) { mutableStateOf(initialUrl) }
    val normalizedPreview = remember(urlText) { UpdatePlanner.normalizeManifestUrl(urlText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_source_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.update_source_dialog_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text(stringResource(R.string.update_source_input_label)) },
                    placeholder = { Text("https://github.com/user/shiftplan") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_source_url_input"),
                )
                if (normalizedPreview.isNotBlank() && normalizedPreview != urlText.trim()) {
                    Text(
                        text = normalizedPreview,
                        fontSize = 11.sp,
                        color = BrandPrimary,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(urlText) },
                colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                modifier = Modifier.height(48.dp),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
