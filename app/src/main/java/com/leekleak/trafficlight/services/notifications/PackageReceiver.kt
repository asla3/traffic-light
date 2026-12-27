package com.leekleak.trafficlight.services.notifications

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.leekleak.core.R
import com.leekleak.core.util.toTimestamp
import com.leekleak.trafficlight.ui.navigation.planPendingIntent
import com.leekleak.trafficlight.database.DataPlan
import com.leekleak.trafficlight.model.DataPlanManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

internal data class PackageEvent(val key: String, val time: Long, val bonus: Boolean)

internal fun DataPlan.expirations(): List<PackageEvent> = buildList {
    if (!configured || simIndex < 0) return@buildList
    if (manualActivation && startDate > 0 && endedAt == 0L) {
        add(PackageEvent("main/$hashedSubscriberID/$startDate", getStartDate(true).toTimestamp(), false))
    }
    for (extra in extras) if (extra.weekendBonus) {
        add(PackageEvent("bonus/$hashedSubscriberID/${extra.id}", extra.expiryStamp, true))
    }
}

internal object PackageAlerts {
    private val lock = Mutex()
    private val _boundaries = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val boundaries = _boundaries.asSharedFlow()
    fun signalBoundary() { _boundaries.tryEmit(Unit) }
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun observe(context: Context, scope: CoroutineScope, manager: DataPlanManager) {
        scope.launch(Dispatchers.IO) {
            manager.activePlans.collect {
                try {
                    reconcile(context, manager)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Scheduling package alerts failed")
                }
            }
        }
    }

    fun startIntent(context: Context, plan: DataPlan): PendingIntent {
        val intent = Intent(context, PackageReceiver::class.java)
            .setAction("start")
            .setData(Uri.Builder().scheme("trafficlight").authority("start")
                .appendPath(plan.hashedSubscriberID).appendPath(plan.startDate.toString()).build())
            .putExtra("subscriber", plan.hashedSubscriberID)
            .putExtra("start", plan.startDate)
        return PendingIntent.getBroadcast(context, 0, intent, FLAGS)
    }

    suspend fun reconcile(context: Context, manager: DataPlanManager) = lock.withLock {
        val plans = manager.getPlans()
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences("package_alerts", Context.MODE_PRIVATE)
        val since = prefs.getLong("since", now)
        val sent = prefs.getStringSet("sent", emptySet()).orEmpty().toMutableSet()
        val current = mutableSetOf<String>()
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val tick = PendingIntent.getBroadcast(context, 0, Intent(context, PackageReceiver::class.java), FLAGS)
        var next = Long.MAX_VALUE
        for (plan in plans) {
            val bonusActive = plan.extras.any { it.weekendBonus && !it.expired && now in it.startStamp until it.expiryStamp }
            // Wake at the activation boundary as well as expiry. Usage attribution is timestamp-based.
            for (bonus in plan.extras.filter { it.weekendBonus && !it.expired && it.startStamp > now }) {
                next = minOf(next, bonus.startStamp)
            }
            for (event in plan.expirations()) {
                current.add(event.key)
                if (event.time > now) {
                    next = minOf(next, event.time)
                    continue
                }
                if (event.time < since) continue
                if (event.key in sent && (event.bonus || !bonusActive)) continue
                // Remove a previously posted main expiry action when the bonus becomes active.
                if (event.key in sent && bonusActive) {
                    notifications.cancel(event.key, 1)
                    continue
                }
                if (!prefs.getBoolean("enabled/${plan.hashedSubscriberID}", true) ||
                    !notifications.areNotificationsEnabled()) {
                    sent.add(event.key)
                    continue
                }
                val title = if (event.bonus) R.string.bonus_ended else R.string.plan_expired
                val builder = NotificationCompat.Builder(context, WarningNotificationHelper.NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle(context.getString(title))
                    .setContentText(context.getString(R.string.plan_line, plan.carrierName, plan.simIndex + 1))
                    .setWhen(event.time)
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .setContentIntent(planPendingIntent(context, plan.hashedSubscriberID))
                if (!event.bonus && !bonusActive) builder.addAction(0, context.getString(R.string.package_now), startIntent(context, plan))
                notifications.notify(event.key, 1, builder.build())
                sent.add(event.key)
            }
        }
        for (key in sent - current) notifications.cancel(key, 1)
        prefs.edit().putLong("since", since).putStringSet("sent", sent.intersect(current)).commit()
        if (next == Long.MAX_VALUE) alarms.cancel(tick)
        else if (android.os.Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, tick)
        } else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, tick)
    }
}

class PackageReceiver : BroadcastReceiver(), KoinComponent {
    private val scope: CoroutineScope by inject()
    private val manager: DataPlanManager by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        scope.launch(Dispatchers.IO) {
            try {
                if (intent.action == "start") {
                    val subscriber = intent.getStringExtra("subscriber") ?: return@launch
                    manager.startManualPlan(subscriber, intent.getLongExtra("start", -1), null, inactiveOnly = true)
                }
                PackageAlerts.signalBoundary()
                manager.refresh()
                PackageAlerts.reconcile(context, manager)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Could not handle package notification")
            } finally {
                pending.finish()
            }
        }
    }
}
