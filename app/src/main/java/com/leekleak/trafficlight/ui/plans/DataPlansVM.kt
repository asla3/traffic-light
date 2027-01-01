package com.leekleak.trafficlight.ui.plans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.leekleak.core.ui.components.MiniCardState
import com.leekleak.trafficlight.BuildConfig
import com.leekleak.trafficlight.charts.ActivityDay
import com.leekleak.trafficlight.database.AppUsage
import com.leekleak.trafficlight.database.DataPlan
import com.leekleak.trafficlight.database.DataPlanExtra
import com.leekleak.trafficlight.database.DataPlanSnapshot
import com.leekleak.trafficlight.model.DataPlanLogic
import com.leekleak.trafficlight.model.DataPlanManager
import com.leekleak.trafficlight.model.PermissionManager
import com.leekleak.trafficlight.model.PlanBudget
import com.leekleak.trafficlight.database.TimeInterval
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber

data class DataPlansUiState(
    val mainExpired: Boolean = false,
    val showBudget: Boolean = false,
    val changeSection: (Boolean) -> Unit = {},
    val activePlans: List<DataPlan> = emptyList(),
    val planSnapshots: Map<DataPlan, DataPlanSnapshot?> = emptyMap(),
    val selectedPlan: DataPlan? = null,
    val dataSafety: MiniCardState = MiniCardState.NEUTRAL,
    val trend: Int = 0,
    val budget: PlanBudget? = null,
    val sourcePlan: DataPlan? = null,
    val selectedBonus: DataPlanExtra? = null,
    val activityUsage: List<ActivityDay>? = null,
    val topApps: List<AppUsage>? = null,
    val shizukuPermissionGranted: Boolean = false,
    val shizukuRunning: Boolean = false,
) {
    val showShizukuHint: Boolean
        get() = BuildConfig.SHIZUKU && !shizukuPermissionGranted

    val showShizukuNotRunning: Boolean
        get() = BuildConfig.SHIZUKU && shizukuPermissionGranted && !shizukuRunning
}

// These copies only feed the native cards. All writes use source.
internal data class PackagePage(
    val source: DataPlan,
    val card: DataPlan,
    val snapshot: DataPlanSnapshot?,
    val bonus: DataPlanExtra? = null,
)

