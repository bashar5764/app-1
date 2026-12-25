package io.openmoney.app.data.backup

import androidx.room.withTransaction
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.AccountType
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.TagEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionTagCrossRef
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.LedgerRepository
import io.openmoney.app.ui.theme.IconsCatalog
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

enum class CsvImportError {
    EMPTY_FILE,
    INVALID_HEADER,
    UNCLOSED_QUOTE
}

data class CsvImportSummary(
    val rowsImported: Int,
    val rowsSkipped: Int,
    val accountsCreated: Int,
    val categoriesCreated: Int,
    val duplicatesSkipped: Int = 0,
    val errorCode: CsvImportError? = null,
    val errorMessage: String? = null
)

/**
 * Handles both standard OpenMoney CSV export/import and direct 1Money CSV migration.
 *
 * 1Money CSV format:
 *   DATE,TYPE,FROM ACCOUNT,TO ACCOUNT,AMOUNT,CURRENCY,AMOUNT 2,CURRENCY 2,TAGS,NOTES
 *   - For Expense: FROM ACCOUNT = account name, TO ACCOUNT = "Category" or "Category (Subcategory)"
 *   - For Income:  FROM ACCOUNT = "Category" (or account), TO ACCOUNT = account (or category)
 *   - For Transfer: FROM ACCOUNT = source account, TO ACCOUNT = destination account, AMOUNT 2/CURRENCY 2 = destination amount
 */
