package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.leekleak.core.R
import com.leekleak.trafficlight.integrations.tasker.WeekendBonusPreset
import com.leekleak.trafficlight.integrations.tasker.WeekendBonusPresets
import com.leekleak.core.ui.components.preference.Preference

@Composable
internal fun WeekendBonusPresetPreference(subscriber: String) {
    val context = LocalContext.current
    val presets = remember(context) { WeekendBonusPresets(context) }
    var preset by remember(subscriber) { mutableStateOf(presets.load(subscriber)) }
    var showEditor by rememberSaveable(subscriber) { mutableStateOf(false) }
    val title = stringResource(R.string.plan_weekend_bonus_preset)

    Preference(
        title = title,
        summary = stringResource(R.string.plan_weekend_bonus_preset_summary, preset.megabytes, preset.hours),
        onClick = { showEditor = true },
    )
    if (showEditor) {
        WeekendBonusPresetDialog(
            preset = preset,
            title = title,
            description = stringResource(R.string.plan_weekend_bonus_preset_description),
            confirmLabel = stringResource(R.string.save),
            onDismiss = { showEditor = false },
            onConfirm = { updatedPreset, _ ->
                preset = updatedPreset
                presets.save(subscriber, updatedPreset)
                showEditor = false
            },
        )
    }
}

@Composable
internal fun WeekendBonusPresetDialog(
    preset: WeekendBonusPreset,
    title: String,
    description: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    chooseStartTime: Boolean = false,
    onConfirm: (WeekendBonusPreset, Long?) -> Unit,
) {
    var megabytes by rememberSaveable { mutableStateOf(preset.megabytes.toString()) }
    var hours by rememberSaveable { mutableStateOf(preset.hours.toString()) }
    var selectedStart by rememberSaveable { mutableStateOf<Long?>(null) }
    val amount = megabytes.toIntOrNull()?.takeIf { it > 0 }
    val duration = hours.toIntOrNull()?.takeIf { it > 0 }
    val input = if (amount != null && duration != null) WeekendBonusPreset(amount, duration) else null
    val start = selectedStart
    val startExpired = start != null && input != null && input.activate(start, System.currentTimeMillis()) == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(description)
                if (chooseStartTime) {
                    PlanStartTime(selectedStart) { selectedStart = it }
                    if (startExpired) {
                        Text(stringResource(R.string.plan_bonus_start_expired), color = MaterialTheme.colorScheme.error)
                    }
                }
                OutlinedTextField(
                    value = megabytes,
                    onValueChange = { if (it.all(Char::isDigit)) megabytes = it },
                    label = { Text(stringResource(R.string.plan_weekend_bonus_allowance_mb)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = hours,
                    onValueChange = { if (it.all(Char::isDigit)) hours = it },
                    label = { Text(stringResource(R.string.plan_weekend_bonus_duration_hours)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = input != null && !startExpired,
                onClick = {
                    if (input != null && (start == null || input.activate(start, System.currentTimeMillis()) != null)) {
                        onConfirm(input, start)
                    }
                },
            ) {
                Text(if (chooseStartTime && start != null && start > System.currentTimeMillis())
                    stringResource(R.string.schedule_bonus) else confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
