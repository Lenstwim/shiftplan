package ua.ami.shiftplan.ui.device

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ua.ami.shiftplan.AppContainer
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.device.InboxMessage
import ua.ami.shiftplan.ui.components.CollapsibleSectionCard

@Composable
fun DeviceConsentDialog(
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDecline,
        icon = { Icon(Icons.Rounded.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.device_consent_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.device_consent_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.device_consent_fields),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.device_consent_optional),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                modifier = Modifier.testTag("device_consent_accept"),
            ) {
                Text(stringResource(R.string.device_consent_accept))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDecline,
                modifier = Modifier.testTag("device_consent_decline"),
            ) {
                Text(stringResource(R.string.device_consent_decline))
            }
        },
    )
}

@Composable
fun NewsInboxDialog(
    messages: List<InboxMessage>,
    onDismiss: () -> Unit,
    onMarkRead: (String) -> Unit,
    onCheckUpdate: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.news_section_title)) },
        text = {
            if (messages.isEmpty()) {
                Text(
                    text = stringResource(R.string.news_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(messages, key = { it.id }) { msg ->
                        Surface(
                            color = if (msg.read) MaterialTheme.colorScheme.surfaceContainerLow
                            else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (!msg.read) onMarkRead(msg.id) },
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (msg.type == "update") {
                                        Icon(
                                            Icons.Rounded.SystemUpdate,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Text(
                                        text = msg.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (msg.read) FontWeight.Medium else FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (!msg.read) {
                                        Badge()
                                    }
                                }
                                Text(
                                    text = msg.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (msg.type == "update") {
                                    TextButton(
                                        onClick = {
                                            if (!msg.read) onMarkRead(msg.id)
                                            onDismiss()
                                            onCheckUpdate()
                                        },
                                    ) {
                                        Text(stringResource(R.string.settings_check_updates))
                                    }
                                }
                            }
                        }
                    }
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

@Composable
fun DeviceNewsSettingsCard(
    container: AppContainer,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenInbox: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by container.deviceStore.stateFlow.collectAsStateWithLifecycle(
        initialValue = ua.ami.shiftplan.data.device.DeviceState()
    )
    val unread = state.messages.count { !it.read }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    CollapsibleSectionCard(
        icon = Icons.Rounded.NotificationsNone,
        title = stringResource(R.string.news_section_title),
        expanded = expanded,
        onToggle = onToggle,
        headerTestTag = "settings_section_news",
        trailingAction = if (unread > 0) {
            { Badge { Text(unread.toString()) } }
        } else null,
    ) {
        Text(
            text = stringResource(R.string.device_consent_fields),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.consentGranted && state.deviceUuid.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.device_uuid_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = state.deviceUuid,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                    IconButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("ShiftPlan UUID", state.deviceUuid))
                            Toast.makeText(context, R.string.device_uuid_copied, Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("copy_device_uuid_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.device_uuid_copy),
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onOpenInbox,
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Text(
                        if (unread > 0) stringResource(R.string.news_open_unread, unread)
                        else stringResource(R.string.news_open)
                    )
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            container.deviceApiClient.syncInbox()
                                .onSuccess {
                                    Toast.makeText(context, R.string.news_refreshed, Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Error", Toast.LENGTH_SHORT).show()
                                }
                        }
                    },
                    modifier = Modifier.height(48.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.news_refresh))
                }
            }

            HorizontalDivider()

            OutlinedButton(
                onClick = { showDeleteConfirm = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("delete_device_data_btn"),
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                Text("  " + stringResource(R.string.device_delete_my_data))
            }
        } else {
            Button(
                onClick = {
                    scope.launch {
                        container.deviceApiClient.registerIfConsented()
                            .onSuccess {
                                container.deviceApiClient.syncInbox()
                                Toast.makeText(context, R.string.device_registered_toast, Toast.LENGTH_SHORT).show()
                            }
                            .onFailure { err ->
                                Toast.makeText(context, err.message ?: "Error", Toast.LENGTH_SHORT).show()
                            }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("device_enable_news_btn"),
            ) {
                Text(stringResource(R.string.device_consent_accept))
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.device_delete_my_data)) },
            text = { Text(stringResource(R.string.device_delete_confirm_body)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        showDeleteConfirm = false
                        scope.launch {
                            container.deviceApiClient.deleteMyData()
                                .onSuccess {
                                    Toast.makeText(context, R.string.device_deleted_toast, Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Error", Toast.LENGTH_SHORT).show()
                                }
                        }
                    },
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}
