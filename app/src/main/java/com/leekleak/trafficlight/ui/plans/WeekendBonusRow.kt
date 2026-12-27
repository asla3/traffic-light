package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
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
import com.leekleak.trafficlight.model.BonusBudgetState
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun WeekendBonusRow(
    plan: DataPlan,
    snapshot: DataPlanSnapshot?,
    modifier: Modifier,
    budget: BonusBudgetState?,
    refresh: () -> Unit,
    onStart: (DataPlanExtra) -> Unit,
) {
    val context = LocalContext.current
    var showStart by rememberSaveable(plan.hashedSubscriberID) { mutableStateOf(false) }
    val currentSnapshot = snapshot ?: DataPlanSnapshot(extras = plan.extras)
    val now by produceState(System.currentTimeMillis(), currentSnapshot.extras.map { Triple(it.id, it.startStamp, it.expiryStamp) }) {
        value = System.currentTimeMillis()
        val changes = currentSnapshot.extras.filter { it.weekendBonus && !it.expired }
            .flatMap { listOf(it.startStamp, it.expiryStamp) }.distinct().sorted()
        while (true) {
            val boundary = changes.firstOrNull { it > value }
            val next = minOf(boundary ?: Long.MAX_VALUE, value + 60_000)
            delay((next - System.currentTimeMillis()).coerceAtLeast(1))
            value = System.currentTimeMillis()
            if (boundary != null && value >= boundary) refresh()
        }
    }

    val active = currentSnapshot.activeWeekendBonus(now)
    val upcoming = currentSnapshot.extras.filter { it.weekendBonus && !it.expired && it.startStamp > now }
        .minByOrNull { it.startStamp }
    val startLabel = stringResource(R.string.plan_bonus_start)

    val visible = active ?: upcoming
    var budgetOpen by rememberSaveable(visible?.id) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Bonus plan", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Text(if (active != null) "Active" else if (upcoming != null) "Scheduled" else "Not active",
                        style = MaterialTheme.typography.labelLarge)
                }
                if (visible != null) {
                    val used = visible.dataUsed.coerceAtLeast(0)
                    val total = visible.dataAmount.byteValue
                    Text(DataSize(visible.dataRemaining).toString(metric = true),
                        style = MaterialTheme.typography.displayMedium)
                    Text("Remaining", style = MaterialTheme.typography.labelLarge)
                    LinearProgressIndicator(
                        progress = { (used.toDouble() / total.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("Used", style = MaterialTheme.typography.labelMedium)
                            Text(DataSize(used).toString(metric = true), style = MaterialTheme.typography.titleLarge)
                        }
                        Column {
                            Text("Allowance", style = MaterialTheme.typography.labelMedium)
                            Text(visible.dataAmount.toString(metric = true), style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    val fmt = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                    Text("Starts: " + fromTimestamp(visible.startStamp).format(fmt))
                    Text("Expires: " + fromTimestamp(visible.expiryStamp).format(fmt))
                    if (active != null && visible.dataRemaining == 0L) Text("Allowance exhausted")
                } else {
                    Text("Start or schedule a separate bonus allowance.")
                    Button(onClick = { showStart = true }) { Text(stringResource(R.string.add_bonus)) }
                }
            }
        }
        if (active != null) {
            PrimaryTabRow(selectedTabIndex = if (budgetOpen) 1 else 0) {
                Tab(selected = !budgetOpen, onClick = { budgetOpen = false }, text = { Text("Plan") })
                Tab(selected = budgetOpen, onClick = { budgetOpen = true }, text = { Text("Budget") })
            }
            if (budgetOpen) {
                val activeBudget = budget?.takeIf { it.bonusId == active.id }?.budget
                if (activeBudget == null) {
                    Text("Bonus budget unavailable until usage is refreshed.")
                } else {
                    BudgetDetails(activeBudget, "Bonus usage by day", metric = true)
                }
            } else {
                val timeLeft = (active.expiryStamp - now).coerceAtLeast(0)
                val hoursLeft = (timeLeft + 3_599_999) / 3_600_000
                val daysLeft = ((timeLeft + 86_399_999) / 86_400_000).coerceAtLeast(1)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(Modifier.weight(1f), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Time left", style = MaterialTheme.typography.labelMedium)
                            Text("$hoursLeft h", style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                    Surface(Modifier.weight(1f), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Daily pace", style = MaterialTheme.typography.labelMedium)
                            Text(DataSize(active.dataRemaining / daysLeft).toString(metric = true), style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                }
            }
        }
        if (active != null && upcoming != null) {
            Text("Next bonus: " + fromTimestamp(upcoming.startStamp).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)))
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
