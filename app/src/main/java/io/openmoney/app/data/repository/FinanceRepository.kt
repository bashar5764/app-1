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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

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
    val isExceeded: Boolean
)

data class CategoryBreakdownItem(
    val category: CategoryEntity,
    val amountBaseMinor: Long,
    val shareFraction: Float,
    val subcategories: List<Pair<CategoryEntity, Long>>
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
                runCatching { BigDecimal(entity.rateDecimal) }.getOrNull()
                    ?.takeIf { it > BigDecimal.ZERO }
                    ?.let { (entity.fromCurrency.uppercase() to entity.toCurrency.uppercase()) to it }
            }.toMap()
        }

    fun observeExchangeRatesList(): Flow<List<ExchangeRateEntity>> = currencyDao.observeExchangeRates()

    fun observePersonsWithBalance(): Flow<List<PersonWithBalance>> =
        combine(personDao.observeActivePersons(), personDao.observeAllEntries()) { persons, entries ->
            val grouped = entries.groupBy { it.personId }
            persons.map { p ->
                val list = grouped[p.id].orEmpty()
                val net = list.sumOf { e ->
                    when (e.direction) {
                        DebtDirection.THEY_OWE -> e.amountMinor
                        DebtDirection.I_OWE -> -e.amountMinor
                    }
                }
                PersonWithBalance(person = p, entries = list, netBalanceMinor = net)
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

    suspend fun deleteCategory(category: CategoryEntity) {
        db.withTransaction {
            val subs = categoryDao.getSubcategories(category.id)
            for (sub in subs) {
                txDao.clearSubcategory(sub.id)
                txDao.clearSplitSubcategory(sub.id)
                budgetDao.deleteByCategoryId(sub.id)
            }
            categoryDao.deleteSubcategories(category.id)
            txDao.clearCategory(category.id)
            txDao.clearSubcategory(category.id)
            txDao.clearSplitSubcategory(category.id)
            budgetDao.deleteByCategoryId(category.id)
            categoryDao.delete(category)
        }
    }

    suspend fun createOrGetTag(name: String, colorHex: Long = 0xFF607D8BL): Long {
        val trimmed = name.trim()
        val existing = tagDao.findByName(trimmed)
        if (existing != null) return existing.id
        val inserted = tagDao.insert(TagEntity(name = trimmed, colorHex = colorHex))
        return if (inserted > 0L) inserted else tagDao.findByName(trimmed)?.id ?: 0L
    }

    suspend fun deleteTag(tag: TagEntity) = tagDao.delete(tag)

    // --- Exchange Rates & Custom Currencies ---
    suspend fun saveExchangeRate(fromCurrency: String, toCurrency: String, rateDecimal: BigDecimal) {
        require(rateDecimal > BigDecimal.ZERO) { "Exchange rate must be positive" }
        currencyDao.upsertExchangeRate(
            ExchangeRateEntity(
                fromCurrency = fromCurrency.uppercase(),
                toCurrency = toCurrency.uppercase(),
                rateDecimal = rateDecimal.stripTrailingZeros().toPlainString(),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteExchangeRate(rate: ExchangeRateEntity) = currencyDao.deleteExchangeRate(rate)

    suspend fun saveCustomCurrency(code: String, name: String, symbol: String, decimals: Int) {
        currencyDao.upsertCustomCurrency(
            CustomCurrencyEntity(
                code = code.trim().uppercase(),
                name = name.trim(),
                symbol = symbol.trim(),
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
        return db.withTransaction {
            if (budget.id == 0L && budget.categoryId == null) {
                val existingOverall = budgetDao.getActiveOverallBudget()
                if (existingOverall != null) {
                    budgetDao.update(budget.copy(id = existingOverall.id, createdAt = existingOverall.createdAt))
                    return@withTransaction existingOverall.id
                }
            }
            if (budget.id == 0L) budgetDao.insert(budget)
            else {
                budgetDao.update(budget)
                budget.id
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
            val spentCurrent = computeExpenseForBudgetInPeriod(
                budget = budget,
                period = currentPeriod,
                transactions = transactions,
                targetCurrency = targetCurrency,
                rates = rates,
                customCurrencies = customCurrencies,
                baseCurrency = baseCurrency
            )
            val rolloverDelta = if (budget.rolloverEnabled) {
                val prevPeriod = PeriodCalculator.shift(currentPeriod, -1L, monthStartDay)
                val spentPrev = computeExpenseForBudgetInPeriod(
                    budget = budget,
                    period = prevPeriod,
                    transactions = transactions,
                    targetCurrency = targetCurrency,
                    rates = rates,
                    customCurrencies = customCurrencies,
                    baseCurrency = baseCurrency
                )
                val existedInPrevPeriod = budget.createdAt < currentPeriod.startEpochMillis()
                if (spentPrev > 0L || existedInPrevPeriod) {
                    budget.limitMinor - spentPrev
                } else {
                    0L
                }
            } else {
                0L
            }
            val effectiveLimit = (budget.limitMinor + rolloverDelta).coerceAtLeast(0L)
            val remaining = effectiveLimit - spentCurrent
            val pct = if (effectiveLimit > 0L) spentCurrent.toFloat() / effectiveLimit.toFloat() else 0f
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
                progressFraction = pct,
                safeToSpendPerDayMinor = safePerDay,
                daysRemaining = daysLeft,
                isWarning = effectiveLimit > 0L && pct >= (budget.alertThresholdPct / 100f) && spentCurrent < effectiveLimit,
                isExceeded = effectiveLimit > 0L && spentCurrent >= effectiveLimit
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
        baseCurrency: String
    ): Long {
        val start = period.startEpochMillis()
        val end = period.endEpochMillisExclusive()
        var total = 0L
        for (item in transactions) {
            val tx = item.transaction
            if (tx.type != TransactionType.EXPENSE) continue
            if (tx.timestamp < start || tx.timestamp >= end) continue

            val srcCurrency = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(srcCurrency.code, targetCurrency.code, rates, baseCurrency)
                ?: continue

            if (tx.isSplit && item.splitItems.isNotEmpty()) {
                for (split in item.splitItems) {
                    if (budget.categoryId == null || split.categoryId == budget.categoryId) {
                        total += MoneyMath.convert(split.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                    }
                }
            } else {
                if (budget.categoryId == null || tx.categoryId == budget.categoryId) {
                    total += MoneyMath.convert(tx.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                }
            }
        }
        return total
    }

    // --- Recurring Transactions ---
    suspend fun saveRecurringRule(rule: RecurringRuleEntity): Long =
        if (rule.id == 0L) recurringDao.insert(rule)
        else {
            recurringDao.update(rule)
            rule.id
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
        val count = intervalCount.coerceAtLeast(1).toLong()
        val next = when (frequency) {
            RecurrenceFrequency.DAILY -> current.plusDays(count)
            RecurrenceFrequency.WEEKLY -> current.plusWeeks(count)
            RecurrenceFrequency.BIWEEKLY -> current.plusWeeks(count * 2L)
            RecurrenceFrequency.MONTHLY -> {
                val baseNext = current.plusMonths(count)
                val targetDay = (anchorDayOfMonth ?: current.dayOfMonth)
                    .coerceIn(1, baseNext.toLocalDate().lengthOfMonth())
                baseNext.withDayOfMonth(targetDay)
            }
            RecurrenceFrequency.YEARLY -> {
                val baseNext = current.plusYears(count)
                val targetDay = (anchorDayOfMonth ?: current.dayOfMonth)
                    .coerceIn(1, baseNext.toLocalDate().lengthOfMonth())
                baseNext.withDayOfMonth(targetDay)
            }
        }
        return next.toInstant().toEpochMilli()
    }

    private suspend fun buildTransactionFromRule(rule: RecurringRuleEntity, timestamp: Long): TransactionEntity {
        val toAccount = rule.toAccountId?.let { accountDao.getById(it) }
        val toCurrCode = if (rule.type == TransactionType.TRANSFER) {
            toAccount?.currencyCode ?: rule.currencyCode
        } else null
        val customInfos = if (rule.type == TransactionType.TRANSFER && toCurrCode != null && toCurrCode != rule.currencyCode) {
            currencyDao.getAllCustomCurrencies().map { CurrencyInfo(it.code, it.name, it.symbol, it.decimals) }
        } else emptyList()
        val effectiveToAmt = if (rule.type == TransactionType.TRANSFER) {
            rule.toAmountMinor ?: rule.amountMinor
        } else null
        val exchangeRateStr = if (rule.type == TransactionType.TRANSFER && toCurrCode != null && effectiveToAmt != null && rule.amountMinor > 0L) {
            val srcInfo = CurrencyCatalog.find(rule.currencyCode, customInfos)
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
            currencyCode = rule.currencyCode,
            toCurrencyCode = toCurrCode,
            exchangeRate = exchangeRateStr,
            timestamp = timestamp,
            note = rule.note.ifBlank { rule.title },
            recurringRuleId = rule.id
        )
    }

    /**
     * Processes all active recurring rules due at or before [nowMillis].
     * - autoPost = true: creates transaction(s) and advances nextDueMillis.
     * - autoPost = false: marks pendingConfirmation = true and returns rule for reminder notification.
     */
    suspend fun processDueRecurringRules(nowMillis: Long = System.currentTimeMillis()): RecurringRunResult {
        val activeRules = recurringDao.getActiveRules()
        var autoPosted = 0
        val reminders = mutableListOf<RecurringRuleEntity>()
        val zone = ZoneId.systemDefault()

        for (rule in activeRules) {
            if (rule.nextDueMillis > nowMillis) continue
            if (rule.endDateMillis != null && rule.nextDueMillis > rule.endDateMillis) {
                recurringDao.update(rule.copy(isActive = false, pendingConfirmation = false))
                continue
            }

            if (rule.autoPost) {
                val anchorDay = Instant.ofEpochMilli(rule.nextDueMillis).atZone(zone).dayOfMonth
                var due = rule.nextDueMillis
                var iterations = 0
                while (due <= nowMillis && iterations < 24) {
                    if (rule.endDateMillis != null && due > rule.endDateMillis) break
                    ledger.saveTransaction(buildTransactionFromRule(rule, due))
                    autoPosted++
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
                reminders.add(updated)
            }
        }
        return RecurringRunResult(autoPostedCount = autoPosted, remindersTriggered = reminders)
    }

    suspend fun confirmPendingRecurringRule(ruleId: Long) {
        val rule = recurringDao.getById(ruleId) ?: return
        val anchorDay = Instant.ofEpochMilli(rule.createdAt).atZone(ZoneId.systemDefault()).dayOfMonth
        ledger.saveTransaction(buildTransactionFromRule(rule, rule.nextDueMillis))
        val nextDue = computeNextDueMillis(rule.nextDueMillis, rule.frequency, rule.intervalCount, anchorDay)
        val stillActive = rule.endDateMillis == null || nextDue <= rule.endDateMillis
        recurringDao.update(
            rule.copy(
                nextDueMillis = nextDue,
                isActive = stillActive,
                pendingConfirmation = false
            )
        )
    }

    suspend fun skipPendingRecurringRule(ruleId: Long) {
        val rule = recurringDao.getById(ruleId) ?: return
        val anchorDay = Instant.ofEpochMilli(rule.createdAt).atZone(ZoneId.systemDefault()).dayOfMonth
        val nextDue = computeNextDueMillis(rule.nextDueMillis, rule.frequency, rule.intervalCount, anchorDay)
        val stillActive = rule.endDateMillis == null || nextDue <= rule.endDateMillis
        recurringDao.update(
            rule.copy(
                nextDueMillis = nextDue,
                isActive = stillActive,
                pendingConfirmation = false
            )
        )
    }

    // --- Analytics & Totals ---
    fun computeMissingRateCurrencies(
        accounts: List<AccountEntity>,
        transactions: List<TransactionWithDetails>,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>
    ): Set<String> {
        val base = baseCurrency.uppercase()
        val missing = linkedSetOf<String>()
        accounts.filter { !it.isArchived && !it.excludeFromTotal }.forEach { acc ->
            val code = acc.currencyCode.uppercase()
            if (code != base && MoneyMath.resolveRateOrNull(code, base, rates, base) == null) {
                missing += code
            }
        }
        transactions.forEach { item ->
            val code = item.transaction.currencyCode.uppercase()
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
        return accounts
            .filter { !it.isArchived && !it.excludeFromTotal }
            .sumOf { acc ->
                val src = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
                val rate = MoneyMath.resolveRateOrNull(src.code, target.code, rates, baseCurrency)
                    ?: return@sumOf 0L
                MoneyMath.convert(acc.currentBalanceMinor, src.decimals, target.decimals, rate)
            }
    }

    fun computePerCurrencyTotals(accounts: List<AccountEntity>): Map<String, Long> {
        return accounts
            .filter { !it.isArchived && !it.excludeFromTotal }
            .groupBy { it.currencyCode.uppercase() }
            .mapValues { (_, list) -> list.sumOf { it.currentBalanceMinor } }
    }

    fun computeCategoryBreakdown(
        transactions: List<TransactionWithDetails>,
        categories: List<CategoryEntity>,
        kind: CategoryKind,
        period: DatePeriod,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>
    ): List<CategoryBreakdownItem> {
        val start = period.startEpochMillis()
        val end = period.endEpochMillisExclusive()
        val targetCurrency = CurrencyCatalog.find(baseCurrency, customCurrencies)
        val expectedType = if (kind == CategoryKind.EXPENSE) TransactionType.EXPENSE else TransactionType.INCOME
        val catById = categories.associateBy { it.id }

        val parentTotals = mutableMapOf<Long, Long>()
        val subTotals = mutableMapOf<Long, MutableMap<Long, Long>>()
        var uncategorizedTotal = 0L

        for (item in transactions) {
            val tx = item.transaction
            if (tx.type != expectedType) continue
            if (tx.timestamp < start || tx.timestamp >= end) continue

            val srcCurrency = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(srcCurrency.code, targetCurrency.code, rates, baseCurrency)
                ?: continue

            if (tx.isSplit && item.splitItems.isNotEmpty()) {
                for (split in item.splitItems) {
                    val converted = MoneyMath.convert(split.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                    if (catById.containsKey(split.categoryId)) {
                        parentTotals[split.categoryId] = (parentTotals[split.categoryId] ?: 0L) + converted
                        split.subcategoryId?.let { subId ->
                            val map = subTotals.getOrPut(split.categoryId) { mutableMapOf() }
                            map[subId] = (map[subId] ?: 0L) + converted
                        }
                    } else {
                        uncategorizedTotal += converted
                    }
                }
            } else {
                val converted = MoneyMath.convert(tx.amountMinor, srcCurrency.decimals, targetCurrency.decimals, rate)
                val catId = tx.categoryId
                if (catId != null && catById.containsKey(catId)) {
                    parentTotals[catId] = (parentTotals[catId] ?: 0L) + converted
                    tx.subcategoryId?.let { subId ->
                        val map = subTotals.getOrPut(catId) { mutableMapOf() }
                        map[subId] = (map[subId] ?: 0L) + converted
                    }
                } else {
                    uncategorizedTotal += converted
                }
            }
        }

        val grandTotal = (parentTotals.values.sum() + uncategorizedTotal).coerceAtLeast(1L)
        val list = parentTotals.entries
            .mapNotNull { (catId, amount) ->
                val cat = catById[catId] ?: return@mapNotNull null
                val subs = subTotals[catId].orEmpty()
                    .mapNotNull { (subId, subAmt) -> catById[subId]?.let { it to subAmt } }
                    .sortedByDescending { it.second }
                CategoryBreakdownItem(
                    category = cat,
                    amountBaseMinor = amount,
                    shareFraction = amount.toFloat() / grandTotal.toFloat(),
                    subcategories = subs
                )
            }
            .toMutableList()

        if (uncategorizedTotal > 0L) {
            list += CategoryBreakdownItem(
                category = CategoryEntity(
                    id = -1L,
                    name = "Uncategorized",
                    kind = kind,
                    iconKey = "category",
                    colorHex = 0xFF78909CL
                ),
                amountBaseMinor = uncategorizedTotal,
                shareFraction = uncategorizedTotal.toFloat() / grandTotal.toFloat(),
                subcategories = emptyList()
            )
        }

        return list.sortedByDescending { it.amountBaseMinor }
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
        var income = 0L
        var expense = 0L

        for (item in transactions) {
            val tx = item.transaction
            if (tx.timestamp < start || tx.timestamp >= end) continue
            if (tx.type != TransactionType.INCOME && tx.type != TransactionType.EXPENSE) continue
            val src = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
            val rate = MoneyMath.resolveRateOrNull(src.code, target.code, rates, baseCurrency)
                ?: continue
            val converted = MoneyMath.convert(tx.amountMinor, src.decimals, target.decimals, rate)
            if (tx.type == TransactionType.INCOME) income += converted else expense += converted
        }
        return income to expense
    }

    fun computeSixMonthTrends(
        transactions: List<TransactionWithDetails>,
        baseCurrency: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        customCurrencies: List<CurrencyInfo>,
        monthStartDay: Int,
        anchor: LocalDate = LocalDate.now()
    ): List<TrendBucket> {
        val currentMonth = PeriodCalculator.currentPeriod(PeriodType.MONTH, anchor, monthStartDay)
        return (-5L..0L).map { offset ->
            val p = PeriodCalculator.shift(currentMonth, offset, monthStartDay)
            val (inc, exp) = computeCashFlowTotals(transactions, p, baseCurrency, rates, customCurrencies)
            val shortLabel = p.startDate.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
            TrendBucket(label = shortLabel, incomeBaseMinor = inc, expenseBaseMinor = exp)
        }
    }
}
