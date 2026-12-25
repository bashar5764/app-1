package io.openmoney.app.ui.screens.categories

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.DatePeriod
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.CategoryBreakdownItem
import io.openmoney.app.data.repository.CategoryDeleteImpact
import io.openmoney.app.ui.components.ColorPickerGrid
import io.openmoney.app.ui.components.DonutChart
import io.openmoney.app.ui.components.DonutSlice
import io.openmoney.app.ui.components.IconPickerGrid
import io.openmoney.app.ui.components.PeriodSelectorBar
import io.openmoney.app.ui.theme.IconsCatalog
import io.openmoney.app.ui.theme.LocalFinanceColors
import java.math.BigInteger

/**
 * Signature 1Money Categories tab:
 * Period switcher + Expense/Income toggle + central Donut Chart + 4-column category grid.
 * Tap any category -> instant 1-tap calculator transaction entry.
 * Long-press any category -> edit category & manage subcategories.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CategoriesScreen(
    period: DatePeriod,
    categories: List<CategoryEntity>,
    expenseBreakdown: List<CategoryBreakdownItem>,
    incomeBreakdown: List<CategoryBreakdownItem>,
    baseCurrency: CurrencyInfo,
    privacyMode: Boolean,
    onPreviousPeriod: () -> Unit,
    onNextPeriod: () -> Unit,
    onSelectPeriodType: (PeriodType) -> Unit,
    onQuickAddForCategory: (TransactionType, CategoryEntity) -> Unit,
    onSaveCategory: (CategoryEntity) -> Unit,
    onDeleteCategory: (CategoryEntity) -> Unit,
    onLoadDeleteImpact: suspend (Long) -> CategoryDeleteImpact = { CategoryDeleteImpact(0, 0, 0, 0) }
) {
    val financeColors = LocalFinanceColors.current
    val locale = LocalConfiguration.current.locales[0]
    var activeKindName by rememberSaveable { mutableStateOf(CategoryKind.EXPENSE.name) }
    val activeKind = remember(activeKindName) {
        CategoryKind.entries.firstOrNull { it.name == activeKindName } ?: CategoryKind.EXPENSE
    }
    var editMode by rememberSaveable { mutableStateOf(false) }
    var editingCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingDeleteImpact by remember { mutableStateOf<CategoryDeleteImpact?>(null) }
    val editLabel = stringResource(R.string.edit_categories)

    val editingCategory = remember(editingCategoryId, categories) {
        editingCategoryId?.let { id -> categories.firstOrNull { it.id == id } }
    }
    val pendingDeleteCategory = remember(pendingDeleteCategoryId, categories) {
        pendingDeleteCategoryId?.let { id -> categories.firstOrNull { it.id == id } }
    }

    LaunchedEffect(pendingDeleteCategoryId) {
        pendingDeleteImpact = pendingDeleteCategoryId?.let { onLoadDeleteImpact(it) }
    }

    val topCategories = remember(categories, activeKind) {
        categories.filter { it.kind == activeKind && it.parentId == null && !it.isArchived }
    }
    val breakdown = if (activeKind == CategoryKind.EXPENSE) expenseBreakdown else incomeBreakdown
    val amountByCatId = remember(breakdown) { breakdown.associate { it.category.id to it.amountBaseMinor } }
    val totalPeriodMinor = remember(breakdown) {
        var sum = BigInteger.ZERO
        for (row in breakdown) sum = sum.add(BigInteger.valueOf(row.amountBaseMinor))
        sum.coerceIn(BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE)).toLong()
    }

    val donutSlices = remember(breakdown) {
        breakdown.map {
            DonutSlice(
                id = it.category.id,
                label = it.category.name,
                value = it.amountBaseMinor.toDouble(),
                color = Color(it.category.colorHex)
            )
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "period_bar", span = { GridItemSpan(4) }) {
            PeriodSelectorBar(
                period = period,
                onPrevious = onPreviousPeriod,
                onNext = onNextPeriod,
                onSelectType = onSelectPeriodType
            )
        }

        item(key = "mode_toggle", span = { GridItemSpan(4) }) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = activeKind == CategoryKind.EXPENSE,
                    onClick = { activeKindName = CategoryKind.EXPENSE.name },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)
                ) {
                    Text(stringResource(R.string.expenses_mode), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = activeKind == CategoryKind.INCOME,
                    onClick = { activeKindName = CategoryKind.INCOME.name },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)
                ) {
                    Text(stringResource(R.string.income_mode), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        item(key = "donut_header", span = { GridItemSpan(4) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                DonutChart(
                    slices = donutSlices,
                    centerTitle = stringResource(
                        if (activeKind == CategoryKind.EXPENSE) R.string.expenses_mode else R.string.income_mode
                    ),
                    centerAmount = MoneyMath.formatBidi(totalPeriodMinor, baseCurrency, privacyHidden = privacyMode, locale = locale),
                    centerAmountColor = if (activeKind == CategoryKind.EXPENSE) financeColors.expense else financeColors.income,
                    size = 178.dp,
                    strokeWidth = 20.dp
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.tap_category_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { editMode = !editMode }) {
                        Text(stringResource(if (editMode) R.string.done else R.string.edit_categories))
                    }
                }
            }
        }

        items(topCategories, key = { it.id }) { cat ->
            val spentMinor = amountByCatId[cat.id] ?: 0L
            val subCount = categories.count { it.parentId == cat.id && !it.isArchived }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .combinedClickable(
                        onClick = {
                            if (editMode) {
                                editingCategoryId = cat.id
                            } else {
                                val txType = if (activeKind == CategoryKind.EXPENSE) TransactionType.EXPENSE else TransactionType.INCOME
                                onQuickAddForCategory(txType, cat)
                            }
                        },
                        onLongClick = { editingCategoryId = cat.id },
                        onLongClickLabel = editLabel
                    )
                    .padding(vertical = 6.dp, horizontal = 2.dp)
            ) {
                Text(
                    text = cat.name,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(Color(cat.colorHex)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = IconsCatalog.resolve(cat.iconKey),
                        contentDescription = cat.name,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = MoneyMath.formatBidi(spentMinor, baseCurrency, privacyHidden = privacyMode, locale = locale),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (spentMinor > 0L) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (spentMinor > 0L) {
                        if (activeKind == CategoryKind.EXPENSE) financeColors.expense else financeColors.income
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subCount > 0) {
                    Text(
                        text = "+$subCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "add_tile") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .combinedClickable(onClick = { showCreateDialog = true })
                    .padding(vertical = 6.dp, horizontal = 2.dp)
            ) {
                Text(
                    text = stringResource(R.string.add),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(50.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.add_category))
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CategoryEditDialog(
            category = null,
            kind = activeKind,
            subcategories = emptyList(),
            onSave = {
                onSaveCategory(it)
                showCreateDialog = false
            },
            onSaveSubcategory = { onSaveCategory(it) },
            onRequestDelete = null,
            onDismiss = { showCreateDialog = false }
        )
    }

    editingCategory?.let { cat ->
        val subs = categories.filter { it.parentId == cat.id && !it.isArchived }
        CategoryEditDialog(
            category = cat,
            kind = cat.kind,
            subcategories = subs,
            onSave = {
                onSaveCategory(it)
                editingCategoryId = null
            },
            onSaveSubcategory = { onSaveCategory(it) },
            onRequestDelete = { target ->
                pendingDeleteCategoryId = target.id
            },
            onDismiss = { editingCategoryId = null }
        )
    }

    pendingDeleteCategory?.let { target ->
        val impact = pendingDeleteImpact
        AlertDialog(
            onDismissRequest = { pendingDeleteCategoryId = null },
            title = { Text(stringResource(R.string.confirm_delete_category_title)) },
            text = {
                val subCountText = pluralStringResource(
                    R.plurals.subcategories_count,
                    impact?.subcategoryCount ?: 0,
                    impact?.subcategoryCount ?: 0
                )
                val budgetCountText = pluralStringResource(
                    R.plurals.budgets_count,
                    impact?.budgetCount ?: 0,
                    impact?.budgetCount ?: 0
                )
                val txCountText = pluralStringResource(
                    R.plurals.transactions_count,
                    impact?.transactionCount ?: 0,
                    impact?.transactionCount ?: 0
                )
                val ruleCountText = pluralStringResource(
                    R.plurals.rules_count,
                    impact?.recurringRuleCount ?: 0,
                    impact?.recurringRuleCount ?: 0
                )
                Text(
                    stringResource(
                        R.string.confirm_delete_category_message,
                        target.name,
                        subCountText,
                        budgetCountText,
                        txCountText,
                        ruleCountText
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val deletingParent = target.id == editingCategoryId
                    pendingDeleteCategoryId = null
                    onDeleteCategory(target)
                    if (deletingParent) editingCategoryId = null
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteCategoryId = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun CategoryEditDialog(
    category: CategoryEntity?,
    kind: CategoryKind,
    subcategories: List<CategoryEntity>,
    onSave: (CategoryEntity) -> Unit,
    onSaveSubcategory: (CategoryEntity) -> Unit,
    onRequestDelete: ((CategoryEntity) -> Unit)?,
    onDismiss: () -> Unit
) {
    val formKey = category?.id ?: -1L
    var name by rememberSaveable(formKey) { mutableStateOf(category?.name ?: "") }
    var iconKey by rememberSaveable(formKey) { mutableStateOf(category?.iconKey ?: "category") }
    var colorHex by rememberSaveable(formKey) { mutableLongStateOf(category?.colorHex ?: IconsCatalog.paletteColors.first()) }
    var newSubName by rememberSaveable(formKey) { mutableStateOf("") }
    var nameError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isAddingSub by remember { mutableStateOf(false) }

    val errorRequired = stringResource(R.string.error_required_field)

    LaunchedEffect(subcategories.size) {
        isAddingSub = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(if (category == null) R.string.add_category else R.string.edit_category),
                    modifier = Modifier.weight(1f)
                )
                if (category != null && onRequestDelete != null) {
                    IconButton(onClick = { onRequestDelete(category) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                    },
                    label = { Text(stringResource(R.string.name)) },
                    isError = nameError != null,
                    supportingText = nameError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(stringResource(R.string.color), style = MaterialTheme.typography.labelMedium)
                ColorPickerGrid(selectedColorHex = colorHex, onSelect = { colorHex = it })

                Text(stringResource(R.string.icon), style = MaterialTheme.typography.labelMedium)
                IconPickerGrid(
                    selectedIconKey = iconKey,
                    accentColor = Color(colorHex),
                    onSelect = { iconKey = it }
                )

                if (category != null) {
                    Text(stringResource(R.string.subcategory), style = MaterialTheme.typography.labelMedium)
                    subcategories.forEach { sub ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "• ${sub.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (onRequestDelete != null) {
                                IconButton(onClick = { onRequestDelete(sub) }) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = stringResource(R.string.delete),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newSubName,
                            onValueChange = { newSubName = it },
                            placeholder = { Text(stringResource(R.string.add_subcategory)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            enabled = !isAddingSub,
                            onClick = {
                                val trimmed = newSubName.trim()
                                if (trimmed.isNotEmpty() && !isAddingSub) {
                                    isAddingSub = true
                                    onSaveSubcategory(
                                        CategoryEntity(
                                            name = trimmed,
                                            kind = kind,
                                            parentId = category.id,
                                            iconKey = iconKey,
                                            colorHex = colorHex
                                        )
                                    )
                                    newSubName = ""
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.add))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (isSaving) return@TextButton
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        nameError = errorRequired
                        return@TextButton
                    }
                    isSaving = true
                    onSave(
                        (category ?: CategoryEntity(name = trimmed, kind = kind)).copy(
                            name = trimmed,
                            iconKey = iconKey,
                            colorHex = colorHex
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
