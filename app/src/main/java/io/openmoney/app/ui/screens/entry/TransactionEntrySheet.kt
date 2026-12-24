package io.openmoney.app.ui.screens.entry

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.openmoney.app.R
import io.openmoney.app.core.money.CalculatorEngine
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TagEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.ReceiptStorage
import io.openmoney.app.data.repository.TransactionWithDetails
import io.openmoney.app.ui.components.CalculatorNumpad
import io.openmoney.app.ui.theme.IconsCatalog
import io.openmoney.app.ui.theme.LocalFinanceColors
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class SplitLineDraft(
    val categoryId: Long,
    val subcategoryId: Long? = null,
    val amountText: String = "",
    val note: String = ""
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionEntrySheet(
    initialType: TransactionType,
    initialCategoryId: Long?,
    initialAccountId: Long?,
    editingTransaction: TransactionWithDetails?,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    tags: List<TagEntity>,
    customCurrencies: List<CurrencyInfo>,
    exchangeRates: Map<Pair<String, String>, BigDecimal>,
    baseCurrency: String,
    receiptStorage: ReceiptStorage,
    onCreateTag: suspend (String) -> Long,
    onSave: (TransactionEntity, List<SplitItemEntity>, List<Long>) -> Unit,
    onDelete: ((Long) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val financeColors = LocalFinanceColors.current

    val errorNoAccount = stringResource(R.string.error_no_account)
    val errorSameAccount = stringResource(R.string.error_same_account)
    val errorInvalidAmount = stringResource(R.string.error_invalid_amount)
    val errorDivideByZero = stringResource(R.string.error_divide_by_zero)
    val errorAmountOverflow = stringResource(R.string.error_amount_overflow)

    val existingTx = editingTransaction?.transaction
    var txType by remember {
        mutableStateOf(
            when (existingTx?.type) {
                TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.TRANSFER, TransactionType.ADJUSTMENT -> existingTx.type
                else -> initialType
            }
        )
    }

    val defaultAccount = accounts.firstOrNull { it.id == (existingTx?.accountId ?: initialAccountId) }
        ?: accounts.firstOrNull()
    var selectedAccountId by remember { mutableLongStateOf(defaultAccount?.id ?: 0L) }
    var selectedToAccountId by remember {
        mutableLongStateOf(
            existingTx?.toAccountId
                ?: accounts.firstOrNull { it.id != selectedAccountId }?.id
                ?: selectedAccountId
        )
    }

    val currentAccount = accounts.firstOrNull { it.id == selectedAccountId }
    val toAccount = accounts.firstOrNull { it.id == selectedToAccountId }
    val srcCurrency = CurrencyCatalog.find(currentAccount?.currencyCode ?: baseCurrency, customCurrencies)
    val dstCurrency = CurrencyCatalog.find(toAccount?.currencyCode ?: srcCurrency.code, customCurrencies)
    val isCrossCurrencyTransfer = txType == TransactionType.TRANSFER &&
        toAccount != null &&
        !srcCurrency.code.equals(dstCurrency.code, ignoreCase = true)

    var expression by remember {
        mutableStateOf(
            if (existingTx != null) MoneyMath.formatPlainMajor(existingTx.amountMinor, srcCurrency.decimals)
            else ""
        )
    }

    var customToAmountText by remember {
        mutableStateOf(
            if (existingTx?.toAmountMinor != null) {
                MoneyMath.formatPlainMajor(existingTx.toAmountMinor, dstCurrency.decimals)
            } else {
                ""
            }
        )
    }

    val relevantKind = if (txType == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
    val topCategories = remember(categories, relevantKind) {
        categories.filter { it.kind == relevantKind && it.parentId == null && !it.isArchived }
    }

    var selectedCategoryId by remember {
        mutableStateOf(
            existingTx?.categoryId
                ?: initialCategoryId
                ?: topCategories.firstOrNull()?.id
        )
    }
    var selectedSubcategoryId by remember { mutableStateOf(existingTx?.subcategoryId) }

    val subcategories = remember(categories, selectedCategoryId) {
        if (selectedCategoryId == null) emptyList()
        else categories.filter { it.parentId == selectedCategoryId && !it.isArchived }
    }

    // Split transaction state
    var isSplit by remember { mutableStateOf(existingTx?.isSplit ?: false) }
    val splitLines = remember {
        mutableStateListOf<SplitLineDraft>().apply {
            val existingSplits = editingTransaction?.splitItems.orEmpty()
            if (existingSplits.isNotEmpty()) {
                existingSplits.forEach { sp ->
                    add(
                        SplitLineDraft(
                            categoryId = sp.categoryId,
                            subcategoryId = sp.subcategoryId,
                            amountText = MoneyMath.formatPlainMajor(sp.amountMinor, srcCurrency.decimals),
                            note = sp.note
                        )
                    )
                }
            }
        }
    }

    var note by remember { mutableStateOf(existingTx?.note ?: "") }
    var timestamp by remember { mutableLongStateOf(existingTx?.timestamp ?: System.currentTimeMillis()) }
    var receiptPath by remember { mutableStateOf(existingTx?.receiptPath) }
    var newlyPickedReceiptPath by remember { mutableStateOf<String?>(null) }
    var validationError by remember { mutableStateOf<String?>(null) }
    val selectedTagIds = remember {
        mutableStateListOf<Long>().apply {
            editingTransaction?.tags?.forEach { add(it.id) }
        }
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var showNewTagDialog by remember { mutableStateOf(false) }
    var newTagName by remember { mutableStateOf("") }
    var pendingNewTagName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pendingNewTagName) {
        val tagToCreate = pendingNewTagName ?: return@LaunchedEffect
        val id = onCreateTag(tagToCreate)
        if (id > 0L && id !in selectedTagIds) selectedTagIds.add(id)
        pendingNewTagName = null
    }

    // Auto-compute default cross-currency destination amount when expression changes
    LaunchedEffect(expression, isCrossCurrencyTransfer, srcCurrency.code, dstCurrency.code) {
        if (isCrossCurrencyTransfer && existingTx == null) {
            val evaluated = CalculatorEngine.evaluate(expression)
            if (evaluated != null && evaluated > BigDecimal.ZERO) {
                val srcMinor = MoneyMath.toMinorUnitsOrNull(evaluated, srcCurrency.decimals)
                val rate = MoneyMath.resolveRateOrNull(srcCurrency.code, dstCurrency.code, exchangeRates, baseCurrency)
                if (srcMinor != null && rate != null) {
                    val dstMinor = MoneyMath.convert(srcMinor, srcCurrency.decimals, dstCurrency.decimals, rate)
                    customToAmountText = MoneyMath.formatPlainMajor(dstMinor, dstCurrency.decimals)
                }
            }
        }
    }

    val receiptPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            receiptStorage.saveReceiptFromUri(uri)?.let { savedPath ->
                newlyPickedReceiptPath?.let { oldUnsaved ->
                    if (oldUnsaved != existingTx?.receiptPath) {
                        receiptStorage.deleteReceipt(oldUnsaved)
                    }
                }
                newlyPickedReceiptPath = savedPath
                receiptPath = savedPath
            }
        }
    }

    fun dismissWithCleanup() {
        newlyPickedReceiptPath?.let { unsaved ->
            if (unsaved != existingTx?.receiptPath) {
                receiptStorage.deleteReceipt(unsaved)
            }
        }
        newlyPickedReceiptPath = null
        onDismiss()
    }

    val accentColor = when (txType) {
        TransactionType.EXPENSE -> financeColors.expense
        TransactionType.INCOME -> financeColors.income
        TransactionType.TRANSFER -> financeColors.transfer
        else -> MaterialTheme.colorScheme.primary
    }

    val dateLabel = remember(timestamp) {
        Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    }

    fun triggerSave() {
        validationError = null
        val accId = selectedAccountId
        if (accId == 0L) {
            validationError = errorNoAccount
            return
        }

        val finalToAccountId = if (txType == TransactionType.TRANSFER) selectedToAccountId else null
        if (txType == TransactionType.TRANSFER && (finalToAccountId == null || finalToAccountId == accId)) {
            validationError = errorSameAccount
            return
        }

        val splitEntities = if (isSplit && (txType == TransactionType.EXPENSE || txType == TransactionType.INCOME)) {
            splitLines.mapNotNull { line ->
                val trimmed = line.amountText.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                val amt = MoneyMath.parseToMinorUnits(trimmed, srcCurrency.decimals)
                if (amt == null) {
                    validationError = errorAmountOverflow
                    return
                }
                if (amt > 0L) {
                    SplitItemEntity(
                        transactionId = existingTx?.id ?: 0L,
                        categoryId = line.categoryId,
                        subcategoryId = line.subcategoryId,
                        amountMinor = amt,
                        note = line.note.trim()
                    )
                } else null
            }
        } else {
            emptyList()
        }

        val amountMinor = if (isSplit && (txType == TransactionType.EXPENSE || txType == TransactionType.INCOME)) {
            if (splitEntities.isEmpty()) {
                validationError = errorInvalidAmount
                return
            }
            var sum = 0L
            for (item in splitEntities) {
                if (Long.MAX_VALUE - sum < item.amountMinor) {
                    validationError = errorAmountOverflow
                    return
                }
                sum += item.amountMinor
            }
            sum
        } else {
            val eval = CalculatorEngine.evaluate(expression)
            if (eval == null) {
                validationError = if (expression.contains('÷') || expression.contains('/')) {
                    errorDivideByZero
                } else {
                    errorInvalidAmount
                }
                return
            }
            val minor = MoneyMath.toMinorUnitsOrNull(eval, srcCurrency.decimals)
            if (minor == null) {
                validationError = errorAmountOverflow
                return
            }
            if (txType != TransactionType.ADJUSTMENT && minor <= 0L) {
                validationError = errorInvalidAmount
                return
            }
            minor
        }

        val finalToAmount = if (isCrossCurrencyTransfer) {
            val parsed = MoneyMath.parseToMinorUnits(customToAmountText, dstCurrency.decimals)
            if (parsed == null || parsed <= 0L) {
                validationError = errorInvalidAmount
                return
            }
            parsed
        } else if (txType == TransactionType.TRANSFER) {
            amountMinor
        } else {
            null
        }

        val rateUsed = if (isCrossCurrencyTransfer && amountMinor > 0L && finalToAmount != null) {
            val srcMajor = MoneyMath.toMajor(amountMinor, srcCurrency.decimals)
            val dstMajor = MoneyMath.toMajor(finalToAmount, dstCurrency.decimals)
            if (srcMajor > BigDecimal.ZERO) {
                dstMajor.divide(srcMajor, 6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            } else null
        } else null

        val entity = TransactionEntity(
            id = existingTx?.id ?: 0L,
            type = txType,
            accountId = accId,
            toAccountId = finalToAccountId,
            categoryId = if (txType == TransactionType.EXPENSE || txType == TransactionType.INCOME) {
                if (splitEntities.isNotEmpty()) null else selectedCategoryId
            } else null,
            subcategoryId = if (txType == TransactionType.EXPENSE || txType == TransactionType.INCOME) {
                if (splitEntities.isNotEmpty()) null else selectedSubcategoryId
            } else null,
            amountMinor = amountMinor,
            toAmountMinor = finalToAmount,
            currencyCode = srcCurrency.code,
            toCurrencyCode = if (txType == TransactionType.TRANSFER) dstCurrency.code else null,
            exchangeRate = rateUsed,
            timestamp = timestamp,
            note = note.trim(),
            receiptPath = receiptPath,
            isSplit = splitEntities.isNotEmpty(),
            personId = existingTx?.personId,
            recurringRuleId = existingTx?.recurringRuleId,
            createdAt = existingTx?.createdAt ?: System.currentTimeMillis()
        )
        // Clean up replaced receipt file when editing an existing transaction
        if (existingTx?.receiptPath != null && existingTx.receiptPath != receiptPath) {
            receiptStorage.deleteReceipt(existingTx.receiptPath)
        }
        newlyPickedReceiptPath = null
        onSave(entity, splitEntities, selectedTagIds.toList())
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = ::dismissWithCleanup,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Top bar: Type switcher + optional Delete button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val modes = listOf(
                    TransactionType.EXPENSE to stringResource(R.string.expense),
                    TransactionType.INCOME to stringResource(R.string.income),
                    TransactionType.TRANSFER to stringResource(R.string.transfer)
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                    modes.forEachIndexed { idx, (mode, label) ->
                        SegmentedButton(
                            selected = txType == mode,
                            onClick = {
                                txType = mode
                                validationError = null
                                if (mode == TransactionType.EXPENSE || mode == TransactionType.INCOME) {
                                    val kind = if (mode == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                                    val validCats = categories.filter { it.kind == kind && it.parentId == null && !it.isArchived }
                                    val firstCat = validCats.firstOrNull()
                                    val validIds = validCats.map { it.id }.toSet()
                                    selectedCategoryId = firstCat?.id
                                    selectedSubcategoryId = null
                                    if (firstCat != null && splitLines.isNotEmpty()) {
                                        for (i in splitLines.indices) {
                                            if (splitLines[i].categoryId !in validIds) {
                                                splitLines[i] = splitLines[i].copy(categoryId = firstCat.id, subcategoryId = null)
                                            }
                                        }
                                    }
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(idx, modes.size)
                        ) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (existingTx != null && onDelete != null) {
                    IconButton(onClick = {
                        onDelete(existingTx.id)
                        dismissWithCleanup()
                    }) {
                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

            // Amount display bar (shows live calculator expression + result)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(accentColor.copy(alpha = 0.12f))
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = srcCurrency.symbol,
                        style = MaterialTheme.typography.headlineMedium,
                        color = accentColor,
                        fontWeight = FontWeight.Bold
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        val displayExpr = if (isSplit && splitLines.isNotEmpty()) {
                            val totalMinor = splitLines.sumOf { MoneyMath.parseToMinorUnits(it.amountText, srcCurrency.decimals) ?: 0L }
                            MoneyMath.formatPlainMajor(totalMinor, srcCurrency.decimals)
                        } else {
                            expression.ifEmpty { "0" }
                        }
                        Text(
                            text = displayExpr,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!isSplit && CalculatorEngine.hasOperator(expression)) {
                            val preview = CalculatorEngine.evaluateToDisplayOrNull(expression, srcCurrency.decimals)
                            Text(
                                text = if (preview != null) "= $preview ${srcCurrency.code}" else errorDivideByZero,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (preview != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            if (validationError != null) {
                Text(
                    text = validationError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
            }

            // Account selector row
            Text(
                text = if (txType == TransactionType.TRANSFER) stringResource(R.string.from_account) else stringResource(R.string.tab_accounts),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(accounts.filter { !it.isArchived }, key = { it.id }) { acc ->
                    FilterChip(
                        selected = acc.id == selectedAccountId,
                        onClick = {
                            selectedAccountId = acc.id
                            validationError = null
                        },
                        label = { Text("${acc.name} (${acc.currencyCode})") },
                        leadingIcon = {
                            Icon(
                                IconsCatalog.resolve(acc.iconKey),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }

            // Destination Account + cross-currency rate for Transfer
            if (txType == TransactionType.TRANSFER) {
                Text(
                    text = stringResource(R.string.to_account),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(accounts.filter { !it.isArchived && it.id != selectedAccountId }, key = { it.id }) { acc ->
                        FilterChip(
                            selected = acc.id == selectedToAccountId,
                            onClick = {
                                selectedToAccountId = acc.id
                                validationError = null
                            },
                            label = { Text("${acc.name} (${acc.currencyCode})") }
                        )
                    }
                }
                if (isCrossCurrencyTransfer) {
                    OutlinedTextField(
                        value = customToAmountText,
                        onValueChange = {
                            customToAmountText = it
                            validationError = null
                        },
                        label = { Text("${stringResource(R.string.destination_amount)} (${dstCurrency.code})") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Category & Subcategory OR Split Transaction editor
            if (txType == TransactionType.EXPENSE || txType == TransactionType.INCOME) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.CallSplit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.split_transaction), style = MaterialTheme.typography.labelLarge)
                    }
                    Switch(
                        checked = isSplit,
                        onCheckedChange = { enabled ->
                            isSplit = enabled
                            validationError = null
                            if (enabled && splitLines.isEmpty()) {
                                val firstCat = selectedCategoryId ?: topCategories.firstOrNull()?.id ?: 0L
                                val secondCat = topCategories.firstOrNull { it.id != firstCat }?.id ?: firstCat
                                splitLines.add(SplitLineDraft(categoryId = firstCat, amountText = expression))
                                splitLines.add(SplitLineDraft(categoryId = secondCat, amountText = ""))
                            }
                        }
                    )
                }

                if (!isSplit) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(topCategories, key = { it.id }) { cat ->
                            FilterChip(
                                selected = cat.id == selectedCategoryId,
                                onClick = {
                                    selectedCategoryId = cat.id
                                    selectedSubcategoryId = null
                                },
                                label = { Text(cat.name) },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(Color(cat.colorHex)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            IconsCatalog.resolve(cat.iconKey),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            )
                        }
                    }

                    if (subcategories.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = selectedSubcategoryId == null,
                                    onClick = { selectedSubcategoryId = null },
                                    label = { Text(stringResource(R.string.none)) }
                                )
                            }
                            items(subcategories, key = { it.id }) { sub ->
                                FilterChip(
                                    selected = sub.id == selectedSubcategoryId,
                                    onClick = { selectedSubcategoryId = sub.id },
                                    label = { Text(sub.name) }
                                )
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        splitLines.forEachIndexed { idx, line ->
                            val lineCat = topCategories.firstOrNull { it.id == line.categoryId }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = true,
                                    onClick = {
                                        if (topCategories.isNotEmpty()) {
                                            val curIdx = topCategories.indexOfFirst { it.id == line.categoryId }
                                            val nextCat = topCategories[(curIdx + 1) % topCategories.size]
                                            splitLines[idx] = line.copy(categoryId = nextCat.id, subcategoryId = null)
                                        }
                                    },
                                    label = { Text(lineCat?.name ?: stringResource(R.string.category), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.weight(1.2f)
                                )
                                OutlinedTextField(
                                    value = line.amountText,
                                    onValueChange = {
                                        splitLines[idx] = line.copy(amountText = it)
                                        validationError = null
                                    },
                                    placeholder = { Text("0") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                if (splitLines.size > 2) {
                                    IconButton(onClick = { splitLines.removeAt(idx) }) {
                                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.delete))
                                    }
                                }
                            }
                        }
                        TextButton(
                            onClick = {
                                val nextCat = topCategories.firstOrNull()?.id ?: return@TextButton
                                splitLines.add(SplitLineDraft(categoryId = nextCat))
                            }
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.add_split_line))
                        }
                    }
                }
            }

            // Date + Note + Receipt row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = false,
                    onClick = { showDatePicker = true },
                    label = { Text(dateLabel) },
                    leadingIcon = { Icon(Icons.Rounded.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = receiptPath != null,
                    onClick = { receiptPickerLauncher.launch("image/*") },
                    label = { Text(stringResource(if (receiptPath != null) R.string.receipt_photo else R.string.attach_receipt)) },
                    leadingIcon = { Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                if (receiptPath != null) {
                    IconButton(onClick = {
                        if (receiptPath == newlyPickedReceiptPath && receiptPath != existingTx?.receiptPath) {
                            receiptStorage.deleteReceipt(receiptPath)
                            newlyPickedReceiptPath = null
                        }
                        receiptPath = null
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.remove_receipt))
                    }
                }
            }

            // Receipt thumbnail preview
            val receiptBitmap = remember(receiptPath) { receiptStorage.loadBitmap(receiptPath, 400) }
            if (receiptBitmap != null) {
                Image(
                    bitmap = receiptBitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.receipt_photo),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                placeholder = { Text(stringResource(R.string.note)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Tags row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tags.forEach { tag ->
                    val chosen = tag.id in selectedTagIds
                    FilterChip(
                        selected = chosen,
                        onClick = {
                            if (chosen) selectedTagIds.remove(tag.id) else selectedTagIds.add(tag.id)
                        },
                        label = { Text("#${tag.name}") }
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = { showNewTagDialog = true },
                    label = { Text("+ ${stringResource(R.string.add_tag)}") }
                )
            }

            HorizontalDivider()

            // Built-in 1Money Calculator Numpad
            if (!isSplit) {
                CalculatorNumpad(
                    expression = expression,
                    decimals = srcCurrency.decimals,
                    accentColor = accentColor,
                    onExpressionChange = {
                        expression = it
                        validationError = null
                    },
                    onConfirm = { triggerSave() },
                    onError = { validationError = errorDivideByZero }
                )
            } else {
                androidx.compose.material3.Button(
                    onClick = { triggerSave() },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = PeriodCalculator.localMillisToUtcMidnightMillis(timestamp)
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let {
                        timestamp = PeriodCalculator.utcDateMillisToLocalMillis(it)
                    }
                    showDatePicker = false
                }) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showNewTagDialog) {
        AlertDialog(
            onDismissRequest = { showNewTagDialog = false },
            title = { Text(stringResource(R.string.add_tag)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = newTagName,
                        onValueChange = { newTagName = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.tag_placeholder)) }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = newTagName.trim()
                    if (trimmed.isNotEmpty()) {
                        pendingNewTagName = trimmed
                        newTagName = ""
                    }
                    showNewTagDialog = false
                }) { Text(stringResource(R.string.add)) }
            },
            dismissButton = {
                TextButton(onClick = { showNewTagDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}