class CsvManager(
    private val db: OpenMoneyDatabase,
    private val ledger: LedgerRepository
) {
    private val isoDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

    suspend fun exportOpenMoneyCsv(customCurrencies: List<CurrencyInfo> = emptyList()): String {
        val accounts = db.accountDao().getAllAccounts().associateBy { it.id }
        val categories = db.categoryDao().getAllCategories().associateBy { it.id }
        val tags = db.tagDao().getAllTags().associateBy { it.id }
        val tagRefs = db.transactionDao().getAllTransactionTags().groupBy({ it.transactionId }, { it.tagId })
        val splitsByTx = db.transactionDao().getAllSplitItems().groupBy { it.transactionId }
        val txs = db.transactionDao().getAllTransactions()

        val sb = StringBuilder()
        // Prepend UTF-8 BOM so Microsoft Excel correctly detects UTF-8 (Arabic text)
        sb.append('\uFEFF')
        sb.appendLine("Date,Type,Account,ToAccount,Category,Subcategory,Amount,Currency,ToAmount,ToCurrency,Tags,Note")

        for (tx in txs) {
            val dateStr = Instant.ofEpochMilli(tx.timestamp)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .format(isoDateFormatter)
            val srcCurr = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val dstCurr = tx.toCurrencyCode?.let { CurrencyCatalog.find(it, customCurrencies) }
            val accName = accounts[tx.accountId]?.name.orEmpty()
            val toAccName = tx.toAccountId?.let { accounts[it]?.name }.orEmpty()
            val tagStr = tagRefs[tx.id].orEmpty().mapNotNull { tags[it]?.name }.joinToString(";")
            val splits = splitsByTx[tx.id].orEmpty()

            if (tx.isSplit && splits.isNotEmpty()) {
                for (split in splits) {
                    val splitCatName = categories[split.categoryId]?.name.orEmpty()
                    val splitSubName = split.subcategoryId?.let { categories[it]?.name }.orEmpty()
                    val splitAmtStr = MoneyMath.formatPlainMajor(split.amountMinor, srcCurr.decimals)
                    val combinedNote = listOf(tx.note, split.note)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .joinToString(" — ")
                    val cols = listOf(
                        escapeCsv(dateStr),
                        escapeCsv(tx.type.name),
                        escapeCsvText(accName),
                        escapeCsvText(toAccName),
                        escapeCsvText(splitCatName),
                        escapeCsvText(splitSubName),
                        escapeCsv(splitAmtStr),
                        escapeCsvText(tx.currencyCode),
                        "",
                        "",
                        escapeCsvText(tagStr),
                        escapeCsvText(combinedNote)
                    )
                    sb.appendLine(cols.joinToString(","))
                }
                continue
            }

            val catName = tx.categoryId?.let { categories[it]?.name }.orEmpty()
            val subName = tx.subcategoryId?.let { categories[it]?.name }.orEmpty()
            val amountStr = MoneyMath.formatPlainMajor(tx.amountMinor, srcCurr.decimals)
            val toAmountStr = if (tx.toAmountMinor != null && dstCurr != null) {
                MoneyMath.formatPlainMajor(tx.toAmountMinor, dstCurr.decimals)
            } else ""

            val cols = listOf(
                escapeCsv(dateStr),
                escapeCsv(tx.type.name),
                escapeCsvText(accName),
                escapeCsvText(toAccName),
                escapeCsvText(catName),
                escapeCsvText(subName),
                escapeCsv(amountStr),
                escapeCsvText(tx.currencyCode),
                escapeCsv(toAmountStr),
                escapeCsvText(tx.toCurrencyCode.orEmpty()),
                escapeCsvText(tagStr),
                escapeCsvText(tx.note)
            )
            sb.appendLine(cols.joinToString(","))
        }
        return sb.toString()
    }

    suspend fun importCsvAutoDetect(
        csvText: String,
        defaultCurrency: String = "USD",
        customCurrencies: List<CurrencyInfo> = emptyList(),
        skipDuplicates: Boolean = true
    ): CsvImportSummary {
        val rows = try {
            parseCsvStrict(csvText)
        } catch (e: IllegalArgumentException) {
            return CsvImportSummary(0, 0, 0, 0, errorCode = CsvImportError.UNCLOSED_QUOTE, errorMessage = e.message)
        }
        if (rows.isEmpty() || rows.all { r -> r.all { it.isBlank() } }) {
            return CsvImportSummary(0, 0, 0, 0, errorCode = CsvImportError.EMPTY_FILE, errorMessage = "CSV file is empty")
        }
        val header = rows.first().map { it.trim().lowercase(Locale.ROOT) }
        val is1Money = header.any {
            it == "from account" ||
                it == "amount 2" ||
                it == "счет" ||
                it == "со счета" ||
                it == "من حساب" ||
                it == "إلى حساب" ||
                it == "المبلغ 2"
        }
        return if (is1Money) {
            import1MoneyRows(rows, defaultCurrency, customCurrencies, skipDuplicates)
        } else {
            importOpenMoneyRows(rows, defaultCurrency, customCurrencies, skipDuplicates)
        }
    }

    suspend fun import1MoneyCsv(
        csvText: String,
        defaultCurrency: String = "USD",
        customCurrencies: List<CurrencyInfo> = emptyList(),
        skipDuplicates: Boolean = true
    ): CsvImportSummary {
        val rows = try {
            parseCsvStrict(csvText)
        } catch (e: IllegalArgumentException) {
            return CsvImportSummary(0, 0, 0, 0, errorCode = CsvImportError.UNCLOSED_QUOTE, errorMessage = e.message)
        }
        if (rows.isEmpty() || rows.all { r -> r.all { it.isBlank() } }) {
            return CsvImportSummary(0, 0, 0, 0, errorCode = CsvImportError.EMPTY_FILE, errorMessage = "CSV file is empty")
        }
        return import1MoneyRows(rows, defaultCurrency, customCurrencies, skipDuplicates)
    }

    private suspend fun import1MoneyRows(
        rows: List<List<String>>,
        defaultCurrency: String,
        customCurrencies: List<CurrencyInfo>,
        skipDuplicates: Boolean
    ): CsvImportSummary {
        val header = rows.first().map { it.trim().lowercase(Locale.ROOT) }
        fun colIndex(vararg names: String): Int {
            for (n in names) {
                val i = header.indexOf(n)
                if (i >= 0) return i
            }
            return -1
        }
        fun List<String>.col(idx: Int): String = if (idx >= 0) getOrNull(idx).orEmpty() else ""

        val iDate = colIndex("date", "дата", "التاريخ")
        val iType = colIndex("type", "тип", "النوع")
        val iFrom = colIndex("from account", "from", "со счета", "счет", "من حساب")
        val iTo = colIndex("to account", "to", "на счет", "إلى حساب")
        val iAmt = colIndex("amount", "сумма", "المبلغ")
        if (iDate < 0 || iType < 0 || iAmt < 0 || (iFrom < 0 && iTo < 0)) {
            return CsvImportSummary(
                0, 0, 0, 0,
                errorCode = CsvImportError.INVALID_HEADER,
                errorMessage = "Unrecognized 1Money CSV header"
            )
        }
        if (rows.size < 2) return CsvImportSummary(0, 0, 0, 0)

        val iCurr = colIndex("currency", "валюта", "العملة")
        val iAmt2 = colIndex("amount 2", "сумма 2", "المبلغ 2")
        val iCurr2 = colIndex("currency 2", "валюта 2", "العملة 2")
        val iTags = colIndex("tags", "теги", "الوسوم")
        val iNotes = colIndex("notes", "note", "заметки", "ملاحظات")

        var imported = 0
        var skipped = 0
        var duplicatesSkipped = 0
        var accountsCreated = 0
        var categoriesCreated = 0

        // Pre-scan expense/transfer account names in the CSV to detect reversed 1Money Income rows
        val knownAccountNamesInCsv = rows.drop(1).mapNotNull { r ->
            val parsedType = parse1MoneyType(r.col(iType))
            if (parsedType == TransactionType.EXPENSE || parsedType == TransactionType.TRANSFER) {
                unescapeFormulaNeutralization(r.col(iFrom)).trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
            } else null
        }.toSet()

        db.withTransaction {
            val accountDao = db.accountDao()
            val categoryDao = db.categoryDao()
            val tagDao = db.tagDao()
            val txDao = db.transactionDao()

            val existingFingerprints = if (skipDuplicates) {
                val accById = accountDao.getAllAccounts().associateBy { it.id }
                val catById = categoryDao.getAllCategories().associateBy { it.id }
                txDao.getAllTransactions().groupingBy { tx ->
                    fingerprint(
                        timestamp = tx.timestamp,
                        type = tx.type,
                        accountName = accById[tx.accountId]?.name.orEmpty(),
                        toAccountName = tx.toAccountId?.let { accById[it]?.name }.orEmpty(),
                        amountMinor = tx.amountMinor,
                        toAmountMinor = tx.toAmountMinor,
                        currency = tx.currencyCode,
                        toCurrency = tx.toCurrencyCode,
                        note = tx.note,
                        categoryName = tx.categoryId?.let { catById[it]?.name }.orEmpty(),
                        subcategoryName = tx.subcategoryId?.let { catById[it]?.name }.orEmpty()
                    )
                }.eachCount().toMutableMap()
            } else mutableMapOf()

            suspend fun findExistingAccountName(rawName: String, currency: String): String {
                val clean = rawName.trim().ifEmpty { "Cash" }
                val targetCurr = currency.uppercase(Locale.ROOT).ifEmpty { defaultCurrency.uppercase(Locale.ROOT) }
                accountDao.findByNameAndCurrency(clean, targetCurr)?.let { return it.name }
                val sameNameOtherCurr = accountDao.findByName(clean)
                return if (sameNameOtherCurr != null) "$clean ($targetCurr)" else clean
            }

            suspend fun ensureAccount(name: String, currency: String): Long {
                val clean = name.trim().ifEmpty { "Cash" }
                val targetCurr = currency.uppercase(Locale.ROOT).ifEmpty { defaultCurrency.uppercase(Locale.ROOT) }
                accountDao.findByNameAndCurrency(clean, targetCurr)?.let { return it.id }
                val sameNameOtherCurr = accountDao.findByName(clean)
                val finalName = if (sameNameOtherCurr != null) "$clean ($targetCurr)" else clean
                accountDao.findByNameAndCurrency(finalName, targetCurr)?.let { return it.id }
                accountsCreated++
                return accountDao.insert(
                    AccountEntity(
                        name = finalName,
                        type = AccountType.REGULAR,
                        currencyCode = targetCurr,
                        colorHex = IconsCatalog.paletteColors[accountsCreated % IconsCatalog.paletteColors.size]
                    )
                )
            }

            suspend fun ensureCategoryAndSub(rawName: String, kind: CategoryKind): Pair<Long, Long?> {
                val (parentName, subName) = splitCategoryAndSubcategory(rawName)
                val cleanParent = parentName.ifEmpty { if (kind == CategoryKind.INCOME) "Income" else "Other" }
                val parentId = categoryDao.findTopLevelByName(cleanParent, kind)?.id ?: run {
                    categoriesCreated++
                    categoryDao.insert(
                        CategoryEntity(
                            name = cleanParent,
                            kind = kind,
                            colorHex = IconsCatalog.paletteColors[categoriesCreated % IconsCatalog.paletteColors.size]
                        )
                    )
                }
                val subId = if (!subName.isNullOrBlank()) {
                    categoryDao.findSubcategoryByName(subName, parentId)?.id ?: run {
                        categoriesCreated++
                        categoryDao.insert(
                            CategoryEntity(
                                name = subName,
                                kind = kind,
                                parentId = parentId,
                                colorHex = IconsCatalog.paletteColors[categoriesCreated % IconsCatalog.paletteColors.size]
                            )
                        )
                    }
                } else null
                return parentId to subId
            }

            for (row in rows.drop(1)) {
                if (row.all { it.isBlank() }) continue
                val rawDate = row.col(iDate).trim()
                val rawType = row.col(iType)
                val fromField = unescapeFormulaNeutralization(row.col(iFrom)).trim()
                val toField = unescapeFormulaNeutralization(row.col(iTo)).trim()
                val rawAmt = row.col(iAmt).trim()
                val curr1 = unescapeFormulaNeutralization(row.col(iCurr)).trim().uppercase(Locale.ROOT).ifEmpty { defaultCurrency.uppercase(Locale.ROOT) }
                val rawAmt2 = row.col(iAmt2).trim()
                val curr2 = unescapeFormulaNeutralization(row.col(iCurr2)).trim().uppercase(Locale.ROOT).ifEmpty { curr1 }
                val rawTags = unescapeFormulaNeutralization(row.col(iTags)).trim()
                val notes = unescapeFormulaNeutralization(row.col(iNotes))

                val currInfo1 = CurrencyCatalog.find(curr1, customCurrencies)
                val currInfo2 = CurrencyCatalog.find(curr2, customCurrencies)
                val amtMinor = MoneyMath.parseToMinorUnits(rawAmt, currInfo1.decimals)
                    ?.let { if (it == Long.MIN_VALUE) null else kotlin.math.abs(it) }
                if (amtMinor == null || amtMinor <= 0L) {
                    skipped++
                    continue
                }
                val ts = parseFlexibleDateMillisOrNull(rawDate)
                if (ts == null) {
                    skipped++
                    continue
                }

                val txType = parse1MoneyType(rawType)
                if (txType == null) {
                    skipped++
                    continue
                }

                val txEntity = when (txType) {
                    TransactionType.EXPENSE -> {
                        val accResolvedName = findExistingAccountName(fromField, currInfo1.code)
                        val (parsedParent, parsedSub) = splitCategoryAndSubcategory(toField)
                        val catKey = parsedParent.ifEmpty { "Other" }
                        val subKey = parsedSub.orEmpty()
                        if (skipDuplicates) {
                            val fp = fingerprint(ts, TransactionType.EXPENSE, accResolvedName, "", amtMinor, null, currInfo1.code, null, notes, catKey, subKey)
                            val rem = existingFingerprints[fp] ?: 0
                            if (rem > 0) {
                                existingFingerprints[fp] = rem - 1
                                duplicatesSkipped++
                                skipped++
                                continue
                            }
                        }
                        val accId = ensureAccount(fromField, currInfo1.code)
                        val (catId, subId) = ensureCategoryAndSub(toField, CategoryKind.EXPENSE)
                        TransactionEntity(
                            type = TransactionType.EXPENSE,
                            accountId = accId,
                            categoryId = catId,
                            subcategoryId = subId,
                            amountMinor = amtMinor,
                            currencyCode = currInfo1.code,
                            timestamp = ts,
                            note = notes
                        )
                    }
                    TransactionType.INCOME -> {
                        val fromIsKnownAcc = fromField.isNotEmpty() && (
                            fromField.lowercase(Locale.ROOT) in knownAccountNamesInCsv ||
                                accountDao.findByName(fromField) != null
                            )
                        val toIsKnownAcc = toField.isNotEmpty() && (
                            toField.lowercase(Locale.ROOT) in knownAccountNamesInCsv ||
                                accountDao.findByName(toField) != null
                            )
                        val fromIsIncomeCat = fromField.isNotEmpty() && categoryDao.findTopLevelByName(fromField, CategoryKind.INCOME) != null
                        val isReversed = !fromIsKnownAcc && (toIsKnownAcc || fromIsIncomeCat)
                        val accName = if (isReversed) toField else fromField
                        val catRaw = if (isReversed) fromField else toField
                        val accResolvedName = findExistingAccountName(accName, currInfo1.code)
                        val (parsedParent, parsedSub) = splitCategoryAndSubcategory(catRaw)
                        val catKey = parsedParent.ifEmpty { "Income" }
                        val subKey = parsedSub.orEmpty()
                        if (skipDuplicates) {
                            val fp = fingerprint(ts, TransactionType.INCOME, accResolvedName, "", amtMinor, null, currInfo1.code, null, notes, catKey, subKey)
                            val rem = existingFingerprints[fp] ?: 0
                            if (rem > 0) {
                                existingFingerprints[fp] = rem - 1
                                duplicatesSkipped++
                                skipped++
                                continue
                            }
                        }
                        val accId = ensureAccount(accName, currInfo1.code)
                        val (catId, subId) = ensureCategoryAndSub(catRaw, CategoryKind.INCOME)
                        TransactionEntity(
                            type = TransactionType.INCOME,
                            accountId = accId,
                            categoryId = catId,
                            subcategoryId = subId,
                            amountMinor = amtMinor,
                            currencyCode = currInfo1.code,
                            timestamp = ts,
                            note = notes
                        )
                    }
                    TransactionType.TRANSFER -> {
                        if (fromField.isBlank() || toField.isBlank()) {
                            skipped++
                            continue
                        }
                        if (fromField.equals(toField, ignoreCase = true) && currInfo1.code == currInfo2.code) {
                            skipped++
                            continue
                        }
                        val amt2Minor = if (rawAmt2.isBlank()) {
                            if (currInfo1.code != currInfo2.code) null else amtMinor
                        } else {
                            MoneyMath.parseToMinorUnits(rawAmt2, currInfo2.decimals)?.takeIf { it > 0L }
                        }
                        if (amt2Minor == null || amt2Minor <= 0L) {
                            skipped++
                            continue
                        }
                        val srcResolvedName = findExistingAccountName(fromField, currInfo1.code)
                        val dstResolvedName = findExistingAccountName(toField, currInfo2.code)
                        if (srcResolvedName.equals(dstResolvedName, ignoreCase = true) && currInfo1.code == currInfo2.code) {
                            skipped++
                            continue
                        }
                        if (skipDuplicates) {
                            val fp = fingerprint(ts, TransactionType.TRANSFER, srcResolvedName, dstResolvedName, amtMinor, amt2Minor, currInfo1.code, currInfo2.code, notes)
                            val rem = existingFingerprints[fp] ?: 0
                            if (rem > 0) {
                                existingFingerprints[fp] = rem - 1
                                duplicatesSkipped++
                                skipped++
                                continue
                            }
                        }
                        val srcId = ensureAccount(fromField, currInfo1.code)
                        val dstId = ensureAccount(toField, currInfo2.code)
                        if (srcId == dstId) {
                            skipped++
                            continue
                        }
                        TransactionEntity(
                            type = TransactionType.TRANSFER,
                            accountId = srcId,
                            toAccountId = dstId,
                            amountMinor = amtMinor,
                            toAmountMinor = amt2Minor,
                            currencyCode = currInfo1.code,
                            toCurrencyCode = currInfo2.code,
                            timestamp = ts,
                            note = notes
                        )
                    }
                    else -> continue
                }

                val txId = txDao.insert(txEntity)
                if (rawTags.isNotBlank()) {
                    val tagNames = rawTags.split(',', ';', '#').map { it.trim() }.filter { it.isNotEmpty() }
                    val refs = tagNames.mapNotNull { tName ->
                        val tid = tagDao.findByName(tName)?.id
                            ?: tagDao.insert(TagEntity(name = tName)).takeIf { it > 0L }
                            ?: tagDao.findByName(tName)?.id
                        tid?.let { TransactionTagCrossRef(txId, it) }
                    }
                    if (refs.isNotEmpty()) txDao.insertTransactionTags(refs)
                }
                imported++
            }

            // Recalculate inside the same transaction for atomicity
            ledger.recalculateBalancesInternal()
        }

        return CsvImportSummary(
            rowsImported = imported,
            rowsSkipped = skipped,
            accountsCreated = accountsCreated,
            categoriesCreated = categoriesCreated,
            duplicatesSkipped = duplicatesSkipped
        )
    }

    private suspend fun importOpenMoneyRows(
        rows: List<List<String>>,
        defaultCurrency: String,
        customCurrencies: List<CurrencyInfo>,
        skipDuplicates: Boolean
    ): CsvImportSummary {
        val header = rows.first().map { it.trim().lowercase(Locale.ROOT) }
        val iDate = header.indexOf("date")
        val iType = header.indexOf("type")
        val iAcc = header.indexOf("account")
        val iAmt = header.indexOf("amount")
        if (iDate < 0 || iType < 0 || iAcc < 0 || iAmt < 0) {
            return CsvImportSummary(
                0, 0, 0, 0,
                errorCode = CsvImportError.INVALID_HEADER,
                errorMessage = "Unrecognized OpenMoney CSV header"
            )
        }
        if (rows.size < 2) return CsvImportSummary(0, 0, 0, 0)

        fun optIdx(name: String): Int = header.indexOf(name)
        val iToAcc = optIdx("toaccount")
        val iCat = optIdx("category")
        val iSub = optIdx("subcategory")
        val iCurr = optIdx("currency")
        val iToAmt = optIdx("toamount")
        val iToCurr = optIdx("tocurrency")
        val iTags = optIdx("tags")
        val iNote = optIdx("note")

        var imported = 0
        var skipped = 0
        var duplicatesSkipped = 0
        var accountsCreated = 0
        var categoriesCreated = 0

        db.withTransaction {
            val accountDao = db.accountDao()
            val categoryDao = db.categoryDao()
            val tagDao = db.tagDao()
            val txDao = db.transactionDao()

            val existingFingerprints = if (skipDuplicates) {
                val accById = accountDao.getAllAccounts().associateBy { it.id }
                val catById = categoryDao.getAllCategories().associateBy { it.id }
                txDao.getAllTransactions().groupingBy { tx ->
                    fingerprint(
                        timestamp = tx.timestamp,
                        type = tx.type,
                        accountName = accById[tx.accountId]?.name.orEmpty(),
                        toAccountName = tx.toAccountId?.let { accById[it]?.name }.orEmpty(),
                        amountMinor = tx.amountMinor,
                        toAmountMinor = tx.toAmountMinor,
                        currency = tx.currencyCode,
                        toCurrency = tx.toCurrencyCode,
                        note = tx.note,
                        categoryName = tx.categoryId?.let { catById[it]?.name }.orEmpty(),
                        subcategoryName = tx.subcategoryId?.let { catById[it]?.name }.orEmpty()
                    )
                }.eachCount().toMutableMap()
            } else mutableMapOf()

            suspend fun findExistingAccountName(rawName: String, currency: String): String {
                val clean = rawName.trim().ifEmpty { "Cash" }
                val targetCurr = currency.uppercase(Locale.ROOT).ifEmpty { defaultCurrency.uppercase(Locale.ROOT) }
                accountDao.findByNameAndCurrency(clean, targetCurr)?.let { return it.name }
                val sameNameOtherCurr = accountDao.findByName(clean)
                return if (sameNameOtherCurr != null) "$clean ($targetCurr)" else clean
            }

            suspend fun ensureAccount(name: String, currency: String): Long {
                val clean = name.trim().ifEmpty { "Cash" }
                val targetCurr = currency.uppercase(Locale.ROOT).ifEmpty { defaultCurrency.uppercase(Locale.ROOT) }
                accountDao.findByNameAndCurrency(clean, targetCurr)?.let { return it.id }
                val sameNameOtherCurr = accountDao.findByName(clean)
                val finalName = if (sameNameOtherCurr != null) "$clean ($targetCurr)" else clean
                accountDao.findByNameAndCurrency(finalName, targetCurr)?.let { return it.id }
                accountsCreated++
                return accountDao.insert(
                    AccountEntity(name = finalName, currencyCode = targetCurr)
                )
            }

            for (row in rows.drop(1)) {
                if (row.all { it.isBlank() }) continue
                val type = runCatching {
                    TransactionType.valueOf(row.getOrNull(iType).orEmpty().trim().uppercase(Locale.ROOT))
                }.getOrNull()
                if (type == null || type == TransactionType.DEBT_OUT || type == TransactionType.DEBT_IN) {
                    // Debt entries require paired PersonEntryEntity rows; use full JSON/AES backup for debt migration
                    skipped++
                    continue
                }
                val ts = parseFlexibleDateMillisOrNull(row.getOrNull(iDate).orEmpty())
                if (ts == null) {
                    skipped++
                    continue
                }
                val curr = unescapeFormulaNeutralization(if (iCurr >= 0) row.getOrNull(iCurr).orEmpty() else "")
                    .trim()
                    .uppercase(Locale.ROOT)
                    .ifEmpty { defaultCurrency.uppercase(Locale.ROOT) }
                val currInfo = CurrencyCatalog.find(curr, customCurrencies)
                val amtMinor = MoneyMath.parseToMinorUnits(row.getOrNull(iAmt).orEmpty(), currInfo.decimals)
                if (amtMinor == null ||
                    (type == TransactionType.ADJUSTMENT && (amtMinor == 0L || amtMinor == Long.MIN_VALUE)) ||
                    (type != TransactionType.ADJUSTMENT && amtMinor <= 0L)
                ) {
                    skipped++
                    continue
                }
                val accName = unescapeFormulaNeutralization(row.getOrNull(iAcc).orEmpty()).trim()
                val toAccName = unescapeFormulaNeutralization(if (iToAcc >= 0) row.getOrNull(iToAcc).orEmpty() else "").trim()
                val toCurr = unescapeFormulaNeutralization(if (iToCurr >= 0) row.getOrNull(iToCurr).orEmpty() else "")
                    .trim()
                    .uppercase(Locale.ROOT)
                    .ifEmpty { currInfo.code }
                val toCurrInfo = CurrencyCatalog.find(toCurr, customCurrencies)
                val rawToAmt = if (iToAmt >= 0) row.getOrNull(iToAmt).orEmpty().trim() else ""

                val toAmtMinor = if (type == TransactionType.TRANSFER) {
                    if (accName.isEmpty() || toAccName.isEmpty()) {
                        skipped++
                        continue
                    }
                    if (accName.equals(toAccName, ignoreCase = true) && currInfo.code == toCurrInfo.code) {
                        skipped++
                        continue
                    }
                    val parsed = if (rawToAmt.isBlank()) {
                        if (currInfo.code != toCurrInfo.code) null else amtMinor
                    } else {
                        MoneyMath.parseToMinorUnits(rawToAmt, toCurrInfo.decimals)?.takeIf { it > 0L }
                    }
                    if (parsed == null || parsed <= 0L) {
                        skipped++
                        continue
                    }
                    parsed
                } else null

                val note = unescapeFormulaNeutralization(if (iNote >= 0) row.getOrNull(iNote).orEmpty() else "")
                val resolvedAccName = findExistingAccountName(accName, currInfo.code)
                val resolvedToAccName = if (type == TransactionType.TRANSFER) {
                    findExistingAccountName(toAccName, toCurrInfo.code)
                } else ""
                if (type == TransactionType.TRANSFER &&
                    resolvedAccName.equals(resolvedToAccName, ignoreCase = true) &&
                    currInfo.code == toCurrInfo.code
                ) {
                    skipped++
                    continue
                }

                val catName = unescapeFormulaNeutralization(if (iCat >= 0) row.getOrNull(iCat).orEmpty() else "").trim()
                val subName = unescapeFormulaNeutralization(if (iSub >= 0) row.getOrNull(iSub).orEmpty() else "").trim()
                val fpCat = if (type == TransactionType.EXPENSE || type == TransactionType.INCOME) catName else ""
                val fpSub = if (catName.isNotEmpty() && (type == TransactionType.EXPENSE || type == TransactionType.INCOME)) subName else ""

                if (skipDuplicates) {
                    val fp = fingerprint(
                        timestamp = ts,
                        type = type,
                        accountName = resolvedAccName,
                        toAccountName = resolvedToAccName,
                        amountMinor = amtMinor,
                        toAmountMinor = toAmtMinor,
                        currency = currInfo.code,
                        toCurrency = if (type == TransactionType.TRANSFER) toCurrInfo.code else null,
                        note = note,
                        categoryName = fpCat,
                        subcategoryName = fpSub
                    )
                    val rem = existingFingerprints[fp] ?: 0
                    if (rem > 0) {
                        existingFingerprints[fp] = rem - 1
                        duplicatesSkipped++
                        skipped++
                        continue
                    }
                }

                val accId = ensureAccount(accName, currInfo.code)
                val toAccId = if (type == TransactionType.TRANSFER) {
                    val destId = ensureAccount(toAccName, toCurrInfo.code)
                    if (destId == accId) {
                        skipped++
                        continue
                    }
                    destId
                } else null

                val kind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                val catId = if (catName.isNotEmpty() && (type == TransactionType.EXPENSE || type == TransactionType.INCOME)) {
                    categoryDao.findTopLevelByName(catName, kind)?.id ?: run {
                        categoriesCreated++
                        categoryDao.insert(CategoryEntity(name = catName, kind = kind))
                    }
                } else null
                val subId = if (catId != null && subName.isNotEmpty()) {
                    categoryDao.findSubcategoryByName(subName, catId)?.id ?: run {
                        categoriesCreated++
                        categoryDao.insert(CategoryEntity(name = subName, kind = kind, parentId = catId))
                    }
                } else null

                val txId = txDao.insert(
                    TransactionEntity(
                        type = type,
                        accountId = accId,
                        toAccountId = toAccId,
                        categoryId = catId,
                        subcategoryId = subId,
                        amountMinor = amtMinor,
                        toAmountMinor = toAmtMinor,
                        currencyCode = currInfo.code,
                        toCurrencyCode = if (type == TransactionType.TRANSFER) toCurrInfo.code else null,
                        timestamp = ts,
                        note = note
                    )
                )

                val rawTags = unescapeFormulaNeutralization(if (iTags >= 0) row.getOrNull(iTags).orEmpty() else "").trim()
                if (rawTags.isNotEmpty()) {
                    val refs = rawTags.split(';').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { t ->
                        val tid = tagDao.findByName(t)?.id
                            ?: tagDao.insert(TagEntity(name = t)).takeIf { it > 0L }
                            ?: tagDao.findByName(t)?.id
                        tid?.let { TransactionTagCrossRef(txId, it) }
                    }
                    if (refs.isNotEmpty()) txDao.insertTransactionTags(refs)
                }
                imported++
            }

            // Recalculate inside the same transaction for atomicity
            ledger.recalculateBalancesInternal()
        }

        return CsvImportSummary(
            rowsImported = imported,
            rowsSkipped = skipped,
            accountsCreated = accountsCreated,
            categoriesCreated = categoriesCreated,
            duplicatesSkipped = duplicatesSkipped
        )
    }

    private fun fingerprint(
        timestamp: Long,
        type: TransactionType,
        accountName: String,
        toAccountName: String,
        amountMinor: Long,
        toAmountMinor: Long?,
        currency: String,
        toCurrency: String?,
        note: String,
        categoryName: String = "",
        subcategoryName: String = ""
    ): String {
        val dateIso = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().format(isoDateFormatter)
        return listOf(
            dateIso,
            type.name,
            accountName.trim().lowercase(Locale.ROOT),
            toAccountName.trim().lowercase(Locale.ROOT),
            categoryName.trim().lowercase(Locale.ROOT),
            subcategoryName.trim().lowercase(Locale.ROOT),
            amountMinor.toString(),
            toAmountMinor?.toString().orEmpty(),
            currency.uppercase(Locale.ROOT),
            toCurrency?.uppercase(Locale.ROOT).orEmpty(),
            note
        ).joinToString("\u001F")
    }

    companion object {
        private val FORMULA_TRIGGER_CHARS = charArrayOf(
            '=', '+', '-', '@', '\t', '\r',
            '\uFF1D', '\uFF0B', '\uFF0D', '\uFF20'
        )

        private fun isIgnorablePrefixChar(ch: Char): Boolean =
            ch.isWhitespace() ||
                ch.isISOControl() ||
                Character.getType(ch) == Character.FORMAT.toInt()

        private fun needsFormulaEscape(value: String): Boolean {
            if (value.isEmpty()) return false
            if (value[0] in FORMULA_TRIGGER_CHARS) return true
            var i = 0
            while (i < value.length && isIgnorablePrefixChar(value[i])) {
                i++
            }
            return i < value.length && value[i] in FORMULA_TRIGGER_CHARS
        }

        private fun parse1MoneyType(rawType: String): TransactionType? {
            return when (rawType.trim().lowercase(Locale.ROOT)) {
                "transfer", "transfers", "перевод", "переводы", "تحويل", "التحويل" -> TransactionType.TRANSFER
                "income", "доход", "доходы", "دخل", "الدخل" -> TransactionType.INCOME
                "expense", "expenses", "расход", "расходы", "مصروف", "مصاريف", "المصروف" -> TransactionType.EXPENSE
                else -> null
            }
        }

        /**
         * Neutralizes spreadsheet formula injection by prefixing risky text values with a leading apostrophe.
         * Also escapes values whose leading apostrophe(s) precede a formula trigger so export->import is
         * strictly bijective (lossless for notes like "'-test" or "'=literal").
         * Never call this on numeric amount columns.
         */
        fun neutralizeFormula(value: String): String {
            val afterQuotes = value.dropWhile { it == '\'' }
            return if (needsFormulaEscape(afterQuotes)) "'$value" else value
        }

        fun unescapeFormulaNeutralization(value: String): String {
            val afterQuotes = value.dropWhile { it == '\'' }
            return if (value.startsWith('\'') && needsFormulaEscape(afterQuotes)) {
                value.substring(1)
            } else {
                value
            }
        }

        /**
         * Splits 1Money subcategory formats like "Food (Groceries)" or "Food / Groceries".
         */
        fun splitCategoryAndSubcategory(raw: String): Pair<String, String?> {
            val trimmed = raw.trim()
            val parenStart = trimmed.indexOf('(')
            val parenEnd = trimmed.lastIndexOf(')')
            if (parenStart > 0 && parenEnd > parenStart) {
                val parent = trimmed.substring(0, parenStart).trim()
                val sub = trimmed.substring(parenStart + 1, parenEnd).trim()
                if (parent.isNotEmpty() && sub.isNotEmpty()) return parent to sub
            }
            if ('/' in trimmed) {
                val parts = trimmed.split('/', limit = 2).map { it.trim() }
                if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) {
                    return parts[0] to parts[1]
                }
            }
            return trimmed to null
        }

        fun parseFlexibleDateMillisOrNull(
            raw: String,
            preferDayFirst: Boolean = Locale.getDefault().country != "US"
        ): Long? {
            val s = raw.trim().removePrefix("\uFEFF")
            if (s.isEmpty()) return null
            val zone = ZoneId.systemDefault()

            // ISO-8601 instant / offset datetimes (e.g., 2026-10-05T14:30:00Z or +03:00)
            runCatching { return Instant.parse(s).toEpochMilli() }
            runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }

            val slashDateOrder = if (preferDayFirst) {
                listOf("dd/MM/uuuu", "d/M/uuuu", "MM/dd/uuuu", "M/d/uuuu")
            } else {
                listOf("MM/dd/uuuu", "M/d/uuuu", "dd/MM/uuuu", "d/M/uuuu")
            }
            val slashDtOrder = if (preferDayFirst) {
                listOf("dd/MM/uuuu H:mm:ss", "dd/MM/uuuu H:mm", "d/M/uuuu H:mm:ss", "d/M/uuuu H:mm", "M/d/uuuu H:mm:ss", "M/d/uuuu H:mm")
            } else {
                listOf("M/d/uuuu H:mm:ss", "M/d/uuuu H:mm", "dd/MM/uuuu H:mm:ss", "dd/MM/uuuu H:mm", "d/M/uuuu H:mm:ss", "d/M/uuuu H:mm")
            }

            val dtPatterns = listOf(
                "uuuu-MM-dd HH:mm:ss",
                "uuuu-MM-dd'T'HH:mm:ss",
                "uuuu-MM-dd HH:mm",
                "uuuu-MM-dd'T'HH:mm",
                "uuuu/MM/dd H:mm:ss",
                "uuuu/MM/dd H:mm",
                "dd.MM.uuuu H:mm:ss",
                "dd.MM.uuuu H:mm",
                "d.M.uuuu H:mm:ss",
                "d.M.uuuu H:mm"
            ) + slashDtOrder

            for (pat in dtPatterns) {
                runCatching {
                    val fmt = DateTimeFormatter.ofPattern(pat, Locale.US).withResolverStyle(ResolverStyle.STRICT)
                    val ldt = LocalDateTime.parse(s, fmt)
                    return ldt.atZone(zone).toInstant().toEpochMilli()
                }
            }

            // Only parse date-only token if there is no trailing invalid time part
            val hasTimeSeparator = ' ' in s || 'T' in s
            if (hasTimeSeparator) return null

            val datePatterns = listOf(
                "uuuu-MM-dd",
                "uuuu/MM/dd",
                "dd.MM.uuuu",
                "d.M.uuuu"
            ) + slashDateOrder

            for (pat in datePatterns) {
                runCatching {
                    val fmt = DateTimeFormatter.ofPattern(pat, Locale.US).withResolverStyle(ResolverStyle.STRICT)
                    val ld = LocalDate.parse(s, fmt)
                    return ld.atStartOfDay(zone).toInstant().toEpochMilli()
                }
            }
            return null
        }

        fun parseFlexibleDateMillis(raw: String): Long =
            parseFlexibleDateMillisOrNull(raw) ?: throw IllegalArgumentException("Invalid date: $raw")

        fun parseCsvStrict(text: String): List<List<String>> = parseCsvInternal(text, strict = true)

        fun parseCsv(text: String): List<List<String>> = parseCsvInternal(text, strict = false)

        private fun parseCsvInternal(text: String, strict: Boolean): List<List<String>> {
            val clean = text.removePrefix("\uFEFF")
            val rows = mutableListOf<List<String>>()
            val currentRow = mutableListOf<String>()
            val field = StringBuilder()
            var inQuotes = false
            var afterClosingQuote = false
            var i = 0
            while (i < clean.length) {
                val ch = clean[i]
                if (inQuotes) {
                    if (ch == '"') {
                        if (i + 1 < clean.length && clean[i + 1] == '"') {
                            field.append('"')
                            i++
                        } else {
                            inQuotes = false
                            afterClosingQuote = true
                        }
                    } else {
                        field.append(ch)
                    }
                } else {
                    when (ch) {
                        '"' -> {
                            if (afterClosingQuote && strict) {
                                throw IllegalArgumentException("Unexpected character after closing quote in CSV")
                            }
                            // Only start quoted mode at the beginning of a field (RFC 4180)
                            if (field.isEmpty() && !afterClosingQuote) {
                                inQuotes = true
                            } else {
                                field.append('"')
                            }
                        }
                        ',' -> {
                            afterClosingQuote = false
                            currentRow.add(field.toString())
                            field.clear()
                        }
                        '\r' -> {
                            if (i + 1 < clean.length && clean[i + 1] == '\n') i++
                            afterClosingQuote = false
                            currentRow.add(field.toString())
                            field.clear()
                            rows.add(currentRow.toList())
                            currentRow.clear()
                        }
                        '\n' -> {
                            afterClosingQuote = false
                            currentRow.add(field.toString())
                            field.clear()
                            rows.add(currentRow.toList())
                            currentRow.clear()
                        }
                        else -> {
                            if (afterClosingQuote && strict) {
                                throw IllegalArgumentException("Unexpected character after closing quote in CSV")
                            }
                            field.append(ch)
                        }
                    }
                }
                i++
            }
            if (inQuotes && strict) {
                throw IllegalArgumentException("Unclosed quoted field in CSV")
            }
            if (field.isNotEmpty() || currentRow.isNotEmpty() || afterClosingQuote) {
                currentRow.add(field.toString())
                rows.add(currentRow.toList())
            }
            return rows
        }

        private fun escapeCsvText(value: String): String = escapeCsv(neutralizeFormula(value))

        private fun escapeCsv(value: String): String {
            return if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"${value.replace("\"", "\"\"")}\""
            } else {
                value
            }
        }
    }
}
