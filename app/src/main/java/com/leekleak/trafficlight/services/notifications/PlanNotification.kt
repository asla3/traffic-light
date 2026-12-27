package com.leekleak.trafficlight.services.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import com.leekleak.core.R
import com.leekleak.trafficlight.database.AppPreferenceRepo
import com.leekleak.trafficlight.model.DataPlanManager
import com.leekleak.trafficlight.ui.navigation.planPendingIntent
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.simIconRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration.Companion.seconds
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

class PlanNotification(
    serviceScope: CoroutineScope,
    context: Context,
    notificationManager: NotificationManager,
    notificationId: Int,
    val hashedSubscriberID: String,
    private val dataPlanManager: DataPlanManager,
    private val appPreferenceRepo: AppPreferenceRepo,
) : PersistentNotification(serviceScope, context, notificationManager, notificationId) {

    private var sizeMetric = false

    init {
        scope.launch {
            appPreferenceRepo.sizeMetric.collect { sizeMetric = it; updateNotification() }
        }
        updateBaseNotification()
        scope.launch {
            PackageAlerts.boundaries.collect { updateNotification() }
        }
        scope.launch {
            dataPlanManager.activePlans.map { plans ->
                plans.firstOrNull { it.hashedSubscriberID == hashedSubscriberID }
                    ?.extras?.filter { it.weekendBonus }?.map { it.startStamp to it.expiryStamp }.orEmpty()
            }.distinctUntilChanged().collectLatest { windows ->
                updateNotification()
                for (boundary in windows.flatMap { listOf(it.first, it.second) }.distinct().sorted()) {
                    val wait = boundary - System.currentTimeMillis()
                    if (wait > 0) {
                        delay(wait)
                        updateNotification()
                    }
                }
            }
        }
    }


    override fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (true) {
                updateNotification()
                delay(5.seconds)
            }
        }

    }

    override fun screenStateChange(on: Boolean) {
        if (on) start()
        else job?.cancel()
    }

    private suspend fun updateNotification() {
        val dataPlan = dataPlanManager.getPlan(hashedSubscriberID) ?: return
        val snapshot = dataPlanManager.getSnapshot(dataPlan)
            ?: dataPlanManager.snapshots.value[hashedSubscriberID]
            ?: com.leekleak.trafficlight.database.DataPlanSnapshot(dataPlan.mainDataUsed, dataPlan.mainDataSizeUnit, dataPlan.extras)
        val now = System.currentTimeMillis()
        val bonus = dataPlan.extras.firstOrNull { it.weekendBonus && !it.expired && now in it.startStamp until it.expiryStamp }
            ?.let { scheduled -> snapshot.extras.find { it.id == scheduled.id } ?: scheduled }
        val dataSize = DataSize(bonus?.dataUsed ?: snapshot.mainDataUsed)
        val dataSizeMax = bonus?.dataAmount ?: dataPlan.mainDataSize
        val metric = bonus != null || sizeMetric
        val status = if (bonus == null) {
            dataPlan.resetString(context)
        } else {
            val expiry = Instant.ofEpochMilli(bonus.expiryStamp).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))
            context.getString(R.string.plan_bonus_notification_expiry, expiry)
        }
        val progress = if (dataSizeMax.byteValue != 0L) dataSize.byteValue.toDouble() / dataSizeMax.byteValue.toDouble() else 0.0

        val data = dataSize.toString(metric = metric)
        val speed = data.substringBefore(" ")
        val unit = data.substringAfter(" ")
        val maxString = if (dataSizeMax.byteValue != 0L) "/${dataSizeMax.toString(metric = metric)}" else ""
        notification =
            (
                if (dataPlan.liveNotification) {
                    buildForChannel(NOTIFICATION_CHANNEL_ID, promoted = true)
                } else {
                    buildForChannel(NOTIFICATION_CHANNEL_ID)
                }
            )
            .apply {
                if (dataPlan.manualActivation && !dataPlan.isMainActive(now) && bonus == null) {
                    addAction(0, context.getString(R.string.package_now), PackageAlerts.startIntent(context, dataPlan))
                }
                if (!dataPlan.liveNotification) {
                    setSmallIcon(notificationIconHelper.createIcon(speed, unit))
                    setShowWhen(false)
                    setWhen(System.currentTimeMillis() + DECADE)
                }
                else  {
                    setSmallIcon(simIconRes(dataPlan.simIndex))
                    setShortCriticalText(dataSize.toString(metric = metric))
                }
                if (dataSizeMax.byteValue != 0L) {
                    setProgress(100, (progress * 100).toInt().coerceIn(0, 100), false)
                } else {
                    setProgress(0, 0, false)
                }
            }
            .setContentTitle("${dataSize.toString(metric = metric)}$maxString")
            .setContentText(status)
            .build()
        notifySafely(notificationId, notification)
    }

    private fun buildForChannel(
        channel: String,
        promoted: Boolean = false
    ): NotificationCompat.Builder = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.notification)
        .setContentTitle(context.getString(R.string.app_name_short))
        .setOngoing(true)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setRequestPromotedOngoing(promoted)
        .setSilent(true)
        .setLocalOnly(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(planPendingIntent(context, hashedSubscriberID))

    private fun updateBaseNotification() {
        notificationBuilder = buildForChannel(NOTIFICATION_CHANNEL_ID)

        notification = notificationBuilder.build()
    }

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "PlanNotification"
    }
}
