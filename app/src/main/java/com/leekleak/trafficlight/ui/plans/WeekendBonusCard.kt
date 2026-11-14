package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.leekleak.core.R
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.fromTimestamp
import com.leekleak.trafficlight.database.DataPlan
import com.leekleak.trafficlight.database.DataPlanExtra
import com.leekleak.trafficlight.database.DataPlanSnapshot
import com.leekleak.trafficlight.integrations.tasker.WeekendBonusPresets
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun WeekendBonusCard(
    plan: DataPlan,
    snapshot: DataPlanSnapshot?,
    onStart: (DataPlanExtra) -> Unit,
) {
    val context = LocalContext.current
    var showStart by rememberSaveable(plan.hashedSubscriberID) { mutableStateOf(false) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val currentSnapshot = snapshot ?: DataPlanSnapshot(extras = plan.extras)
    val active = currentSnapshot.activeWeekendBonus(now)
    val upcoming = currentSnapshot.extras.filter { it.weekendBonus && !it.expired && it.startStamp > now }
        .minByOrNull { it.startStamp }
    val startLabel = stringResource(R.string.plan_bonus_start)
    val dateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.plan_weekend_bonus), style = MaterialTheme.typography.titleMedium)
            if (active != null) {
                val remaining = DataSize(active.dataRemaining).toString(metric = true)
                val allowance = active.dataAmount.toString(metric = true)
                Text(stringResource(R.string.plan_bonus_remaining, remaining, allowance))
                val expiry = fromTimestamp(active.expiryStamp)
                Text(stringResource(
                    R.string.plan_extra_expires_at,
                    expiry.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                    expiry.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)),
                ))
            } else if (upcoming != null) {
                Text(stringResource(
                    R.string.plan_bonus_starts_at,
                    fromTimestamp(upcoming.startStamp).format(dateTimeFormatter),
                ))
            } else {
                Text(stringResource(R.string.plan_bonus_inactive))
                FilledTonalButton(onClick = { showStart = true }) { Text(startLabel) }
            }
        }
    }

    if (showStart) {
        WeekendBonusPresetDialog(
            preset = WeekendBonusPresets(context).load(plan.hashedSubscriberID),
            title = startLabel,
            description = stringResource(R.string.plan_bonus_start_description),
            confirmLabel = startLabel,
            onDismiss = { showStart = false },
            onConfirm = { preset ->
                val startedAt = System.currentTimeMillis()
                preset.activate(startedAt, startedAt)?.let(onStart)
                showStart = false
            },
        )
    }
}
