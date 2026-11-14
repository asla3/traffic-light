package com.leekleak.trafficlight.database

import com.leekleak.core.util.fromTimestamp
import com.leekleak.core.util.toTimestamp
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

internal fun LocalDate.isWeekend(): Boolean =
    dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY

// Add the duration on the local calendar, consuming time only on weekdays.
internal fun LocalDateTime.plusWeekdayDuration(days: Int): LocalDateTime {
    var cursor = this
    var remaining = Duration.ofDays(days.toLong())
    while (true) {
        val midnight = cursor.toLocalDate().plusDays(1).atStartOfDay()
        if (!cursor.toLocalDate().isWeekend()) {
            val available = Duration.between(cursor, midnight)
            if (remaining <= available) return cursor.plus(remaining)
            remaining -= available
        }
        cursor = midnight
    }
}

internal fun weekendBoundaries(start: Long, end: Long): Sequence<Long> = sequence {
    var day = fromTimestamp(start).toLocalDate().plusDays(1)
    var midnight = day.atStartOfDay().toTimestamp()
    while (midnight < end) {
        if (day.isWeekend() != day.minusDays(1).isWeekend()) yield(midnight)
        day = day.plusDays(1)
        midnight = day.atStartOfDay().toTimestamp()
    }
}
