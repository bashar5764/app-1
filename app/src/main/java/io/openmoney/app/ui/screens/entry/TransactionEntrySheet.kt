package io.openmoney.app.ui.screens.entry

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SplitLineDraft(
    val categoryId: Long,
    val subcategoryId: Long? = null,
    val amountText: String = "",
    val note: String = ""
)

private val SplitLinesSaver = listSaver<SnapshotStateList<SplitLineDraft>, String>(
    save = { list ->
        buildList(list.size * 4) {
            list.forEach { line ->
                add(line.categoryId.toString())
                add(line.subcategoryId?.toString().orEmpty())
                add(line.amountText)
                add(line.note)
            }
        }
    },
    restore = { saved ->
        saved.chunked(4).mapNotNull { chunk ->
            if (chunk.size < 4) return@mapNotNull null
            SplitLineDraft(
                categoryId = chunk[0].toLongOrNull() ?: -1L,
                subcategoryId = chunk[1].toLongOrNull(),
                amountText = chunk[2],
                note = chunk[3]
            )
        }.toMutableStateList()
    }
)

private val TagIdsSaver = listSaver<SnapshotStateList<Long>, Long>(
    save = { it.toList() },
    restore = { it.toMutableStateList() }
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
    onDismiss: () -> Unit,
    editingTransactionId: Long? = editingTransaction?.transaction?.id,
    onSuppressNextBackgroundLock: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    embedInModalSheet: Boolean = true
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val financeColors = LocalFinanceColors.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

    val errorNoAccount = stringResource(R.string.error_no_account)
    val errorSameAccount = stringResource(R.string.error_same_account)
    val errorInvalidAmount = stringResource(R.string.error_invalid_amount)
    val errorDivideByZero = stringResource(R.string.error_divide_by_zero)
    val errorExpressionIncomplete = stringResource(R.string.error_expression_incomplete)
    val errorAmountOverflow = stringResource(R.string.error_amount_overflow)
    val errorNoCategories = stringResource(R.string.error_no_categories)
    val errorDebtAccountLocked = stringResource(R.string.error_debt_account_locked)
    val msgReceiptSaveFailed = stringResource(R.string.msg_receipt_save_failed)
    val uncategorizedLabel = stringResource(R.string.uncategorized)

    val existingTx = editingTransaction?.transaction
    val isLoadingExisting = editingTransactionId != null && existingTx == null
    var initializedFromExisting by rememberSaveable(editingTransactionId) {
        mutableStateOf(existingTx != null)
    }

    var txTypeName by rememberSaveable(editingTransactionId) {
        mutableStateOf(
            when (existingTx?.type) {
                TransactionType.EXPENSE,
                TransactionType.INCOME,
                TransactionType.TRANSFER,
                TransactionType.ADJUSTMENT,
                TransactionType.DEBT_OUT,
                TransactionType.DEBT_IN -> existingTx.type.name
                else -> initialType.name
            }
        )
    }
    val txType = remember(txTypeName) {
        runCatching { TransactionType.valueOf(txTypeName) }.getOrDefault(TransactionType.EXPENSE)
    }
    val isDebtLinked = existingTx?.personId != null ||
        txType == TransactionType.DEBT_OUT ||
        txType == TransactionType.DEBT_IN
    val isTypeSwitchLocked = isDebtLinked || txType == TransactionType.ADJUSTMENT

    val selectableSourceAccounts = remember(accounts, existingTx?.accountId) {
        accounts.filter { !it.isArchived || it.id == existingTx?.accountId }
    }
    val defaultAccount = remember(selectableSourceAccounts, existingTx?.accountId, initialAccountId) {
        selectableSourceAccounts.firstOrNull { it.id == (existingTx?.accountId ?: initialAccountId) }
            ?: selectableSourceAccounts.firstOrNull { !it.isArchived }
            ?: selectableSourceAccounts.firstOrNull()
    }

    var selectedAccountId by rememberSaveable(editingTransactionId) {
        mutableLongStateOf(defaultAccount?.id ?: 0L)
    }
    var selectedToAccountId by rememberSaveable(editingTransactionId) {
        mutableLongStateOf(
            existingTx?.toAccountId
                ?: selectableSourceAccounts.firstOrNull { !it.isArchived && it.id != (defaultAccount?.id ?: 0L) }?.id
                ?: 0L
        )
    }

    LaunchedEffect(selectableSourceAccounts, existingTx?.id) {
        if (editingTransactionId == null && selectedAccountId == 0L && defaultAccount != null) {
            selectedAccountId = defaultAccount.id
            if (selectedToAccountId == 0L || selectedToAccountId == defaultAccount.id) {
                selectedToAccountId = selectableSourceAccounts
                    .firstOrNull { !it.isArchived && it.id != defaultAccount.id }?.id ?: 0L
            }
        }
    }

    val selectableDestAccounts = remember(accounts, existingTx?.toAccountId, selectedAccountId) {
        accounts.filter { (!it.isArchived || it.id == existingTx?.toAccountId) && it.id != selectedAccountId }
    }

    val currentAccount = accounts.firstOrNull { it.id == selectedAccountId }
    val toAccount = accounts.firstOrNull { it.id == selectedToAccountId }
    val srcCurrency = CurrencyCatalog.find(currentAccount?.currencyCode ?: existingTx?.currencyCode ?: baseCurrency, customCurrencies)
    val dstCurrency = CurrencyCatalog.find(toAccount?.currencyCode ?: existingTx?.toCurrencyCode ?: srcCurrency.code, customCurrencies)
    val isCrossCurrencyTransfer = txType == TransactionType.TRANSFER &&
        toAccount != null &&
        !srcCurrency.code.equals(dstCurrency.code, ignoreCase = true)

    var expression by rememberSaveable(editingTransactionId) {
        mutableStateOf(
            if (existingTx != null) MoneyMath.formatPlainMajor(existingTx.amountMinor, srcCurrency.decimals)
            else ""
        )
    }

    var customToAmountText by rememberSaveable(editingTransactionId) {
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

    var selectedCategoryId by rememberSaveable(editingTransactionId) {
        mutableStateOf(
            existingTx?.categoryId
                ?: initialCategoryId
                ?: topCategories.firstOrNull()?.id
        )
    }
    var selectedSubcategoryId by rememberSaveable(editingTransactionId) {
        mutableStateOf(existingTx?.subcategoryId)
    }

    val subcategories = remember(categories, selectedCategoryId) {
        if (selectedCategoryId == null) emptyList()
        else categories.filter { it.parentId == selectedCategoryId && !it.isArchived }
    }

    var isSplit by rememberSaveable(editingTransactionId) {
        mutableStateOf(existingTx?.isSplit ?: false)
    }
    val splitLines = rememberSaveable(editingTransactionId, saver = SplitLinesSaver) {
        editingTransaction?.splitItems.orEmpty().map { sp ->
            SplitLineDraft(
                categoryId = sp.categoryId,
                subcategoryId = sp.subcategoryId,
                amountText = MoneyMath.formatPlainMajor(sp.amountMinor, srcCurrency.decimals),
                note = sp.note
            )
        }.toMutableStateList()
    }

    var note by rememberSaveable(editingTransactionId) { mutableStateOf(existingTx?.note ?: "") }
    var timestamp by rememberSaveable(editingTransactionId) { mutableLongStateOf(existingTx?.timestamp ?: System.currentTimeMillis()) }
    var receiptPath by rememberSaveable(editingTransactionId) { mutableStateOf(existingTx?.receiptPath) }
    var newlyPickedReceiptPath by rememberSaveable(editingTransactionId) { mutableStateOf<String?>(null) }
    var validationError by rememberSaveable(editingTransactionId) { mutableStateOf<String?>(null) }
    val selectedTagIds = rememberSaveable(editingTransactionId, saver = TagIdsSaver) {
        editingTransaction?.tags.orEmpty().map { it.id }.toMutableStateList()
    }

    var showDatePicker by rememberSaveable(editingTransactionId) { mutableStateOf(false) }
    var showNewTagDialog by rememberSaveable(editingTransactionId) { mutableStateOf(false) }
    var newTagName by rememberSaveable(editingTransactionId) { mutableStateOf("") }
    var splitPickerIndex by rememberSaveable(editingTransactionId) { mutableStateOf<Int?>(null) }
    var showDeleteConfirm by rememberSaveable(editingTransactionId) { mutableStateOf(false) }
    var pendingNewTagName by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }

    // Populate fields when editingTransaction arrives asynchronously (e.g. after rotation)
    LaunchedEffect(editingTransaction?.transaction?.id) {
        val loaded = editingTransaction ?: return@LaunchedEffect
        if (!initializedFromExisting) {
            val tx = loaded.transaction
            val acc = accounts.firstOrNull { it.id == tx.accountId }
            val dstAcc = accounts.firstOrNull { it.id == tx.toAccountId }
            val txSrcCurr = CurrencyCatalog.find(acc?.currencyCode ?: tx.currencyCode, customCurrencies)
            val txDstCurr = CurrencyCatalog.find(dstAcc?.currencyCode ?: tx.toCurrencyCode ?: txSrcCurr.code, customCurrencies)
            txTypeName = tx.type.name
            selectedAccountId = tx.accountId
            selectedToAccountId = tx.toAccountId
                ?: accounts.firstOrNull { !it.isArchived && it.id != tx.accountId }?.id
                ?: 0L
            expression = MoneyMath.formatPlainMajor(tx.amountMinor, txSrcCurr.decimals)
            customToAmountText = tx.toAmountMinor?.let {
                MoneyMath.formatPlainMajor(it, txDstCurr.decimals)
            }.orEmpty()
            selectedCategoryId = tx.categoryId
            selectedSubcategoryId = tx.subcategoryId
            isSplit = tx.isSplit
            splitLines.clear()
            loaded.splitItems.forEach { sp ->
                splitLines.add(
                    SplitLineDraft(
                        categoryId = sp.categoryId,
                        subcategoryId = sp.subcategoryId,
                        amountText = MoneyMath.formatPlainMajor(sp.amountMinor, txSrcCurr.decimals),
                        note = sp.note
                    )
                )
            }
            note = tx.note
            timestamp = tx.timestamp
            receiptPath = tx.receiptPath
            selectedTagIds.clear()
            loaded.tags.forEach { selectedTagIds.add(it.id) }
            initializedFromExisting = true
        }
    }

    LaunchedEffect(pendingNewTagName) {
        val tagToCreate = pendingNewTagName ?: return@LaunchedEffect
        try {
            val id = withContext(Dispatchers.IO) { onCreateTag(tagToCreate) }
            if (id > 0L && id !in selectedTagIds) selectedTagIds.add(id)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            onShowMessage(e.message ?: errorInvalidAmount)
        } finally {
            pendingNewTagName = null
        }
    }

    // Auto-compute default cross-currency destination amount, or clear stale value when no rate exists
    LaunchedEffect(expression, isCrossCurrencyTransfer, srcCurrency.code, dstCurrency.code) {
        if (isCrossCurrencyTransfer && existingTx == null) {
            val rate = MoneyMath.resolveRateOrNull(srcCurrency.code, dstCurrency.code, exchangeRates, baseCurrency)
            if (rate == null) {
                customToAmountText = ""
            } else {
                val evaluated = CalculatorEngine.evaluate(expression)
                if (evaluated != null && evaluated > BigDecimal.ZERO) {
                    val srcMinor = MoneyMath.toMinorUnitsOrNull(evaluated, srcCurrency.decimals)
                    if (srcMinor != null) {
                        val dstMinor = MoneyMath.convert(srcMinor, srcCurrency.decimals, dstCurrency.decimals, rate)
                        customToAmountText = MoneyMath.formatPlainMajor(dstMinor, dstCurrency.decimals)
                    }
                }
            }
        }
    }

    val receiptPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val oldUnsaved = newlyPickedReceiptPath
            val existingReceipt = existingTx?.receiptPath
            scope.launch {
                val savedPath = withContext(Dispatchers.IO) {
                    receiptStorage.saveReceiptFromUri(uri)
                }
                if (savedPath != null) {
                    if (oldUnsaved != null && oldUnsaved != existingReceipt) {
                        withContext(Dispatchers.IO) {
                            receiptStorage.deleteReceipt(oldUnsaved)
                        }
                    }
                    newlyPickedReceiptPath = savedPath
                    receiptPath = savedPath
                } else {
                    onShowMessage(msgReceiptSaveFailed)
                }
            }
        }
    }

    fun calculatorErrorMessage(expr: String): String = when {
        CalculatorEngine.isDivisionByZero(expr) -> errorDivideByZero
        CalculatorEngine.hasTrailingOperator(expr) -> errorExpressionIncomplete
        else -> errorInvalidAmount
    }

    fun dismissWithCleanup() {
        val unsaved = newlyPickedReceiptPath
        val existingReceipt = existingTx?.receiptPath
        if (unsaved != null && unsaved != existingReceipt) {
            scope.launch(Dispatchers.IO) {
                receiptStorage.deleteReceipt(unsaved)
            }
        }
        newlyPickedReceiptPath = null
        onDismiss()
    }

    fun normalizeExpressionForDecimals(expr: String, decimals: Int): String {
        if (expr.isEmpty() || CalculatorEngine.hasOperator(expr)) return expr
        val normalized = MoneyMath.normalizeDigits(expr)
        val dotIndex = normalized.indexOf('.')
        if (dotIndex < 0) return expr
        val fracLen = normalized.length - dotIndex - 1
        return if (decimals == 0) {
            normalized.substring(0, dotIndex)
        } else if (fracLen > decimals) {
            normalized.substring(0, dotIndex + 1 + decimals)
        } else {
            expr
        }
    }

    val accentColor = when (txType) {
        TransactionType.EXPENSE, TransactionType.DEBT_OUT -> financeColors.expense
        TransactionType.INCOME, TransactionType.DEBT_IN -> financeColors.income
        TransactionType.TRANSFER -> financeColors.transfer
        TransactionType.ADJUSTMENT -> MaterialTheme.colorScheme.primary
    }

    val dateLabel = remember(timestamp, locale) {
        Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))
    }

    fun triggerSave() {
        if (isSaving || isDeleting || isLoadingExisting) return
        validationError = null

        val accId = selectedAccountId
        if (accId == 0L) {
            validationError = errorNoAccount
            return
        }
        if (isDebtLinked && existingTx != null) {
            val acc = accounts.firstOrNull { it.id == accId }
            if (acc != null && !acc.currencyCode.equals(existingTx.currencyCode, ignoreCase = true)) {
                validationError = errorDebtAccountLocked
                return
            }
        }

        val finalToAccountId = if (txType == TransactionType.TRANSFER) selectedToAccountId else null
        if (txType == TransactionType.TRANSFER && (finalToAccountId == null || finalToAccountId == 0L || finalToAccountId == accId)) {
            validationError = errorSameAccount
            return
        }

        val isSplitSupported = txType == TransactionType.EXPENSE || txType == TransactionType.INCOME
        val splitEntities = if (isSplit && isSplitSupported) {
            if (topCategories.isEmpty()) {
                validationError = errorNoCategories
                return
            }
            val parsedLines = mutableListOf<SplitItemEntity>()
            for (line in splitLines) {
                val trimmed = line.amountText.trim()
                if (trimmed.isEmpty()) continue
                val eval = CalculatorEngine.evaluate(trimmed)
                if (eval == null) {
                    validationError = errorInvalidAmount
                    return
                }
                val amt = MoneyMath.toMinorUnitsOrNull(eval, srcCurrency.decimals)
                if (amt == null) {
                    validationError = errorAmountOverflow
                    return
                }
                if (amt < 0L) {
                    validationError = errorInvalidAmount
                    return
                }
                if (amt == 0L) continue
                if (line.categoryId <= 0L || topCategories.none { it.id == line.categoryId }) {
                    validationError = errorNoCategories
                    return
                }
                parsedLines.add(
                    SplitItemEntity(
                        transactionId = existingTx?.id ?: 0L,
                        categoryId = line.categoryId,
                        subcategoryId = line.subcategoryId,
                        amountMinor = amt,
                        note = line.note.trim()
                    )
                )
            }
            parsedLines
        } else {
            emptyList()
        }

        val amountMinor = if (isSplit && isSplitSupported) {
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
                validationError = calculatorErrorMessage(expression)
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
            if (parsed == null) {
                validationError = errorAmountOverflow
                return
            }
            if (parsed <= 0L) {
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
                dstMajor.divide(srcMajor, 6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            } else null
        } else null

        val entity = TransactionEntity(
            id = existingTx?.id ?: 0L,
            type = txType,
            accountId = accId,
            toAccountId = finalToAccountId,
            categoryId = if (isSplitSupported) {
                if (splitEntities.isNotEmpty()) null else selectedCategoryId
            } else null,
            subcategoryId = if (isSplitSupported) {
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
        // LedgerRepository.saveTransaction deletes replaced receipt files post-commit.
        isSaving = true
        newlyPickedReceiptPath = null
        onSave(entity, splitEntities, selectedTagIds.toList())
        onDismiss()
    }

    val sheetBody: @Composable () -> Unit = {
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
                            enabled = !isTypeSwitchLocked && !isLoadingExisting,
                            selected = txType == mode,
                            onClick = {
                                txTypeName = mode.name
                                validationError = null
                                if (mode == TransactionType.TRANSFER && selectedToAccountId == selectedAccountId) {
                                    selectedToAccountId = selectableSourceAccounts
                                        .firstOrNull { !it.isArchived && it.id != selectedAccountId }?.id ?: 0L
                                }
                                if (mode == TransactionType.EXPENSE || mode == TransactionType.INCOME) {
                                    val kind = if (mode == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                                    val validCats = categories.filter { it.kind == kind && it.parentId == null && !it.isArchived }
                                    val firstCat = validCats.firstOrNull()
                                    val validIds = validCats.map { it.id }.toSet()
                                    selectedCategoryId = firstCat?.id
                                    selectedSubcategoryId = null
                                    if (validCats.isEmpty()) {
                                        validationError = errorNoCategories
                                    } else if (splitLines.isNotEmpty() && firstCat != null) {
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
                    IconButton(
                        enabled = !isLoadingExisting && !isSaving && !isDeleting,
                        onClick = { showDeleteConfirm = true }
                    ) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = MaterialTheme.colorScheme.error
                        )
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
                            val totalBig = splitLines.fold(BigInteger.ZERO) { acc, line ->
                                val parsed = MoneyMath.parseToMinorUnits(line.amountText, srcCurrency.decimals)
                                if (parsed != null && parsed > 0L) acc + BigInteger.valueOf(parsed) else acc
                            }
                            if (totalBig == BigInteger.ZERO) {
                                "0"
                            } else {
                                BigDecimal(totalBig, srcCurrency.decimals).toPlainString()
                            }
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
                                text = if (preview != null) "= $preview ${srcCurrency.code}" else calculatorErrorMessage(expression),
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
                items(selectableSourceAccounts, key = { it.id }) { acc ->
                    val currencyMismatch = isDebtLinked && existingTx != null &&
                        !acc.currencyCode.equals(existingTx.currencyCode, ignoreCase = true)
                    FilterChip(
                        enabled = !currencyMismatch && !isLoadingExisting,
                        selected = acc.id == selectedAccountId,
                        onClick = {
                            selectedAccountId = acc.id
                            val nextCurr = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
                            expression = normalizeExpressionForDecimals(expression, nextCurr.decimals)
                            if (selectedToAccountId == acc.id) {
                                selectedToAccountId = selectableSourceAccounts
                                    .firstOrNull { !it.isArchived && it.id != acc.id }?.id ?: 0L
                            }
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
            if (isDebtLinked && existingTx != null) {
                Text(
                    text = stringResource(R.string.error_debt_account_locked),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Destination Account + cross-currency rate for Transfer
            if (txType == TransactionType.TRANSFER) {
                Text(
                    text = stringResource(R.string.to_account),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(selectableDestAccounts, key = { it.id }) { acc ->
                        FilterChip(
                            enabled = !isLoadingExisting,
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
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
                        enabled = !isLoadingExisting,
                        onCheckedChange = { enabled ->
                            validationError = null
                            if (enabled && topCategories.isEmpty()) {
                                validationError = errorNoCategories
                                return@Switch
                            }
                            isSplit = enabled
                            if (enabled && splitLines.isEmpty()) {
                                val firstCat = selectedCategoryId?.takeIf { id -> topCategories.any { it.id == id } }
                                    ?: topCategories.first().id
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
                            item(key = "sub_none") {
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
                            val lineCat = if (line.categoryId > 0L) {
                                topCategories.firstOrNull { it.id == line.categoryId }
                            } else {
                                null
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = lineCat != null,
                                    onClick = {
                                        if (topCategories.isEmpty()) {
                                            validationError = errorNoCategories
                                        } else {
                                            splitPickerIndex = idx
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = lineCat?.name ?: uncategorizedLabel,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.weight(1.2f)
                                )
                                OutlinedTextField(
                                    value = line.amountText,
                                    onValueChange = {
                                        splitLines[idx] = line.copy(amountText = it)
                                        validationError = null
                                    },
                                    placeholder = { Text("0") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
                                val nextCat = topCategories.firstOrNull()?.id
                                if (nextCat == null) {
                                    validationError = errorNoCategories
                                } else {
                                    splitLines.add(SplitLineDraft(categoryId = nextCat))
                                }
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
                    onClick = {
                        onSuppressNextBackgroundLock()
                        receiptPickerLauncher.launch("image/*")
                    },
                    label = { Text(stringResource(if (receiptPath != null) R.string.receipt_photo else R.string.attach_receipt)) },
                    leadingIcon = { Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                if (receiptPath != null) {
                    IconButton(onClick = {
                        val current = receiptPath
                        val unsaved = newlyPickedReceiptPath
                        if (current != null && current == unsaved && current != existingTx?.receiptPath) {
                            scope.launch(Dispatchers.IO) {
                                receiptStorage.deleteReceipt(current)
                            }
                            newlyPickedReceiptPath = null
                        }
                        receiptPath = null
                    }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.remove_receipt))
                    }
                }
            }

            // Receipt thumbnail preview loaded off the main thread
            var receiptBitmap by remember(receiptPath) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(receiptPath) {
                val path = receiptPath
                receiptBitmap = if (path == null) {
                    null
                } else {
                    withContext(Dispatchers.IO) { receiptStorage.loadBitmap(path, 400) }
                }
            }
            if (receiptBitmap != null) {
                Image(
                    bitmap = receiptBitmap!!.asImageBitmap(),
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
                    onError = { validationError = calculatorErrorMessage(expression) }
                )
            } else {
                Button(
                    enabled = !isSaving && !isDeleting && !isLoadingExisting,
                    onClick = { triggerSave() },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }

        val activePickerIndex = splitPickerIndex
    if (activePickerIndex != null && activePickerIndex in splitLines.indices) {
        AlertDialog(
            onDismissRequest = { splitPickerIndex = null },
            title = { Text(stringResource(R.string.category)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    topCategories.forEach { cat ->
                        TextButton(
                            onClick = {
                                splitLines[activePickerIndex] = splitLines[activePickerIndex].copy(
                                    categoryId = cat.id,
                                    subcategoryId = null
                                )
                                validationError = null
                                splitPickerIndex = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color(cat.colorHex)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        IconsCatalog.resolve(cat.iconKey),
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Text(cat.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { splitPickerIndex = null }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }

    if (showDeleteConfirm && existingTx != null && onDelete != null) {
        val label = existingTx.note.ifBlank {
            "${srcCurrency.symbol}${MoneyMath.formatPlainMajor(existingTx.amountMinor, srcCurrency.decimals)}"
        }
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.confirm_delete_generic_title)) },
            text = { Text(stringResource(R.string.confirm_delete_generic_message, label)) },
            confirmButton = {
                TextButton(
                    enabled = !isDeleting,
                    onClick = {
                        if (!isDeleting) {
                            isDeleting = true
                            showDeleteConfirm = false
                            onDelete(existingTx.id)
                            dismissWithCleanup()
                        }
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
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
                        timestamp = PeriodCalculator.utcDateMillisToLocalMillis(it, existingLocalMillis = timestamp)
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

    if (embedInModalSheet) {
        ModalBottomSheet(
            onDismissRequest = ::dismissWithCleanup,
            sheetState = sheetState
        ) {
            sheetBody()
        }
    } else {
        sheetBody()
    }
}
