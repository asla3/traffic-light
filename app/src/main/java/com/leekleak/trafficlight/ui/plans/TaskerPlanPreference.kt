package com.leekleak.trafficlight.ui.plans

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.leekleak.core.R
import com.leekleak.trafficlight.integrations.tasker.TaskerPlanAccess
import com.leekleak.core.ui.components.preference.Preference
import com.leekleak.core.ui.components.preference.SwitchPreference

@Composable
internal fun TaskerPlanPreference(subscriber: String) {
    val context = LocalContext.current
    val access = remember(context) { TaskerPlanAccess(context) }
    var token by remember(subscriber) { mutableStateOf(access.tokenFor(subscriber)) }
    val copyLabel = stringResource(R.string.plan_tasker_token)
    SwitchPreference(
        title = stringResource(R.string.plan_tasker_access),
        summary = stringResource(R.string.plan_tasker_access_description),
        value = token != null,
        onValueChanged = { enabled ->
            token = if (enabled) {
                access.enable(subscriber)
            } else {
                access.disable(subscriber)
                null
            }
        },
    )
    token?.let { value ->
        Preference(
            title = copyLabel,
            controls = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText(copyLabel, value).apply {
                        description.extras = android.os.PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    })
                }) {
                    Text(stringResource(R.string.plan_tasker_copy))
                }
            },
        )
    }
}
