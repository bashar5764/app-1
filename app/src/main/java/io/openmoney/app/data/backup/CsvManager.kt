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
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class CsvImportSummary(
    val rowsImported: Int,
    val rowsSkipped: Int,
    val accountsCreated: Int,
    val categoriesCreated: Int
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
    private val isoDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    suspend fun exportOpenMoneyCsv(customCurrencies: List<CurrencyInfo> = emptyList()): String {
        val accounts = db.accountDao().getAllAccounts().associateBy { it.id }
        val categories = db.categoryDao().getAllCategories().associateBy { it.id }
        val tags = db.tagDao().getAllTags().associateBy { it.id }
        val tagRefs = db.transactionDao().getAllTransactionTags().groupBy({ it.transactionId }, { it.tagId })
        val splitsByTx = db.transactionDao().getAllSplitItems().groupBy { it.transactionId }
        val txs = db.transactionDao().getAllTransactions()

        val sb = StringBuilder()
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
                        dateStr,
                        tx.type.name,
                        accName,
                        toAccName,
                        splitCatName,
                        splitSubName,
                        splitAmtStr,
                        tx.currencyCode,
                        "",
                        "",
                        tagStr,
                        combinedNote
                    )
                    sb.appendLine(cols.joinToString(",") { escapeCsv(it) })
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
                dateStr,
                tx.type.name,
                accName,
                toAccName,
                catName,
                subName,
                amountStr,
                tx.currencyCode,
                toAmountStr,
                tx.toCurrencyCode.orEmpty(),
                tagStr,
                tx.note
            )
            sb.appendLine(cols.joinToString(",") { escapeCsv(it) })
        }
        return sb.toString()
    }

    suspend fun importCsvAutoDetect(
        csvText: String,
        defaultCurrency: String = "USD",
        customCurrencies: List<CurrencyInfo> = emptyList()
    ): CsvImportSummary {
        val rows = parseCsv(csvText)
        if (rows.size < 2) return CsvImportSummary(0, 0, 0, 0)
        val header = rows.first().map { it.trim().lowercase() }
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
            import1MoneyRows(rows, defaultCurrency, customCurrencies)
        } else {
            importOpenMoneyRows(rows, defaultCurrency, customCurrencies)
        }
    }

    suspend fun import1MoneyCsv(
        csvText: String,
        defaultCurrency: String = "USD",
        customCurrencies: List<CurrencyInfo> = emptyList()
    ): CsvImportSummary {
        val rows = parseCsv(csvText)
        if (rows.size < 2) return CsvImportSummary(0, 0, 0, 0)
        return import1MoneyRows(rows, defaultCurrency, customCurrencies)
    }

    private suspend fun import1MoneyRows(
        rows: List<List<String>>,
        defaultCurrency: String,
        customCurrencies: List<CurrencyInfo>
    ): CsvImportSummary {
        val header = rows.first().map { it.trim().lowercase() }
        fun colIndex(vararg names: String): Int {
            for (n in names) {
                val i = header.indexOf(n)
                if (i >= 0) return i
            }
            return -1
        }

        val iDate = colIndex("date", "дата", "التاريخ").takeIf { it >= 0 } ?: 0
        val iType = colIndex("type", "тип", "النوع").takeIf { it >= 0 } ?: 1
        val iFrom = colIndex("from account", "from", "со счета", "من حساب").takeIf { it >= 0 } ?: 2
        val iTo = colIndex("to account", "to", "на счет", "إلى حساب").takeIf { it >= 0 } ?: 3
        val iAmt = colIndex("amount", "сумма", "المبلغ").takeIf { it >= 0 } ?: 4
        val iCurr = colIndex("currency", "валюта", "العملة").takeIf { it >= 0 } ?: 5
        val iAmt2 = colIndex("amount 2", "сумма 2", "المبلغ 2").takeIf { it >= 0 } ?: 6
        val iCurr2 = colIndex("currency 2", "валюта 2", "العملة 2").takeIf { it >= 0 } ?: 7
        val iTags = colIndex("tags", "теги", "الوسوم").takeIf { it >= 0 } ?: 8
        val iNotes = colIndex("notes", "note", "заметки", "ملاحظات").takeIf { it >= 0 } ?: 9

        var imported = 0
        var skipped = 0
        var accountsCreated = 0
        var categoriesCreated = 0

        // Pre-scan expense/transfer account names in the CSV to detect reversed 1Money Income rows
        val knownAccountNamesInCsv = rows.drop(1).mapNotNull { r ->
            val rt = r.getOrNull(iType).orEmpty().trim().lowercase()
            if (rt.contains("expense") || rt.contains("расход") || rt.contains("مصروف") ||
                rt.contains("transfer") || rt.contains("перевод") || rt.contains("تحويل")
            ) {
                r.getOrNull(iFrom)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            } else null
        }.toSet()

        db.withTransaction {
            val accountDao = db.accountDao()
            val categoryDao = db.categoryDao()
            val tagDao = db.tagDao()
            val txDao = db.transactionDao()

            suspend fun ensureAccount(name: String, currency: String): Long {
                val clean = name.trim().ifEmpty { "Cash" }
                val targetCurr = currency.uppercase().ifEmpty { defaultCurrency.uppercase() }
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
                val rawDate = row.getOrNull(iDate).orEmpty().trim()
                val rawType = row.getOrNull(iType).orEmpty().trim().lowercase()
                val fromField = row.getOrNull(iFrom).orEmpty().trim()
                val toField = row.getOrNull(iTo).orEmpty().trim()
                val rawAmt = row.getOrNull(iAmt).orEmpty().trim()
                val curr1 = row.getOrNull(iCurr).orEmpty().trim().uppercase().ifEmpty { defaultCurrency }
                val rawAmt2 = row.getOrNull(iAmt2).orEmpty().trim()
                val curr2 = row.getOrNull(iCurr2).orEmpty().trim().uppercase().ifEmpty { curr1 }
                val rawTags = row.getOrNull(iTags).orEmpty().trim()
                val notes = row.getOrNull(iNotes).orEmpty().trim()

                val currInfo1 = CurrencyCatalog.find(curr1, customCurrencies)
                val currInfo2 = CurrencyCatalog.find(curr2, customCurrencies)
                val amtMinor = MoneyMath.parseToMinorUnits(rawAmt, currInfo1.decimals)?.let { kotlin.math.abs(it) }
                if (amtMinor == null || amtMinor <= 0L) {
                    skipped++
                    continue
                }
                val ts = parseFlexibleDateMillis(rawDate)

                val txType = when {
                    rawType.contains("transfer") || rawType.contains("перевод") || rawType.contains("تحويل") -> TransactionType.TRANSFER
                    rawType.contains("income") || rawType.contains("доход") || rawType.contains("دخل") -> TransactionType.INCOME
                    rawType.contains("expense") || rawType.contains("расход") || rawType.contains("مصروف") -> TransactionType.EXPENSE
                    else -> {
                        skipped++
                        continue
                    }
                }

                val txEntity = when (txType) {
                    TransactionType.EXPENSE -> {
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
                        // Standard 1Money: FROM=Account, TO=Category.
                        // Older/reversed 1Money exports: FROM=Income Category (e.g. Salary), TO=Account (e.g. Bank).
                        val fromIsKnownAcc = fromField.lowercase() in knownAccountNamesInCsv ||
                            accountDao.findByName(fromField) != null
                        val toIsKnownAcc = toField.lowercase() in knownAccountNamesInCsv ||
                            accountDao.findByName(toField) != null
                        val fromIsIncomeCat = categoryDao.findTopLevelByName(fromField, CategoryKind.INCOME) != null
                        val isReversed = !fromIsKnownAcc && (toIsKnownAcc || fromIsIncomeCat)
                        val accName = if (isReversed) toField else fromField
                        val catRaw = if (isReversed) fromField else toField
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
                        val srcId = ensureAccount(fromField, currInfo1.code)
                        val dstId = ensureAccount(toField, currInfo2.code)
                        val amt2Minor = MoneyMath.parseToMinorUnits(rawAmt2, currInfo2.decimals)?.let { kotlin.math.abs(it) } ?: amtMinor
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
        }

        ledger.recalculateBalances()
        return CsvImportSummary(imported, skipped, accountsCreated, categoriesCreated)
    }

    private suspend fun importOpenMoneyRows(
        rows: List<List<String>>,
        defaultCurrency: String,
        customCurrencies: List<CurrencyInfo>
    ): CsvImportSummary {
        val header = rows.first().map { it.trim().lowercase() }
        fun idx(name: String, fallback: Int): Int = header.indexOf(name).takeIf { it >= 0 } ?: fallback

        val iDate = idx("date", 0)
        val iType = idx("type", 1)
        val iAcc = idx("account", 2)
        val iToAcc = idx("toaccount", 3)
        val iCat = idx("category", 4)
        val iSub = idx("subcategory", 5)
        val iAmt = idx("amount", 6)
        val iCurr = idx("currency", 7)
        val iToAmt = idx("toamount", 8)
        val iToCurr = idx("tocurrency", 9)
        val iTags = idx("tags", 10)
        val iNote = idx("note", 11)

        var imported = 0
        var skipped = 0
        var accountsCreated = 0
        var categoriesCreated = 0

        db.withTransaction {
            val accountDao = db.accountDao()
            val categoryDao = db.categoryDao()
            val tagDao = db.tagDao()
            val txDao = db.transactionDao()

            suspend fun ensureAccount(name: String, currency: String): Long {
                val clean = name.trim().ifEmpty { "Cash" }
                val targetCurr = currency.uppercase().ifEmpty { defaultCurrency.uppercase() }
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
                    TransactionType.valueOf(row.getOrNull(iType).orEmpty().trim().uppercase())
                }.getOrNull()
                if (type == null) {
                    skipped++
                    continue
                }
                val curr = row.getOrNull(iCurr).orEmpty().trim().uppercase().ifEmpty { defaultCurrency }
                val currInfo = CurrencyCatalog.find(curr, customCurrencies)
                val amtMinor = MoneyMath.parseToMinorUnits(row.getOrNull(iAmt).orEmpty(), currInfo.decimals)
                if (amtMinor == null || (type != TransactionType.ADJUSTMENT && amtMinor <= 0L)) {
                    skipped++
                    continue
                }
                val accId = ensureAccount(row.getOrNull(iAcc).orEmpty(), currInfo.code)
                val toAccName = row.getOrNull(iToAcc).orEmpty().trim()
                val toCurr = row.getOrNull(iToCurr).orEmpty().trim().uppercase().ifEmpty { currInfo.code }
                val toCurrInfo = CurrencyCatalog.find(toCurr, customCurrencies)
                val toAccId = if (type == TransactionType.TRANSFER && toAccName.isNotEmpty()) {
                    ensureAccount(toAccName, toCurrInfo.code)
                } else null
                val toAmtMinor = if (type == TransactionType.TRANSFER) {
                    MoneyMath.parseToMinorUnits(row.getOrNull(iToAmt).orEmpty(), toCurrInfo.decimals) ?: amtMinor
                } else null

                val kind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                val catName = row.getOrNull(iCat).orEmpty().trim()
                val subName = row.getOrNull(iSub).orEmpty().trim()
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
                        timestamp = parseFlexibleDateMillis(row.getOrNull(iDate).orEmpty()),
                        note = row.getOrNull(iNote).orEmpty().trim()
                    )
                )

                val rawTags = row.getOrNull(iTags).orEmpty().trim()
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
        }

        ledger.recalculateBalances()
        return CsvImportSummary(imported, skipped, accountsCreated, categoriesCreated)
    }

    companion object {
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

        fun parseFlexibleDateMillis(raw: String): Long {
            val s = raw.trim().removePrefix("\uFEFF")
            if (s.isEmpty()) return System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val dtPatterns = listOf(
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd HH:mm",
                "yyyy-MM-dd'T'HH:mm",
                "M/d/yyyy H:mm:ss",
                "M/d/yyyy H:mm",
                "dd.MM.yyyy H:mm:ss",
                "d.M.yyyy H:mm:ss",
                "d.M.yyyy H:mm",
                "yyyy/MM/dd H:mm:ss",
                "yyyy/MM/dd H:mm",
                "dd/MM/yyyy H:mm:ss",
                "dd/MM/yyyy H:mm"
            )
            for (pat in dtPatterns) {
                runCatching {
                    val ldt = LocalDateTime.parse(s, DateTimeFormatter.ofPattern(pat))
                    return ldt.atZone(zone).toInstant().toEpochMilli()
                }
            }
            val dateToken = s.substringBefore(' ').substringBefore('T')
            val datePatterns = listOf(
                "yyyy-MM-dd",
                "M/d/yyyy",
                "MM/dd/yyyy",
                "dd.MM.yyyy",
                "d.M.yyyy",
                "yyyy/MM/dd",
                "dd/MM/yyyy"
            )
            for (pat in datePatterns) {
                runCatching {
                    val ld = LocalDate.parse(dateToken, DateTimeFormatter.ofPattern(pat))
                    return ld.atStartOfDay(zone).toInstant().toEpochMilli()
                }
            }
            return System.currentTimeMillis()
        }

        fun parseCsv(text: String): List<List<String>> {
            val clean = text.removePrefix("\uFEFF")
            val rows = mutableListOf<List<String>>()
            val currentRow = mutableListOf<String>()
            val field = StringBuilder()
            var inQuotes = false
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
                        }
                    } else {
                        field.append(ch)
                    }
                } else {
                    when (ch) {
                        '"' -> inQuotes = true
                        ',' -> {
                            currentRow.add(field.toString())
                            field.clear()
                        }
                        '\r' -> {
                            // handled on \n or standalone
                            if (i + 1 < clean.length && clean[i + 1] == '\n') i++
                            currentRow.add(field.toString())
                            field.clear()
                            rows.add(currentRow.toList())
                            currentRow.clear()
                        }
                        '\n' -> {
                            currentRow.add(field.toString())
                            field.clear()
                            rows.add(currentRow.toList())
                            currentRow.clear()
                        }
                        else -> field.append(ch)
                    }
                }
                i++
            }
            if (field.isNotEmpty() || currentRow.isNotEmpty()) {
                currentRow.add(field.toString())
                rows.add(currentRow.toList())
            }
            return rows
        }

        private fun escapeCsv(value: String): String {
            return if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"${value.replace("\"", "\"\"")}\""
            } else {
                value
            }
        }
    }
}