internal fun packagePages(source: DataPlan, snapshot: DataPlanSnapshot?, now: Long): List<PackagePage> {
    val extras = snapshot?.extras ?: source.extras
    val main = PackagePage(source, source, snapshot)
    if (!source.configured || source.simIndex < 0) return listOf(main)
    return listOf(main) + extras.filter {
        it.weekendBonus && !it.expired && it.expiryStamp > now
    }.sortedBy { it.startStamp }.map { bonus ->
        val card = source.copy(
            hashedSubscriberID = "${source.hashedSubscriberID}/bonus/${bonus.id}",
            carrierName = "${source.carrierName} · Bonus",
            manualActivation = true, recurring = false, pauseExpiryOnWeekends = false,
            startDate = bonus.startStamp, mainStartStamp = bonus.startStamp,
            interval = TimeInterval.DAY,
            // Round up, then clip to the exact hourly expiry (including DST).
            intervalMultiplier = ((bonus.expiryStamp - bonus.startStamp) / 86_400_000L + 2).toInt(),
            endedAt = bonus.expiryStamp, mainExpiryStamp = bonus.expiryStamp,
            mainDataSize = bonus.dataAmount, mainDataSizeUnit = bonus.unit,
            mainDataUsed = bonus.dataUsed, extras = emptyList(), note = "",
        )
        PackagePage(source, card, DataPlanSnapshot(bonus.dataUsed, bonus.unit), bonus)
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DataPlansVM(
    private val dataPlansLogic: DataPlanLogic,
    private val dataPlanManager: DataPlanManager,
    private val permissionManager: PermissionManager,
): ViewModel() {
    private val selectedDataPlan = MutableStateFlow<String?>(null)

    fun selectDataPlan(dataPlan: DataPlan?) {
        selectedDataPlan.value = dataPlan?.hashedSubscriberID
    }

    init {
        viewModelScope.launch {
            dataPlanManager.activePlans.collect { plans ->

                val missingSnapshotPlans = plans.filter { plan ->
                    dataPlanManager.snapshots.value[plan.hashedSubscriberID] == null
                }
                if (missingSnapshotPlans.isNotEmpty()) {
                    try {
                        dataPlanManager.getSnapshots(missingSnapshotPlans)
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to load data plan snapshots")
                    }
                }
            }
        }
    }

    private val activationErrorChannel = Channel<Unit>(Channel.CONFLATED)
    val activationErrors = activationErrorChannel.receiveAsFlow()

    fun startManualPlan(plan: DataPlan, selectedStart: Long?) {
        viewModelScope.launch {
            try {
                if (!dataPlanManager.startManualPlan(plan.hashedSubscriberID, plan.startDate, selectedStart)) {
                    activationErrorChannel.trySend(Unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to start manual data plan")
                activationErrorChannel.trySend(Unit)
            }
        }
    }

    fun endManualPlan(plan: DataPlan) {
        viewModelScope.launch {
            try {
                val page = pages.value.find { it.card.hashedSubscriberID == plan.hashedSubscriberID }
                val success = when {
                    page == null -> false
                    page.bonus != null -> dataPlanManager.endBonus(page.source.hashedSubscriberID, page.bonus.id, plan.startDate)
                    else -> dataPlanManager.endManualPlan(page.source.hashedSubscriberID, plan.startDate)
                }
                if (!success) {
                    activationErrorChannel.trySend(Unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to end manual data plan")
                activationErrorChannel.trySend(Unit)
            }
        }
    }

    fun startWeekendBonus(plan: DataPlan, bonus: DataPlanExtra) {
        viewModelScope.launch {
            try {
                if (!dataPlanManager.addWeekendBonus(plan.hashedSubscriberID, bonus)) {
                    activationErrorChannel.trySend(Unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to start weekend bonus")
                activationErrorChannel.trySend(Unit)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                dataPlanManager.refresh()
            } catch (e: Exception) {
                Timber.e(e, "Failed to refresh data plans")
            }
        }
    }

    private val clock = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000)
        }
    }

    private val pages = combine(dataPlanManager.activePlans, dataPlanManager.snapshots, clock) { plans, snapshots, now ->
        plans.flatMap { packagePages(it, snapshots[it.hashedSubscriberID], now) }
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val selection = combine(pages, selectedDataPlan) { all, key ->
        all.find { it.card.hashedSubscriberID == key }
            ?: all.find { it.card.hashedSubscriberID == key?.substringBefore("/bonus/") }
            ?: all.firstOrNull()
    }.distinctUntilChanged()

    private data class Query(val page: PackagePage, val active: Boolean, val minute: Long)
    private val metrics = combine(selection, clock) { page, now ->
        page?.let { Query(it, it.card.isMainActive(now), if (it.bonus == null) 0L else now / 60_000) }
    }.distinctUntilChanged().mapLatest { query ->
        val page = query?.page ?: return@mapLatest null
        val plan = page.card
        val snapshot = page.snapshot ?: return@mapLatest null
        val bonus = page.bonus
        val active = query.active && plan.configured && plan.mainDataSize.byteValue > 0
        val budget = when {
            !active -> null
            bonus != null -> dataPlansLogic.getBonusBudget(plan, bonus)
            else -> dataPlansLogic.getBudget(plan, snapshot, lookbackDays = 6)
        }
        val apps = when {
            !query.active -> emptyList()
            else -> dataPlansLogic.getTopAppUsage(page.source, if (bonus == null) snapshot
                else DataPlanSnapshot(extras = listOf(bonus)), bonus)
        }
        DataPlansUiState(
            selectedPlan = plan,
            budget = budget,
            topApps = apps,
            dataSafety = if (active) dataPlansLogic.getDataSafety(plan, snapshot) else MiniCardState.NEUTRAL,
            trend = when {
                !active -> 0
                bonus == null -> dataPlansLogic.getTrend(plan) ?: 0
                else -> {
                    val days = budget?.days.orEmpty()
                    val previous = days.dropLast(1).map { it.used }.average()
                    if (previous > 0) ((days.last().used / previous - 1) * 100).toInt() else 0
                }
            },
            activityUsage = if (bonus == null) dataPlansLogic.getActivityUsage(plan)
                else budget?.days?.map { ActivityDay(date = it.date, usage = it.used, nominalDailyBudget = it.allowance) },
        )
    }

    val uiState = combine(pages, selection, metrics, permissionManager.shizukuPermissionGranted,
        permissionManager.shizukuRunning) { all, selected, stats, granted, running ->
        val current = all.find { it.card.hashedSubscriberID == selected?.card?.hashedSubscriberID }
        val state = stats?.takeIf { it.selectedPlan?.hashedSubscriberID == current?.card?.hashedSubscriberID }
            ?: DataPlansUiState()
        state.copy(
            activePlans = all.map { it.card },
            selectedPlan = current?.card,
            sourcePlan = current?.source,
            selectedBonus = current?.bonus,
            planSnapshots = all.associate { page ->
                page.card to page.snapshot?.let { it.copy(extras = it.extras.filterNot { extra -> extra.weekendBonus }) }
            },
            shizukuPermissionGranted = granted,
            shizukuRunning = running,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DataPlansUiState())

    fun grantShizuku() = permissionManager.requestShizukuPermission()
}
