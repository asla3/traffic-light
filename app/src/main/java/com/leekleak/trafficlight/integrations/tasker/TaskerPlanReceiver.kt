package com.leekleak.trafficlight.integrations.tasker

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.DataSizeUnit
import com.leekleak.trafficlight.database.DataPlanExtra
import com.leekleak.trafficlight.model.DataPlanManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.time.Instant
import java.time.format.DateTimeParseException

class TaskerPlanReceiver : BroadcastReceiver(), KoinComponent {
    private val applicationScope: CoroutineScope by inject()
    private val dataPlanManager: DataPlanManager by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != START_MAIN_PLAN && action != END_MAIN_PLAN && action != ADD_WEEKEND_BONUS) return
        if (isOrderedBroadcast) resultCode = Activity.RESULT_CANCELED

        val token = intent.getStringExtra("token") ?: return
        val subscriber = TaskerPlanAccess(context).subscriberFor(token) ?: return
        val receivedAt = System.currentTimeMillis()
        val request = when (action) {
            START_MAIN_PLAN, END_MAIN_PLAN -> {
                val timestamp = intent.getStringExtra("started_at") ?: return
                val start = parseTimestamp(timestamp) ?: return
                if (start <= 0L || start > receivedAt) return
                if (action == START_MAIN_PLAN) PlanRequest.Main(start) else PlanRequest.EndMain(start)
            }
            else -> {
                val extras = intent.extras
                if (extras?.containsKey("bytes") != true && extras?.containsKey("validity") != true) {
                    val timestamp = intent.getStringExtra("started_at") ?: return
                    val start = parseTimestamp(timestamp) ?: return
                    val bonus = WeekendBonusPresets(context).load(subscriber).activate(start, receivedAt) ?: return
                    PlanRequest.Bonus(bonus, useSavedPreset = true)
                } else {
                    val bonus = parseExplicitBonus(intent, receivedAt) ?: return
                    PlanRequest.Bonus(bonus)
                }
            }
        }

        val ordered = isOrderedBroadcast
        val pending = goAsync()
        applicationScope.launch {
            try {
                val accepted = when (request) {
                    is PlanRequest.EndMain -> dataPlanManager.endManualPlan(subscriber, request.start)
                    is PlanRequest.Main -> dataPlanManager.startManualPlanFromIntent(subscriber, request.start)
                    is PlanRequest.Bonus -> dataPlanManager.addWeekendBonusFromIntent(
                        subscriber, request.extra, request.useSavedPreset,
                    )
                }
                if (accepted && ordered) pending.resultCode = Activity.RESULT_OK
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Could not apply plan intent")
            } finally {
                pending.finish()
            }
        }
    }

    private fun parseExplicitBonus(intent: Intent, receivedAt: Long): DataPlanExtra? {
        val bytes = when (val value = intent.extras?.get("bytes")) {
            is String -> value.toLongOrNull()
            is Int -> value.toLong()
            is Long -> value
            else -> null
        } ?: return null
        val validity = intent.getStringExtra("validity") ?: return null
        if ('/' !in validity) return null
        val startText = validity.substringBefore('/')
        val start = if (startText.isEmpty()) receivedAt else parseTimestamp(startText) ?: return null
        val expiry = parseTimestamp(validity.substringAfter('/')) ?: return null
        if (bytes <= 0 || start <= 0L || expiry <= maxOf(start, receivedAt)) return null
        return DataPlanExtra(
            dataAmount = DataSize(bytes),
            unit = DataSizeUnit.MB,
            startStamp = start,
            expiryStamp = expiry,
            weekendBonus = true,
        )
    }

    private fun parseTimestamp(value: String): Long? {
        if (value.startsWith("ms_")) return value.removePrefix("ms_").toLongOrNull()
        return try {
            Instant.parse(value).toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
    }

    private sealed interface PlanRequest {
        data class Main(val start: Long) : PlanRequest
        data class EndMain(val start: Long) : PlanRequest
        data class Bonus(val extra: DataPlanExtra, val useSavedPreset: Boolean = false) : PlanRequest
    }

    companion object {
        private const val START_MAIN_PLAN = "com.leekleak.trafficlight.action.START_MAIN_PLAN"
        private const val END_MAIN_PLAN = "com.leekleak.trafficlight.action.END_MAIN_PLAN"
        private const val ADD_WEEKEND_BONUS = "com.leekleak.trafficlight.action.ADD_WEEKEND_BONUS"
    }
}
