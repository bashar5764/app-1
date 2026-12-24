package io.openmoney.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.BudgetEntity
import io.openmoney.app.data.local.BudgetPeriod
import io.openmoney.app.data.local.CategoryEntity
import io.openmoney.app.data.local.CategoryKind
import io.openmoney.app.data.local.DebtDirection
import io.openmoney.app.data.local.OpenMoneyDatabase
import io.openmoney.app.data.local.PersonEntity
import io.openmoney.app.data.local.RecurrenceFrequency
import io.openmoney.app.data.local.RecurringRuleEntity
import io.openmoney.app.data.local.SplitItemEntity
import io.openmoney.app.data.local.TransactionEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.FinanceRepository
import io.openmoney.app.data.repository.LedgerRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LedgerAndFinanceRobolectricTest {

    private lateinit var db: OpenMoneyDatabase
    private lateinit var ledger: LedgerRepository
    private lateinit var finance: FinanceRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, OpenMoneyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        ledger = LedgerRepository(db)
        finance = FinanceRepository(db, ledger)
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun ledgerTracksBalancesTransfersSplitsDebtsAndRepairsDrift() = runTest {
        val cashId = ledger.saveAccount(AccountEntity(name = "Cash", currencyCode = "USD", initialBalanceMinor = 100_00L))
        val bankId = ledger.saveAccount(AccountEntity(name = "Bank", currencyCode = "USD", initialBalanceMinor = 500_00L))
        val foodCatId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))
        val shopCatId = finance.saveCategory(CategoryEntity(name = "Shopping", kind = CategoryKind.EXPENSE))
        val salaryCatId = finance.saveCategory(CategoryEntity(name = "Salary", kind = CategoryKind.INCOME))

        // Income +$1000 to Bank -> Bank = $1500
        ledger.saveTransaction(
            TransactionEntity(type = TransactionType.INCOME, accountId = bankId, categoryId = salaryCatId, amountMinor = 1000_00L, currencyCode = "USD")
        )
        // Transfer $200 Bank -> Cash -> Bank = $1300, Cash = $300
        ledger.saveTransaction(
            TransactionEntity(type = TransactionType.TRANSFER, accountId = bankId, toAccountId = cashId, amountMinor = 200_00L, toAmountMinor = 200_00L, currencyCode = "USD", toCurrencyCode = "USD")
        )
        // Split Expense $50 from Cash ($30 Food + $20 Shopping) -> Cash = $250
        ledger.saveTransaction(
            tx = TransactionEntity(type = TransactionType.EXPENSE, accountId = cashId, amountMinor = 50_00L, currencyCode = "USD", isSplit = true),
            splitItems = listOf(
                SplitItemEntity(transactionId = 0L, categoryId = foodCatId, amountMinor = 30_00L),
                SplitItemEntity(transactionId = 0L, categoryId = shopCatId, amountMinor = 20_00L)
            )
        )

        assertEquals(250_00L, db.accountDao().getById(cashId)!!.currentBalanceMinor)
        assertEquals(1300_00L, db.accountDao().getById(bankId)!!.currentBalanceMinor)

        // Per-person Debt: Lend $40 from Cash -> Cash = $210, Person net = +$40, NOT an expense!
        val personId = ledger.savePerson(PersonEntity(name = "Ahmad", currencyCode = "USD"))
        ledger.recordPersonEntry(
            personId = personId,
            direction = DebtDirection.THEY_OWE,
            amountMinor = 40_00L,
            currencyCode = "USD",
            note = "Lunch",
            moveMoney = true,
            accountId = cashId
        )
        assertEquals(210_00L, db.accountDao().getById(cashId)!!.currentBalanceMinor)

        // Note-only IOU: Ahmad owes $10 more (no account movement -> Cash stays $210, Person net = +$50)
        ledger.recordPersonEntry(
            personId = personId,
            direction = DebtDirection.THEY_OWE,
            amountMinor = 10_00L,
            currencyCode = "USD",
            note = "Ticket",
            moveMoney = false,
            accountId = null
        )
        assertEquals(210_00L, db.accountDao().getById(cashId)!!.currentBalanceMinor)
        val personState = finance.observePersonsWithBalance().first().single()
        assertEquals(50_00L, personState.netBalanceMinor)

        // Verify Cash Flow & Breakdown exclude Transfer and Debt movements, and split accurately!
        val allTxs = finance.observeAllTransactionsWithDetails().first()
        val allCats = finance.observeAllCategories().first()
        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH)
        val (income, expense) = finance.computeCashFlowTotals(allTxs, period, "USD", emptyMap(), emptyList())
        assertEquals(1000_00L, income)
        assertEquals(50_00L, expense) // Only the $50 split expense!

        val breakdown = finance.computeCategoryBreakdown(allTxs, allCats, CategoryKind.EXPENSE, period, "USD", emptyMap(), emptyList())
        assertEquals(2, breakdown.size)
        assertEquals(30_00L, breakdown.first { it.category.id == foodCatId }.amountBaseMinor)
        assertEquals(20_00L, breakdown.first { it.category.id == shopCatId }.amountBaseMinor)

        // Corrupt account balance manually and confirm recalculateBalances() repairs it!
        db.accountDao().setBalance(cashId, 999_99L)
        val audit = ledger.recalculateBalances()
        assertEquals(2, audit.accountsChecked)
        assertEquals(1, audit.accountsFixed)
        assertEquals(210_00L, db.accountDao().getById(cashId)!!.currentBalanceMinor)
    }

    @Test
    fun budgetProgressWithRolloverAndRecurringRulesWorkEndToEnd() = runTest {
        val accId = ledger.saveAccount(AccountEntity(name = "Main", currencyCode = "USD", initialBalanceMinor = 1000_00L))
        val foodCatId = finance.saveCategory(CategoryEntity(name = "Food", kind = CategoryKind.EXPENSE))

        val today = LocalDate.of(2026, 6, 15)
        val currentMonth = PeriodCalculator.currentPeriod(PeriodType.MONTH, today, monthStartDay = 1)
        val prevMonth = PeriodCalculator.shift(currentMonth, -1L, monthStartDay = 1)

        // Spent $80 last month on a $100 rollover budget -> +$20 carries over -> effective limit $120!
        ledger.saveTransaction(
            TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = accId,
                categoryId = foodCatId,
                amountMinor = 80_00L,
                currencyCode = "USD",
                timestamp = prevMonth.startEpochMillis() + 86_400_000L
            )
        )
        // Spent $100 this month -> 100/120 = 83.3% (warning = true, exceeded = false)
        ledger.saveTransaction(
            TransactionEntity(
                type = TransactionType.EXPENSE,
                accountId = accId,
                categoryId = foodCatId,
                amountMinor = 100_00L,
                currencyCode = "USD",
                timestamp = currentMonth.startEpochMillis() + 86_400_000L
            )
        )

        finance.saveBudget(
            BudgetEntity(
                name = "Food",
                categoryId = foodCatId,
                limitMinor = 100_00L,
                currencyCode = "USD",
                periodType = BudgetPeriod.MONTHLY,
                rolloverEnabled = true,
                alertThresholdPct = 80
            )
        )

        val progress = finance.computeBudgetProgressList(
            budgets = finance.observeActiveBudgets().first(),
            transactions = finance.observeAllTransactionsWithDetails().first(),
            categories = finance.observeAllCategories().first(),
            rates = emptyMap(),
            customCurrencies = emptyList(),
            baseCurrency = "USD",
            monthStartDay = 1,
            today = today
        ).single()

        assertEquals(20_00L, progress.rolloverDeltaMinor)
        assertEquals(120_00L, progress.effectiveLimitMinor)
        assertEquals(100_00L, progress.spentMinor)
        assertEquals(20_00L, progress.remainingMinor)
        assertTrue(progress.isWarning)
        assertTrue(!progress.isExceeded)

        // Recurring Rules: one autoPost, one remind-to-confirm
        val pastDue = System.currentTimeMillis() - 60_000L
        finance.saveRecurringRule(
            RecurringRuleEntity(
                title = "Rent",
                type = TransactionType.EXPENSE,
                accountId = accId,
                categoryId = foodCatId,
                amountMinor = 200_00L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = pastDue,
                autoPost = true
            )
        )
        val remindId = finance.saveRecurringRule(
            RecurringRuleEntity(
                title = "Internet Bill",
                type = TransactionType.EXPENSE,
                accountId = accId,
                categoryId = foodCatId,
                amountMinor = 50_00L,
                currencyCode = "USD",
                frequency = RecurrenceFrequency.MONTHLY,
                nextDueMillis = pastDue,
                autoPost = false
            )
        )

        val runRes = finance.processDueRecurringRules()
        assertEquals(1, runRes.autoPostedCount)
        assertEquals(1, runRes.remindersTriggered.size)
        assertTrue(db.recurringRuleDao().getById(remindId)!!.pendingConfirmation)

        // Confirm pending reminder -> posts $50 expense
        finance.confirmPendingRecurringRule(remindId)
        assertTrue(!db.recurringRuleDao().getById(remindId)!!.pendingConfirmation)
        // Balance started 1000 - 80 - 100 - 200 (auto) - 50 (confirmed) = 570
        assertEquals(570_00L, db.accountDao().getById(accId)!!.currentBalanceMinor)
    }
}
