package com.leekleak.trafficlight.ui.plans

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.leekleak.core.R
import com.leekleak.core.ui.components.InfoCard
import com.leekleak.core.util.toTimestamp
import com.leekleak.trafficlight.database.DataPlan
import com.leekleak.trafficlight.database.DataPlanExtra
import kotlinx.coroutines.flow.Flow

/** Fork-specific presentation; the upstream screen remains responsible for adaptive layout. */
@Composable
fun ManualDataPlans(
    uiState: DataPlansUiState,
    initialPlanHash: String?,
    selectDataPlan: (DataPlan?) -> Unit,
    grantShizuku: () -> Unit,
    goToPlanConfig: (DataPlan) -> Unit,
    startManualPlan: (DataPlan, Long?) -> Unit,
    endManualPlan: (DataPlan) -> Unit,
    startWeekendBonus: (DataPlan, DataPlanExtra) -> Unit,
    activationErrors: Flow<Unit>,
    refresh: () -> Unit,
) {
    var budgetOpen by rememberSaveable { mutableStateOf(false) }
    val selected = uiState.selectedPlan
    val deadline = if (selected != null && selected.manualActivation && selected.startDate > 0L)
        selected.getStartDate(true) else null
    var expired by remember(deadline) { mutableStateOf(false) }
    LaunchedEffect(deadline) {
        if (deadline != null) {
            kotlinx.coroutines.delay((deadline.toTimestamp() - System.currentTimeMillis()).coerceAtLeast(0L))
            expired = true
        }
    }
    val displayState = uiState.copy(mainExpired = expired, showBudget = budgetOpen && !expired, changeSection = { budgetOpen = it })
    val snackbar = remember { SnackbarHostState() }
    val activationError = stringResource(R.string.plan_activation_error)
    LaunchedEffect(activationErrors) {
        activationErrors.collect { snackbar.showSnackbar(activationError) }
    }
    DataPlans(
        uiState = displayState,
        initialPlanHash = initialPlanHash,
        selectDataPlan = selectDataPlan,
        grantShizuku = grantShizuku,
        goToPlanConfig = goToPlanConfig,
        refresh = refresh,
        insights = { padding ->
            manualPlanInsights(
                uiState = displayState,
                onConfigurePlan = goToPlanConfig,
                onStartManualPlan = startManualPlan,
                onEndManualPlan = endManualPlan,
                onStartWeekendBonus = startWeekendBonus,
                refresh = refresh,
                horizontalPadding = padding,
            )
        },
        overlay = { padding ->
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).padding(bottom = padding.calculateBottomPadding()),
            )
        },
    )
}

private fun LazyListScope.manualPlanInsights(
    uiState: DataPlansUiState,
    onConfigurePlan: (DataPlan) -> Unit,
    onStartManualPlan: (DataPlan, Long?) -> Unit,
    onEndManualPlan: (DataPlan) -> Unit,
    onStartWeekendBonus: (DataPlan, DataPlanExtra) -> Unit,
    refresh: () -> Unit,
    horizontalPadding: PaddingValues,
) {
    val plan = uiState.selectedPlan
    val snapshot = uiState.planSnapshots[plan]
    if (plan?.configured == true && plan.simIndex >= 0) {
        item(key = "weekend_bonus") {
            WeekendBonusRow(
                plan = plan,
                snapshot = snapshot,
                budget = uiState.bonusBudget,
                refresh = refresh,
                modifier = Modifier.animateItem().padding(horizontalPadding),
                onStart = { onStartWeekendBonus(plan, it) },
            )
        }
    }
    if (plan?.configured == true && plan.mainDataSize.byteValue > 0 && !uiState.mainExpired && plan.isMainActive()) {
        item(key = "plan_sections") {
            PlanSections(uiState, Modifier.animateItem().padding(horizontalPadding))
        }
        if (uiState.showBudget) return
    }
    if (plan?.configured == false) configurePlanItem(plan, false, onConfigurePlan, horizontalPadding)
    if (plan?.configured == true && plan.manualActivation) {
        item(key = "manual_package") {
            ManualPackageActions(
                plan = plan,
                modifier = Modifier.animateItem().padding(horizontalPadding),
                onStart = { onStartManualPlan(plan, it) },
                onEnd = { onEndManualPlan(plan) },
            )
        }
    }
    if (plan != null && snapshot != null) {
        if (plan.note.isNotEmpty()) {
            item(key = "note") {
                Box(Modifier.animateItem().padding(horizontalPadding)) {
                    InfoCard(
                        title = stringResource(R.string.note),
                        description = plan.note,
                        icon = R.drawable.sticky_note_2,
                        backgroundColor = colorScheme.surface
                    )
                }
            }
        }
        if (plan.mainDataSize.byteValue > 0 && !uiState.mainExpired && plan.isMainActive()) usageInsights(uiState, horizontalPadding)
    }
    if (plan != null && snapshot != null) {
        extras(snapshot.copy(extras = snapshot.extras.filterNot { it.weekendBonus }), horizontalPadding)
        topApps(uiState.topApps, horizontalPadding)
        activity(uiState.activityUsage, plan, horizontalPadding)
    }
    if (plan?.configured == true) configurePlanItem(plan, true, onConfigurePlan, horizontalPadding)
}
