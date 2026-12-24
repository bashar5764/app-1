package io.openmoney.app.data.repository

import androidx.room.withTransaction
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.PersonEntryEntity
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionTagCrossRef
import io.openmoney.app.data.local.TransactionType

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

    suspend fun saveAccount(account: AccountEntity): Long {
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
                    val initialDelta = account.initialBalanceMinor - existing.initialBalanceMinor
                    accountDao.update(
                        account.copy(
                            currencyCode = safeCurrency,
                            currentBalanceMinor = existing.currentBalanceMinor + initialDelta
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
            val linkedTxs = txDao.getForAccount(accountId)
            for (tx in linkedTxs) {
                applyTransactionEffect(tx, reverse = true)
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
        return db.withTransaction {
            val account = accountDao.getById(accountId) ?: return@withTransaction null
            val delta = targetBalanceMinor - account.currentBalanceMinor
            if (delta == 0L) return@withTransaction null
            saveTransactionInternal(
                tx = TransactionEntity(
                    type = TransactionType.ADJUSTMENT,
                    accountId = accountId,
                    amountMinor = delta,
                    currencyCode = account.currencyCode,
                    note = note
                ),
                splitItems = emptyList(),
                tagIds = emptyList()
            )
        }
    }

    suspend fun saveTransaction(
        tx: TransactionEntity,
        splitItems: List<SplitItemEntity> = emptyList(),
        tagIds: List<Long> = emptyList()
    ): Long {
        return db.withTransaction {
            saveTransactionInternal(tx, splitItems, tagIds)
        }
    }

    private suspend fun saveTransactionInternal(
        tx: TransactionEntity,
        splitItems: List<SplitItemEntity>,
        tagIds: List<Long>
    ): Long {
        val now = System.currentTimeMillis()
        val effectiveIsSplit = tx.type == TransactionType.EXPENSE || tx.type == TransactionType.INCOME
        val useSplit = effectiveIsSplit && tx.isSplit && splitItems.isNotEmpty()
        val finalAmount = if (useSplit) {
            splitItems.sumOf { it.amountMinor }
        } else {
            tx.amountMinor
        }

        if (tx.id != 0L) {
            val oldTx = txDao.getById(tx.id)
            if (oldTx != null) {
                applyTransactionEffect(oldTx, reverse = true)
                txDao.deleteSplitItemsForTransaction(oldTx.id)
                txDao.deleteTagsForTransaction(oldTx.id)
                if (oldTx.receiptPath != null && oldTx.receiptPath != tx.receiptPath) {
                    receiptStorage?.deleteReceipt(oldTx.receiptPath)
                }
            }
        }

        val normalized = tx.copy(
            amountMinor = finalAmount,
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
        db.withTransaction {
            val entries = personDao.getAllEntries().filter { it.personId == person.id }
            for (entry in entries) {
                entry.transactionId?.let { txId ->
                    val linked = txDao.getById(txId)
                    if (linked != null) {
                        applyTransactionEffect(linked, reverse = true)
                        txDao.delete(linked)
                    }
                }
            }
            personDao.deletePerson(person)
        }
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
        return db.withTransaction {
            var linkedTxId: Long? = null
            var effectiveAccountId: Long? = null
            if (moveMoney && accountId != null) {
                val account = accountDao.getById(accountId)
                    ?: throw IllegalArgumentException("Account $accountId not found")
                val entryCurrCode = currencyCode.uppercase()
                val accCurrCode = account.currencyCode.uppercase()
                val txAmountMinor = when {
                    entryCurrCode == accCurrCode -> amountMinor
                    accountAmountMinor != null && accountAmountMinor > 0L -> accountAmountMinor
                    else -> {
                        val customInfos = currencyDao.getAllCustomCurrencies().map {
                            io.openmoney.app.core.money.CurrencyInfo(it.code, it.name, it.symbol, it.decimals)
                        }
                        val rates = currencyDao.getAllExchangeRates().mapNotNull { r ->
                            runCatching {
                                (r.fromCurrency.uppercase() to r.toCurrency.uppercase()) to java.math.BigDecimal(r.rateDecimal)
                            }.getOrNull()
                        }.toMap()
                        val rate = io.openmoney.app.core.money.MoneyMath.resolveRateOrNull(
                            entryCurrCode,
                            accCurrCode,
                            rates
                        ) ?: throw IllegalArgumentException(
                            "Missing exchange rate from $entryCurrCode to $accCurrCode"
                        )
                        val srcCurr = io.openmoney.app.core.money.CurrencyCatalog.find(entryCurrCode, customInfos)
                        val dstCurr = io.openmoney.app.core.money.CurrencyCatalog.find(accCurrCode, customInfos)
                        io.openmoney.app.core.money.MoneyMath.convert(amountMinor, srcCurr.decimals, dstCurr.decimals, rate)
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
                    tagIds = emptyList()
                )
                effectiveAccountId = accountId
            }
            personDao.insertEntry(
                PersonEntryEntity(
                    personId = personId,
                    direction = direction,
                    amountMinor = amountMinor,
                    currencyCode = currencyCode.uppercase(),
                    timestamp = timestamp,
                    dueDateMillis = dueDateMillis,
                    note = note,
                    moveMoney = effectiveAccountId != null,
                    accountId = effectiveAccountId,
                    transactionId = linkedTxId
                )
            )
        }
    }

    suspend fun deletePersonEntry(entryId: Long) {
        db.withTransaction {
            val entry = personDao.getEntryById(entryId) ?: return@withTransaction
            entry.transactionId?.let { txId ->
                val linked = txDao.getById(txId)
                if (linked != null) {
                    applyTransactionEffect(linked, reverse = true)
                    txDao.delete(linked)
                }
            }
            personDao.deleteEntry(entry)
        }
    }

    /**
     * Recomputes every account's balance strictly from initialBalanceMinor + all ledger rows.
     * Repairs any drift and returns a detailed audit report.
     */
    suspend fun recalculateBalances(): BalanceAuditReport {
        return db.withTransaction {
            val accounts = accountDao.getAllAccounts()
            val allTxs = txDao.getAllTransactions()
            val computed = accounts.associate { it.id to it.initialBalanceMinor }.toMutableMap()

            for (tx in allTxs) {
                when (tx.type) {
                    TransactionType.INCOME -> {
                        computed[tx.accountId] = (computed[tx.accountId] ?: 0L) + tx.amountMinor
                    }
                    TransactionType.EXPENSE -> {
                        computed[tx.accountId] = (computed[tx.accountId] ?: 0L) - tx.amountMinor
                    }
                    TransactionType.TRANSFER -> {
                        computed[tx.accountId] = (computed[tx.accountId] ?: 0L) - tx.amountMinor
                        val destId = tx.toAccountId
                        if (destId != null) {
                            val destAmount = tx.toAmountMinor ?: tx.amountMinor
                            computed[destId] = (computed[destId] ?: 0L) + destAmount
                        }
                    }
                    TransactionType.ADJUSTMENT -> {
                        computed[tx.accountId] = (computed[tx.accountId] ?: 0L) + tx.amountMinor
                    }
                    TransactionType.DEBT_OUT -> {
                        computed[tx.accountId] = (computed[tx.accountId] ?: 0L) - tx.amountMinor
                    }
                    TransactionType.DEBT_IN -> {
                        computed[tx.accountId] = (computed[tx.accountId] ?: 0L) + tx.amountMinor
                    }
                }
            }

            val fixes = mutableListOf<BalanceFixDetail>()
            for (acc in accounts) {
                val expected = computed[acc.id] ?: acc.initialBalanceMinor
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

            BalanceAuditReport(
                accountsChecked = accounts.size,
                accountsFixed = fixes.size,
                fixes = fixes
            )
        }
    }

    private suspend fun applyTransactionEffect(tx: TransactionEntity, reverse: Boolean) {
        val sign = if (reverse) -1L else 1L
        when (tx.type) {
            TransactionType.INCOME -> {
                accountDao.adjustBalance(tx.accountId, sign * tx.amountMinor)
            }
            TransactionType.EXPENSE -> {
                accountDao.adjustBalance(tx.accountId, -sign * tx.amountMinor)
            }
            TransactionType.TRANSFER -> {
                accountDao.adjustBalance(tx.accountId, -sign * tx.amountMinor)
                val destId = tx.toAccountId
                if (destId != null) {
                    val destAmount = tx.toAmountMinor ?: tx.amountMinor
                    accountDao.adjustBalance(destId, sign * destAmount)
                }
            }
            TransactionType.ADJUSTMENT -> {
                accountDao.adjustBalance(tx.accountId, sign * tx.amountMinor)
            }
            TransactionType.DEBT_OUT -> {
                accountDao.adjustBalance(tx.accountId, -sign * tx.amountMinor)
            }
            TransactionType.DEBT_IN -> {
                accountDao.adjustBalance(tx.accountId, sign * tx.amountMinor)
            }
        }
    }
}
