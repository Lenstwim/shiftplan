package ua.ami.shiftplan.ui.month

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.ui.components.ColorPickerGrid
import ua.ami.shiftplan.ui.components.IconPickerGrid
import ua.ami.shiftplan.ui.components.TimePickerModal
import ua.ami.shiftplan.ui.components.contrastTextColor
import ua.ami.shiftplan.ui.components.formatHours
import ua.ami.shiftplan.ui.components.formatTimeMinutes
import ua.ami.shiftplan.ui.components.localizedName
import ua.ami.shiftplan.ui.components.shiftDisplayName
import ua.ami.shiftplan.ui.components.shiftIconVector
import ua.ami.shiftplan.ui.theme.HeaderSlate
import ua.ami.shiftplan.ui.theme.ShiftPaletteColors
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShiftTypesSheet(
    shifts: List<ShiftTypeEntity>,
    onDismiss: () -> Unit,
    onSave: (ShiftTypeEntity) -> Unit,
    onDelete: (ShiftTypeEntity) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val locale = remember { Locale.getDefault() }
    var editingShift by remember { mutableStateOf<ShiftTypeEntity?>(null) }
    var isCreating by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ShiftTypeEntity?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        containerColor = Color(0xFFF2F3F5),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Dark slate header matching frames 01:36–01:41
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HeaderSlate)
                    .padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.action_close),
                        tint = Color.White,
                    )
                }
                Text(
                    text = stringResource(R.string.shifts_available).uppercase(locale),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    letterSpacing = 0.8.sp,
                )
            }

            // Rounded action pill row ("CREATE NEW SHIFT")
            Surface(
                color = Color(0xFFE8EAED),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        color = Color(0xFFDDE0E4),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clickable {
                                isCreating = true
                                editingShift = ShiftTypeEntity(
                                    shortCode = "",
                                    customName = "",
                                    colorHex = ShiftPaletteColors.first(),
                                    iconName = "event_note",
                                    startMinutes = 0,
                                    endMinutes = 0,
                                    breakMinutes = 0,
                                    isPaid = false,
                                    sortOrder = shifts.size,
                                )
                            }
                            .testTag("add_shift_type_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(R.string.shifts_create_new).uppercase(locale),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF1F2937),
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .background(Color.White),
            ) {
                items(shifts, key = { it.id }) { shift ->
                    val bg = Color(shift.colorHex)
                    val onBg = contrastTextColor(bg)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                isCreating = false
                                editingShift = shift
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = shiftIconVector(shift.iconName),
                                contentDescription = shift.localizedName(),
                                tint = onBg,
                                modifier = Modifier.size(24.dp),
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = shift.localizedName(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF1F2937),
                            )
                        }

                        IconButton(onClick = { pendingDelete = shift }) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = Color(0xFF9CA3AF),
                            )
                        }

                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = null,
                            tint = Color(0xFF374151),
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    }
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    editingShift?.let { target ->
        ShiftEditDialog(
            initial = target,
            isNew = isCreating,
            onDismiss = { editingShift = null },
            onSave = { updated ->
                onSave(updated)
                editingShift = null
            },
        )
    }

    pendingDelete?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.action_delete)) },
            text = {
                Text(stringResource(R.string.shift_delete_confirm, toDelete.localizedName()))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(toDelete)
                        pendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun ShiftEditDialog(
    initial: ShiftTypeEntity,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (ShiftTypeEntity) -> Unit,
) {
    val context = LocalContext.current
    var name by remember {
        mutableStateOf(
            if (initial.customName.isNotBlank() || isNew) initial.customName
            else initial.shiftDisplayName(context)
        )
    }
    var colorHex by remember { mutableLongStateOf(initial.colorHex) }
    var iconName by remember { mutableStateOf(initial.iconName) }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.shift_new else R.string.shift_edit)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        showError = false
                    },
                    label = { Text(stringResource(R.string.shift_name)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shift_name_input"),
                )

                if (showError) {
                    Text(
                        text = stringResource(R.string.shift_validation_error),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                Text(stringResource(R.string.shift_color), style = MaterialTheme.typography.labelLarge)
                ColorPickerGrid(selectedColorHex = colorHex, onSelect = { colorHex = it })

                Text(stringResource(R.string.shift_icon), style = MaterialTheme.typography.labelLarge)
                IconPickerGrid(
                    selectedIcon = iconName,
                    accentColor = Color(colorHex),
                    onSelect = { iconName = it },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val nm = name.trim()
                    if (nm.isEmpty()) {
                        showError = true
                        return@Button
                    }
                    onSave(
                        initial.copy(
                            shortCode = nm.take(4),
                            customName = nm,
                            colorHex = colorHex,
                            iconName = iconName,
                            startMinutes = 0,
                            endMinutes = 0,
                            breakMinutes = 0,
                            isPaid = false,
                        )
                    )
                },
                modifier = Modifier.testTag("save_shift_type_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
