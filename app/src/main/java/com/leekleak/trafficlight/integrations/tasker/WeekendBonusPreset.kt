package com.leekleak.trafficlight.integrations.tasker

import android.content.Context
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.DataSizeUnit
import com.leekleak.trafficlight.database.DataPlanExtra
import java.time.Duration

internal data class WeekendBonusPreset(
    val megabytes: Int = 1500,
    val hours: Int = 48,
) {
    init {
        require(megabytes > 0 && hours > 0)
    }

    fun activate(start: Long, receivedAt: Long): DataPlanExtra? {
        val duration = Duration.ofHours(hours.toLong()).toMillis()
        if (start <= 0 || start > Long.MAX_VALUE - duration) return null
        val expiry = start + duration
        if (expiry <= receivedAt) return null
        return DataPlanExtra(
            dataAmount = DataSize(megabytes * 1_000_000L),
            unit = DataSizeUnit.MB,
            startStamp = start,
            expiryStamp = expiry,
            weekendBonus = true,
        )
    }
}

internal class WeekendBonusPresets(context: Context) {
    private val preferences = context.getSharedPreferences("weekend_bonus_presets", Context.MODE_PRIVATE)

    fun load(subscriber: String): WeekendBonusPreset = WeekendBonusPreset(
        megabytes = preferences.getInt("$subscriber.megabytes", 1500),
        hours = preferences.getInt("$subscriber.hours", 48),
    )

    fun save(subscriber: String, preset: WeekendBonusPreset) {
        preferences.edit()
            .putInt("$subscriber.megabytes", preset.megabytes)
            .putInt("$subscriber.hours", preset.hours)
            .apply()
    }
}
