package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.leekleak.core.R
import com.leekleak.trafficlight.integrations.tasker.WeekendBonusPreset
import com.leekleak.trafficlight.integrations.tasker.WeekendBonusPresets
import com.leekleak.trafficlight.ui.settings.Preference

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
            onConfirm = {
                preset = it
                presets.save(subscriber, it)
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
    onConfirm: (WeekendBonusPreset) -> Unit,
) {
    var megabytes by rememberSaveable { mutableStateOf(preset.megabytes.toString()) }
    var hours by rememberSaveable { mutableStateOf(preset.hours.toString()) }
    val amount = megabytes.toIntOrNull()?.takeIf { it > 0 }
    val duration = hours.toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(description)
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
                enabled = amount != null && duration != null,
                onClick = {
                    if (amount != null && duration != null) {
                        onConfirm(WeekendBonusPreset(amount, duration))
                    }
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
