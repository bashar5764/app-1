package io.openmoney.app.ui.screens.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.DatePeriod
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.repository.CategoryBreakdownItem
import io.openmoney.app.data.repository.TrendBucket
import io.openmoney.app.ui.components.DonutChart
import io.openmoney.app.ui.components.DonutSlice
import io.openmoney.app.ui.components.IncomeExpenseBarChart
import io.openmoney.app.ui.components.NetFlowLineChart
import io.openmoney.app.ui.components.PeriodSelectorBar
import io.openmoney.app.ui.theme.IconsCatalog
import io.openmoney.app.ui.theme.LocalFinanceColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    period: DatePeriod,
    periodIncomeMinor: Long,
    periodExpenseMinor: Long,
    expenseBreakdown: List<CategoryBreakdownItem>,
    incomeBreakdown: List<CategoryBreakdownItem>,
    sixMonthTrends: List<TrendBucket>,
    baseCurrency: CurrencyInfo,
    privacyMode: Boolean,
    isExportingPdf: Boolean = false,
    onPreviousPeriod: () -> Unit,
    onNextPeriod: () -> Unit,
    onSelectPeriodType: (PeriodType) -> Unit,
    onExportPdfReport: () -> Unit
) {
    val financeColors = LocalFinanceColors.current
    val locale = LocalConfiguration.current.locales[0]
    var breakdownKindName by rememberSaveable { mutableStateOf(CategoryKind.EXPENSE.name) }
    val breakdownKind = remember(breakdownKindName) {
        CategoryKind.entries.firstOrNull { it.name == breakdownKindName } ?: CategoryKind.EXPENSE
    }
    var expandedCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }

    val activeBreakdown = if (breakdownKind == CategoryKind.EXPENSE) expenseBreakdown else incomeBreakdown
    val activeTotal = if (breakdownKind == CategoryKind.EXPENSE) periodExpenseMinor else periodIncomeMinor
    val netFlow = java.math.BigInteger.valueOf(periodIncomeMinor)
        .subtract(java.math.BigInteger.valueOf(periodExpenseMinor))
        .coerceIn(java.math.BigInteger.valueOf(Long.MIN_VALUE), java.math.BigInteger.valueOf(Long.MAX_VALUE))
        .toLong()

    val donutSlices = remember(activeBreakdown) {
        activeBreakdown.map {
            DonutSlice(
                id = it.category.id,
                label = it.category.name,
                value = it.amountBaseMinor.toDouble(),
                color = Color(it.category.colorHex)
            )
        }
    }

    val netPoints = remember(sixMonthTrends) {
        sixMonthTrends.map {
            val net = java.math.BigInteger.valueOf(it.incomeBaseMinor)
                .subtract(java.math.BigInteger.valueOf(it.expenseBaseMinor))
                .coerceIn(java.math.BigInteger.valueOf(Long.MIN_VALUE), java.math.BigInteger.valueOf(Long.MAX_VALUE))
                .toLong()
            it.label to net
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "period_bar") {
            PeriodSelectorBar(
                period = period,
                onPrevious = onPreviousPeriod,
                onNext = onNextPeriod,
                onSelectType = onSelectPeriodType
            )
        }

        // Cash Flow Summary Card + Export PDF Button
        item(key = "cashflow_card") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.cashflow),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = onExportPdfReport,
                            enabled = !isExportingPdf
                        ) {
                            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.export_pdf_report), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SummaryStat(
                            label = stringResource(R.string.income),
                            value = MoneyMath.formatBidi(periodIncomeMinor, baseCurrency, privacyHidden = privacyMode, locale = locale),
                            color = financeColors.income,
                            modifier = Modifier.weight(1f)
                        )
                        SummaryStat(
                            label = stringResource(R.string.expense),
                            value = MoneyMath.formatBidi(periodExpenseMinor, baseCurrency, privacyHidden = privacyMode, locale = locale),
                            color = financeColors.expense,
                            modifier = Modifier.weight(1f)
                        )
                        SummaryStat(
                            label = stringResource(R.string.net_cashflow),
                            value = MoneyMath.formatBidi(netFlow, baseCurrency, showSign = true, privacyHidden = privacyMode, locale = locale),
                            color = if (netFlow >= 0L) financeColors.income else financeColors.expense,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Interactive Category Donut + Subcategory Drilldown
        item(key = "donut_card") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = breakdownKind == CategoryKind.EXPENSE,
                            onClick = { breakdownKindName = CategoryKind.EXPENSE.name },
                            shape = SegmentedButtonDefaults.itemShape(0, 2)
                        ) {
                            Text(
                                stringResource(R.string.spending_by_category),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        SegmentedButton(
                            selected = breakdownKind == CategoryKind.INCOME,
                            onClick = { breakdownKindName = CategoryKind.INCOME.name },
                            shape = SegmentedButtonDefaults.itemShape(1, 2)
                        ) {
                            Text(
                                stringResource(R.string.income_by_category),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    DonutChart(
                        slices = donutSlices,
                        centerTitle = stringResource(
                            if (breakdownKind == CategoryKind.EXPENSE) R.string.expense else R.string.income
                        ),
                        centerAmount = MoneyMath.formatBidi(activeTotal, baseCurrency, privacyHidden = privacyMode, locale = locale),
                        centerAmountColor = if (breakdownKind == CategoryKind.EXPENSE) financeColors.expense else financeColors.income
                    )
                }
            }
        }

        items(activeBreakdown, key = { it.category.id }) { row ->
            val isExpanded = expandedCategoryId == row.category.id
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (row.subcategories.isNotEmpty()) {
                            Modifier.clickable {
                                expandedCategoryId = if (isExpanded) null else row.category.id
                            }
                        } else Modifier
                    )
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(row.category.colorHex)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                IconsCatalog.resolve(row.category.iconKey),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                row.category.name,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${(row.shareFraction * 100.0).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = MoneyMath.formatBidi(row.amountBaseMinor, baseCurrency, privacyHidden = privacyMode, locale = locale),
                            fontWeight = FontWeight.Bold
                        )
                        if (row.subcategories.isNotEmpty()) {
                            Icon(
                                imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = stringResource(R.string.subcategory_breakdown)
                            )
                        }
                    }

                    if (isExpanded && row.subcategories.isNotEmpty()) {
                        Column(
                            modifier = Modifier.padding(start = 44.dp, top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            row.subcategories.forEach { (sub, subMinor) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        sub.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        MoneyMath.formatBidi(subMinor, baseCurrency, privacyHidden = privacyMode, locale = locale),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6-Month Income vs Expense Trend
        item(key = "trend_bar") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.income_vs_expense), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    IncomeExpenseBarChart(buckets = sixMonthTrends)
                }
            }
        }

        // Net Flow Trend Line
        item(key = "trend_line") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.net_worth_trend), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    NetFlowLineChart(points = netPoints)
                }
            }
        }
    }
}

@Composable
private fun SummaryStat(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
