package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
internal fun WeekendBonusRow(
    plan: DataPlan,
    snapshot: DataPlanSnapshot?,
    modifier: Modifier,
    onStart: (DataPlanExtra) -> Unit,
) {
    val context = LocalContext.current
    var showStart by rememberSaveable(plan.hashedSubscriberID) { mutableStateOf(false) }
    val currentSnapshot = snapshot ?: DataPlanSnapshot(extras = plan.extras)
    val now by produceState(System.currentTimeMillis(), currentSnapshot.extras) {
        value = System.currentTimeMillis()
        val changes = currentSnapshot.extras.filter { it.weekendBonus && !it.expired }
            .flatMap { listOf(it.startStamp, it.expiryStamp) }.distinct().sorted()
        for (timestamp in changes.filter { it > value }) {
            delay((timestamp - System.currentTimeMillis()).coerceAtLeast(0))
            value = System.currentTimeMillis()
        }
    }

    val active = currentSnapshot.activeWeekendBonus(now)
    val upcoming = currentSnapshot.extras.filter { it.weekendBonus && !it.expired && it.startStamp > now }
        .minByOrNull { it.startStamp }
    val startLabel = stringResource(R.string.plan_bonus_start)

    Row(
        modifier = modifier.fillMaxWidth().padding(start = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(stringResource(R.string.plan_weekend_bonus), style = MaterialTheme.typography.labelLarge)
            if (active != null) {
                val remaining = DataSize(active.dataRemaining).toString(metric = true)
                val allowance = active.dataAmount.toString(metric = true)
                Text(stringResource(R.string.plan_bonus_remaining, remaining, allowance))
                val expiry = fromTimestamp(active.expiryStamp)
                Text(
                    stringResource(
                        R.string.plan_extra_expires_at,
                        expiry.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                        expiry.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (upcoming != null) {
                Text(
                    stringResource(
                        R.string.plan_bonus_starts_at,
                        fromTimestamp(upcoming.startStamp).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (active == null && upcoming == null) {
            TextButton(onClick = { showStart = true }) { Text(stringResource(R.string.add_bonus)) }
        }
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
