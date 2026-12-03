package com.leekleak.trafficlight.database

import android.app.usage.NetworkStats
import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Ignore
import androidx.room3.PrimaryKey
import com.leekleak.core.R
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.DataSizeUnit
import com.leekleak.core.util.fromTimestamp
import com.leekleak.core.util.toTimestamp
import com.leekleak.trafficlight.model.NetworkUsageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.min

@Serializable
data class DataPlanSnapshot(
    val mainDataUsed: Long = 0,
    val mainDataSizeUnit: DataSizeUnit = DataSizeUnit.GB,
    val extras: List<DataPlanExtra> = emptyList(),
    val computedAt: Long = 0
) {
    fun activeWeekendBonus(at: Long): DataPlanExtra? =
        extras.firstOrNull { it.weekendBonus && !it.expired && it.startStamp <= at && at < it.expiryStamp }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DataPlanSnapshot) return false

        return mainDataUsed == other.mainDataUsed &&
            mainDataSizeUnit == other.mainDataSizeUnit &&
            extras == other.extras
    }

    override fun hashCode(): Int {
        var result = mainDataUsed.hashCode()
        result = 31 * result + mainDataSizeUnit.hashCode()
        result = 31 * result + extras.hashCode()
        return result
    }
}

@Serializable
@Entity
data class DataPlan(
    @PrimaryKey
    val hashedSubscriberID: String,

    @ColumnInfo val encryptedSubscriberID: String,

    @ColumnInfo val simIndex: Int = -1,
    @ColumnInfo val carrierName: String = "",
    @ColumnInfo val configured: Boolean = false,

    @ColumnInfo val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo val startDate: Long = LocalDate.now().withDayOfMonth(1).atStartOfDay().toTimestamp(),
    @ColumnInfo val interval: TimeInterval = TimeInterval.MONTH,
    @ColumnInfo val intervalMultiplier: Int = 1, // Intended only for use when TimeInterval.DAY. Otherwise should be ignored.
    @ColumnInfo val recurring: Boolean = false,

    @ColumnInfo val excludedApps: List<Int> = listOf(),

    @ColumnInfo val notification: Boolean = false,
    @ColumnInfo val liveNotification: Boolean = false,

    @ColumnInfo val budgetWarning: Boolean = false,
    @ColumnInfo val safetyWarning: Boolean = false,

    @ColumnInfo val lastSafetyState: Int = -1,
    @ColumnInfo val budgetOvershotNotified: Boolean = false,

    @ColumnInfo val mainDataSize: DataSize = DataSize(0),
    @ColumnInfo val mainDataSizeUnit: DataSizeUnit = DataSizeUnit.GB,
    @ColumnInfo val mainDataUsed: Long = 0,
    @ColumnInfo val mainStartStamp: Long = startDate,
    @ColumnInfo val mainExpiryStamp: Long = Long.MAX_VALUE,

    @ColumnInfo val extras: List<DataPlanExtra> = listOf(),
    @ColumnInfo val lastUpdateStamp: Long = 0,
    /**
     * Customization
     */
    @ColumnInfo val uiBackground: Int = if (simIndex != -1) simIndex + 1 else 0,
    @ColumnInfo val uiColor: Int = 0,
    @ColumnInfo val note: String = "",
    @ColumnInfo(defaultValue = "0") val manualActivation: Boolean = false,
    @ColumnInfo(defaultValue = "0") val endedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val pauseExpiryOnWeekends: Boolean = false,
) {
    init {
        require(intervalMultiplier > 0) {
            "intervalMultiplier must be positive, got $intervalMultiplier"
        }
    }

    @get:Ignore
    val decryptedID: String? by lazy {
        val decrypted = CryptoManager.decrypt(encryptedSubscriberID)
        if (decrypted == NULL_SUBSCRIBER) null else decrypted
    }

    fun getRemainingDuration(): Duration {
        if (manualActivation && startDate == 0L) return Duration.ZERO
        val now = LocalDateTime.now()
        val startDate = getStartDate(true)
        return Duration.between(now, startDate)
    }

    fun resetString(context: Context): String {
        if (manualActivation && startDate == 0L) return context.getString(R.string.plan_waiting_activation)
        val remaining = getRemainingDuration()
        if (manualActivation && remaining <= Duration.ZERO) return context.getString(R.string.plan_expired)
        val daysResource = if (manualActivation) R.plurals.plan_expires_days else R.plurals.resets_in_days
        val hoursResource = if (manualActivation) R.plurals.plan_expires_hours else R.plurals.resets_in_hours
        val minutes = remaining.toMinutes().coerceAtLeast(0L)
        val minutesInHour = 60L
        val minutesInDay = 24 * minutesInHour

        return if (minutes < minutesInDay) {
            val hours = ((minutes + minutesInHour - 1) / minutesInHour).coerceAtLeast(1L)
            if (hours >= 24) {
                context.resources.getQuantityString(daysResource, 1, 1)
            } else {
                context.resources.getQuantityString(hoursResource, hours.toInt(), hours)
            }
        } else {
            val days = ((minutes + minutesInDay - 1) / minutesInDay).toInt()
            context.resources.getQuantityString(daysResource, days, days)
        }
    }

    fun isMainActive(at: Long = System.currentTimeMillis()): Boolean =
        !manualActivation || (startDate != 0L && at >= startDate && at < manualExpiry())

    internal fun canStartPackageAt(startedAt: Long, now: Long = System.currentTimeMillis()): Boolean {
        return startedAt in 1L..now &&
            copy(startDate = startedAt, endedAt = 0L).isMainActive(now) &&
            (startedAt >= lastUpdateStamp || extras.none {
                it.startStamp < lastUpdateStamp && it.expiryStamp > startedAt
            })
    }

    private fun manualExpiry(): Long {
        val scheduledExpiry = if (pauseExpiryOnWeekends && interval == TimeInterval.DAY) {
            fromTimestamp(startDate).plusWeekdayDuration(intervalMultiplier).toTimestamp()
        } else {
            calculateNextReset(startDate)
        }
        return if (endedAt > startDate) minOf(scheduledExpiry, endedAt) else scheduledExpiry
    }

    fun getStartDate(next: Boolean = false): LocalDateTime {
        if (manualActivation) return fromTimestamp(if (next && startDate != 0L) manualExpiry() else startDate)
        val now = LocalDateTime.now()
        val startDateTime = fromTimestamp(startDate)
        return when (interval) {
            TimeInterval.MONTH -> {
                val monthsBetween = ChronoUnit.MONTHS.between(startDateTime, now)
                var currentPeriodStart = startDateTime.plusMonths(monthsBetween)
                if (currentPeriodStart > now) {
                    currentPeriodStart = currentPeriodStart.minusMonths(1)
                }
                if (next) currentPeriodStart.plusMonths(1) else currentPeriodStart
            }
            TimeInterval.DAY -> {
                val daysBetween = ChronoUnit.DAYS.between(startDateTime, now)
                val periodsBetween = daysBetween / intervalMultiplier
                var currentPeriodStart = startDateTime.plusDays(periodsBetween * intervalMultiplier)
                if (currentPeriodStart > now) {
                    currentPeriodStart = currentPeriodStart.minusDays(intervalMultiplier.toLong())
                }
                if (next) currentPeriodStart.plusDays(intervalMultiplier.toLong()) else currentPeriodStart
            }
        }
    }

    private fun calculateNextReset(from: Long): Long {
        val date = fromTimestamp(from)
        return when (interval) {
            TimeInterval.MONTH -> date.plusMonths(1).toTimestamp()
            TimeInterval.DAY -> date.plusDays(intervalMultiplier.toLong()).toTimestamp()
        }
    }

    suspend fun updateUsage(networkUsageManager: NetworkUsageManager): DataPlan = withContext(Dispatchers.Default) {
        computeUpdatedPlan(networkUsageManager)
    }

    suspend fun updateUsageAndSnapshot(networkUsageManager: NetworkUsageManager): Pair<DataPlan, DataPlanSnapshot> {
        val updatedPlan = updateUsage(networkUsageManager)
        return updatedPlan to updatedPlan.buildSnapshot(networkUsageManager)
    }

    suspend fun getUsageSnapshot(networkUsageManager: NetworkUsageManager): DataPlanSnapshot =
        updateUsageAndSnapshot(networkUsageManager).second

    private suspend fun computeUpdatedPlan(networkUsageManager: NetworkUsageManager): DataPlan {
        var plan = this
        val now = LocalDateTime.now().toTimestamp()

        val currentStart = if (manualActivation) startDate else getStartDate(false).toTimestamp()
        val currentEnd = getStartDate(true).toTimestamp().takeUnless {
            manualActivation && startDate == 0L
        } ?: 0L
        if (manualActivation) {
            val firstExtra = extras.minOfOrNull { it.startStamp } ?: now
            val firstUsage = if (startDate == 0L) firstExtra else minOf(firstExtra, startDate)
            plan = plan.copy(
                mainStartStamp = startDate,
                mainExpiryStamp = currentEnd,
                lastUpdateStamp = lastUpdateStamp.takeIf { it != 0L } ?: firstUsage.coerceAtMost(now)
            )
            if (plan.lastUpdateStamp >= now) return plan.markExpiredExtras(now)
            val lastExtraExpiry = extras.maxOfOrNull { it.expiryStamp } ?: 0L
            if (plan.lastUpdateStamp >= maxOf(currentEnd, lastExtraExpiry)) {
                return plan.markExpiredExtras(now).copy(lastUpdateStamp = now)
            }
        }

        if (plan.lastUpdateStamp == 0L) {
            plan = plan.copy(lastUpdateStamp = currentStart)
        }

        if (plan.mainExpiryStamp == Long.MAX_VALUE || plan.mainExpiryStamp == 0L) {
            plan = plan.copy(mainStartStamp = currentStart, mainExpiryStamp = currentEnd)
        }

        var bestEnd = plan.lastUpdateStamp
        networkUsageManager.queryDetails(
            DataType.Mobile.queryIndex!!, plan.decryptedID, plan.lastUpdateStamp, now
        ).use { usageBuckets ->
            while (usageBuckets.hasNextBucket()) {
                val bucket = NetworkStats.Bucket()
                usageBuckets.getNextBucket(bucket)
                if (bucket.endTimeStamp > now) {
                    bestEnd = maxOf(bestEnd, bucket.startTimeStamp)
                    break
                }
                bestEnd = maxOf(bestEnd, bucket.endTimeStamp)
            }
        }

        val timelineEnd = if (manualActivation || extras.any { it.weekendBonus }) {
            bestEnd
        } else {
            maxOf(bestEnd, currentStart)
        }

        if (timelineEnd > plan.lastUpdateStamp) {
            plan = plan.processUsageRange(networkUsageManager, plan.lastUpdateStamp, timelineEnd)
            plan = plan.copy(lastUpdateStamp = timelineEnd)
        }

        // A partial Android stats bucket can still contain usage before an extra expired.
        val settledExpiryCutoff = if (manualActivation || extras.any { it.weekendBonus }) bestEnd else now
        return plan.markExpiredExtras(settledExpiryCutoff)
    }

    private suspend fun processUsageRange(
        networkUsageManager: NetworkUsageManager,
        start: Long,
        end: Long,
    ): DataPlan {
        val stamps = mutableSetOf(start, end)
        for (extra in extras) {
            if (!extra.expired) {
                if (extra.startStamp > start && extra.startStamp < end) stamps.add(extra.startStamp)
                if (extra.expiryStamp > start && extra.expiryStamp < end) stamps.add(extra.expiryStamp)
            }
        }
        if (manualActivation) {
            if (mainStartStamp > start && mainStartStamp < end) stamps.add(mainStartStamp)
            if (mainExpiryStamp > start && mainExpiryStamp < end) stamps.add(mainExpiryStamp)
        } else {
            var nextReset = mainExpiryStamp
            while (nextReset in start..end) {
                stamps.add(nextReset)
                nextReset = calculateNextReset(nextReset)
            }
        }

        var plan = this
        for ((from, to) in stamps.sorted().zipWithNext()) {
            plan = plan.processInterval(networkUsageManager, from, to)
        }
        return plan
    }

    private fun markExpiredExtras(now: Long): DataPlan = copy(
        extras = extras.map { extra ->
            if (!extra.expired && extra.expiryStamp <= now) {
                extra.copy(expired = true)
            } else {
                extra
            }
        }
    )

    private suspend fun buildSnapshot(networkUsageManager: NetworkUsageManager): DataPlanSnapshot {
        val now = LocalDateTime.now().toTimestamp()
        val tomorrow = LocalDate.now().plusDays(1).atStartOfDay().toTimestamp()
        if (manualActivation || extras.any { it.weekendBonus }) {
            val preview = if (now > lastUpdateStamp && lastUpdateStamp != 0L) {
                processUsageRange(networkUsageManager, lastUpdateStamp, now)
            } else {
                this
            }.markExpiredExtras(now)
            return DataPlanSnapshot(preview.mainDataUsed, mainDataSizeUnit, preview.extras, now)
        }

        var mainUsed = mainDataUsed
        val snapshotExtras = extras.toMutableList()

        if (now > lastUpdateStamp) {
            val volatileUsage = getFilteredUsage(networkUsageManager, lastUpdateStamp, tomorrow, decryptedID)

            var usageToDistribute = volatileUsage

            val activeIndices = snapshotExtras.indices.filter { idx ->
                val extra = snapshotExtras[idx]
                extra.startStamp <= lastUpdateStamp && extra.expiryStamp >= now
            }.sortedBy { snapshotExtras[it].expiryStamp }

            for (idx in activeIndices) {
                val extra = snapshotExtras[idx]
                val used = min(extra.dataRemaining, usageToDistribute)
                usageToDistribute -= used
                snapshotExtras[idx] = extra.copy(dataUsed = extra.dataUsed + used)
            }
            mainUsed += usageToDistribute
        }

        return DataPlanSnapshot(
            mainDataUsed = mainUsed,
            mainDataSizeUnit = mainDataSizeUnit,
            extras = snapshotExtras,
            computedAt = now
        )
    }

    private suspend fun processInterval(networkUsageManager: NetworkUsageManager, start: Long, end: Long): DataPlan {
        var plan = this
        var currentStart = start
        while (!manualActivation && (end > plan.mainExpiryStamp || (currentStart < plan.mainExpiryStamp && end == plan.mainExpiryStamp))) {
            val usageBeforeReset = plan.getChargeableUsage(networkUsageManager, currentStart, plan.mainExpiryStamp)
            plan = plan.distributeUsage(usageBeforeReset, currentStart, plan.mainExpiryStamp)

            val nextExpiry = plan.calculateNextReset(plan.mainExpiryStamp)
            if (plan.recurring) {
                val remaining = plan.mainDataSize.byteValue - plan.mainDataUsed
                if (remaining > 0) {
                    plan = plan.copy(
                        extras = plan.extras + DataPlanExtra(
                            dataAmount = DataSize(remaining),
                            unit = plan.mainDataSizeUnit,
                            startStamp = plan.mainExpiryStamp,
                            expiryStamp = nextExpiry
                        )
                    )
                }
            }
            plan = plan.copy(
                extras = plan.extras.filter { it.weekendBonus || it.expiryStamp > plan.mainExpiryStamp },
                mainDataUsed = 0,
                mainStartStamp = plan.mainExpiryStamp,
                mainExpiryStamp = nextExpiry
            )
            currentStart = plan.mainStartStamp
        }

        if (end > currentStart) {
            val usage = plan.getChargeableUsage(networkUsageManager, currentStart, end)
            plan = plan.distributeUsage(usage, currentStart, end)
        }
        return plan
    }

    private fun distributeUsage(usage: Long, start: Long, end: Long): DataPlan {
        var usageToDistribute = usage

        val updatedExtras = extras.toMutableList()
        val activeIndices = updatedExtras.indices.filter { idx ->
            val extra = updatedExtras[idx]
            extra.startStamp <= start && extra.expiryStamp >= end &&
                (!extra.expired || !manualActivation)
        }.sortedWith(compareByDescending<Int> { updatedExtras[it].weekendBonus }
            .thenBy { updatedExtras[it].expiryStamp })

        for (idx in activeIndices) {
            val extra = updatedExtras[idx]
            val used = min(extra.dataRemaining, usageToDistribute)
            usageToDistribute -= used
            updatedExtras[idx] = extra.copy(dataUsed = extra.dataUsed + used)
        }
        return copy(
            mainDataUsed = if (isMainActive(start)) mainDataUsed + usageToDistribute else mainDataUsed,
            extras = updatedExtras
        )
    }

    private suspend fun getChargeableUsage(
        networkUsageManager: NetworkUsageManager, start: Long, end: Long,
    ): Long {
        if (end <= start) return 0L
        if (!isMainActive(start) && extras.none { !it.expired && it.startStamp <= start && it.expiryStamp >= end }) {
            return 0L
        }
        return getFilteredUsage(networkUsageManager, start, end, decryptedID)
    }

    private suspend fun getFilteredUsage(networkUsageManager: NetworkUsageManager, start: Long, end: Long, id: String?): Long {
        val usageData = networkUsageManager.getNetworkDataForType(start, end, id, DataType.Mobile)
        return usageData.filter { !excludedApps.contains(it.uid) }.sumOf { it.total }
    }

    companion object {
        const val NULL_SUBSCRIBER = "__shizuku_disabled_sim_fallback__"
    }
}
