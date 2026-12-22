package com.leekleak.trafficlight.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leekleak.core.R
import com.leekleak.trafficlight.database.DataPlanExtra
import com.leekleak.core.ui.theme.LocalSizeMetric
import com.leekleak.core.ui.theme.googleSans
import com.leekleak.core.util.DataSize
import com.leekleak.core.util.fromTimestamp
import java.text.DecimalFormat
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.max
import kotlin.math.min

@Composable
fun ExtraGraph(
    modifier: Modifier = Modifier,
    extra: DataPlanExtra,
    showOnlyMax: Boolean = false,
    shape: Shape = MaterialTheme.shapes.medium,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val onBackgroundColor = MaterialTheme.colorScheme.onSurface

    val maximum: Long = extra.dataAmount.byteValue
    val used: Long = extra.dataUsed
    val expirationDate = fromTimestamp(extra.expiryStamp)

    val textMeasurer = rememberTextMeasurer()
    val font1 = remember { googleSans(weight = 600f, width = 40f) }
    val font2 = remember { googleSans() }

    val safeMax = remember(maximum) { max(maximum, 1).toFloat() }

    val metric = LocalSizeMetric.current || extra.weekendBonus
    val formatter = remember { DecimalFormat("0.#") }
    val usage = formatter.format(DataSize(used).getAsUnit(extra.unit, metric))
    val allowance = formatter.format(extra.dataAmount.getAsUnit(extra.unit, metric))
    val label = if (extra.weekendBonus) stringResource(R.string.plan_weekend_bonus) else null
    val expiry = stringResource(
        R.string.plan_extra_expires_at,
        expirationDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
        expirationDate.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)),
    )
    val stringAnnotated = remember(usage, allowance, extra.unit, showOnlyMax, label, expiry) {
        buildAnnotatedString {
            if (label != null) {
                withStyle(style = SpanStyle(fontFamily = font2, fontSize = 14.sp)) { appendLine(label) }
            }
            if (extra.weekendBonus) {
                withStyle(style = SpanStyle(fontFamily = font1, fontSize = 24.sp)) {
                    appendLine(if (showOnlyMax) "$allowance ${extra.unit}" else "$usage / $allowance ${extra.unit}")
                }
            } else if (!showOnlyMax) {
                withStyle(style = SpanStyle(fontFamily = font1, fontSize = 46.sp)) {
                    append(usage)
                }
                withStyle(style = SpanStyle(fontFamily = font1, fontSize = 36.sp)) {
                    appendLine("/$allowance${extra.unit}")
                }
            } else {
                withStyle(style = SpanStyle(fontFamily = font1, fontSize = 46.sp)) {
                    appendLine("$allowance${extra.unit}")
                }
            }
            withStyle(style = SpanStyle(fontFamily = font2, fontSize = 14.sp)) { append(expiry) }
        }
    }

    Canvas(modifier = modifier
        .height(128.dp)
        .clip(shape)
    ) {
        if (!showOnlyMax) {
            val width = used.toFloat() / safeMax * size.width
            if (used != 0L) {
                drawRect(
                    color = primaryColor,
                    size = Size(width - min(width, 0.5.dp.toPx()), size.height)
                )
            }
        }

        val textMeasure = textMeasurer.measure(
            stringAnnotated,
            TextStyle(
                textAlign = TextAlign.Center
            )
        )
        val point = used.toFloat() / safeMax - (size.width - textMeasure.size.width) / size.width / 2f
        val brush = Brush.horizontalGradient(
            0f to onPrimaryColor,
            point to onPrimaryColor,
            point to onBackgroundColor,
            1f to onBackgroundColor,
            startX = 0f,
            endX = size.width
        )
        drawText(
            topLeft = Offset((size.width - textMeasure.size.width) / 2, (size.height - textMeasure.size.height) / 2),
            textLayoutResult = textMeasure,
            brush = brush,
        )
    }
}
