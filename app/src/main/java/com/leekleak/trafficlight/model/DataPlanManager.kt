package com.leekleak.trafficlight.model

import com.leekleak.core.util.localNow
import com.leekleak.core.util.toTimestamp
import com.leekleak.trafficlight.database.CryptoManager
import com.leekleak.trafficlight.database.DataPlan
import com.leekleak.trafficlight.database.DataPlanDao
import com.leekleak.trafficlight.database.DataPlanExtra
import com.leekleak.trafficlight.database.DataPlanSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock

data class DataPlanRefresh(
    val plan: DataPlan,
    val snapshot: DataPlanSnapshot,
)

class DataPlanManager(
    private val dao: DataPlanDao,
    private val networkUsageManager: NetworkUsageManager,
    private val clock: Clock = Clock.systemUTC(),
) {
    val activePlans: Flow<List<DataPlan>> = dao.activePlansFlow
    val activePlansWithNotifications: Flow<List<DataPlan>> = dao.getActivePlansWithNotificationsFlow()
    val activePlanNotificationsCount: Flow<Int> = dao.getActivePlansWithNotificationsCountFlow()

    private val snapshotCache = mutableMapOf<String, DataPlanSnapshot>()
    private val snapshotCacheMutex = Mutex()
    private val _snapshots = MutableStateFlow<Map<String, DataPlanSnapshot>>(emptyMap())
    val snapshots: StateFlow<Map<String, DataPlanSnapshot>> = _snapshots.asStateFlow()

    private val dataMutex = Mutex()

    suspend fun getPlan(hashedSubscriberID: String): DataPlan? = dao.getByHash(hashedSubscriberID)

    suspend fun getPlans(): List<DataPlan> = dao.getAll()

    suspend fun addPlan(plan: DataPlan) = dataMutex.withLock {
        invalidateSnapshot(plan.hashedSubscriberID)
        dao.add(plan)
    }

    suspend fun addPlans(plans: List<DataPlan>) = dataMutex.withLock {
        if (plans.isEmpty()) return@withLock
        plans.forEach { invalidateSnapshot(it.hashedSubscriberID) }
        dao.addAll(plans)
    }

    suspend fun createPlan(plainSubscriberID: String?, simIndex: Int, carrierName: String) {
        val subscriberID = plainSubscriberID ?: DataPlan.NULL_SUBSCRIBER
        addPlan(
            DataPlan(
                hashedSubscriberID = CryptoManager.hashIdentifier(subscriberID),
                encryptedSubscriberID = CryptoManager.encrypt(subscriberID),
                simIndex = simIndex,
                carrierName = carrierName
            )
        )
    }

    suspend fun resetPlan(hashedSubscriberID: String) = dataMutex.withLock {
        val plan = dao.getByHash(hashedSubscriberID) ?: return@withLock
        invalidateSnapshot(hashedSubscriberID)
        dao.add(
            DataPlan(
                hashedSubscriberID = plan.hashedSubscriberID,
                encryptedSubscriberID = plan.encryptedSubscriberID,
                simIndex = plan.simIndex,
                carrierName = plan.carrierName
            )
        )
    }

    suspend fun startManualPlan(
        hashedSubscriberID: String,
        expectedStart: Long,
        selectedStart: Long?,
        inactiveOnly: Boolean = false,
    ): Boolean = dataMutex.withLock {
        val plan = dao.getByHash(hashedSubscriberID) ?: return@withLock false
        if (!plan.configured || !plan.manualActivation || plan.startDate != expectedStart) {
            return@withLock false
        }
        val now = clock.millis()
        if (inactiveOnly && (plan.simIndex < 0 || plan.isMainActive(now) || DataPlanSnapshot(extras = plan.extras).activeWeekendBonus(now) != null)) return@withLock false
        val startedAt = selectedStart ?: now
        if (!plan.canStartPackageAt(startedAt, now)) return@withLock false

        val started = plan.startPackage(startedAt)
        val [updated, snapshot] = started.copy(
            lastUpdateStamp = minOf(started.lastUpdateStamp, startedAt),
        ).updateUsageAndSnapshot(networkUsageManager, clock.localNow()) ?: return@withLock false
        dao.add(updated)
        snapshotCacheMutex.withLock {
            snapshotCache[hashedSubscriberID] = snapshot
            _snapshots.value = snapshotCache.toMap()
        }
        true
    }

    suspend fun startManualPlanFromIntent(subscriber: String, startedAt: Long): Boolean = dataMutex.withLock {
        val plan = dao.getByHash(subscriber) ?: return@withLock false
        if (!plan.configured || !plan.manualActivation || plan.simIndex < 0) return@withLock false
        if (plan.startDate == startedAt) return@withLock true
        if (startedAt < plan.startDate) return@withLock false
        if (startedAt < plan.lastUpdateStamp && plan.extras.any {
            it.startStamp < plan.lastUpdateStamp && it.expiryStamp > startedAt
        }) return@withLock false

        invalidateSnapshot(subscriber)
        val started = plan.startPackage(startedAt)
        dao.add(started.copy(lastUpdateStamp = minOf(started.lastUpdateStamp, startedAt)))
        true
    }

    suspend fun addWeekendBonus(
        subscriber: String,
        bonus: DataPlanExtra,
        useSavedPreset: Boolean = false,
    ): Boolean = dataMutex.withLock {
        val plan = dao.getByHash(subscriber) ?: return@withLock false
        if (!plan.configured || plan.simIndex < 0) return@withLock false

        val overlapping = plan.extras.filter {
            it.weekendBonus && it.startStamp < bonus.expiryStamp && bonus.startStamp < it.expiryStamp
        }
        if (overlapping.any {
            (useSavedPreset && it.startStamp == bonus.startStamp) ||
                (it.expiryStamp == bonus.expiryStamp && it.dataAmount == bonus.dataAmount)
        }) return@withLock true
        if (overlapping.isNotEmpty()) return@withLock false
        if (bonus.startStamp < plan.lastUpdateStamp) {
            val mainOverlaps = !plan.manualActivation ||
                (plan.startDate != 0L && plan.startDate < bonus.expiryStamp &&
                    plan.getStartDate(next = true).toTimestamp() > bonus.startStamp)
            val extrasOverlap = plan.extras.any {
                it.startStamp < plan.lastUpdateStamp && it.expiryStamp > bonus.startStamp
            }
            if (mainOverlaps || extrasOverlap) return@withLock false
        }

        invalidateSnapshot(subscriber)
        dao.add(plan.copy(
            extras = plan.extras + bonus,
            lastUpdateStamp = minOf(plan.lastUpdateStamp, bonus.startStamp),
        ))
        true
    }

    suspend fun endBonus(subscriber: String, id: String, start: Long): Boolean = dataMutex.withLock {
        val plan = dao.getByHash(subscriber) ?: return@withLock false
        val bonus = plan.extras.find { it.weekendBonus && it.id == id && it.startStamp == start }
            ?: return@withLock false
        val now = clock.millis()
        if (bonus.expired || now >= bonus.expiryStamp) return@withLock true
        // Preserve the elapsed interval for delayed Android usage buckets.
        val extras = if (now <= start) plan.extras - bonus else plan.extras.map {
            if (it == bonus) bonus.copy(expiryStamp = now) else it
        }
        invalidateSnapshot(subscriber)
        dao.add(plan.copy(extras = extras))
        true
    }

    suspend fun endManualPlan(subscriber: String, startedAt: Long): Boolean = dataMutex.withLock {
        val plan = dao.getByHash(subscriber) ?: return@withLock false
        if (!plan.configured || !plan.manualActivation || startedAt <= 0L || plan.startDate != startedAt) {
            return@withLock false
        }
        val now = clock.millis()
        if (!plan.isMainActive(now)) return@withLock true

        invalidateSnapshot(subscriber)
        dao.add(plan.copy(endedAt = maxOf(now, startedAt + 1)))
        true
    }

    private fun DataPlan.startPackage(startedAt: Long): DataPlan = copy(
        startDate = startedAt,
        endedAt = 0,
        lastUpdateStamp = if (extras.isEmpty()) startedAt else lastUpdateStamp,
        mainDataUsed = 0,
        lastSafetyState = -1,
        budgetOvershotNotified = false,
    )

    // Refreshes and plan activation can overlap with a notification check.
    suspend fun saveWarningState(expected: DataPlan, updated: DataPlan) = dataMutex.withLock {
        if (dao.getByHash(expected.hashedSubscriberID) == expected) dao.add(updated)
    }

    suspend fun saveConfiguredPlan(plan: DataPlan, rebuildUsage: Boolean = false): DataPlan = dataMutex.withLock {
        if (rebuildUsage) {
            val updated = (computeUsage(plan, resetUsage = true)?.plan ?: plan.copy(lastUpdateStamp = clock.millis())).copy(
                configured = true,
                lastSafetyState = -1,
                budgetOvershotNotified = false,
            )
            invalidateSnapshot(updated.hashedSubscriberID)
            dao.add(updated)
            return@withLock updated
        }
        val now = clock.localNow()
        if (!plan.manualActivation && plan.extras.none { it.weekendBonus }) {
            val saved = plan.copy(
                lastUpdateStamp = plan.updateUsage(networkUsageManager, now)?.lastUpdateStamp ?: now.toTimestamp(),
                lastSafetyState = -1,
                mainStartStamp = plan.getStartDate(false, now).toTimestamp(),
                mainExpiryStamp = plan.getStartDate(true, now).toTimestamp(),
                budgetOvershotNotified = false,
                configured = true,
            ).let { it.withoutVolatileUsage(networkUsageManager, now) ?: it.copy(lastUpdateStamp = now.toTimestamp()) }
            invalidateSnapshot(saved.hashedSubscriberID)
            dao.add(saved)
            return@withLock saved
        }
        val [updatedPlan, snapshot] = withContext(Dispatchers.Default) {
            plan.updateUsageAndSnapshot(networkUsageManager, now)
        } ?: run {
            val saved = plan.copy(configured = true, lastUpdateStamp = now.toTimestamp())
            invalidateSnapshot(saved.hashedSubscriberID)
            dao.add(saved)
            return@withLock saved
        }

        val volatileMain = snapshot.mainDataUsed - updatedPlan.mainDataUsed
        val volatileExtras = snapshot.extras.associate { extra ->
            extra.id to (extra.dataUsed - (updatedPlan.extras.find { it.id == extra.id }?.dataUsed ?: 0L))
        }
        val start = plan.getStartDate(false)
        val expiry = plan.getStartDate(true)

        val planToSave = plan.copy(
            mainDataUsed = if (plan.manualActivation && plan.startDate == 0L) 0L else plan.mainDataUsed - volatileMain,
            extras = plan.extras.map {
                it.copy(dataUsed = it.dataUsed - (volatileExtras[it.id] ?: 0L))
            },
            lastUpdateStamp = updatedPlan.lastUpdateStamp,
            lastSafetyState = -1,
            mainStartStamp = start.toTimestamp(),
            mainExpiryStamp = expiry.toTimestamp(),
            budgetOvershotNotified = false,
            configured = true
        )
        invalidateSnapshot(planToSave.hashedSubscriberID)
        dao.add(planToSave)
        planToSave
    }

    suspend fun computeUsage(plan: DataPlan, resetUsage: Boolean = false): DataPlanRefresh? {
        val now = clock.localNow()
        val basePlan = if (resetUsage) {
            plan.copy(
                mainDataUsed = 0,
                lastUpdateStamp = 0,
                extras = plan.extras.map { it.copy(dataUsed = 0, expired = false) },
                mainStartStamp = plan.getStartDate(next = false, at = now).toTimestamp(),
                mainExpiryStamp = plan.getStartDate(next = true, at = now).toTimestamp(),
            )
        } else {
            plan
        }
        val [updatedPlan, snapshot] = withContext(Dispatchers.Default) {
            basePlan.updateUsageAndSnapshot(networkUsageManager, now)
        } ?: return null
        return DataPlanRefresh(updatedPlan, snapshot)
    }

    suspend fun getSnapshot(
        plan: DataPlan,
        maxAgeMs: Long = SNAPSHOT_UPDATE_MS
    ): DataPlanSnapshot? = dataMutex.withLock {
        val now = clock.millis()
        val cachedSnapshot = snapshotCacheMutex.withLock {
            snapshotCache[plan.hashedSubscriberID]
        }
        if (maxAgeMs > 0 && cachedSnapshot != null && now - cachedSnapshot.computedAt <= maxAgeMs) {
            return@withLock cachedSnapshot
        }

        val currentPlan = dao.getByHash(plan.hashedSubscriberID) ?: plan
        val snapshot = withContext(Dispatchers.Default) {
            currentPlan.getUsageSnapshot(networkUsageManager, clock.localNow())
        } ?: return@withLock null
        snapshotCacheMutex.withLock {
            snapshotCache[plan.hashedSubscriberID] = snapshot
            _snapshots.value = snapshotCache.toMap()
        }
        snapshot
    }

    suspend fun getSnapshots(
        plans: List<DataPlan>,
        maxAgeMs: Long = SNAPSHOT_UPDATE_MS
    ): Map<String, DataPlanSnapshot> = coroutineScope {
        plans.map { plan ->
            async { getSnapshot(plan, maxAgeMs)?.let { plan.hashedSubscriberID to it } }
        }.awaitAll().filterNotNull().toMap()
    }

    suspend fun ensureSnapshots(maxAgeMs: Long = SNAPSHOT_UPDATE_MS) {
        val activePlans = dao.getActivePlans()
        if (activePlans.isNotEmpty()) {
            getSnapshots(activePlans, maxAgeMs)
        }
    }

    suspend fun refresh(): List<DataPlanRefresh> = dataMutex.withLock {
        val currentPlans = dao.getActivePlans()
        if (currentPlans.isEmpty()) return@withLock emptyList()

        val now = clock.localNow()
        val results = coroutineScope {
            currentPlans.map { plan ->
                async(Dispatchers.Default) {
                    plan.updateUsageAndSnapshot(networkUsageManager, now)
                        ?.let { [updatedPlan, snapshot] -> DataPlanRefresh(updatedPlan, snapshot) }
                }
            }.awaitAll().filterNotNull()
        }

        val changedPlans = results.map { it.plan }.filter { it !in currentPlans }
        if (changedPlans.isNotEmpty()) {
            dao.addAll(changedPlans)
        }

        snapshotCacheMutex.withLock {
            results.forEach { result ->
                snapshotCache[result.plan.hashedSubscriberID] = result.snapshot
            }
            _snapshots.value = snapshotCache.toMap()
        }

        results
    }

    suspend fun refreshPlan(hashedSubscriberID: String): DataPlanRefresh? = dataMutex.withLock {
        val plan = dao.getByHash(hashedSubscriberID) ?: return@withLock null
        val now = clock.localNow()
        val [updatedPlan, snapshot] = withContext(Dispatchers.Default) {
            plan.updateUsageAndSnapshot(networkUsageManager, now)
        } ?: return@withLock null
        if (updatedPlan != plan) {
            dao.add(updatedPlan)
        }
        snapshotCacheMutex.withLock {
            snapshotCache[hashedSubscriberID] = snapshot
            _snapshots.value = snapshotCache.toMap()
        }
        DataPlanRefresh(updatedPlan, snapshot)
    }

    private suspend fun invalidateSnapshot(hashedSubscriberID: String) {
        snapshotCacheMutex.withLock {
            if (snapshotCache.remove(hashedSubscriberID) != null) {
                _snapshots.value = snapshotCache.toMap()
            }
        }
    }

    companion object {
        const val SNAPSHOT_UPDATE_MS = 5_000L
    }
}
