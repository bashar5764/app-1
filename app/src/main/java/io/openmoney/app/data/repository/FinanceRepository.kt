package io.openmoney.app.data.repository

import androidx.room.withTransaction
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.DatePeriod
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.BudgetPeriod
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.CustomCurrencyEntity
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.ExchangeRateEntity
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.PersonEntryEntity
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TagEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class TransactionWithDetails(
    val transaction: TransactionEntity,
    val account: AccountEntity?,
    val toAccount: AccountEntity?,
    val category: CategoryEntity?,
    val subcategory: CategoryEntity?,
    val splitItems: List<SplitItemEntity>,
    val tags: List<TagEntity>
)

data class PersonWithBalance(
    val person: PersonEntity,
    val entries: List<PersonEntryEntity>,
    val netBalanceMinor: Long // >0 = they owe me, <0 = I owe them
)

data class BudgetProgress(
    val budget: BudgetEntity,
    val category: CategoryEntity?,
    val period: DatePeriod,
    val effectiveLimitMinor: Long,
    val rolloverDeltaMinor: Long,
    val spentMinor: Long,
    val remainingMinor: Long,
    val progressFraction: Float,
    val safeToSpendPerDayMinor: Long,
    val daysRemaining: Long,
    val isWarning: Boolean,
    val isExceeded: Boolean,
    val missingRateCurrencies: List<String> = emptyList()
)

data class CategoryBreakdownItem(
    val category: CategoryEntity,
    val amountBaseMinor: Long,
    val shareFraction: Float,
    val subcategories: List<Pair<CategoryEntity, Long>>
)

data class CategoryDeleteImpact(
    val subcategoryCount: Int,
    val transactionCount: Int,
    val budgetCount: Int,
    val recurringRuleCount: Int
)

data class TrendBucket(
    val label: String,
    val incomeBaseMinor: Long,
    val expenseBaseMinor: Long
)

data class RecurringRunResult(
    val autoPostedCount: Int,
    val remindersTriggered: List<RecurringRuleEntity>
)

