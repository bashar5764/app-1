package io.openmoney.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.data.repository.TrendBucket
import io.openmoney.app.ui.theme.LocalFinanceColors

@Composable
fun IncomeExpenseBarChart(
    buckets: List<TrendBucket>,
    modifier: Modifier = Modifier
) {
    val financeColors = LocalFinanceColors.current
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val maxVal = buckets.maxOfOrNull { maxOf(it.incomeBaseMinor, it.expenseBaseMinor) }?.coerceAtLeast(1L) ?: 1L
    val incomeLabel = stringResource(R.string.income)
    val expenseLabel = stringResource(R.string.expense)
    val a11yDesc = "${stringResource(R.string.income_vs_expense)}: ${buckets.joinToString(", ") { it.label }}"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = a11yDesc }
    ) {
        // Accessible non-color-only legend
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(financeColors.income))
                Text(incomeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(financeColors.expense))
                Text(expenseLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .padding(vertical = 8.dp)
        ) {
            val h = size.height
            val w = size.width
            for (step in 0..2) {
                val y = h * step / 2f
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
            }
            if (buckets.isEmpty()) return@Canvas
            val groupWidth = w / buckets.size
            val barWidth = (groupWidth * 0.28f).coerceAtMost(24.dp.toPx())
            val gap = 4.dp.toPx()

            buckets.forEachIndexed { idx, bucket ->
                val centerX = idx * groupWidth + groupWidth / 2f
                val incHeight = ((bucket.incomeBaseMinor.coerceAtLeast(0L).toDouble() / maxVal.toDouble()) * h).toFloat()
                val expHeight = ((bucket.expenseBaseMinor.coerceAtLeast(0L).toDouble() / maxVal.toDouble()) * h).toFloat()

                if (incHeight > 0f) {
                    drawRoundRect(
                        color = financeColors.income,
                        topLeft = Offset(centerX - barWidth - gap / 2f, h - incHeight),
                        size = Size(barWidth, incHeight),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
                if (expHeight > 0f) {
                    drawRoundRect(
                        color = financeColors.expense,
                        topLeft = Offset(centerX + gap / 2f, h - expHeight),
                        size = Size(barWidth, expHeight),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            buckets.forEach { bucket ->
                Text(
                    text = bucket.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun NetFlowLineChart(
    points: List<Pair<String, Long>>,
    lineColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    if (points.isEmpty()) return

    val minVal = java.math.BigInteger.valueOf(points.minOf { it.second })
    val maxVal = java.math.BigInteger.valueOf(points.maxOf { it.second })
    val isFlat = maxVal == minVal
    val range = maxVal.subtract(minVal).max(java.math.BigInteger.ONE).toBigDecimal()
    val a11yDesc = "${stringResource(R.string.net_worth_trend)}: ${points.joinToString(", ") { it.first }}"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = a11yDesc }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .padding(horizontal = 8.dp, vertical = 10.dp)
        ) {
            val h = size.height
            val w = size.width
            drawLine(gridColor, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 1.dp.toPx())
            val coords = points.mapIndexed { idx, (_, value) ->
                val x = if (points.size > 1) idx * (w / (points.size - 1)) else w / 2f
                val ratio = if (isFlat) {
                    0.5
                } else {
                    java.math.BigInteger.valueOf(value).subtract(minVal)
                        .toBigDecimal()
                        .divide(range, 8, java.math.RoundingMode.HALF_UP)
                        .toDouble()
                }
                val y = if (isFlat) h / 2f else (h - ratio * h).toFloat()
                Offset(x, y)
            }
            if (coords.size > 1) {
                val path = Path()
                coords.forEachIndexed { idx, pt ->
                    if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                }
                drawPath(path, color = lineColor, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
            }
            coords.forEach { pt ->
                drawCircle(color = lineColor, radius = 4.dp.toPx(), center = pt)
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            points.forEach { (label, _) ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
