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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import io.openmoney.app.ui.components.ColorPickerGrid
import io.openmoney.app.ui.components.DonutChart
import io.openmoney.app.ui.components.DonutSlice
import io.openmoney.app.ui.components.IconPickerGrid
import io.openmoney.app.ui.components.PeriodSelectorBar
import io.openmoney.app.ui.theme.IconsCatalog
import io.openmoney.app.ui.theme.LocalFinanceColors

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
    onDeleteCategory: (CategoryEntity) -> Unit
) {
    val financeColors = LocalFinanceColors.current
    var activeKind by remember { mutableStateOf(CategoryKind.EXPENSE) }
    var editMode by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    val editLabel = stringResource(R.string.edit_categories)

    val topCategories = remember(categories, activeKind) {
        categories.filter { it.kind == activeKind && it.parentId == null && !it.isArchived }
    }
    val breakdown = if (activeKind == CategoryKind.EXPENSE) expenseBreakdown else incomeBreakdown
    val amountByCatId = remember(breakdown) { breakdown.associate { it.category.id to it.amountBaseMinor } }
    val totalPeriodMinor = remember(breakdown) { breakdown.sumOf { it.amountBaseMinor } }

    val donutSlices = remember(breakdown) {
        breakdown.map {
            DonutSlice(
                id = it.category.id,
                label = it.category.name,
                value = it.amountBaseMinor.toFloat(),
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
        // Period Selector
        item(span = { GridItemSpan(4) }) {
            PeriodSelectorBar(
                period = period,
                onPrevious = onPreviousPeriod,
                onNext = onNextPeriod,
                onSelectType = onSelectPeriodType
            )
        }

        // Expense / Income Toggle
        item(span = { GridItemSpan(4) }) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = activeKind == CategoryKind.EXPENSE,
                    onClick = { activeKind = CategoryKind.EXPENSE },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)
                ) {
                    Text(stringResource(R.string.expenses_mode), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = activeKind == CategoryKind.INCOME,
                    onClick = { activeKind = CategoryKind.INCOME },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)
                ) {
                    Text(stringResource(R.string.income_mode), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Central 1Money Donut Chart
        item(span = { GridItemSpan(4) }) {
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
                    centerAmount = MoneyMath.format(totalPeriodMinor, baseCurrency, privacyHidden = privacyMode),
                    centerAmountColor = if (activeKind == CategoryKind.EXPENSE) financeColors.expense else financeColors.income,
                    size = 178.dp,
                    strokeWidth = 20.dp
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.tap_category_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { editMode = !editMode }) {
                        Text(stringResource(if (editMode) R.string.done else R.string.edit_categories))
                    }
                }
            }
        }

        // 4-column category grid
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
                                editingCategory = cat
                            } else {
                                val txType = if (activeKind == CategoryKind.EXPENSE) TransactionType.EXPENSE else TransactionType.INCOME
                                onQuickAddForCategory(txType, cat)
                            }
                        },
                        onLongClick = { editingCategory = cat },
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
                    text = MoneyMath.format(spentMinor, baseCurrency, privacyHidden = privacyMode),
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

        // "+ Add Category" tile at end of grid
        item {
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
            onDelete = null,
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
                editingCategory = null
            },
            onSaveSubcategory = { onSaveCategory(it) },
            onDelete = {
                onDeleteCategory(it)
                if (it.id == cat.id) editingCategory = null
            },
            onDismiss = { editingCategory = null }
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
    onDelete: ((CategoryEntity) -> Unit)?,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(category?.name ?: "") }
    var iconKey by remember { mutableStateOf(category?.iconKey ?: "category") }
    var colorHex by remember { mutableLongStateOf(category?.colorHex ?: IconsCatalog.paletteColors.first()) }
    var newSubName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(if (category == null) R.string.add_category else R.string.edit_category))
                if (category != null && onDelete != null) {
                    IconButton(onClick = { onDelete(category) }) {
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
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name)) },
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
                            Text("• ${sub.name}", style = MaterialTheme.typography.bodyMedium)
                            if (onDelete != null) {
                                IconButton(onClick = { onDelete(sub) }) {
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
                        IconButton(onClick = {
                            val trimmed = newSubName.trim()
                            if (trimmed.isNotEmpty()) {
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
                        }) {
                            Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.add))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) {
                    onSave(
                        (category ?: CategoryEntity(name = trimmed, kind = kind)).copy(
                            name = trimmed,
                            iconKey = iconKey,
                            colorHex = colorHex
                        )
                    )
                }
            }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
