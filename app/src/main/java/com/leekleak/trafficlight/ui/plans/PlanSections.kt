package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.leekleak.core.R
import com.leekleak.core.ui.theme.LocalSizeMetric
import com.leekleak.core.util.DataSize
import com.leekleak.trafficlight.model.DayBudget
import java.time.format.DateTimeFormatter

@Composable
internal fun PlanSections(state: DataPlansUiState, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PrimaryTabRow(selectedTabIndex = if (state.showBudget) 1 else 0) {
            Tab(selected = !state.showBudget, onClick = { state.changeSection(false) },
                text = { Text(stringResource(R.string.section_plan)) })
            Tab(selected = state.showBudget, onClick = { state.changeSection(true) },
                text = { Text(stringResource(R.string.budget)) })
        }
        if (!state.showBudget) return@Column
        BudgetDetails(state.budget, stringResource(R.string.budget_week))

    }
}

@Composable
internal fun BudgetDetails(budget: com.leekleak.trafficlight.model.PlanBudget?, historyLabel: String, metric: Boolean = LocalSizeMetric.current) {
    fun size(bytes: Long) = DataSize(bytes).toString(metric = metric)
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
        val days = budget?.days
        if (days.isNullOrEmpty()) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return
        }
        val today = days.last()
        val over = today.used > today.allowance
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = if (over) colors.errorContainer else colors.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.budget_left_today), style = type.titleMedium)
                Text(size(today.remaining), style = type.displayMedium)
                BudgetMeter(today)
                Text(stringResource(R.string.budget_used_of, size(today.used), size(today.allowance)))
                if (over) Text(stringResource(R.string.budget_over_by, size(today.used - today.allowance)),
                    style = type.titleSmall)
            }
        }
        Text(historyLabel, style = type.titleLarge)
        val format = DateTimeFormatter.ofPattern("EEE d")
        for (day in days.asReversed()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(day.date.format(format), Modifier.weight(1f), style = type.labelLarge)
                    Text(stringResource(R.string.budget_used_of, size(day.used), size(day.allowance)),
                        style = type.bodySmall, color = if (day.used > day.allowance) colors.error else colors.onSurface)
                }
                BudgetMeter(day)
            }
        }
}

@Composable
private fun BudgetMeter(day: DayBudget) {
    val colors = MaterialTheme.colorScheme
    LinearProgressIndicator(
        progress = { (day.used.toDouble() / day.allowance.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(8.dp),
        color = if (day.used > day.allowance) colors.error else colors.primary,
        trackColor = colors.onSurface.copy(alpha = 0.12f),
    )
}
