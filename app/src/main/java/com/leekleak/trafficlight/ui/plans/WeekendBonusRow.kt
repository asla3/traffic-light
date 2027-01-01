package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.leekleak.core.R
import com.leekleak.core.util.fromTimestamp
import com.leekleak.trafficlight.database.DataPlan
import com.leekleak.trafficlight.database.DataPlanExtra
import com.leekleak.trafficlight.integrations.tasker.WeekendBonusPresets
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun BonusActions(
    plan: DataPlan,
    bonus: DataPlanExtra?,
    modifier: Modifier,
    onStart: (DataPlanExtra) -> Unit,
    onEnd: () -> Unit,
) {
    val context = LocalContext.current
    var showStart by rememberSaveable(plan.hashedSubscriberID) { mutableStateOf(false) }
    var showEnd by rememberSaveable(bonus?.id) { mutableStateOf(false) }
    val startLabel = stringResource(R.string.plan_bonus_start)
    val scheduled = bonus != null && bonus.startStamp > System.currentTimeMillis()
    val endLabel = stringResource(if (scheduled) R.string.cancel else R.string.plan_end_now)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (scheduled && bonus != null) {
            Text("Starts " + fromTimestamp(bonus.startStamp).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(modifier = Modifier.weight(1f), onClick = { showStart = true }) {
                Text(stringResource(R.string.add_bonus))
            }
            if (bonus != null) TextButton(onClick = { showEnd = true }) { Text(endLabel) }
        }
    }
    if (showEnd && bonus != null) {
        AlertDialog(
            onDismissRequest = { showEnd = false },
            title = { Text(if (scheduled) "Cancel scheduled bonus?" else "End bonus now?") },
            confirmButton = { TextButton(onClick = { showEnd = false; onEnd() }) { Text(endLabel) } },
            dismissButton = { TextButton(onClick = { showEnd = false }) { Text("Keep bonus") } },
        )
    }
    if (showStart) {
        WeekendBonusPresetDialog(
            preset = WeekendBonusPresets(context).load(plan.hashedSubscriberID),
            title = stringResource(R.string.plan_weekend_bonus),
            description = stringResource(R.string.plan_bonus_start_description),
            confirmLabel = startLabel,
            onDismiss = { showStart = false },
            chooseStartTime = true,
            onConfirm = { preset, selectedStart ->
                val now = System.currentTimeMillis()
                preset.activate(selectedStart ?: now, now)?.let(onStart)
                showStart = false
            },
        )
    }
}
