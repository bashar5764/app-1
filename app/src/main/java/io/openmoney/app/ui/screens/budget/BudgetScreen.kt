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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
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
    val locale = LocalConfiguration.current.locales[0]
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var editingBudgetId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingDeleteBudgetId by rememberSaveable { mutableStateOf<Long?>(null) }

    val overallBudgets = budgetProgressList.filter { it.budget.categoryId == null }
    val categoryBudgets = budgetProgressList.filter { it.budget.categoryId != null }
    val editingBudget = remember(editingBudgetId, budgetProgressList) {
        editingBudgetId?.let { id -> budgetProgressList.firstOrNull { it.budget.id == id }?.budget }
    }
    val pendingDeleteBudget = remember(pendingDeleteBudgetId, budgetProgressList) {
        pendingDeleteBudgetId?.let { id -> budgetProgressList.firstOrNull { it.budget.id == id }?.budget }
    }
    val hasExistingOverall = overallBudgets.isNotEmpty()

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(overallBudgets, key = { it.budget.id }) { overall ->
            val curr = CurrencyCatalog.find(overall.budget.currencyCode, customCurrencies)
            val daysInt = overall.daysRemaining.toInt().coerceAtLeast(0)
            Card(
                onClick = { editingBudgetId = overall.budget.id },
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
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = pluralStringResource(R.plurals.days_left_fmt, daysInt, daysInt),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    Text(
                        text = MoneyMath.formatBidi(overall.safeToSpendPerDayMinor, curr, privacyHidden = privacyMode, locale = locale),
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
                            "${stringResource(R.string.spent)}: ${MoneyMath.formatBidi(overall.spentMinor, curr, privacyHidden = privacyMode, locale = locale)}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${stringResource(R.string.budget_limit)}: ${MoneyMath.formatBidi(overall.effectiveLimitMinor, curr, privacyHidden = privacyMode, locale = locale)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (overall.missingRateCurrencies.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.missing_rate_warning, overall.missingRateCurrencies.joinToString(", ")),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.category_budgets),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.add_budget), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        if (budgetProgressList.isEmpty()) {
            item(key = "empty_hint") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.overall_budget), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(R.string.budget_empty_hint),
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
                onClick = { editingBudgetId = item.budget.id }
            )
        }
    }

    if (showCreateDialog) {
        BudgetEditDialog(
            budget = null,
            expenseCategories = categories.filter { it.kind == CategoryKind.EXPENSE && it.parentId == null && !it.isArchived },
            baseCurrency = baseCurrency,
            hasExistingOverall = hasExistingOverall,
            onSave = {
                onSaveBudget(it)
                showCreateDialog = false
            },
            onRequestDelete = null,
            onDismiss = { showCreateDialog = false }
        )
    }

    editingBudget?.let { b ->
        BudgetEditDialog(
            budget = b,
            expenseCategories = categories.filter { it.kind == CategoryKind.EXPENSE && it.parentId == null && !it.isArchived },
            baseCurrency = CurrencyCatalog.find(b.currencyCode, customCurrencies),
            hasExistingOverall = hasExistingOverall && b.categoryId != null,
            onSave = {
                onSaveBudget(it)
                editingBudgetId = null
            },
            onRequestDelete = {
                editingBudgetId = null
                pendingDeleteBudgetId = b.id
            },
            onDismiss = { editingBudgetId = null }
        )
    }

    pendingDeleteBudget?.let { b ->
        AlertDialog(
            onDismissRequest = { pendingDeleteBudgetId = null },
            title = { Text(stringResource(R.string.confirm_delete_generic_title)) },
            text = { Text(stringResource(R.string.confirm_delete_generic_message, b.name)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteBudgetId = null
                    onDeleteBudget(b)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteBudgetId = null }) { Text(stringResource(R.string.cancel)) }
            }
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
    val locale = LocalConfiguration.current.locales[0]
    val barColor = when {
        item.isExceeded -> financeColors.expense
        item.isWarning -> financeColors.warning
        else -> financeColors.income
    }
    val periodLabel = when (item.budget.periodType) {
        BudgetPeriod.DAILY -> stringResource(R.string.period_day)
        BudgetPeriod.WEEKLY -> stringResource(R.string.period_week)
        BudgetPeriod.BIWEEKLY -> stringResource(R.string.period_biweek)
        BudgetPeriod.MONTHLY -> stringResource(R.string.period_month)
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
                        text = item.budget.name.ifBlank { item.category?.name ?: stringResource(R.string.overall_budget) },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$periodLabel • ${stringResource(R.string.safe_to_spend_today)}: ${MoneyMath.formatBidi(item.safeToSpendPerDayMinor, currency, privacyHidden = privacyMode, locale = locale)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (item.isExceeded || item.isWarning) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = stringResource(
                            if (item.isExceeded) R.string.budget_warning_over else R.string.budget_warning_near
                        ),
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
                    text = "${MoneyMath.formatBidi(item.spentMinor, currency, privacyHidden = privacyMode, locale = locale)} / ${MoneyMath.formatBidi(item.effectiveLimitMinor, currency, privacyHidden = privacyMode, locale = locale)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                val remAbs = if (item.remainingMinor == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(item.remainingMinor)
                Text(
                    text = if (item.remainingMinor >= 0L) {
                        "${stringResource(R.string.remaining)}: ${MoneyMath.formatBidi(item.remainingMinor, currency, privacyHidden = privacyMode, locale = locale)}"
                    } else {
                        "${stringResource(R.string.over_budget)}: ${MoneyMath.formatBidi(remAbs, currency, privacyHidden = privacyMode, locale = locale)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = barColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.missingRateCurrencies.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.missing_rate_warning, item.missingRateCurrencies.joinToString(", ")),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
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
    hasExistingOverall: Boolean,
    onSave: (BudgetEntity) -> Unit,
    onRequestDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val formKey = budget?.id ?: -1L
    var selectedCategoryId by rememberSaveable(formKey) { mutableStateOf(budget?.categoryId) }
    var name by rememberSaveable(formKey) { mutableStateOf(budget?.name ?: "") }
    var limitText by rememberSaveable(formKey) {
        mutableStateOf(
            if (budget != null) MoneyMath.formatPlainMajor(budget.limitMinor, baseCurrency.decimals) else ""
        )
    }
    var periodTypeName by rememberSaveable(formKey) { mutableStateOf((budget?.periodType ?: BudgetPeriod.MONTHLY).name) }
    val periodType = remember(periodTypeName) {
        BudgetPeriod.entries.firstOrNull { it.name == periodTypeName } ?: BudgetPeriod.MONTHLY
    }
    var rollover by rememberSaveable(formKey) { mutableStateOf(budget?.rolloverEnabled ?: false) }
    var limitError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val errorInvalidAmount = stringResource(R.string.error_invalid_amount)
    val defaultOverallName = stringResource(R.string.overall_budget)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(if (budget == null) R.string.add_budget else R.string.edit_budget),
                    modifier = Modifier.weight(1f)
                )
                if (onRequestDelete != null) {
                    IconButton(onClick = onRequestDelete) {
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
                if (selectedCategoryId == null && hasExistingOverall) {
                    Text(
                        text = stringResource(R.string.overall_budget_overwrite_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalFinanceColors.current.warning
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.budget_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = limitText,
                    onValueChange = {
                        limitText = it
                        limitError = null
                    },
                    label = { Text("${stringResource(R.string.budget_limit)} (${baseCurrency.code})") },
                    isError = limitError != null,
                    supportingText = limitError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
                            onClick = { periodTypeName = bp.name },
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
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (isSaving) return@TextButton
                    val minor = MoneyMath.parseToMinorUnits(limitText, baseCurrency.decimals)
                    if (minor == null || minor <= 0L) {
                        limitError = errorInvalidAmount
                        return@TextButton
                    }
                    isSaving = true
                    val catName = expenseCategories.firstOrNull { it.id == selectedCategoryId }?.name
                    val finalName = name.trim().ifEmpty { catName ?: defaultOverallName }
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
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
