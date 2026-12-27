package com.leekleak.trafficlight.model

import com.leekleak.core.util.fromTimestamp
import com.leekleak.trafficlight.database.DataPlanExtra
import java.time.LocalDate
import java.time.Duration

data class BonusBudgetState(val bonusId: String, val budget: PlanBudget?)

/** Allocate only usage charged to this bonus; do not count main-plan traffic twice. */
internal fun bonusBudget(bonus: DataPlanExtra, usage: Map<LocalDate, Long>): PlanBudget {
    val limit = bonus.dataAmount.byteValue.coerceAtLeast(0)
    val expiry = fromTimestamp(bonus.expiryStamp)
    val start = fromTimestamp(bonus.startStamp)
    val total = bonus.dataUsed.coerceIn(0, limit)
    var remainingCharged = total
    // Charge earliest available traffic first; network stats can be approximate at boundaries.
    val daily = usage.toSortedMap().mapValues { (_, raw) ->
        raw.coerceIn(0, remainingCharged).also { remainingCharged -= it }
    }
    var remaining = (limit - remainingCharged).coerceAtLeast(0)
    return PlanBudget(daily.map { (date, used) ->
        val from = maxOf(start, date.atStartOfDay())
        val hours = Duration.between(from, expiry).toMillis().coerceAtLeast(1)
        val days = ((hours - 1) / 86_400_000 + 1).coerceAtLeast(1)
        DayBudget(date, remaining / days, used).also { remaining = (remaining - used).coerceAtLeast(0) }
    })
}