class FinanceRepository(
    private val db: OpenMoneyDatabase,
    private val ledger: LedgerRepository
) {
    private val accountDao = db.accountDao()
    private val categoryDao = db.categoryDao()
    private val tagDao = db.tagDao()
    private val txDao = db.transactionDao()
    private val budgetDao = db.budgetDao()
    private val recurringDao = db.recurringRuleDao()
    private val currencyDao = db.currencyDao()
    private val personDao = db.personDao()
    private val recurringMutex = Mutex()

    private val minLongBig = BigInteger.valueOf(Long.MIN_VALUE)
    private val maxLongBig = BigInteger.valueOf(Long.MAX_VALUE)

    private fun BigInteger.clampToLong(): Long = coerceIn(minLongBig, maxLongBig).toLong()

    fun observeActiveAccounts(): Flow<List<AccountEntity>> = accountDao.observeActiveAccounts()
    fun observeAllAccounts(): Flow<List<AccountEntity>> = accountDao.observeAllAccounts()
    fun observeActiveCategories(): Flow<List<CategoryEntity>> = categoryDao.observeActiveCategories()
    fun observeAllCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAllCategories()
    fun observeAllTags(): Flow<List<TagEntity>> = tagDao.observeAllTags()
    fun observeActiveBudgets(): Flow<List<BudgetEntity>> = budgetDao.observeActiveBudgets()
    fun observeRecurringRules(): Flow<List<RecurringRuleEntity>> = recurringDao.observeAllRules()

    fun observeCustomCurrencies(): Flow<List<CurrencyInfo>> =
        currencyDao.observeCustomCurrencies().map { list ->
            list.map { CurrencyInfo(it.code, it.name, it.symbol, it.decimals, isCustom = true) }
        }

    fun observeExchangeRatesMap(): Flow<Map<Pair<String, String>, BigDecimal>> =
        currencyDao.observeExchangeRates().map { list ->
            list.mapNotNull { entity ->
                MoneyMath.parseExchangeRate(entity.rateDecimal)
                    ?.let { (entity.fromCurrency.uppercase(Locale.ROOT) to entity.toCurrency.uppercase(Locale.ROOT)) to it }
            }.toMap()
        }

    fun observeExchangeRatesList(): Flow<List<ExchangeRateEntity>> = currencyDao.observeExchangeRates()

    fun observePersonsWithBalance(): Flow<List<PersonWithBalance>> =
        combine(personDao.observeActivePersons(), personDao.observeAllEntries()) { persons, entries ->
            val grouped = entries.groupBy { it.personId }
            persons.map { p ->
                val list = grouped[p.id].orEmpty()
                val personCurr = p.currencyCode.trim().uppercase(Locale.ROOT)
                var net = BigInteger.ZERO
                for (e in list) {
                    if (!e.currencyCode.trim().equals(personCurr, ignoreCase = true)) continue
                    val amt = BigInteger.valueOf(e.amountMinor)
                    net = when (e.direction) {
                        DebtDirection.THEY_OWE -> net.add(amt)
                        DebtDirection.I_OWE -> net.subtract(amt)
                    }
                }
                PersonWithBalance(person = p, entries = list, netBalanceMinor = net.clampToLong())
            }
        }

    fun observeAllTransactionsWithDetails(): Flow<List<TransactionWithDetails>> =
        combine(
            txDao.observeAllTransactions(),
            accountDao.observeAllAccounts(),
            categoryDao.observeAllCategories(),
            txDao.observeAllSplitItems(),
            combine(txDao.observeAllTransactionTags(), tagDao.observeAllTags()) { refs, tags -> refs to tags }
        ) { txs, accounts, categories, splits, (tagRefs, tags) ->
            val accById = accounts.associateBy { it.id }
            val catById = categories.associateBy { it.id }
            val splitsByTx = splits.groupBy { it.transactionId }
            val tagsById = tags.associateBy { it.id }
            val tagIdsByTx = tagRefs.groupBy({ it.transactionId }, { it.tagId })

            txs.map { tx ->
                TransactionWithDetails(
                    transaction = tx,
                    account = accById[tx.accountId],
                    toAccount = tx.toAccountId?.let { accById[it] },
                    category = tx.categoryId?.let { catById[it] },
                    subcategory = tx.subcategoryId?.let { catById[it] },
                    splitItems = splitsByTx[tx.id].orEmpty(),
                    tags = tagIdsByTx[tx.id].orEmpty().mapNotNull { tagsById[it] }
                )
            }
        }

    // --- Categories & Tags ---
    suspend fun saveCategory(category: CategoryEntity): Long =
        if (category.id == 0L) categoryDao.insert(category)
        else {
            categoryDao.update(category)
            category.id
        }

    suspend fun getCategoryDeleteImpact(categoryId: Long): CategoryDeleteImpact {
        val subs = categoryDao.getSubcategories(categoryId)
        val ids = listOf(categoryId) + subs.map { it.id }
        return CategoryDeleteImpact(
            subcategoryCount = subs.size,
            transactionCount = txDao.countForCategoryIds(ids),
            budgetCount = budgetDao.countForCategoryIds(ids),
            recurringRuleCount = recurringDao.countForCategoryIds(ids)
        )
    }

    suspend fun deleteCategory(category: CategoryEntity) {
        db.withTransaction {
            val subs = categoryDao.getSubcategories(category.id)
            for (sub in subs) {
                txDao.clearCategory(sub.id)
                txDao.clearSubcategory(sub.id)
                txDao.clearSplitCategory(sub.id)
                txDao.clearSplitSubcategory(sub.id)
                recurringDao.clearCategory(sub.id)
                recurringDao.clearSubcategory(sub.id)
                budgetDao.deleteByCategoryId(sub.id)
            }
            categoryDao.deleteSubcategories(category.id)
            txDao.clearCategory(category.id)
            txDao.clearSubcategory(category.id)
            txDao.clearSplitCategory(category.id)
            txDao.clearSplitSubcategory(category.id)
            recurringDao.clearCategory(category.id)
            recurringDao.clearSubcategory(category.id)
            budgetDao.deleteByCategoryId(category.id)
            categoryDao.delete(category)
        }
    }

    suspend fun createOrGetTag(name: String, colorHex: Long = 0xFF607D8BL): Long {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Tag name must not be blank" }
        val existing = tagDao.findByName(trimmed)
        if (existing != null) return existing.id
        val inserted = tagDao.insert(TagEntity(name = trimmed, colorHex = colorHex))
        return if (inserted > 0L) inserted else tagDao.findByName(trimmed)?.id ?: 0L
    }

    suspend fun deleteTag(tag: TagEntity) = tagDao.delete(tag)

    // --- Exchange Rates & Custom Currencies ---
    suspend fun saveExchangeRate(fromCurrency: String, toCurrency: String, rateDecimal: BigDecimal) {
        val from = fromCurrency.trim().uppercase(Locale.ROOT)
        val to = toCurrency.trim().uppercase(Locale.ROOT)
        require(from.isNotEmpty() && to.isNotEmpty() && from != to) { "Invalid currency pair" }
        require(rateDecimal > BigDecimal.ZERO) { "Exchange rate must be positive" }
        currencyDao.upsertExchangeRate(
            ExchangeRateEntity(
                fromCurrency = from,
                toCurrency = to,
                rateDecimal = rateDecimal.stripTrailingZeros().toPlainString(),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteExchangeRate(rate: ExchangeRateEntity) = currencyDao.deleteExchangeRate(rate)

    suspend fun saveCustomCurrency(code: String, name: String, symbol: String, decimals: Int) {
        val normalizedCode = code.trim().uppercase(Locale.ROOT)
        require(normalizedCode.isNotEmpty()) { "Currency code must not be blank" }
        currencyDao.upsertCustomCurrency(
            CustomCurrencyEntity(
                code = normalizedCode,
                name = name.trim().ifEmpty { normalizedCode },
                symbol = symbol.trim().ifEmpty { normalizedCode },
                decimals = decimals.coerceIn(0, 8)
            )
        )
    }

    suspend fun deleteCustomCurrency(code: String) {
        currencyDao.getAllCustomCurrencies()
            .firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?.let { currencyDao.deleteCustomCurrency(it) }
    }

    // --- Budgets ---
    suspend fun saveBudget(budget: BudgetEntity): Long {
        require(budget.limitMinor >= 0L) { "Budget limit must be non-negative" }
        val normalizedCurrency = budget.currencyCode.trim().uppercase(Locale.ROOT)
        require(normalizedCurrency.isNotEmpty()) { "Budget currency code must not be blank" }
        val safeBudget = budget.copy(
            currencyCode = normalizedCurrency,
            alertThresholdPct = budget.alertThresholdPct.coerceIn(1, 100)
        )
        return db.withTransaction {
            if (safeBudget.id != 0L && budgetDao.getById(safeBudget.id) == null) {
                throw IllegalStateException("Budget ${safeBudget.id} does not exist")
            }
            if (safeBudget.categoryId != null && categoryDao.getById(safeBudget.categoryId) == null) {
                throw IllegalArgumentException("Category ${safeBudget.categoryId} not found")
            }
            if (safeBudget.isActive && safeBudget.categoryId == null) {
                val existingOveralls = budgetDao.getAllActiveOverallBudgets()
                if (existingOveralls.isNotEmpty()) {
                    val canonical = existingOveralls.firstOrNull { it.id == safeBudget.id } ?: existingOveralls.first()
                    budgetDao.update(safeBudget.copy(id = canonical.id, createdAt = canonical.createdAt))
                    if (safeBudget.id != 0L && safeBudget.id != canonical.id) {
                        budgetDao.getById(safeBudget.id)?.let { budgetDao.delete(it) }
                    }
                    existingOveralls.filter { it.id != canonical.id }.forEach { budgetDao.delete(it) }
                    return@withTransaction canonical.id
                }
            } else if (safeBudget.isActive && safeBudget.categoryId != null) {
                val duplicates = budgetDao.getActiveByCategoryAndPeriod(safeBudget.categoryId, safeBudget.periodType)
                if (duplicates.isNotEmpty()) {
                    val canonical = duplicates.firstOrNull { it.id == safeBudget.id } ?: duplicates.first()
                    budgetDao.update(safeBudget.copy(id = canonical.id, createdAt = canonical.createdAt))
                    if (safeBudget.id != 0L && safeBudget.id != canonical.id) {
                        budgetDao.getById(safeBudget.id)?.let { budgetDao.delete(it) }
                    }
                    duplicates.filter { it.id != canonical.id }.forEach { budgetDao.delete(it) }
                    return@withTransaction canonical.id
                }
            }
            if (safeBudget.id == 0L) budgetDao.insert(safeBudget)
            else {
                budgetDao.update(safeBudget)
                safeBudget.id
            }
        }
    }

    suspend fun deleteBudget(budget: BudgetEntity) = budgetDao.delete(budget)

    fun computeBudgetProgressList(
        budgets: List<BudgetEntity>,
        transactions: List<TransactionWithDetails>,
        categories: List<CategoryEntity>,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>,
        baseCurrency: String,
        monthStartDay: Int,
        today: LocalDate = LocalDate.now()
    ): List<BudgetProgress> {
        val catById = categories.associateBy { it.id }
        return budgets.filter { it.isActive }.map { budget ->
            val periodType = when (budget.periodType) {
                BudgetPeriod.DAILY -> PeriodType.DAY
                BudgetPeriod.WEEKLY -> PeriodType.WEEK
                BudgetPeriod.BIWEEKLY -> PeriodType.BIWEEK
                BudgetPeriod.MONTHLY -> PeriodType.MONTH
            }
            val currentPeriod = PeriodCalculator.currentPeriod(
                type = periodType,
                anchor = today,
                monthStartDay = monthStartDay
            )
            val targetCurrency = CurrencyCatalog.find(budget.currencyCode, customCurrencies)
            val missingCurrencies = linkedSetOf<String>()
            val spentCurrentBig = computeExpenseForBudgetInPeriod(
                budget = budget,
                period = currentPeriod,
                transactions = transactions,
                targetCurrency = targetCurrency,
                rates = rates,
                customCurrencies = customCurrencies,
                baseCurrency = baseCurrency,
                missingCurrenciesOut = missingCurrencies
            )
            val rolloverDeltaBig = if (budget.rolloverEnabled) {
                val prevPeriod = PeriodCalculator.shift(currentPeriod, -1L, monthStartDay)
                val spentPrevBig = computeExpenseForBudgetInPeriod(
                    budget = budget,
                    period = prevPeriod,
                    transactions = transactions,
                    targetCurrency = targetCurrency,
                    rates = rates,
                    customCurrencies = customCurrencies,
                    baseCurrency = baseCurrency,
                    missingCurrenciesOut = missingCurrencies
                )
                val existedInPrevPeriod = budget.createdAt < currentPeriod.startEpochMillis()
                if (spentPrevBig > BigInteger.ZERO || existedInPrevPeriod) {
                    BigInteger.valueOf(budget.limitMinor).subtract(spentPrevBig)
                } else {
                    BigInteger.ZERO
                }
            } else {
                BigInteger.ZERO
            }
            val effectiveLimitBig = BigInteger.valueOf(budget.limitMinor).add(rolloverDeltaBig).max(BigInteger.ZERO)
            val remainingBig = effectiveLimitBig.subtract(spentCurrentBig)
            val spentCurrent = spentCurrentBig.clampToLong()
            val effectiveLimit = effectiveLimitBig.clampToLong()
            val rolloverDelta = rolloverDeltaBig.clampToLong()
            val remaining = remainingBig.clampToLong()

            val isExhaustedAtZero = effectiveLimitBig == BigInteger.ZERO && spentCurrentBig > BigInteger.ZERO
            val pctDouble = when {
                isExhaustedAtZero -> 1.0
                effectiveLimitBig > BigInteger.ZERO -> {
                    BigDecimal(spentCurrentBig)
                        .divide(BigDecimal(effectiveLimitBig), MathContext.DECIMAL128)
                        .toDouble()
                }
                else -> 0.0
            }
            val isExceeded = isExhaustedAtZero || (effectiveLimitBig > BigInteger.ZERO && spentCurrentBig >= effectiveLimitBig)
            val thresholdPct = BigInteger.valueOf(budget.alertThresholdPct.toLong())
            val isWarning = !isExceeded && budget.alertThresholdPct > 0 && effectiveLimitBig > BigInteger.ZERO &&
                spentCurrentBig.multiply(BigInteger.valueOf(100L)) >= effectiveLimitBig.multiply(thresholdPct)

            val daysLeft = currentPeriod.remainingDaysInclusive(today)
            val safePerDay = PeriodCalculator.safeToSpendPerDayMinor(
                limitMinor = effectiveLimit,
                spentMinor = spentCurrent,
                period = currentPeriod,
                today = today
            )
            BudgetProgress(
                budget = budget,
                category = budget.categoryId?.let { catById[it] },
                period = currentPeriod,
                effectiveLimitMinor = effectiveLimit,
                rolloverDeltaMinor = rolloverDelta,
                spentMinor = spentCurrent,
                remainingMinor = remaining,
                progressFraction = pctDouble.toFloat(),
                safeToSpendPerDayMinor = safePerDay,
                daysRemaining = daysLeft,
                isWarning = isWarning,
                isExceeded = isExceeded,
                missingRateCurrencies = missingCurrencies.toList()
            )
        }
    }

    private fun computeExpenseForBudgetInPeriod(
        budget: BudgetEntity,
        period: DatePeriod,
        transactions: List<TransactionWithDetails>,
        targetCurrency: CurrencyInfo,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>,
        baseCurrency: String,
        missingCurrenciesOut: MutableSet<String>
    ): BigInteger {
        val start = period.startEpochMillis()
        val end = period.endEpochMillisExclusive()
        var total = BigInteger.ZERO
        for (item in transactions) {
            val tx = item.transaction
            if (tx.type != TransactionType.EXPENSE) continue
            if (tx.timestamp < start || tx.timestamp >= end) continue

            val matchesBudget = if (tx.isSplit && item.splitItems.isNotEmpty()) {
                budget.categoryId == null || item.splitItems.any { it.categoryId == budget.categoryId }
            } else {
                budget.categoryId == null || tx.categoryId == budget.categoryId
            }
            if (!matchesBudget) continue

            val srcCurrency = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(srcCurrency.code, targetCurrency.code, rates, baseCurrency)
            if (rate == null) {
                missingCurrenciesOut += srcCurrency.code.uppercase(Locale.ROOT)
                continue
            }

            if (tx.isSplit && item.splitItems.isNotEmpty()) {
                for (split in item.splitItems) {
                    if (budget.categoryId == null || split.categoryId == budget.categoryId) {
                        val converted = MoneyMath.convertOrNull(split.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                            ?: if (split.amountMinor < 0L) Long.MIN_VALUE else Long.MAX_VALUE
                        total = total.add(BigInteger.valueOf(converted))
                    }
                }
            } else {
                val converted = MoneyMath.convertOrNull(tx.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                    ?: if (tx.amountMinor < 0L) Long.MIN_VALUE else Long.MAX_VALUE
                total = total.add(BigInteger.valueOf(converted))
            }
        }
        return total
    }

    // --- Recurring Transactions ---
    suspend fun saveRecurringRule(rule: RecurringRuleEntity): Long {
        if (rule.type == TransactionType.DEBT_OUT || rule.type == TransactionType.DEBT_IN) {
            throw IllegalArgumentException("Recurring rules cannot use debt transaction types")
        }
        val safeRuleBase = rule.copy(intervalCount = rule.intervalCount.coerceAtLeast(1))
        if (safeRuleBase.type == TransactionType.ADJUSTMENT) {
            require(safeRuleBase.amountMinor != 0L && safeRuleBase.amountMinor != Long.MIN_VALUE) {
                "Recurring adjustment amount must be non-zero and within bounds"
            }
        } else {
            require(safeRuleBase.amountMinor > 0L) { "Recurring rule amount must be positive" }
        }
        return db.withTransaction {
            if (safeRuleBase.id != 0L && recurringDao.getById(safeRuleBase.id) == null) {
                throw IllegalStateException("Recurring rule ${safeRuleBase.id} does not exist")
            }
            val srcAccount = accountDao.getById(safeRuleBase.accountId)
                ?: throw IllegalArgumentException("Source account ${safeRuleBase.accountId} not found")
            val srcCurrency = srcAccount.currencyCode.trim().uppercase(Locale.ROOT)
            if (safeRuleBase.categoryId != null && categoryDao.getById(safeRuleBase.categoryId) == null) {
                throw IllegalArgumentException("Category ${safeRuleBase.categoryId} not found")
            }
            if (safeRuleBase.subcategoryId != null && categoryDao.getById(safeRuleBase.subcategoryId) == null) {
                throw IllegalArgumentException("Subcategory ${safeRuleBase.subcategoryId} not found")
            }
            if (safeRuleBase.type == TransactionType.TRANSFER) {
                val destId = safeRuleBase.toAccountId
                    ?: throw IllegalArgumentException("Recurring transfer requires distinct source and destination accounts")
                require(destId != safeRuleBase.accountId) {
                    "Recurring transfer requires distinct source and destination accounts"
                }
                val destAccount = accountDao.getById(destId)
                    ?: throw IllegalArgumentException("Destination account $destId not found")
                val destCurrency = destAccount.currencyCode.trim().uppercase(Locale.ROOT)
                val destAmount = if (srcCurrency != destCurrency) {
                    safeRuleBase.toAmountMinor
                        ?: throw IllegalArgumentException("Cross-currency recurring transfer requires explicit destination amount")
                } else {
                    safeRuleBase.toAmountMinor ?: safeRuleBase.amountMinor
                }
                require(destAmount > 0L) {
                    "Recurring transfer destination amount must be positive"
                }
            }
            val safeRule = safeRuleBase.copy(currencyCode = srcCurrency)
            if (safeRule.id == 0L) recurringDao.insert(safeRule)
            else {
                recurringDao.update(safeRule)
                safeRule.id
            }
        }
    }

    suspend fun deleteRecurringRule(rule: RecurringRuleEntity) = recurringDao.delete(rule)

    fun computeNextDueMillis(
        currentDueMillis: Long,
        frequency: RecurrenceFrequency,
        intervalCount: Int,
        anchorDayOfMonth: Int? = null
    ): Long {
        val zone = ZoneId.systemDefault()
        val current = Instant.ofEpochMilli(currentDueMillis).atZone(zone)
        val rawCount = intervalCount.coerceAtLeast(1).toLong()
        val next = when (frequency) {
            RecurrenceFrequency.DAILY -> current.plusDays(rawCount.coerceAtMost(3_650_000L))
            RecurrenceFrequency.WEEKLY -> current.plusWeeks(rawCount.coerceAtMost(520_000L))
            RecurrenceFrequency.BIWEEKLY -> current.plusWeeks(Math.multiplyExact(rawCount.coerceAtMost(260_000L), 2L))
            RecurrenceFrequency.MONTHLY -> {
                val baseNext = current.plusMonths(rawCount.coerceAtMost(120_000L))
                val targetDay = (anchorDayOfMonth ?: current.dayOfMonth)
                    .coerceIn(1, baseNext.toLocalDate().lengthOfMonth())
                baseNext.withDayOfMonth(targetDay)
            }
            RecurrenceFrequency.YEARLY -> {
                val baseNext = current.plusYears(rawCount.coerceAtMost(10_000L))
                val targetDay = (anchorDayOfMonth ?: current.dayOfMonth)
                    .coerceIn(1, baseNext.toLocalDate().lengthOfMonth())
                baseNext.withDayOfMonth(targetDay)
            }
        }
        return next.toInstant().toEpochMilli()
    }

    private suspend fun areRuleAccountsValid(rule: RecurringRuleEntity): Boolean {
        if (accountDao.getById(rule.accountId) == null) return false
        if (rule.type == TransactionType.TRANSFER) {
            val destId = rule.toAccountId ?: return false
            if (destId == rule.accountId) return false
            if (accountDao.getById(destId) == null) return false
        }
        return true
    }

    private suspend fun isRulePayloadValid(rule: RecurringRuleEntity): Boolean {
        if (rule.type == TransactionType.DEBT_OUT || rule.type == TransactionType.DEBT_IN) return false
        val srcAccount = accountDao.getById(rule.accountId) ?: return false
        val srcCurr = srcAccount.currencyCode.trim().uppercase(Locale.ROOT)
        return when (rule.type) {
            TransactionType.ADJUSTMENT -> rule.amountMinor != 0L && rule.amountMinor != Long.MIN_VALUE
            TransactionType.TRANSFER -> {
                val destId = rule.toAccountId ?: return false
                if (destId == rule.accountId) return false
                val destAccount = accountDao.getById(destId) ?: return false
                val destCurr = destAccount.currencyCode.trim().uppercase(Locale.ROOT)
                val destAmt = if (srcCurr != destCurr) rule.toAmountMinor ?: return false else rule.toAmountMinor ?: rule.amountMinor
                rule.amountMinor > 0L && destAmt > 0L
            }
            else -> rule.amountMinor > 0L
        }
    }

    private suspend fun buildTransactionFromRule(rule: RecurringRuleEntity, timestamp: Long): TransactionEntity {
        val sourceAccount = accountDao.getById(rule.accountId)
        val sourceCurrCode = sourceAccount?.currencyCode?.trim()?.uppercase(Locale.ROOT)
            ?: rule.currencyCode.trim().uppercase(Locale.ROOT)
        val toAccount = rule.toAccountId?.let { accountDao.getById(it) }
        val toCurrCode = if (rule.type == TransactionType.TRANSFER) {
            toAccount?.currencyCode?.trim()?.uppercase(Locale.ROOT) ?: sourceCurrCode
        } else null
        val customInfos = if (rule.type == TransactionType.TRANSFER && toCurrCode != null && toCurrCode != sourceCurrCode) {
            currencyDao.getAllCustomCurrencies().map { CurrencyInfo(it.code, it.name, it.symbol, it.decimals) }
        } else emptyList()
        val effectiveToAmt = if (rule.type == TransactionType.TRANSFER) {
            rule.toAmountMinor ?: rule.amountMinor
        } else null
        val exchangeRateStr = if (rule.type == TransactionType.TRANSFER && toCurrCode != null && effectiveToAmt != null && rule.amountMinor > 0L) {
            val srcInfo = CurrencyCatalog.find(sourceCurrCode, customInfos)
            val dstInfo = CurrencyCatalog.find(toCurrCode, customInfos)
            val srcMajor = MoneyMath.toMajor(rule.amountMinor, srcInfo.decimals)
            val dstMajor = MoneyMath.toMajor(effectiveToAmt, dstInfo.decimals)
            if (srcMajor.compareTo(BigDecimal.ZERO) > 0) {
                dstMajor.divide(srcMajor, 8, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            } else null
        } else null

        return TransactionEntity(
            type = rule.type,
            accountId = rule.accountId,
            toAccountId = rule.toAccountId,
            categoryId = rule.categoryId,
            subcategoryId = rule.subcategoryId,
            amountMinor = rule.amountMinor,
            toAmountMinor = effectiveToAmt,
            currencyCode = sourceCurrCode,
            toCurrencyCode = toCurrCode,
            exchangeRate = exchangeRateStr,
            timestamp = timestamp,
            note = rule.note.ifBlank { rule.title },
            recurringRuleId = rule.id
        )
    }

    /**
     * Processes all active recurring rules due at or before [nowMillis].
     * Serialized with [recurringMutex]; each rule runs inside its own Room transaction so a single
     * corrupted rule is deactivated without rolling back valid rules.
     * - autoPost = true: creates transaction(s) and advances nextDueMillis.
     * - autoPost = false: marks pendingConfirmation = true and returns rule for reminder notification.
     */
    suspend fun processDueRecurringRules(nowMillis: Long = System.currentTimeMillis()): RecurringRunResult {
        return recurringMutex.withLock {
            val activeRules = recurringDao.getActiveRules()
            var autoPosted = 0
            val reminders = mutableListOf<RecurringRuleEntity>()
            val zone = ZoneId.systemDefault()

            for (snapshotRule in activeRules) {
                try {
                    var postedForRule = 0
                    var reminderForRule: RecurringRuleEntity? = null
                    db.withTransaction {
                        val rule = recurringDao.getById(snapshotRule.id) ?: return@withTransaction
                        if (!rule.isActive || rule.nextDueMillis > nowMillis) return@withTransaction
                        if (rule.endDateMillis != null && rule.nextDueMillis > rule.endDateMillis) {
                            recurringDao.update(rule.copy(isActive = false, pendingConfirmation = false))
                            return@withTransaction
                        }
                        if (!areRuleAccountsValid(rule) || !isRulePayloadValid(rule)) {
                            recurringDao.update(rule.copy(isActive = false, pendingConfirmation = false))
                            return@withTransaction
                        }

                        if (rule.autoPost) {
                            val anchorDay = Instant.ofEpochMilli(rule.nextDueMillis).atZone(zone).dayOfMonth
                            var due = rule.nextDueMillis
                            var iterations = 0
                            while (due <= nowMillis && iterations < 24) {
                                if (rule.endDateMillis != null && due > rule.endDateMillis) break
                                ledger.saveTransactionInternal(buildTransactionFromRule(rule, due), emptyList(), emptyList())
                                postedForRule++
                                due = computeNextDueMillis(due, rule.frequency, rule.intervalCount, anchorDay)
                                iterations++
                            }
                            val stillActive = rule.endDateMillis == null || due <= rule.endDateMillis
                            recurringDao.update(
                                rule.copy(
                                    nextDueMillis = due,
                                    isActive = stillActive,
                                    pendingConfirmation = false
                                )
                            )
                        } else if (!rule.pendingConfirmation) {
                            val updated = rule.copy(pendingConfirmation = true)
                            recurringDao.update(updated)
                            reminderForRule = updated
                        }
                    }
                    autoPosted += postedForRule
                    reminderForRule?.let { reminders.add(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Isolate corrupted rule: deactivate it so remaining valid rules proceed cleanly
                    try {
                        db.withTransaction {
                            recurringDao.getById(snapshotRule.id)?.let { bad ->
                                recurringDao.update(bad.copy(isActive = false, pendingConfirmation = false))
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        // Best-effort deactivation failed; continue isolating remaining rules
                    }
                }
            }
            RecurringRunResult(autoPostedCount = autoPosted, remindersTriggered = reminders)
        }
    }

    /**
     * Posts a pending recurring reminder if it is still active, pending, due at or before [nowMillis],
     * and within its optional `endDateMillis`. Returns `true` only if a transaction was posted.
     */
    suspend fun confirmPendingRecurringRule(
        ruleId: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        return recurringMutex.withLock {
            db.withTransaction {
                val rule = recurringDao.getById(ruleId) ?: return@withTransaction false
                if (!rule.isActive || !rule.pendingConfirmation) return@withTransaction false
                if (rule.endDateMillis != null && rule.nextDueMillis > rule.endDateMillis) {
                    recurringDao.update(rule.copy(isActive = false, pendingConfirmation = false))
                    return@withTransaction false
                }
                if (rule.nextDueMillis > nowMillis) return@withTransaction false
                if (!areRuleAccountsValid(rule) || !isRulePayloadValid(rule)) {
                    recurringDao.update(rule.copy(isActive = false, pendingConfirmation = false))
                    return@withTransaction false
                }
                val anchorDay = Instant.ofEpochMilli(rule.nextDueMillis).atZone(ZoneId.systemDefault()).dayOfMonth
                ledger.saveTransactionInternal(buildTransactionFromRule(rule, rule.nextDueMillis), emptyList(), emptyList())
                val nextDue = computeNextDueMillis(rule.nextDueMillis, rule.frequency, rule.intervalCount, anchorDay)
                val stillActive = rule.endDateMillis == null || nextDue <= rule.endDateMillis
                recurringDao.update(
                    rule.copy(
                        nextDueMillis = nextDue,
                        isActive = stillActive,
                        pendingConfirmation = false
                    )
                )
                true
            }
        }
    }

    /**
     * Advances a pending recurring reminder without posting a transaction if it is still active,
     * pending, due at or before [nowMillis], and within its optional `endDateMillis`.
     */
    suspend fun skipPendingRecurringRule(
        ruleId: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        return recurringMutex.withLock {
            db.withTransaction {
                val rule = recurringDao.getById(ruleId) ?: return@withTransaction false
                if (!rule.isActive || !rule.pendingConfirmation) return@withTransaction false
                if (rule.endDateMillis != null && rule.nextDueMillis > rule.endDateMillis) {
                    recurringDao.update(rule.copy(isActive = false, pendingConfirmation = false))
                    return@withTransaction false
                }
                if (rule.nextDueMillis > nowMillis) return@withTransaction false
                if (!areRuleAccountsValid(rule) || !isRulePayloadValid(rule)) {
                    recurringDao.update(rule.copy(isActive = false, pendingConfirmation = false))
                    return@withTransaction false
                }
                val anchorDay = Instant.ofEpochMilli(rule.nextDueMillis).atZone(ZoneId.systemDefault()).dayOfMonth
                val nextDue = computeNextDueMillis(rule.nextDueMillis, rule.frequency, rule.intervalCount, anchorDay)
                val stillActive = rule.endDateMillis == null || nextDue <= rule.endDateMillis
                recurringDao.update(
                    rule.copy(
                        nextDueMillis = nextDue,
                        isActive = stillActive,
                        pendingConfirmation = false
                    )
                )
                true
            }
        }
    }

    // --- Analytics & Totals ---
    fun computeMissingRateCurrencies(
        accounts: List<AccountEntity>,
        transactions: List<TransactionWithDetails>,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>
    ): Set<String> {
        val base = baseCurrency.uppercase(Locale.ROOT)
        val missing = linkedSetOf<String>()
        accounts.filter { !it.isArchived && !it.excludeFromTotal }.forEach { acc ->
            val code = acc.currencyCode.uppercase(Locale.ROOT)
            if (code != base && MoneyMath.resolveRateOrNull(code, base, rates, base) == null) {
                missing += code
            }
        }
        transactions.forEach { item ->
            val code = item.transaction.currencyCode.uppercase(Locale.ROOT)
            if (code != base && MoneyMath.resolveRateOrNull(code, base, rates, base) == null) {
                missing += code
            }
        }
        return missing
    }

    fun computeTotalNetWorthBaseMinor(
        accounts: List<AccountEntity>,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>
    ): Long {
        val target = CurrencyCatalog.find(baseCurrency, customCurrencies)
        var total = BigInteger.ZERO
        for (acc in accounts) {
            if (acc.isArchived || acc.excludeFromTotal) continue
            val src = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(src.code, target.code, rates, baseCurrency)
                ?: continue
            val converted = MoneyMath.convertOrNull(acc.currentBalanceMinor, src.decimals, target.decimals, rate)
                ?: if (acc.currentBalanceMinor < 0L) Long.MIN_VALUE else Long.MAX_VALUE
            total = total.add(BigInteger.valueOf(converted))
        }
        return total.clampToLong()
    }

    fun computePerCurrencyTotals(accounts: List<AccountEntity>): Map<String, Long> {
        return accounts
            .filter { !it.isArchived && !it.excludeFromTotal }
            .groupBy { it.currencyCode.uppercase(Locale.ROOT) }
            .mapValues { (_, list) ->
                list.fold(BigInteger.ZERO) { acc, entity ->
                    acc.add(BigInteger.valueOf(entity.currentBalanceMinor))
                }.clampToLong()
            }
    }

    fun computeCategoryBreakdown(
        transactions: List<TransactionWithDetails>,
        categories: List<CategoryEntity>,
        kind: CategoryKind,
        period: DatePeriod,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>,
        uncategorizedLabel: String = "Uncategorized"
    ): List<CategoryBreakdownItem> {
        val start = period.startEpochMillis()
        val end = period.endEpochMillisExclusive()
        val targetCurrency = CurrencyCatalog.find(baseCurrency, customCurrencies)
        val expectedType = if (kind == CategoryKind.EXPENSE) TransactionType.EXPENSE else TransactionType.INCOME
        val catById = categories.associateBy { it.id }

        val parentTotals = mutableMapOf<Long, BigInteger>()
        val subTotals = mutableMapOf<Long, MutableMap<Long, BigInteger>>()
        var uncategorizedTotal = BigInteger.ZERO

        for (item in transactions) {
            val tx = item.transaction
            if (tx.type != expectedType) continue
            if (tx.timestamp < start || tx.timestamp >= end) continue

            val srcCurrency = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(srcCurrency.code, targetCurrency.code, rates, baseCurrency)
                ?: continue

            if (tx.isSplit && item.splitItems.isNotEmpty()) {
                for (split in item.splitItems) {
                    val converted = BigInteger.valueOf(
                        MoneyMath.convertOrNull(split.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                            ?: if (split.amountMinor < 0L) Long.MIN_VALUE else Long.MAX_VALUE
                    )
                    val splitCat = catById[split.categoryId]
                    if (splitCat != null && splitCat.kind == kind) {
                        parentTotals[split.categoryId] = (parentTotals[split.categoryId] ?: BigInteger.ZERO).add(converted)
                        split.subcategoryId?.let { subId ->
                            val map = subTotals.getOrPut(split.categoryId) { mutableMapOf() }
                            map[subId] = (map[subId] ?: BigInteger.ZERO).add(converted)
                        }
                    } else {
                        uncategorizedTotal = uncategorizedTotal.add(converted)
                    }
                }
            } else {
                val converted = BigInteger.valueOf(
                    MoneyMath.convertOrNull(tx.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                        ?: if (tx.amountMinor < 0L) Long.MIN_VALUE else Long.MAX_VALUE
                )
                val catId = tx.categoryId
                val txCat = catId?.let { catById[it] }
                if (catId != null && txCat != null && txCat.kind == kind) {
                    parentTotals[catId] = (parentTotals[catId] ?: BigInteger.ZERO).add(converted)
                    tx.subcategoryId?.let { subId ->
                        val map = subTotals.getOrPut(catId) { mutableMapOf() }
                        map[subId] = (map[subId] ?: BigInteger.ZERO).add(converted)
                    }
                } else {
                    uncategorizedTotal = uncategorizedTotal.add(converted)
                }
            }
        }

        val grandTotal = parentTotals.values.fold(uncategorizedTotal) { acc, v -> acc.add(v) }
            .max(BigInteger.ONE)
        val grandTotalDec = BigDecimal(grandTotal)
        val list = parentTotals.entries
            .mapNotNull { (catId, amount) ->
                val cat = catById[catId] ?: return@mapNotNull null
                val subs = subTotals[catId].orEmpty()
                    .mapNotNull { (subId, subAmt) -> catById[subId]?.let { it to subAmt.clampToLong() } }
                    .sortedByDescending { it.second }
                val share = BigDecimal(amount).divide(grandTotalDec, MathContext.DECIMAL128).toDouble().toFloat()
                CategoryBreakdownItem(
                    category = cat,
                    amountBaseMinor = amount.clampToLong(),
                    shareFraction = share,
                    subcategories = subs
                )
            }
            .toMutableList()

        if (uncategorizedTotal > BigInteger.ZERO) {
            val share = BigDecimal(uncategorizedTotal).divide(grandTotalDec, MathContext.DECIMAL128).toDouble().toFloat()
            list += CategoryBreakdownItem(
                category = CategoryEntity(
                    id = -1L,
                    name = uncategorizedLabel,
                    kind = kind,
                    iconKey = "category",
                    colorHex = 0xFF78909CL
                ),
                amountBaseMinor = uncategorizedTotal.clampToLong(),
                shareFraction = share,
                subcategories = emptyList()
            )
        }

        return list.sortedByDescending { it.amountBaseMinor }
    }

    suspend fun getCashFlowTotalsForPeriod(
        period: DatePeriod,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>
    ): Pair<Long, Long> {
        val start = period.startEpochMillis()
        val end = period.endEpochMillisExclusive()
        val periodTxs = txDao.getInPeriod(start, end)
        val target = CurrencyCatalog.find(baseCurrency, customCurrencies)
        var income = BigInteger.ZERO
        var expense = BigInteger.ZERO
        for (tx in periodTxs) {
            if (tx.type != TransactionType.INCOME && tx.type != TransactionType.EXPENSE) continue
            val src = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(src.code, target.code, rates, baseCurrency) ?: continue
            val converted = BigInteger.valueOf(
                MoneyMath.convertOrNull(tx.amountMinor, src.decimals, target.decimals, rate)
                    ?: if (tx.amountMinor < 0L) Long.MIN_VALUE else Long.MAX_VALUE
            )
            if (tx.type == TransactionType.INCOME) income = income.add(converted) else expense = expense.add(converted)
        }
        return income.clampToLong() to expense.clampToLong()
    }

    fun computeCashFlowTotals(
        transactions: List<TransactionWithDetails>,
        period: DatePeriod,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>
    ): Pair<Long, Long> {
        val start = period.startEpochMillis()
        val end = period.endEpochMillisExclusive()
        val target = CurrencyCatalog.find(baseCurrency, customCurrencies)
        var income = BigInteger.ZERO
        var expense = BigInteger.ZERO

        for (item in transactions) {
            val tx = item.transaction
            if (tx.timestamp < start || tx.timestamp >= end) continue
            if (tx.type != TransactionType.INCOME && tx.type != TransactionType.EXPENSE) continue
            val src = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(src.code, target.code, rates, baseCurrency)
                ?: continue
            val converted = BigInteger.valueOf(
                MoneyMath.convertOrNull(tx.amountMinor, src.decimals, target.decimals, rate)
                    ?: if (tx.amountMinor < 0L) Long.MIN_VALUE else Long.MAX_VALUE
            )
            if (tx.type == TransactionType.INCOME) income = income.add(converted) else expense = expense.add(converted)
        }
        return income.clampToLong() to expense.clampToLong()
    }

    fun computeSixMonthTrends(
        transactions: List<TransactionWithDetails>,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>,
        monthStartDay: Int,
        anchor: LocalDate = LocalDate.now(),
        locale: Locale = Locale.getDefault()
    ): List<TrendBucket> {
        val currentMonth = PeriodCalculator.currentPeriod(PeriodType.MONTH, anchor, monthStartDay)
        val monthFmt = DateTimeFormatter.ofPattern("MMM", locale)
        return (-5L..0L).map { offset ->
            val p = PeriodCalculator.shift(currentMonth, offset, monthStartDay)
            val (inc, exp) = computeCashFlowTotals(transactions, p, baseCurrency, rates, customCurrencies)
            TrendBucket(label = p.startDate.format(monthFmt), incomeBaseMinor = inc, expenseBaseMinor = exp)
        }
    }
}
