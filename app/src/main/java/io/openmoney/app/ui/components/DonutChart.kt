package io.openmoney.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

data class DonutSlice(
    val id: Long,
    val label: String,
    val value: Double,
    val color: Color
) {
    constructor(id: Long, label: String, value: Float, color: Color) : this(id, label, value.toDouble(), color)
}

/**
 * Signature 1Money-style donut chart showing proportional spending/income
 * with central summary text. Uses Double ratios to preserve precision above 2^24.
 */
@Composable
fun DonutChart(
    slices: List<DonutSlice>,
    centerTitle: String,
    centerAmount: String,
    centerAmountColor: Color = MaterialTheme.colorScheme.onSurface,
    size: Dp = 176.dp,
    strokeWidth: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val positiveSlices = slices.filter { it.value.isFinite() && it.value > 0.0 }
    val total = positiveSlices.sumOf { it.value }
    val a11ySummary = if (total > 0.0 && positiveSlices.isNotEmpty()) {
        val topSlices = positiveSlices.take(3).joinToString(", ") { s ->
            val pct = ((s.value / total) * 100.0).roundToInt()
            "${s.label} $pct%"
        }
        "$centerTitle: $centerAmount. $topSlices"
    } else {
        "$centerTitle: $centerAmount"
    }
    val innerMaxWidth = (size - strokeWidth * 2 - 12.dp).coerceAtLeast(48.dp)

    Box(
        modifier = modifier
            .size(size)
            .semantics(mergeDescendants = true) {
                contentDescription = a11ySummary
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = strokeWidth.toPx()
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            val topLeft = Offset(strokePx / 2f, strokePx / 2f)

            if (total <= 0.0 || positiveSlices.isEmpty()) {
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx)
                )
            } else {
                var startAngle = -90f
                val gap = if (positiveSlices.size > 1) 2f else 0f
                for (slice in positiveSlices) {
                    val sweep = ((slice.value / total) * 360.0).toFloat()
                    if (sweep > 0.5f) {
                        drawArc(
                            color = slice.color,
                            startAngle = startAngle + gap / 2f,
                            sweepAngle = (sweep - gap).coerceAtLeast(1f),
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                        )
                    }
                    startAngle += sweep
                }
            }
        }

        Column(
            modifier = Modifier.widthIn(max = innerMaxWidth),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = centerTitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = centerAmount,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = centerAmountColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
