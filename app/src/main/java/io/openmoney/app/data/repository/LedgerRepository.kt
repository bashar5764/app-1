package io.openmoney.app.data.repository

import androidx.room.withTransaction
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.PersonEntryEntity
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionTagCrossRef
import io.openmoney.app.data.local.TransactionType
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.Locale

data class BalanceFixDetail(
    val accountId: Long,
    val accountName: String,
    val previousMinor: Long,
    val correctedMinor: Long
)

data class BalanceAuditReport(
    val accountsChecked: Int,
    val accountsFixed: Int,
    val fixes: List<BalanceFixDetail>
)

data class AccountDeleteImpact(
    val transactionCount: Int,
    val recurringRuleCount: Int
)

/**
 * LedgerRepository enforces OpenMoney's strict accounting invariant:
 *   Account balance == initialBalanceMinor + Σ(ledger effects for that account)
 *
 * Every mutation updates balances atomically inside a Room transaction,
 * and [recalculateBalances] provides a deterministic self-healing audit/repair.
 */
class LedgerRepository(
    private val db: OpenMoneyDatabase,
    private val receiptStorage: ReceiptStorage? = null
) {
    private val accountDao = db.accountDao()
    private val txDao = db.transactionDao()
    private val personDao = db.personDao()
    private val currencyDao = db.currencyDao()
    private val recurringDao = db.recurringRuleDao()

    suspend fun hasTransactionsForAccount(accountId: Long): Boolean =
        txDao.countForAccount(accountId) > 0

    suspend fun getAccountDeleteImpact(accountId: Long): AccountDeleteImpact =
        AccountDeleteImpact(
            transactionCount = txDao.countForAccount(accountId),
            recurringRuleCount = recurringDao.countForAccount(accountId)
        )

    suspend fun getPersonDeleteImpact(personId: Long): Int =
        personDao.countEntriesForPerson(personId)

    suspend fun saveAccount(account: AccountEntity): Long {
        require(account.initialBalanceMinor != Long.MIN_VALUE) { "Initial balance out of bounds" }
        return db.withTransaction {
            if (account.id == 0L) {
                accountDao.insert(account.copy(currentBalanceMinor = account.initialBalanceMinor))
            } else {
                val existing = accountDao.getById(account.id)
                if (existing == null) {
                    accountDao.insert(account.copy(currentBalanceMinor = account.initialBalanceMinor))
                } else {
                    val hasHistory = txDao.countForAccount(account.id) > 0
                    val safeCurrency = if (hasHistory) existing.currencyCode else account.currencyCode
                    val initialDelta = MoneyMath.safeSub(account.initialBalanceMinor, existing.initialBalanceMinor)
                    val newCurrent = MoneyMath.safeAdd(existing.currentBalanceMinor, initialDelta)
                    accountDao.update(
                        account.copy(
                            currencyCode = safeCurrency,
                            currentBalanceMinor = newCurrent
                        )
                    )
                    account.id
                }
            }
        }
    }

    suspend fun setAccountArchived(accountId: Long, archived: Boolean) {
        db.withTransaction {
            val existing = accountDao.getById(accountId) ?: return@withTransaction
            accountDao.update(existing.copy(isArchived = archived))
        }
    }

    suspend fun deleteAccount(accountId: Long) {
        val receiptsToDelete = mutableListOf<String>()
        db.withTransaction {
            val existing = accountDao.getById(accountId) ?: return@withTransaction
            recurringDao.deleteForAccount(accountId)
            val linkedTxs = txDao.getForAccount(accountId)
            for (tx in linkedTxs) {
                applyTransactionEffect(tx, reverse = true, ignoreMissingCounterparty = true)
                personDao.getEntryByTransactionId(tx.id)?.let { personDao.deleteEntry(it) }
                tx.receiptPath?.let { receiptsToDelete += it }
                txDao.delete(tx)
            }
            accountDao.delete(existing)
        }
        receiptsToDelete.forEach { receiptStorage?.deleteReceipt(it) }
    }

    /**
     * Records a balance adjustment transaction so manual balance corrections remain auditable
     * in the ledger and survive [recalculateBalances].
     */
    suspend fun adjustAccountBalanceTo(
        accountId: Long,
        targetBalanceMinor: Long,
        note: String = ""
    ): Long? {
        val receiptsToDelete = mutableListOf<String>()
        val result = db.withTransaction {
            val account = accountDao.getById(accountId) ?: return@withTransaction null
            val delta = MoneyMath.safeSub(targetBalanceMinor, account.currentBalanceMinor)
            if (delta == 0L) return@withTransaction null
            if (delta == Long.MIN_VALUE) {
                throw ArithmeticException("Adjustment delta exceeds supported signed 64-bit range")
            }
            saveTransactionInternal(
                tx = TransactionEntity(
                    type = TransactionType.ADJUSTMENT,
                    accountId = accountId,
                    amountMinor = delta,
                    currencyCode = account.currencyCode,
                    note = note
                ),
                splitItems = emptyList(),
                tagIds = emptyList(),
                receiptsToDelete = receiptsToDelete
            )
        }
        receiptsToDelete.forEach { receiptStorage?.deleteReceipt(it) }
        return result
    }

    suspend fun saveTransaction(
        tx: TransactionEntity,
        splitItems: List<SplitItemEntity> = emptyList(),
        tagIds: List<Long> = emptyList()
    ): Long {
        val receiptsToDelete = mutableListOf<String>()
        val savedId = db.withTransaction {
            saveTransactionInternal(tx, splitItems, tagIds, receiptsToDelete)
        }
        receiptsToDelete.forEach { receiptStorage?.deleteReceipt(it) }
        return savedId
    }

    internal suspend fun saveTransactionInternal(
        tx: TransactionEntity,
        splitItems: List<SplitItemEntity>,
        tagIds: List<Long>,
        receiptsToDelete: MutableList<String> = mutableListOf()
    ): Long {
        val now = System.currentTimeMillis()
        val effectiveIsSplit = tx.type == TransactionType.EXPENSE || tx.type == TransactionType.INCOME
        val useSplit = effectiveIsSplit && tx.isSplit && splitItems.isNotEmpty()
        val finalAmount = if (useSplit) {
            for (item in splitItems) {
                require(item.amountMinor > 0L) { "Split item amount must be positive" }
            }
            MoneyMath.safeSum(splitItems.map { it.amountMinor })
        } else {
            tx.amountMinor
        }

        if (tx.type == TransactionType.ADJUSTMENT) {
            require(finalAmount != 0L && finalAmount != Long.MIN_VALUE) {
                "Adjustment amount must be non-zero and within bounds"
            }
        } else {
            require(finalAmount > 0L) { "Transaction amount must be positive" }
        }

        val sourceAccount = accountDao.getById(tx.accountId)
            ?: throw IllegalArgumentException("Source account ${tx.accountId} not found")
        val sourceCurrency = sourceAccount.currencyCode.trim().uppercase(Locale.ROOT)

        val normalizedToAccountId: Long?
        val normalizedToAmountMinor: Long?
        val normalizedToCurrency: String?
        if (tx.type == TransactionType.TRANSFER) {
            val destId = tx.toAccountId
                ?: throw IllegalArgumentException("Transfer requires a destination account")
            if (destId == tx.accountId) {
                throw IllegalArgumentException("Source and destination accounts must be different")
            }
            val destAccount = accountDao.getById(destId)
                ?: throw IllegalArgumentException("Destination account $destId not found")
            val destCurrency = destAccount.currencyCode.trim().uppercase(Locale.ROOT)
            val destAmount = if (sourceCurrency != destCurrency) {
                tx.toAmountMinor
                    ?: throw IllegalArgumentException("Cross-currency transfer requires explicit destination amount")
            } else {
                tx.toAmountMinor ?: finalAmount
            }
            require(destAmount > 0L) { "Transfer destination amount must be positive" }
            normalizedToAccountId = destId
            normalizedToAmountMinor = destAmount
            normalizedToCurrency = destCurrency
        } else {
            normalizedToAccountId = null
            normalizedToAmountMinor = null
            normalizedToCurrency = null
        }

        if (tx.id != 0L) {
            val oldTx = txDao.getById(tx.id)
                ?: throw IllegalStateException("Transaction ${tx.id} does not exist")
            val linkedEntry = personDao.getEntryByTransactionId(oldTx.id)
            if (linkedEntry != null &&
                (oldTx.type == TransactionType.DEBT_OUT || oldTx.type == TransactionType.DEBT_IN)
            ) {
                if (tx.type != oldTx.type) {
                    throw IllegalArgumentException("Cannot change type of a debt-linked transaction")
                }
                val oldCurr = oldTx.currencyCode.trim().uppercase(Locale.ROOT)
                if (sourceCurrency != oldCurr) {
                    throw IllegalArgumentException(
                        "Cannot move a debt-linked transaction to an account with a different currency ($oldCurr -> $sourceCurrency)"
                    )
                }
                val entryCurr = linkedEntry.currencyCode.trim().uppercase(Locale.ROOT)
                // Note: Room schema v1 has no original-basis columns, so repeated cross-currency
                // edits scale relative to the previous stored tx/entry ratio.
                val updatedEntryAmount = if (sourceCurrency == entryCurr) {
                    finalAmount
                } else if (finalAmount != oldTx.amountMinor && oldTx.amountMinor > 0L) {
                    BigDecimal.valueOf(linkedEntry.amountMinor)
                        .multiply(BigDecimal.valueOf(finalAmount))
                        .divide(BigDecimal.valueOf(oldTx.amountMinor), 0, RoundingMode.HALF_UP)
                        .longValueExact()
                        .also { require(it > 0L) { "Scaled debt entry amount must be positive" } }
                } else {
                    linkedEntry.amountMinor
                }
                val updatedEntryCurr = if (sourceCurrency == entryCurr) sourceCurrency else linkedEntry.currencyCode
                personDao.insertEntry(
                    linkedEntry.copy(
                        accountId = tx.accountId,
                        amountMinor = updatedEntryAmount,
                        currencyCode = updatedEntryCurr,
                        timestamp = tx.timestamp,
                        note = tx.note
                    )
                )
            }
            applyTransactionEffect(oldTx, reverse = true)
            txDao.deleteSplitItemsForTransaction(oldTx.id)
            txDao.deleteTagsForTransaction(oldTx.id)
            if (oldTx.receiptPath != null && oldTx.receiptPath != tx.receiptPath) {
                receiptsToDelete += oldTx.receiptPath
            }
        }

        val normalized = tx.copy(
            toAccountId = normalizedToAccountId,
            amountMinor = finalAmount,
            toAmountMinor = normalizedToAmountMinor,
            currencyCode = sourceCurrency,
            toCurrencyCode = normalizedToCurrency,
            isSplit = useSplit,
            categoryId = if (useSplit) null else tx.categoryId,
            subcategoryId = if (useSplit) null else tx.subcategoryId,
            updatedAt = now
        )

        val savedId = if (normalized.id == 0L) {
            txDao.insert(normalized.copy(createdAt = now))
        } else {
            txDao.update(normalized)
            normalized.id
        }

        if (useSplit) {
            txDao.insertSplitItems(splitItems.map { it.copy(id = 0L, transactionId = savedId) })
        }
        if (tagIds.isNotEmpty()) {
            txDao.insertTransactionTags(tagIds.distinct().map { TransactionTagCrossRef(savedId, it) })
        }

        applyTransactionEffect(normalized.copy(id = savedId), reverse = false)
        return savedId
    }

    suspend fun deleteTransaction(transactionId: Long) {
        var receiptToDelete: String? = null
        db.withTransaction {
            val existing = txDao.getById(transactionId) ?: return@withTransaction
            applyTransactionEffect(existing, reverse = true)
            personDao.getEntryByTransactionId(existing.id)?.let { personDao.deleteEntry(it) }
            receiptToDelete = existing.receiptPath
            txDao.delete(existing)
        }
        receiptStorage?.deleteReceipt(receiptToDelete)
    }

    suspend fun savePerson(person: PersonEntity): Long {
        return db.withTransaction {
            if (person.id == 0L) {
                personDao.insertPerson(person)
            } else {
                personDao.updatePerson(person)
                person.id
            }
        }
    }

    suspend fun deletePerson(person: PersonEntity) {
        val receiptsToDelete = mutableListOf<String>()
        db.withTransaction {
            val entries = personDao.getEntriesForPerson(person.id)
            for (entry in entries) {
                entry.transactionId?.let { txId ->
                    val linked = txDao.getById(txId)
                    if (linked != null) {
                        applyTransactionEffect(linked, reverse = true)
                        linked.receiptPath?.let { receiptsToDelete += it }
                        txDao.delete(linked)
                    }
                }
            }
            personDao.deletePerson(person)
        }
        receiptsToDelete.forEach { receiptStorage?.deleteReceipt(it) }
    }

    /**
     * Records a Per-Person Debt/IOU entry.
     * - [DebtDirection.THEY_OWE]: You lent money (or they owe you more). If [moveMoney] is true,
     *   deducts the amount (converted to the account's currency if needed) from [accountId] via a [TransactionType.DEBT_OUT] ledger entry.
     * - [DebtDirection.I_OWE]: You borrowed money (or they repaid you). If [moveMoney] is true,
     *   adds the amount (converted to the account's currency if needed) to [accountId] via a [TransactionType.DEBT_IN] ledger entry.
     * Neither counts as Income or Expense in reports/budgets!
     */
    suspend fun recordPersonEntry(
        personId: Long,
        direction: DebtDirection,
        amountMinor: Long,
        currencyCode: String,
        timestamp: Long = System.currentTimeMillis(),
        dueDateMillis: Long? = null,
        note: String = "",
        moveMoney: Boolean = true,
        accountId: Long? = null,
        accountAmountMinor: Long? = null
    ): Long {
        require(amountMinor > 0L) { "Debt entry amount must be positive" }
        val normalizedEntryCurrency = currencyCode.trim().uppercase(Locale.ROOT)
        require(normalizedEntryCurrency.isNotEmpty()) { "Debt entry currency code must not be blank" }
        if (moveMoney && accountId == null) {
            throw IllegalArgumentException("Account is required when moveMoney is true")
        }
        if (accountAmountMinor != null) {
            require(accountAmountMinor > 0L) { "Account amount must be positive" }
        }
        val receiptsToDelete = mutableListOf<String>()
        val entryId = db.withTransaction {
            var linkedTxId: Long? = null
            var effectiveAccountId: Long? = null
            if (moveMoney && accountId != null) {
                val account = accountDao.getById(accountId)
                    ?: throw IllegalArgumentException("Account $accountId not found")
                val entryCurrCode = normalizedEntryCurrency
                val accCurrCode = account.currencyCode.trim().uppercase(Locale.ROOT)
                val txAmountMinor = when {
                    entryCurrCode == accCurrCode -> amountMinor
                    accountAmountMinor != null -> accountAmountMinor
                    else -> {
                        val customInfos = currencyDao.getAllCustomCurrencies().map {
                            CurrencyInfo(it.code, it.name, it.symbol, it.decimals)
                        }
                        val rates = currencyDao.getAllExchangeRates().mapNotNull { r ->
                            MoneyMath.parseExchangeRate(r.rateDecimal)?.let {
                                (r.fromCurrency.uppercase(Locale.ROOT) to r.toCurrency.uppercase(Locale.ROOT)) to it
                            }
                        }.toMap()
                        val rate = MoneyMath.resolveRateOrNull(
                            entryCurrCode,
                            accCurrCode,
                            rates
                        ) ?: throw IllegalArgumentException(
                            "Missing exchange rate from $entryCurrCode to $accCurrCode"
                        )
                        val srcCurr = CurrencyCatalog.find(entryCurrCode, customInfos)
                        val dstCurr = CurrencyCatalog.find(accCurrCode, customInfos)
                        MoneyMath.convertOrNull(amountMinor, srcCurr.decimals, dstCurr.decimals, rate)
                            ?: throw ArithmeticException("Converted debt amount overflows 64-bit integer")
                    }
                }
                val txType = when (direction) {
                    DebtDirection.THEY_OWE -> TransactionType.DEBT_OUT
                    DebtDirection.I_OWE -> TransactionType.DEBT_IN
                }
                val personName = personDao.getPersonById(personId)?.name.orEmpty()
                val txNote = buildString {
                    if (personName.isNotEmpty()) append(personName)
                    if (note.isNotBlank()) {
                        if (isNotEmpty()) append(" — ")
                        append(note)
                    }
                }
                linkedTxId = saveTransactionInternal(
                    tx = TransactionEntity(
                        type = txType,
                        accountId = accountId,
                        amountMinor = txAmountMinor,
                        currencyCode = accCurrCode,
                        timestamp = timestamp,
                        note = txNote,
                        personId = personId
                    ),
                    splitItems = emptyList(),
                    tagIds = emptyList(),
                    receiptsToDelete = receiptsToDelete
                )
                effectiveAccountId = accountId
            }
            personDao.insertEntry(
                PersonEntryEntity(
                    personId = personId,
                    direction = direction,
                    amountMinor = amountMinor,
                    currencyCode = normalizedEntryCurrency,
                    timestamp = timestamp,
                    dueDateMillis = dueDateMillis,
                    note = note,
                    moveMoney = effectiveAccountId != null,
                    accountId = effectiveAccountId,
                    transactionId = linkedTxId
                )
            )
        }
        receiptsToDelete.forEach { receiptStorage?.deleteReceipt(it) }
        return entryId
    }

    suspend fun deletePersonEntry(entryId: Long) {
        var receiptToDelete: String? = null
        db.withTransaction {
            val entry = personDao.getEntryById(entryId) ?: return@withTransaction
            entry.transactionId?.let { txId ->
                val linked = txDao.getById(txId)
                if (linked != null) {
                    applyTransactionEffect(linked, reverse = true)
                    receiptToDelete = linked.receiptPath
                    txDao.delete(linked)
                }
            }
            personDao.deleteEntry(entry)
        }
        receiptStorage?.deleteReceipt(receiptToDelete)
    }

    /**
     * Recomputes every account's balance strictly from initialBalanceMinor + all ledger rows.
     * Repairs any drift and returns a detailed audit report.
     */
    suspend fun recalculateBalances(): BalanceAuditReport {
        return db.withTransaction {
            recalculateBalancesInternal()
        }
    }

    internal suspend fun recalculateBalancesInternal(): BalanceAuditReport {
        val accounts = accountDao.getAllAccounts()
        val allTxs = txDao.getAllTransactions()
        val computed = accounts.associate { it.id to BigInteger.valueOf(it.initialBalanceMinor) }.toMutableMap()

        fun add(accountId: Long, delta: Long) {
            val current = computed[accountId] ?: return
            computed[accountId] = current.add(BigInteger.valueOf(delta))
        }

        fun sub(accountId: Long, delta: Long) {
            val current = computed[accountId] ?: return
            computed[accountId] = current.subtract(BigInteger.valueOf(delta))
        }

        for (tx in allTxs) {
            when (tx.type) {
                TransactionType.INCOME -> add(tx.accountId, tx.amountMinor)
                TransactionType.EXPENSE -> sub(tx.accountId, tx.amountMinor)
                TransactionType.TRANSFER -> {
                    sub(tx.accountId, tx.amountMinor)
                    val destId = tx.toAccountId
                    if (destId != null) {
                        val destAmount = tx.toAmountMinor ?: tx.amountMinor
                        add(destId, destAmount)
                    }
                }
                TransactionType.ADJUSTMENT -> add(tx.accountId, tx.amountMinor)
                TransactionType.DEBT_OUT -> sub(tx.accountId, tx.amountMinor)
                TransactionType.DEBT_IN -> add(tx.accountId, tx.amountMinor)
            }
        }

        val fixes = mutableListOf<BalanceFixDetail>()
        for (acc in accounts) {
            val expectedBig = computed[acc.id] ?: BigInteger.valueOf(acc.initialBalanceMinor)
            val minLong = BigInteger.valueOf(Long.MIN_VALUE)
            val maxLong = BigInteger.valueOf(Long.MAX_VALUE)
            if (expectedBig < minLong || expectedBig > maxLong) {
                throw ArithmeticException("Account balance overflow for account ${acc.id}")
            }
            val expected = expectedBig.toLong()
            if (acc.currentBalanceMinor != expected) {
                accountDao.setBalance(acc.id, expected)
                fixes.add(
                    BalanceFixDetail(
                        accountId = acc.id,
                        accountName = acc.name,
                        previousMinor = acc.currentBalanceMinor,
                        correctedMinor = expected
                    )
                )
            }
        }

        return BalanceAuditReport(
            accountsChecked = accounts.size,
            accountsFixed = fixes.size,
            fixes = fixes
        )
    }

    private suspend fun applyDelta(accountId: Long, delta: Long, ignoreMissing: Boolean = false) {
        val acc = accountDao.getById(accountId)
        if (acc == null) {
            if (ignoreMissing) return
            throw IllegalStateException("Account $accountId not found")
        }
        val updated = MoneyMath.safeAdd(acc.currentBalanceMinor, delta)
        accountDao.setBalance(accountId, updated)
    }

    private suspend fun applyTransactionEffect(
        tx: TransactionEntity,
        reverse: Boolean,
        ignoreMissingCounterparty: Boolean = false
    ) {
        val negateAmount = { amount: Long ->
            if (reverse) MoneyMath.safeNegate(amount) else amount
        }
        val invertExpense = { amount: Long ->
            if (reverse) amount else MoneyMath.safeNegate(amount)
        }
        when (tx.type) {
            TransactionType.INCOME -> applyDelta(tx.accountId, negateAmount(tx.amountMinor), ignoreMissing = ignoreMissingCounterparty)
            TransactionType.EXPENSE -> applyDelta(tx.accountId, invertExpense(tx.amountMinor), ignoreMissing = ignoreMissingCounterparty)
            TransactionType.TRANSFER -> {
                applyDelta(tx.accountId, invertExpense(tx.amountMinor), ignoreMissing = ignoreMissingCounterparty)
                val destId = tx.toAccountId
                if (destId != null) {
                    val destAmount = tx.toAmountMinor ?: tx.amountMinor
                    applyDelta(destId, negateAmount(destAmount), ignoreMissing = ignoreMissingCounterparty)
                }
            }
            TransactionType.ADJUSTMENT -> applyDelta(tx.accountId, negateAmount(tx.amountMinor), ignoreMissing = ignoreMissingCounterparty)
            TransactionType.DEBT_OUT -> applyDelta(tx.accountId, invertExpense(tx.amountMinor), ignoreMissing = ignoreMissingCounterparty)
            TransactionType.DEBT_IN -> applyDelta(tx.accountId, negateAmount(tx.amountMinor), ignoreMissing = ignoreMissingCounterparty)
        }
    }
}
