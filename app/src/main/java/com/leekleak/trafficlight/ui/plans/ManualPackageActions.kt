package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.leekleak.core.R
import com.leekleak.trafficlight.database.DataPlan

@Composable
internal fun ManualPackageActions(
    plan: DataPlan,
    modifier: Modifier,
    onStart: (Long?) -> Unit,
    onEnd: () -> Unit,
) {
    var showStart by rememberSaveable(plan.hashedSubscriberID, plan.startDate) { mutableStateOf(false) }
    var showEnd by rememberSaveable(plan.hashedSubscriberID, plan.startDate) { mutableStateOf(false) }
    val active = plan.isMainActive()
    val startLabel = stringResource(if (active) R.string.plan_start_new else R.string.plan_start_package)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(modifier = Modifier.weight(1f), onClick = { showStart = true }) {
            Text(startLabel)
        }
        if (active) {
            TextButton(onClick = { showEnd = true }) { Text(stringResource(R.string.plan_end_now)) }
        }
    }
    if (showStart) {
        var selectedStart by rememberSaveable { mutableStateOf<Long?>(null) }
        AlertDialog(
            onDismissRequest = { showStart = false },
            title = { Text(startLabel) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (active) Text(stringResource(R.string.plan_start_new_confirmation))
                    PlanStartTime(selectedStart) { selectedStart = it }
                    if (selectedStart?.let { !plan.canStartPackageAt(it) } == true) {
                        Text(stringResource(R.string.plan_invalid_package_start), color = colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selectedStart?.let { plan.canStartPackageAt(it) } ?: true,
                    onClick = {
                        showStart = false
                        onStart(selectedStart)
                    },
                ) { Text(stringResource(R.string.start)) }
            },
            dismissButton = {
                TextButton(onClick = { showStart = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (showEnd && active) {
        AlertDialog(
            onDismissRequest = { showEnd = false },
            title = { Text(stringResource(R.string.plan_end_now)) },
            text = { Text(stringResource(R.string.plan_end_confirmation)) },
            confirmButton = {
                TextButton(onClick = {
                    showEnd = false
                    onEnd()
                }) { Text(stringResource(R.string.plan_end_now)) }
            },
            dismissButton = {
                TextButton(onClick = { showEnd = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
