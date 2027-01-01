package com.leekleak.trafficlight.ui.plans

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leekleak.core.R
import com.leekleak.core.ui.theme.LocalSizeMetric
import com.leekleak.core.ui.theme.carrierFont
import com.leekleak.core.ui.theme.googleSansEmphasized
import com.leekleak.core.ui.theme.googleSansPlan
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.simIconRes
import com.leekleak.trafficlight.database.DataPlan
import com.leekleak.trafficlight.database.DataPlanSnapshot
import com.leekleak.trafficlight.ui.theme.backgrounds
import java.text.DecimalFormat

@Composable
fun DataPlanCard(
    plan: DataPlan,
    planSnapshot: DataPlanSnapshot?,
    selected: Boolean = true,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current

    BoxBackground(
        dataPlan = plan,
        selected = selected,
        onClick = {
            if (!selected) {
                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            }
            onClick()
        }
    ) {
        AnimatedContent(
            targetState = planSnapshot,
            modifier = Modifier.fillMaxSize()
        ) {
            Box(Modifier.fillMaxSize()) {
                if (it != null) {
                    if (plan.configured) ConfiguredDataPlanContent(plan, it)
                    else UnconfiguredDataPlanContent(it)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.UnconfiguredDataPlanContent(planSnapshot: DataPlanSnapshot) {
    val fontPlan = remember { googleSansPlan() }
    val fontSubtitle = remember { googleSansEmphasized() }

    val metric = LocalSizeMetric.current
    val formatter = remember { DecimalFormat("0.##") }
    Box(Modifier.align(Alignment.Center)) {
        val usage = DataSize(planSnapshot.mainDataUsed).getAsUnit(
            planSnapshot.mainDataSizeUnit,
            metric
        )
        Text(
            textAlign = TextAlign.Center,
            text = buildAnnotatedString {
                withStyle(
                    style = SpanStyle(
                        fontSize = 64.sp,
                        fontFamily = fontPlan
                    )
                ) {
                    append(formatter.format(usage))
                }
                withStyle(
                    style = SpanStyle(
                        fontSize = 36.sp,
                        fontFamily = fontPlan
                    )
                ) {
                    appendLine(planSnapshot.mainDataSizeUnit.name)
                }
                withStyle(
                    style = SpanStyle(
                        fontSize = 18.sp,
                        fontFamily = fontSubtitle
                    )
                ) {
                    append(stringResource(R.string.this_month))
                }
            }
        )
    }
}

@Composable
private fun BoxBackground(
    dataPlan: DataPlan,
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val fontFamilyCarrier = remember { carrierFont() }
    val background = backgrounds.getOrNull(dataPlan.uiBackground)
    val borderColor = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
    Box (modifier = Modifier
        .fillMaxWidth()
        .height(200.dp)
        .background(MaterialTheme.colorScheme.surface)
        .clip(MaterialTheme.shapes.large)
        .clickable { onClick() }
        .border(1.5.dp, borderColor, MaterialTheme.shapes.large)
        .padding(8.dp)
    ) {
        background?.let { background ->
            Image(
                modifier = Modifier
                    .matchParentSize()
                    .scale(1.2f),
                painter = painterResource(background),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primaryContainer)
            )
        }
        Row {
            Icon(
                painterResource(simIconRes(dataPlan.simIndex)),
                contentDescription = stringResource(R.string.sim_card)
            )
            Text(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                text = dataPlan.carrierName,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                fontFamily = fontFamilyCarrier,
                textAlign = TextAlign.End
            )
        }
        content()
    }
}

@Composable
private fun BoxScope.ConfiguredDataPlanContent(plan: DataPlan, planSnapshot: DataPlanSnapshot) {
    val context = LocalContext.current
    val fontPlan = remember { googleSansPlan() }
    val fontSubtitle = remember { googleSansEmphasized() }
    val bonus = "/bonus/" in plan.hashedSubscriberID
    val usageDataSize = remember(planSnapshot) { DataSize(planSnapshot.mainDataUsed) }
    val metric = LocalSizeMetric.current
    val formatter = remember { DecimalFormat("0.##") }
    // Carrier presets use decimal MB, independent of the device's binary display preference.
    val limit = plan.mainDataSize.byteValue
    val useGb = bonus && limit >= 1_000_000_000L
    val unit = if (bonus) (if (useGb) "GB" else "MB") else plan.mainDataSizeUnit.name
    fun display(size: DataSize, used: Boolean): String {
        if (!bonus) return formatter.format(size.getAsUnit(plan.mainDataSizeUnit, metric))
        val value = java.math.BigDecimal.valueOf(size.byteValue, if (useGb) 9 else 6)
        val digits = if (useGb) 2 else 1
        val compact = value.setScale(digits, java.math.RoundingMode.DOWN)
        if (size.byteValue > 0 && compact.signum() == 0) return if (useGb) "<0.01" else "<0.1"
        return formatter.format(if (used) compact else value)
    }
    val data = display(plan.mainDataSize, false)
    val usedText = display(usageDataSize, true)

    Box (Modifier.align(Alignment.Center)) {
        Text(
            fontFamily = fontPlan,
            textAlign = TextAlign.Center,
            text = buildAnnotatedString {
                withStyle(style = SpanStyle(fontSize = if (bonus && usedText.length >= 4) 48.sp else 64.sp)) {
                    append(usedText)
                }
                withStyle(style = SpanStyle(fontSize = if (bonus) 30.sp else 36.sp)) {
                    if (plan.mainDataSize.byteValue != 0L) {
                        appendLine("/${data}${unit}")
                    } else {
                        appendLine(plan.mainDataSizeUnit.name)
                    }
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(8.dp)
            .height(48.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = plan.resetString(context),
            fontFamily = fontSubtitle
        )
        if (plan.mainDataSize.byteValue != 0L) {
            LinearWavyProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                progress = {
                    val totalMax = plan.mainDataSize.byteValue
                    if (totalMax == 0L) 0f
                    else (usageDataSize.byteValue / totalMax.toDouble()).toFloat().coerceIn(0f, 1f)
                },
            )
        }
    }
}
