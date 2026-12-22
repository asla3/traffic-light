package com.leekleak.trafficlight.services.notifications

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.leekleak.trafficlight.MainActivity
import com.leekleak.core.R
import com.leekleak.trafficlight.database.AppPreferenceRepo
import com.leekleak.trafficlight.model.DataPlanManager
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.simIconRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
        val now = System.currentTimeMillis()
        val bonus = if (dataPlan.isMainActive(now)) null else snapshot.activeWeekendBonus(now)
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
                if (dataPlan.manualActivation && !dataPlan.isMainActive(now)) {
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
        .setContentIntent(
            PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }, PendingIntent.FLAG_IMMUTABLE
            )
        )

    private fun updateBaseNotification() {
        notificationBuilder = buildForChannel(NOTIFICATION_CHANNEL_ID)

        notification = notificationBuilder.build()
    }

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "PlanNotification"
    }
}
