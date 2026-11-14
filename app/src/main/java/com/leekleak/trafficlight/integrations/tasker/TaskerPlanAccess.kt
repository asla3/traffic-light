package com.leekleak.trafficlight.integrations.tasker

import android.content.Context
import java.util.UUID

internal class TaskerPlanAccess(context: Context) {
    private val preferences = context.getSharedPreferences("tasker_plan_access", Context.MODE_PRIVATE)

    fun tokenFor(subscriber: String): String? = preferences.getString(subscriber, null)

    fun enable(subscriber: String): String = tokenFor(subscriber) ?: UUID.randomUUID().toString().also {
        preferences.edit().putString(subscriber, it).apply()
    }

    fun disable(subscriber: String) {
        preferences.edit().remove(subscriber).apply()
    }

    fun subscriberFor(token: String): String? =
        preferences.all.entries.singleOrNull { it.value == token }?.key
}
