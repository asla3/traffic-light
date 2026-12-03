package com.leekleak.trafficlight.ui.plans

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.leekleak.core.R
import com.leekleak.core.util.fromTimestamp
import com.leekleak.core.util.toTimestamp
import java.time.ZoneOffset

@Composable
internal fun PlanStartTime(
    selectedStart: Long?,
    onStartChange: (Long?) -> Unit,
) {
    var openedAt by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    val start = fromTimestamp(selectedStart ?: openedAt)
    val date = start.toLocalDate()
    val time = start.toLocalTime().withSecond(0).withNano(0)
    key(openedAt) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        val timePickerState = rememberTimePickerState(initialHour = time.hour, initialMinute = time.minute)

        DateAndTimePicker(
            selectedDate = date,
            selectedTime = time,
            datePickerState = datePickerState,
            timePickerState = timePickerState,
            onDateSelect = { onStartChange(it.atTime(time).toTimestamp()) },
            onTimeSelect = { onStartChange(date.atTime(it).toTimestamp()) },
        )
    }
    if (selectedStart == null) {
        Text(stringResource(R.string.plan_start_current_time))
    } else {
        TextButton(onClick = {
            openedAt = System.currentTimeMillis()
            onStartChange(null)
        }) {
            Text(stringResource(R.string.plan_use_current_time))
        }
    }
}
