package io.openmoney.app.ui.screens.budget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.BudgetPeriod
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.repository.BudgetProgress
import io.openmoney.app.ui.theme.LocalFinanceColors

@Composable
fun BudgetScreen(
    budgetProgressList: List<BudgetProgress>,
    categories: List<CategoryEntity>,
    baseCurrency: CurrencyInfo,
    customCurrencies: List<CurrencyInfo>,
    privacyMode: Boolean,
    onSaveBudget: (BudgetEntity) -> Unit,
    onDeleteBudget: (BudgetEntity) -> Unit
) {
    val financeColors = LocalFinanceColors.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingBudget by remember { mutableStateOf<BudgetEntity?>(null) }

    val overall = budgetProgressList.firstOrNull { it.budget.categoryId == null }
    val categoryBudgets = budgetProgressList.filter { it.budget.categoryId != null }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Minus-inspired Daily Safe-to-Spend Hero Card (if an overall budget exists)
        if (overall != null) {
            item {
                val curr = CurrencyCatalog.find(overall.budget.currencyCode, customCurrencies)
                Card(
                    onClick = { editingBudget = overall.budget },
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.safe_to_spend_today),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = stringResource(R.string.days_left_fmt, overall.daysRemaining.toInt()),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                        Text(
                            text = MoneyMath.format(overall.safeToSpendPerDayMinor, curr, privacyHidden = privacyMode),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        LinearProgressIndicator(
                            progress = { overall.progressFraction.coerceIn(0f, 1f) },
                            color = when {
                                overall.isExceeded -> financeColors.expense
                                overall.isWarning -> financeColors.warning
                                else -> MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "${stringResource(R.string.spent)}: ${MoneyMath.format(overall.spentMinor, curr, privacyHidden = privacyMode)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                "${stringResource(R.string.budget_limit)}: ${MoneyMath.format(overall.effectiveLimitMinor, curr, privacyHidden = privacyMode)}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.category_budgets),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Button(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.add_budget))
                }
            }
        }

        if (budgetProgressList.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.overall_budget), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Create an overall budget to unlock your daily Safe-to-Spend allowance, or add per-category limits with rollover and 80%/100% alerts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        items(categoryBudgets, key = { it.budget.id }) { item ->
            BudgetProgressCard(
                item = item,
                currency = CurrencyCatalog.find(item.budget.currencyCode, customCurrencies),
                privacyMode = privacyMode,
                onClick = { editingBudget = item.budget }
            )
        }
    }

    if (showCreateDialog) {
        BudgetEditDialog(
            budget = null,
            expenseCategories = categories.filter { it.kind == CategoryKind.EXPENSE && it.parentId == null && !it.isArchived },
            baseCurrency = baseCurrency,
            onSave = {
                onSaveBudget(it)
                showCreateDialog = false
            },
            onDelete = null,
            onDismiss = { showCreateDialog = false }
        )
    }

    editingBudget?.let { b ->
        BudgetEditDialog(
            budget = b,
            expenseCategories = categories.filter { it.kind == CategoryKind.EXPENSE && it.parentId == null && !it.isArchived },
            baseCurrency = CurrencyCatalog.find(b.currencyCode, customCurrencies),
            onSave = {
                onSaveBudget(it)
                editingBudget = null
            },
            onDelete = {
                onDeleteBudget(b)
                editingBudget = null
            },
            onDismiss = { editingBudget = null }
        )
    }
}

@Composable
private fun BudgetProgressCard(
    item: BudgetProgress,
    currency: CurrencyInfo,
    privacyMode: Boolean,
    onClick: () -> Unit
) {
    val financeColors = LocalFinanceColors.current
    val barColor = when {
        item.isExceeded -> financeColors.expense
        item.isWarning -> financeColors.warning
        else -> financeColors.income
    }

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.category?.name ?: item.budget.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${item.budget.periodType.name.lowercase().replaceFirstChar { it.uppercase() }} • ${stringResource(R.string.safe_to_spend_today)}: ${MoneyMath.format(item.safeToSpendPerDayMinor, currency, privacyHidden = privacyMode)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (item.isExceeded || item.isWarning) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = barColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            LinearProgressIndicator(
                progress = { item.progressFraction.coerceIn(0f, 1f) },
                color = barColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${MoneyMath.format(item.spentMinor, currency, privacyHidden = privacyMode)} / ${MoneyMath.format(item.effectiveLimitMinor, currency, privacyHidden = privacyMode)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (item.remainingMinor >= 0L) {
                        "${stringResource(R.string.remaining)}: ${MoneyMath.format(item.remainingMinor, currency, privacyHidden = privacyMode)}"
                    } else {
                        "${stringResource(R.string.over_budget)}: ${MoneyMath.format(-item.remainingMinor, currency, privacyHidden = privacyMode)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = barColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetEditDialog(
    budget: BudgetEntity?,
    expenseCategories: List<CategoryEntity>,
    baseCurrency: CurrencyInfo,
    onSave: (BudgetEntity) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var selectedCategoryId by remember { mutableStateOf(budget?.categoryId) }
    var name by remember { mutableStateOf(budget?.name ?: "") }
    var limitText by remember {
        mutableStateOf(
            if (budget != null) MoneyMath.formatPlainMajor(budget.limitMinor, baseCurrency.decimals) else ""
        )
    }
    var periodType by remember { mutableStateOf(budget?.periodType ?: BudgetPeriod.MONTHLY) }
    var rollover by remember { mutableStateOf(budget?.rolloverEnabled ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(if (budget == null) R.string.add_budget else R.string.edit_budget))
                if (onDelete != null) {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(R.string.tab_categories), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedCategoryId == null,
                        onClick = { selectedCategoryId = null },
                        label = { Text(stringResource(R.string.overall_budget)) }
                    )
                    expenseCategories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategoryId == cat.id,
                            onClick = { selectedCategoryId = cat.id },
                            label = { Text(cat.name) }
                        )
                    }
                }
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { limitText = it },
                    label = { Text("${stringResource(R.string.budget_limit)} (${baseCurrency.code})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(stringResource(R.string.budget_period_type), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        BudgetPeriod.DAILY to R.string.period_day,
                        BudgetPeriod.WEEKLY to R.string.period_week,
                        BudgetPeriod.BIWEEKLY to R.string.period_biweek,
                        BudgetPeriod.MONTHLY to R.string.period_month
                    ).forEach { (bp, res) ->
                        FilterChip(
                            selected = periodType == bp,
                            onClick = { periodType = bp },
                            label = { Text(stringResource(res)) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.rollover_enabled), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = rollover, onCheckedChange = { rollover = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val minor = MoneyMath.parseToMinorUnits(limitText, baseCurrency.decimals) ?: 0L
                if (minor <= 0L) return@TextButton
                val catName = expenseCategories.firstOrNull { it.id == selectedCategoryId }?.name
                val finalName = name.trim().ifEmpty { catName ?: "Overall Budget" }
                onSave(
                    (budget ?: BudgetEntity(name = finalName, limitMinor = minor)).copy(
                        name = finalName,
                        categoryId = selectedCategoryId,
                        limitMinor = minor,
                        currencyCode = baseCurrency.code,
                        periodType = periodType,
                        rolloverEnabled = rollover
                    )
                )
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
